package com.example.data.library

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Result of offline on-device audio analysis over ~30 seconds from the middle of a track.
 *
 * - [estimatedBpm]: detected tempo in `50..200`, or `0` when indeterminate/silent.
 * - [bpmConfidence]: `0f..1f` reliability score for [estimatedBpm].
 * - [loudness]: normalized RMS loudness in `0f..1f` (`-48 dBFS` .. `-6 dBFS`), or `-1f` if unknown.
 * - [brightness]: sample-rate-independent spectral centroid proxy in `0f..1f` (`200 Hz` .. `4500 Hz`),
 *   or `-1f` if unknown.
 */
data class AudioAnalysisResult(
    val estimatedBpm: Int,
    val bpmConfidence: Float,
    val loudness: Float,
    val brightness: Float
) {
    companion object {
        val UNKNOWN = AudioAnalysisResult(
            estimatedBpm = 0,
            bpmConfidence = 0f,
            loudness = -1f,
            brightness = -1f
        )
    }
}

/**
 * Pure Kotlin, low-RAM streaming audio feature analyzer (zero Android dependencies, zero FFT allocs).
 * Computes BPM with confidence, normalized loudness, and sample-rate-independent brightness in a
 * single pass over decoded PCM frames.
 */
object AudioSignalAnalyzer {

    const val TARGET_WINDOW_MS: Long = 30_000L
    const val TARGET_WINDOW_US: Long = TARGET_WINDOW_MS * 1_000L
    const val MIN_BPM: Int = 50
    const val MAX_BPM: Int = 200
    internal const val TARGET_ENVELOPE_HZ: Int = 100

    /**
     * Computes the `[startUs, endUs]` analysis window centered on the midpoint of a track.
     * Songs shorter than [targetWindowUs] are analyzed from `0` to [durationUs].
     */
    fun computeAnalysisWindowUs(
        durationUs: Long,
        targetWindowUs: Long = TARGET_WINDOW_US
    ): Pair<Long, Long> {
        if (durationUs <= 0L) return 0L to targetWindowUs
        if (durationUs <= targetWindowUs) return 0L to durationUs
        val startUs = (durationUs - targetWindowUs) / 2L
        return startUs to (startUs + targetWindowUs)
    }

    /** Convenience helper for analyzing an already-decoded mono float signal in tests/tools. */
    fun analyzeMonoSamples(samples: FloatArray, sampleRateHz: Int): AudioAnalysisResult {
        if (samples.isEmpty() || sampleRateHz <= 0) return AudioAnalysisResult.UNKNOWN
        val acc = StreamingAudioFeatureAccumulator(sampleRateHz = sampleRateHz, channelCount = 1)
        acc.pushMonoFloatSamples(samples, samples.size)
        return acc.finalizeResult()
    }
}

/**
 * Fixed-overhead streaming accumulator that downmixes incoming PCM chunks directly into
 * running loudness/brightness totals and a compact ~100 Hz onset envelope (~12 KB for 30s).
 */
