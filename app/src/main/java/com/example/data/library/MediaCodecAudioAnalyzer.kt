package com.example.data.library

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import com.example.data.db.TrackEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Decodes ~30 seconds from the middle of an audio track using Android's built-in
 * `MediaExtractor` and `MediaCodec`, streaming PCM directly into
 * [StreamingAudioFeatureAccumulator] so memory stays bounded on low-RAM devices (`minSdk 24`).
 */
class MediaCodecAudioAnalyzer(
    context: Context,
    private val maxDecodeWallMs: Long = DEFAULT_MAX_DECODE_WALL_MS
) : AudioSampleDecoder {
    private val appContext = context.applicationContext

    override suspend fun analyze(track: TrackEntity): AudioAnalysisResult? = withContext(Dispatchers.IO) {
        val uriString = track.localUriString?.takeIf { it.isNotBlank() } ?: return@withContext null
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return@withContext null

        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        try {
            extractor = MediaExtractor()
            if (uri.scheme == "file") {
                val file = File(uri.path ?: uriString)
                if (!file.isFile) return@withContext null
                if (!file.canRead()) throw SecurityException("Cannot read audio file: ${file.name}")
                extractor.setDataSource(file.absolutePath)
            } else {
                extractor.setDataSource(appContext, uri, null)
            }

            val (audioTrackIndex, inputFormat) = findFirstAudioTrack(extractor) ?: return@withContext null
            val mime = inputFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.isBlank()) return@withContext null

            extractor.selectTrack(audioTrackIndex)
            val durationUs = resolveDurationUs(inputFormat, track.durationMs)
            val (windowStartUs, windowEndUs) = AudioSignalAnalyzer.computeAnalysisWindowUs(durationUs)
            if (windowStartUs > 0L) {
                extractor.seekTo(windowStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            var sampleRateHz = inputFormat.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, track.sampleRateHz.coerceAtLeast(0))
            var channelCount = inputFormat.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceAtLeast(1)
            var pcmEncoding = inputFormat.intOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var accumulator: StreamingAudioFeatureAccumulator? =
                if (sampleRateHz > 0) StreamingAudioFeatureAccumulator(sampleRateHz, channelCount) else null
            var scratchBytes = ByteArray(DEFAULT_SCRATCH_BYTES)

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false
            var startedCollecting = windowStartUs <= 0L
            val wallDeadlineMs = SystemClock.elapsedRealtime() + maxDecodeWallMs

            while (!sawOutputEos) {
                currentCoroutineContext().ensureActive()
                if (SystemClock.elapsedRealtime() >= wallDeadlineMs) break

                if (!sawInputEos) {
                    sawInputEos = feedInputBuffer(codec, extractor, durationUs, windowEndUs)
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, DEQUEUE_TIMEOUT_US)
                when {
                    outIdx >= 0 -> {
                        try {
                            val ptsUs = bufferInfo.presentationTimeUs
                            if (!startedCollecting && ptsUs >= windowStartUs) startedCollecting = true
                            val size = bufferInfo.size
                            if (startedCollecting && size > 0 &&
                                (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                            ) {
                                val activeAcc = accumulator
                                    ?: StreamingAudioFeatureAccumulator(sampleRateHz.coerceAtLeast(44_100), channelCount)
                                        .also { accumulator = it }
                                scratchBytes = drainOutputBuffer(
                                    codec = codec,
                                    outIdx = outIdx,
                                    bufferInfo = bufferInfo,
                                    scratchBytes = scratchBytes,
                                    pcmEncoding = pcmEncoding,
                                    accumulator = activeAcc
                                )
                            }
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                                ptsUs >= windowEndUs ||
                                (accumulator?.processedDurationMs() ?: 0L) >= AudioSignalAnalyzer.TARGET_WINDOW_MS
                            ) {
                                sawOutputEos = true
                            }
                        } finally {
                            codec.releaseOutputBuffer(outIdx, false)
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = codec.outputFormat
                        sampleRateHz = outFormat.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRateHz).coerceAtLeast(1)
                        channelCount = outFormat.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount).coerceAtLeast(1)
                        pcmEncoding = outFormat.intOrDefault(MediaFormat.KEY_PCM_ENCODING, pcmEncoding)
                        val currentAcc = accumulator
                        if (currentAcc == null ||
                            currentAcc.sampleRateHz != sampleRateHz ||
                            currentAcc.channelCount != channelCount
                        ) {
                            accumulator = StreamingAudioFeatureAccumulator(sampleRateHz, channelCount)
                        }
                    }
                }
            }

            val finalAcc = accumulator ?: return@withContext null
            withContext(Dispatchers.Default) { finalAcc.finalizeResult() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SecurityException) {
            throw se
        } catch (_: Exception) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
        }
    }

    private fun findFirstAudioTrack(extractor: MediaExtractor): Pair<Int, MediaFormat>? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/", ignoreCase = true)) return i to format
        }
        return null
    }

    private fun resolveDurationUs(format: MediaFormat, fallbackDurationMs: Long): Long = when {
        format.containsKey(MediaFormat.KEY_DURATION) -> format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
        fallbackDurationMs > 0L -> fallbackDurationMs * 1_000L
        else -> 0L
    }

    private fun feedInputBuffer(
        codec: MediaCodec,
        extractor: MediaExtractor,
        durationUs: Long,
        windowEndUs: Long
    ): Boolean {
        val inIdx = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
        if (inIdx < 0) return false
        val inBuf = codec.getInputBuffer(inIdx)
        if (inBuf == null) {
            codec.queueInputBuffer(inIdx, 0, 0, 0L, 0)
            return false
        }
        inBuf.clear()
        val sampleSize = extractor.readSampleData(inBuf, 0)
        if (sampleSize < 0) {
            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return true
        }
        val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
        val reachedWindowEnd = durationUs > 0L && ptsUs > windowEndUs + SEEK_GUARD_US
        val flags = if (reachedWindowEnd) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
        codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, flags)
        if (!reachedWindowEnd) {
            extractor.advance()
        }
        return reachedWindowEnd
    }

    private fun drainOutputBuffer(
        codec: MediaCodec,
        outIdx: Int,
        bufferInfo: MediaCodec.BufferInfo,
        scratchBytes: ByteArray,
        pcmEncoding: Int,
        accumulator: StreamingAudioFeatureAccumulator
    ): ByteArray {
        val outBuf = codec.getOutputBuffer(outIdx) ?: return scratchBytes
        val size = bufferInfo.size
        outBuf.position(bufferInfo.offset)
        outBuf.limit(bufferInfo.offset + size)
        val buf = if (size > scratchBytes.size) ByteArray(minOf(size, MAX_SCRATCH_BYTES)) else scratchBytes
        var remaining = size
        while (remaining > 0) {
            val chunk = minOf(remaining, buf.size)
            outBuf.get(buf, 0, chunk)
            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                accumulator.pushPcmFloatLeBytes(buf, 0, chunk)
            } else {
                accumulator.pushPcm16LeBytes(buf, 0, chunk)
            }
            remaining -= chunk
        }
        return buf
    }

    private fun MediaFormat.intOrDefault(key: String, defaultValue: Int): Int =
        if (containsKey(key)) getInteger(key) else defaultValue

    companion object {
        const val DEFAULT_MAX_DECODE_WALL_MS: Long = 12_000L
        private const val DEQUEUE_TIMEOUT_US: Long = 10_000L
        private const val SEEK_GUARD_US: Long = 1_500_000L
        private const val DEFAULT_SCRATCH_BYTES: Int = 16 * 1024
        private const val MAX_SCRATCH_BYTES: Int = 256 * 1024
    }
}