class StreamingAudioFeatureAccumulator(
    val sampleRateHz: Int,
    val channelCount: Int
) {
    private val safeChannels = channelCount.coerceAtLeast(1)
    private val hopSamples = max(1, sampleRateHz / AudioSignalAnalyzer.TARGET_ENVELOPE_HZ)
    private val actualEnvHz = sampleRateHz.toDouble() / hopSamples.toDouble()

    private var frameCount = 0
    private var totalMonoSamples = 0L
    private var sumSq = 0.0
    private var sumDiffSq = 0.0
    private var prevMonoSample = 0.0
    private var hasPrevSample = false

    private var hopSumSq = 0.0
    private var hopCount = 0
    private var envSize = 0
    private var envRms = FloatArray(3_200)

    /** Accepts signed 16-bit little-endian interleaved PCM bytes. */
    fun pushPcm16LeBytes(data: ByteArray, offset: Int, length: Int) {
        val bytesPerFrame = safeChannels * 2
        if (bytesPerFrame <= 0 || length < bytesPerFrame) return
        val end = (offset + length).coerceAtMost(data.size)
        var pos = offset
        while (pos + bytesPerFrame <= end) {
            var mono = 0.0
            for (ch in 0 until safeChannels) {
                val lo = data[pos].toInt() and 0xFF
                val hi = data[pos + 1].toInt()
                val sample = ((hi shl 8) or lo).toShort()
                mono += sample / 32768.0
                pos += 2
            }
            pushSingleMono(mono / safeChannels)
        }
    }

    /** Accepts 32-bit float little-endian interleaved PCM bytes. */
    fun pushPcmFloatLeBytes(data: ByteArray, offset: Int, length: Int) {
        val bytesPerFrame = safeChannels * 4
        if (bytesPerFrame <= 0 || length < bytesPerFrame) return
        val end = (offset + length).coerceAtMost(data.size)
        var pos = offset
        while (pos + bytesPerFrame <= end) {
            var mono = 0.0
            for (ch in 0 until safeChannels) {
                val bits = (data[pos].toInt() and 0xFF) or
                    ((data[pos + 1].toInt() and 0xFF) shl 8) or
                    ((data[pos + 2].toInt() and 0xFF) shl 16) or
                    ((data[pos + 3].toInt() and 0xFF) shl 24)
                val f = Float.fromBits(bits)
                if (f.isFinite()) {
                    mono += f.toDouble().coerceIn(-1.0, 1.0)
                }
                pos += 4
            }
            pushSingleMono(mono / safeChannels)
        }
    }

    /** Accepts signed 16-bit interleaved PCM shorts. */
    fun pushPcm16Shorts(data: ShortArray, count: Int) {
        val frames = count / safeChannels
        var idx = 0
        for (f in 0 until frames) {
            var mono = 0.0
            for (ch in 0 until safeChannels) {
                mono += data[idx++] / 32768.0
            }
            pushSingleMono(mono / safeChannels)
        }
    }

    /** Accepts mono normalized float samples (`-1f..1f`). */
    fun pushMonoFloatSamples(data: FloatArray, count: Int) {
        val limit = count.coerceAtMost(data.size)
        for (i in 0 until limit) {
            val v = data[i]
            pushSingleMono(if (v.isFinite()) v.toDouble().coerceIn(-1.0, 1.0) else 0.0)
        }
    }

    private fun pushSingleMono(sample: Double) {
        val sq = sample * sample
        sumSq += sq
        if (hasPrevSample) {
            val diff = sample - prevMonoSample
            sumDiffSq += diff * diff
        } else {
            hasPrevSample = true
        }
        prevMonoSample = sample
        totalMonoSamples++
        frameCount++

        hopSumSq += sq
        hopCount++
        if (hopCount >= hopSamples) {
            appendEnvFrame(sqrt(hopSumSq / hopCount).toFloat())
            hopSumSq = 0.0
            hopCount = 0
        }
    }

    private fun appendEnvFrame(rms: Float) {
        if (envSize >= MAX_ENV_FRAMES) return
        if (envSize == envRms.size) {
            envRms = envRms.copyOf(minOf(MAX_ENV_FRAMES, envRms.size * 2))
        }
        envRms[envSize++] = if (rms.isFinite()) rms else 0f
    }

    fun processedDurationMs(): Long =
        if (sampleRateHz <= 0) 0L else (totalMonoSamples * 1_000L) / sampleRateHz.toLong()

    fun finalizeResult(): AudioAnalysisResult {
        if (sampleRateHz <= 0 || totalMonoSamples < max(1, sampleRateHz / 2) || sumSq <= 0.0) {
            return AudioAnalysisResult(
                estimatedBpm = 0,
                bpmConfidence = 0f,
                loudness = 0f,
                brightness = 0f
            )
        }

        val rms = sqrt(sumSq / totalMonoSamples.toDouble())
        if (!rms.isFinite() || rms < SILENCE_RMS_THRESHOLD) {
            return AudioAnalysisResult(
                estimatedBpm = 0,
                bpmConfidence = 0f,
                loudness = 0f,
                brightness = 0f
            )
        }

        // Loudness: map -48 dBFS.. -6 dBFS linearly onto 0..1
        val dbFs = 20.0 * log10(rms.coerceAtLeast(1e-6))
        val loudness = ((dbFs - MIN_DBFS) / (MAX_DBFS - MIN_DBFS)).coerceIn(0.0, 1.0).toFloat()

        // Brightness: sample-rate-independent effective frequency via first-difference Parseval ratio
        val diffRatio = (sumDiffSq / sumSq).coerceIn(0.0, 4.0)
        val omega = acos((1.0 - diffRatio * 0.5).coerceIn(-1.0, 1.0))
        val effHz = (omega / (2.0 * PI)) * sampleRateHz.toDouble()
        val brightness = if (effHz <= MIN_BRIGHTNESS_HZ) {
            0f
        } else {
            val logNorm = (ln(effHz / MIN_BRIGHTNESS_HZ) / ln(MAX_BRIGHTNESS_HZ / MIN_BRIGHTNESS_HZ))
            logNorm.coerceIn(0.0, 1.0).toFloat()
        }

        val (bpm, confidence) = estimateBpmWithConfidence()
        return AudioAnalysisResult(
            estimatedBpm = bpm,
            bpmConfidence = confidence,
            loudness = loudness,
            brightness = brightness
        )
    }

    private fun estimateBpmWithConfidence(): Pair<Int, Float> {
        val n = envSize
        val minFrames = (actualEnvHz * 4.0).roundToInt()
        if (n < minFrames) return 0 to 0f

        // Step 1: Log-compressed energy + half-wave rectified flux
        val logEnergy = FloatArray(n)
        for (i in 0 until n) {
            logEnergy[i] = ln(1.0 + 100.0 * envRms[i].coerceAtLeast(0f).toDouble()).toFloat()
        }
        val rawFlux = FloatArray(n)
        for (i in 1 until n) {
            val delta = logEnergy[i] - logEnergy[i - 1]
            rawFlux[i] = if (delta > 0f) delta else 0f
        }

        // Step 2: Adaptive local mean subtraction to suppress steady noise/drones
        val halfWin = max(3, (actualEnvHz * 0.06).roundToInt())
        val onset = FloatArray(n)
        var peakOnset = 0f
        var onsetSum = 0.0
        for (i in 0 until n) {
            val lo = max(0, i - halfWin)
            val hi = minOf(n - 1, i + halfWin)
            var localSum = 0f
            for (j in lo..hi) localSum += rawFlux[j]
            val localMean = localSum / (hi - lo + 1)
            val value = (rawFlux[i] - localMean * 0.5f).coerceAtLeast(0f)
            onset[i] = value
            onsetSum += value
            if (value > peakOnset) peakOnset = value
        }
        if (peakOnset < MIN_ONSET_PEAK || onsetSum <= 0.0) return 0 to 0f

        // Step 3: Light 3-tap smoothing so fractional-frame beats overlap cleanly in autocorrelation
        val smoothed = FloatArray(n)
        var smoothSum = 0.0
        for (i in 0 until n) {
            val prev = if (i > 0) onset[i - 1] else onset[i]
            val next = if (i + 1 < n) onset[i + 1] else onset[i]
            val v = 0.25f * prev + 0.5f * onset[i] + 0.25f * next
            smoothed[i] = v
            smoothSum += v
        }

        val mean = (smoothSum / n.toDouble()).toFloat()
        var varianceSum = 0.0
        val centered = FloatArray(n)
        for (i in 0 until n) {
            val c = smoothed[i] - mean
            centered[i] = c
            varianceSum += c * c
        }
        if (varianceSum < 1e-6) return 0 to 0f

        // Step 4: Pearson-normalized autocorrelation over [MIN_BPM..MAX_BPM]
        val minLag = floor(actualEnvHz * 60.0 / AudioSignalAnalyzer.MAX_BPM.toDouble()).toInt().coerceAtLeast(2)
        val maxLag = ceil(actualEnvHz * 60.0 / AudioSignalAnalyzer.MIN_BPM.toDouble()).toInt().coerceAtMost(n / 2)
        if (maxLag <= minLag + 2) return 0 to 0f

        val acf = FloatArray(maxLag + 1)
        val allRValues = ArrayList<Float>(maxLag - minLag + 1)
        for (lag in minLag..maxLag) {
            val len = n - lag
            var num = 0.0
            var e0 = 0.0
            var e1 = 0.0
            for (i in 0 until len) {
                val a = centered[i].toDouble()
                val b = centered[i + lag].toDouble()
                num += a * b
                e0 += a * a
                e1 += b * b
            }
            val denom = sqrt(e0 * e1)
            val r = if (denom > 1e-9) (num / denom).toFloat().coerceIn(-1f, 1f) else 0f
            acf[lag] = r
            allRValues.add(r.coerceAtLeast(0f))
        }

        // Step 5: Pick winning lag with ±1-tolerant harmonic reinforcement and gentle tempo prior
        var bestLag = minLag
        var bestScore = Float.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            val raw = acf[lag].coerceAtLeast(0f)
            val doublePeak = localMaxAcf(acf, lag * 2, minLag, maxLag)
            val halfPeak = localMaxAcf(acf, (lag / 2.0).roundToInt(), minLag, maxLag)
            val subBoost = 0.35f * doublePeak
            val supBoost = if (halfPeak > 0.35f) 0.15f * halfPeak else 0f
            val bpmAtLag = 60.0 * actualEnvHz / lag.toDouble()
            val octavesFrom120 = ln(bpmAtLag / 120.0) / ln(2.0)
            val prior = 0.88f + 0.12f * exp(-0.5 * (octavesFrom120 / 0.85).pow(2.0)).toFloat()
            val score = (raw + subBoost + supBoost) * prior
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }

        // Guard against fractional-lag subharmonic lock (e.g., 138 BPM -> lag 43.48 losing to 69 BPM -> lag 86.96)
        val candidateDoubleTempoLag = findLocalBestLag(acf, (bestLag / 2.0).roundToInt(), minLag, maxLag)
        if (candidateDoubleTempoLag != null) {
            val doubleTempoRaw = acf[candidateDoubleTempoLag].coerceAtLeast(0f)
            val fundamentalRaw = acf[bestLag].coerceAtLeast(0f)
            if (doubleTempoRaw >= 0.80f * fundamentalRaw && doubleTempoRaw >= MIN_AUTOCORR_PEAK) {
                bestLag = candidateDoubleTempoLag
            }
        }

        val bestRaw = acf[bestLag].coerceAtLeast(0f)
        if (bestRaw < MIN_AUTOCORR_PEAK) return 0 to 0f

        // Step 6: Parabolic interpolation for sub-frame lag precision
        var refinedLag = bestLag.toDouble()
        if (bestLag in (minLag + 1) until maxLag) {
            val y0 = acf[bestLag - 1].toDouble()
            val y1 = acf[bestLag].toDouble()
            val y2 = acf[bestLag + 1].toDouble()
            val denom = 2.0 * (y0 - 2.0 * y1 + y2)
            if (kotlin.math.abs(denom) > 1e-9) {
                val shift = ((y0 - y2) / denom).coerceIn(-0.5, 0.5)
                refinedLag += shift
            }
        }

        val bpm = (60.0 * actualEnvHz / refinedLag).roundToInt()
        if (bpm !in AudioSignalAnalyzer.MIN_BPM..AudioSignalAnalyzer.MAX_BPM) return 0 to 0f

        // Step 7: Confidence from peak strength + contrast against median positive correlation
        allRValues.sort()
        val medianR = if (allRValues.isEmpty()) 0f else allRValues[allRValues.size / 2]
        val contrast = ((bestRaw - medianR) / (1f - medianR).coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        val confidence = (0.55f * bestRaw + 0.45f * contrast).coerceIn(0f, 1f)
        if (confidence < MIN_FINAL_CONFIDENCE) return 0 to 0f

        return bpm to confidence
    }

    private fun localMaxAcf(acf: FloatArray, centerLag: Int, minLag: Int, maxLag: Int): Float {
        val idx = findLocalBestLag(acf, centerLag, minLag, maxLag) ?: return 0f
        return acf[idx].coerceAtLeast(0f)
    }

    private fun findLocalBestLag(acf: FloatArray, centerLag: Int, minLag: Int, maxLag: Int): Int? {
        val lo = max(minLag, centerLag - 1)
        val hi = minOf(maxLag, centerLag + 1)
        if (lo > hi) return null
        var bestIdx = lo
        var bestVal = acf[lo]
        for (i in (lo + 1)..hi) {
            if (acf[i] > bestVal) {
                bestVal = acf[i]
                bestIdx = i
            }
        }
        return bestIdx
    }

    companion object {
        private const val MAX_ENV_FRAMES = 4_000
        private const val SILENCE_RMS_THRESHOLD = 1e-4
        private const val MIN_DBFS = -48.0
        private const val MAX_DBFS = -6.0
        private const val MIN_BRIGHTNESS_HZ = 200.0
        private const val MAX_BRIGHTNESS_HZ = 4_500.0
        private const val MIN_ONSET_PEAK = 0.02f
        private const val MIN_AUTOCORR_PEAK = 0.22f
        private const val MIN_FINAL_CONFIDENCE = 0.25f
    }
}
