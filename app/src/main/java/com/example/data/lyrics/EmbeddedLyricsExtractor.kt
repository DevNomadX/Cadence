package com.example.data.lyrics

import android.content.Context
import android.net.Uri
import com.example.data.toStableList
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Result of extracting embedded lyrics from an audio container.
 * Either [rawText] (LRC / ELRC / plain text to be parsed by [LyricsParser]) or pre-structured
 * [syncedLines] (for binary ID3v2 `SYLT` synchronized frames).
 */
internal data class EmbeddedLyricsResult(
    val rawText: String? = null,
    val syncedLines: List<LyricLine>? = null,
    val sourceOrigin: String = "Embedded",
    val embeddedLanguageTag: String? = null
)

/**
 * Container-aware, seekable embedded lyrics extractor supporting:
 * - **FLAC** (`VORBIS_COMMENT` metadata block — seeks past huge `PICTURE` blocks in O(1))
 * - **Ogg Vorbis / Ogg Opus** (multi-page `OggS` packet reassembly -> `\x03vorbis` / `OpusTags`)
 * - **MP3 / ID3v2.2 / ID3v2.3 / ID3v2.4** (`USLT` for any language/description, `SYLT` binary sync,
 *   and `TXXX` lyrics frames; seeks past large `APIC` frames, skips extended headers, handles UTF-16 BOM & UTF-8)
 * - **MP4 / M4A / ALAC** (walks top-level boxes via seek so `moov` at the end of a 50 MB file is found
 *   instantly -> `udta`/`meta`/`ilst` -> `©lyr` and `----` freeform `LYRICS` atoms)
 * - **WAV (`RIFF`) & AIFF (`FORM`)** (walks chunks to locate embedded `id3 ` / `ID3 ` chunks)
 */
internal object EmbeddedLyricsExtractor {

    private const val MAX_STREAM_FALLBACK_BYTES = 2 * 1024 * 1024 // 2 MB fallback when non-seekable
    private const val MAX_METADATA_BLOCK_BYTES = 1024 * 1024 // 1 MB safety cap per metadata block
    private const val MAX_OGG_SCAN_BYTES = 1536 * 1024 // 1.5 MB Ogg header scan cap

    private val VORBIS_LYRICS_KEYS = setOf(
        "LYRICS",
        "UNSYNCEDLYRICS",
        "UNSYNCED LYRICS",
        "SYNCEDLYRICS",
        "SYNCED LYRICS",
        "LYRIC"
    )

    private val TXXX_LYRICS_DESCRIPTIONS = setOf(
        "LYRICS",
        "UNSYNCEDLYRICS",
        "UNSYNCED LYRICS",
        "SYNCEDLYRICS",
        "SYNCED LYRICS",
        "LYRIC"
    )

    fun extractFromUri(context: Context, uriString: String): EmbeddedLyricsResult? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null

        // Fast seekable path for file:// and direct file paths
        if (uri.scheme == "file" || uri.scheme == null) {
            val file = File(uri.path ?: uriString)
            if (file.isFile && file.canRead()) {
                return runCatching {
                    FileInputStream(file).use { fis ->
                        extractFromReader(FileChannelSeekableReader(fis.channel))
                    }
                }.getOrNull()
            }
            return null
        }

        // Fast seekable path for content:// URIs via ParcelFileDescriptor -> FileChannel
        var pfdParsedCleanly = false
        val seekableResult = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    val channel = fis.channel
                    val result = if (channel.size() >= 12L) {
                        extractFromReader(FileChannelSeekableReader(channel))
                    } else {
                        null
                    }
                    pfdParsedCleanly = true
                    result
                }
            }
        }.getOrNull()
        if (seekableResult != null) return seekableResult
        if (pfdParsedCleanly) return null

        // Fallback streaming read for virtual/non-seekable content providers
        val streamBytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readBoundedBytes(stream, MAX_STREAM_FALLBACK_BYTES)
            }
        }.getOrNull() ?: return null

        return extractFromBytes(streamBytes)
    }

    internal fun extractFromBytes(bytes: ByteArray): EmbeddedLyricsResult? {
        if (bytes.size < 12) return null
        return extractFromReader(ByteArraySeekableReader(bytes))
    }

    /**
     * Lightweight seekable extractor returning any embedded ISO-639 / language metadata tag
     * (`TLAN`, `USLT` language code, Vorbis `LANGUAGE`, or MP4 freeform `LANGUAGE`) even when
     * no lyrics text is embedded in the audio file.
     */
    fun extractEmbeddedLanguageTag(context: Context, uriString: String): String? {
        return extractFromUri(context, uriString)?.embeddedLanguageTag
    }

    internal fun extractLanguageTagFromBytes(bytes: ByteArray): String? {
        return extractFromBytes(bytes)?.embeddedLanguageTag
    }

    private fun extractFromReader(reader: SeekableReader): EmbeddedLyricsResult? {
        val totalSize = reader.size()
        if (totalSize < 12L) return null

        val magic = reader.readBytesAt(0L, 12) ?: return null
        if (magic.size < 12) return null

        // 1. ID3v2 header at start of file (MP3, or FLAC with prepended ID3v2)
        if (magic[0] == 'I'.code.toByte() && magic[1] == 'D'.code.toByte() && magic[2] == '3'.code.toByte()) {
            val id3Result = extractFromId3v2(reader, offset = 0L)
            if (id3Result != null) return id3Result

            // Check if a FLAC stream follows the prepended ID3v2 tag
            val id3Size = readSynchsafe32(magic, 6).toLong() + 10L
            if (id3Size in 10L until totalSize - 8L) {
                val afterId3 = reader.readBytesAt(id3Size, 4)
                if (afterId3 != null && matchesAscii(afterId3, 0, "fLaC")) {
                    extractFromFlac(reader, startOffset = id3Size)?.let { return it }
                }
            }
        }

        // 2. Native FLAC container
        if (matchesAscii(magic, 0, "fLaC")) {
            extractFromFlac(reader, startOffset = 0L)?.let { return it }
        }

        // 3. Ogg Vorbis / Ogg Opus container
        if (matchesAscii(magic, 0, "OggS")) {
            extractFromOgg(reader)?.let { return it }
        }

        // 4. MP4 / M4A / ALAC ISO-BMFF container
        if (matchesAscii(magic, 4, "ftyp") || matchesAscii(magic, 4, "moov") || matchesAscii(magic, 4, "mdat")) {
            extractFromMp4(reader)?.let { return it }
        }

        // 5. WAV (RIFF....WAVE) embedded ID3 chunk
        if (matchesAscii(magic, 0, "RIFF") && matchesAscii(magic, 8, "WAVE")) {
            extractFromRiffWav(reader)?.let { return it }
        }

        // 6. AIFF (FORM....AIFF / AIFC) embedded ID3 chunk
        if (matchesAscii(magic, 0, "FORM") &&
            (matchesAscii(magic, 8, "AIFF") || matchesAscii(magic, 8, "AIFC"))
        ) {
            extractFromAiff(reader)?.let { return it }
        }

        // 7. ID3v2.4 footer ("3DI") at the very end of the file
        if (totalSize >= 20L) {
            val footer = reader.readBytesAt(totalSize - 10L, 10)
            if (footer != null && matchesAscii(footer, 0, "3DI")) {
                val tagSize = readSynchsafe32(footer, 6).toLong()
                val headerOffset = totalSize - 20L - tagSize
                if (headerOffset >= 0L) {
                    extractFromId3v2(reader, offset = headerOffset)?.let { return it }
                }
            }
        }

        return null
    }

    // --- ID3v2 (v2.2 / v2.3 / v2.4): USLT, SYLT, TXXX ---

    internal fun extractFromId3v2Bytes(bytes: ByteArray): EmbeddedLyricsResult? =
        extractFromId3v2(ByteArraySeekableReader(bytes), offset = 0L)

    private fun extractFromId3v2(reader: SeekableReader, offset: Long): EmbeddedLyricsResult? {
        val header = reader.readBytesAt(offset, 10) ?: return null
        if (header.size < 10 || !matchesAscii(header, 0, "ID3")) return null

        val majorVersion = header[3].toInt() and 0xFF
        if (majorVersion !in 2..4) return null

        val tagFlags = header[5].toInt() and 0xFF
        val tagUnsync = (tagFlags and 0x80) != 0
        val hasExtendedHeader = (tagFlags and 0x40) != 0
        val tagBodySize = readSynchsafe32(header, 6).toLong()
        val tagEnd = minOf(reader.size(), offset + 10L + tagBodySize)

        var pos = offset + 10L

        // Skip extended header when present (critical so frame parsing does not desync!)
        if (hasExtendedHeader && pos + 4L <= tagEnd) {
            val extHeaderBytes = reader.readBytesAt(pos, 4) ?: return null
            val extSize = if (majorVersion == 4) {
                readSynchsafe32(extHeaderBytes, 0).toLong()
            } else {
                readUInt32BE(extHeaderBytes, 0) + 4L
            }
            if (extSize >= 4L && pos + extSize <= tagEnd) {
                pos += extSize
            }
        }

        var bestTextCandidate: String? = null
        var bestTextScore = -1
        var bestSyltLines: List<LyricLine>? = null
        var explicitTlanTag: String? = null
        var usltLangTag: String? = null

        val frameHeaderSize = if (majorVersion == 2) 6 else 10

        while (pos + frameHeaderSize <= tagEnd) {
            val fh = reader.readBytesAt(pos, frameHeaderSize) ?: break
            if (fh.size < frameHeaderSize || fh[0] == 0.toByte()) break

            val frameId: String
            var frameSize: Long
            var frameFlags2 = 0

            if (majorVersion == 2) {
                frameId = String(fh, 0, 3, Charsets.ISO_8859_1)
                frameSize = readUInt24BE(fh, 3).toLong()
            } else {
                frameId = String(fh, 0, 4, Charsets.ISO_8859_1)
                frameFlags2 = fh[9].toInt() and 0xFF
                frameSize = if (majorVersion == 4) {
                    val synch = readSynchsafe32(fh, 4).toLong()
                    // Legacy taggers sometimes write non-synchsafe sizes in ID3v2.4
                    val raw = readUInt32BE(fh, 4)
                    if (synch != raw && pos + 10L + synch <= tagEnd) {
                        // Validate next frame header after synchsafe jump
                        val nextPeek = reader.readBytesAt(pos + 10L + synch, 4)
                        if (nextPeek != null && isValidId3FrameIdOrPadding(nextPeek)) synch else raw
                    } else {
                        synch
                    }
                } else {
                    readUInt32BE(fh, 4)
                }
            }

            if (frameSize <= 0L || pos + frameHeaderSize + frameSize > tagEnd) break
            val payloadPos = pos + frameHeaderSize

            val isTargetFrame = frameId == "USLT" || frameId == "ULT" || frameId == "SYLT" ||
                frameId == "TXXX" || frameId == "TLAN" || frameId == "TLA"
            if (isTargetFrame && frameSize <= MAX_METADATA_BLOCK_BYTES) {
                val rawPayload = reader.readBytesAt(payloadPos, frameSize.toInt())
                if (rawPayload != null) {
                    val frameUnsync = tagUnsync || (majorVersion == 4 && (frameFlags2 and 0x02) != 0)
                    val hasDataLenIndicator = majorVersion == 4 && (frameFlags2 and 0x01) != 0
                    val payloadStart = if (hasDataLenIndicator && rawPayload.size > 4) 4 else 0
                    val effectivePayload = if (frameUnsync) {
                        deunsynchronize(rawPayload, payloadStart)
                    } else if (payloadStart > 0) {
                        rawPayload.copyOfRange(payloadStart, rawPayload.size)
                    } else {
                        rawPayload
                    }

                    when (frameId) {
                        "TLAN", "TLA" -> {
                            parseId3TextFramePayload(effectivePayload)?.let { lang ->
                                if (explicitTlanTag == null) explicitTlanTag = lang
                            }
                        }

                        "USLT", "ULT" -> {
                            parseId3UsltLanguageCode(effectivePayload)?.let { lang ->
                                if (usltLangTag == null) usltLangTag = lang
                            }
                            parseId3UsltPayload(effectivePayload)?.let { candidate ->
                                val score = scoreLyricsRichness(candidate)
                                if (score > bestTextScore) {
                                    bestTextScore = score
                                    bestTextCandidate = candidate
                                }
                            }
                        }

                        "TXXX" -> {
                            parseId3TxxxLyricsPayload(effectivePayload)?.let { candidate ->
                                val score = scoreLyricsRichness(candidate)
                                if (score > bestTextScore) {
                                    bestTextScore = score
                                    bestTextCandidate = candidate
                                }
                            }
                        }

                        "SYLT" -> {
                            parseId3SyltPayload(effectivePayload)?.let { lines ->
                                if (lines.isNotEmpty() && (bestSyltLines == null || lines.size > bestSyltLines!!.size)) {
                                    bestSyltLines = lines
                                }
                            }
                        }
                    }
                }
            }

            // O(1) skip over APIC artwork or non-target frames
            pos += frameHeaderSize + frameSize
        }

        val resolvedLang = explicitTlanTag ?: usltLangTag

        // Prefer word-synced USLT/TXXX > binary SYLT > line-synced USLT/TXXX > plain USLT/TXXX > language-only tag
        if (bestTextCandidate != null && bestTextScore >= 2) {
            return EmbeddedLyricsResult(
                rawText = bestTextCandidate,
                sourceOrigin = "Embedded",
                embeddedLanguageTag = resolvedLang
            )
        }
        if (bestSyltLines != null) {
            return EmbeddedLyricsResult(
                syncedLines = bestSyltLines,
                sourceOrigin = "Embedded SYLT",
                embeddedLanguageTag = resolvedLang
            )
        }
        if (bestTextCandidate != null) {
            return EmbeddedLyricsResult(
                rawText = bestTextCandidate,
                sourceOrigin = "Embedded",
                embeddedLanguageTag = resolvedLang
            )
        }
        if (resolvedLang != null) {
            return EmbeddedLyricsResult(
                rawText = null,
                syncedLines = null,
                sourceOrigin = "Embedded",
                embeddedLanguageTag = resolvedLang
            )
        }
        return null
    }

    private fun parseId3TextFramePayload(payload: ByteArray): String? {
        if (payload.size <= 1) return null
        val encoding = payload[0].toInt() and 0xFF
        val decoded = decodeId3Text(payload, 1, payload.size - 1, encoding, null)
            .trim()
            .trim('\u0000')
        return decoded.takeIf { it.isNotEmpty() }
    }

    private fun parseId3UsltLanguageCode(payload: ByteArray): String? {
        if (payload.size < 4) return null
        val code = String(payload, 1, 3, Charsets.ISO_8859_1)
            .trim()
            .trim('\u0000')
        return code.takeIf { it.length == 3 && it.all { ch -> ch.isLetter() } }
    }

    internal fun parseId3UsltPayload(payload: ByteArray): String? {
        if (payload.size <= 4) return null
        val encoding = payload[0].toInt() and 0xFF
        // Bytes 1..3 are 3-char ISO-639-2 language code (accept ANY language: eng, ara, ben, xxx, \0\0\0)
        val descStart = 4
        val textStart = skipNullTerminatedString(payload, descStart, payload.size, encoding)
        if (textStart >= payload.size) return null

        val descEndianHint = detectUtf16BomCharset(payload, descStart, textStart)
        val decoded = decodeId3Text(payload, textStart, payload.size - textStart, encoding, descEndianHint).trim()
        return decoded.takeIf { it.isNotEmpty() }
    }

    private fun parseId3TxxxLyricsPayload(payload: ByteArray): String? {
        if (payload.size <= 2) return null
        val encoding = payload[0].toInt() and 0xFF
        val descStart = 1
        val valueStart = skipNullTerminatedString(payload, descStart, payload.size, encoding)
        if (valueStart <= descStart || valueStart >= payload.size) return null

        val nullWidth = if (encoding == 1 || encoding == 2) 2 else 1
        val descEnd = (valueStart - nullWidth).coerceAtLeast(descStart)
        val desc = decodeId3Text(payload, descStart, descEnd - descStart, encoding, null)
            .trim()
            .uppercase()
        if (desc !in TXXX_LYRICS_DESCRIPTIONS) return null

        val descEndianHint = detectUtf16BomCharset(payload, descStart, descEnd)
        val value = decodeId3Text(payload, valueStart, payload.size - valueStart, encoding, descEndianHint).trim()
        return value.takeIf { it.isNotEmpty() }
    }

    /**
     * Parses ID3v2 `SYLT` (Synchronized Lyrics/Text) binary frames into structured [LyricLine] entries.
     * Supports millisecond timestamps (`timestampFormat == 2`); falls back to plain lines if MPEG frames.
     */
    internal fun parseId3SyltPayload(payload: ByteArray): List<LyricLine>? {
        if (payload.size < 8) return null
        val encoding = payload[0].toInt() and 0xFF
        // Bytes 1..3: language, Byte 4: timestamp format (1=MPEG frames, 2=ms), Byte 5: content type
        val timestampFormat = payload[4].toInt() and 0xFF
        val descStart = 6
        var pos = skipNullTerminatedString(payload, descStart, payload.size, encoding)
        if (pos >= payload.size) return null

        val descEndianHint = detectUtf16BomCharset(payload, descStart, pos)
        val nullWidth = if (encoding == 1 || encoding == 2) 2 else 1
        val entries = ArrayList<Pair<String, Long?>>()

        while (pos < payload.size) {
            val textEndWithNull = skipNullTerminatedString(payload, pos, payload.size, encoding)
            val rawTextLen = (textEndWithNull - nullWidth - pos).coerceAtLeast(0)
            if (textEndWithNull + 4 > payload.size) break

            val piece = decodeId3Text(payload, pos, rawTextLen, encoding, descEndianHint)
            val tsRaw = readUInt32BE(payload, textEndWithNull)
            val tsMs = if (timestampFormat == 2) tsRaw else null
            entries += piece to tsMs
            pos = textEndWithNull + 4
        }

        if (entries.isEmpty()) return null

        // Group entries into lines; newline prefixes start a new line, otherwise each full line stands alone
        val lines = ArrayList<LyricLine>()
        val hasLineBreakMarkers = entries.any { (txt, _) -> txt.contains('\n') || txt.contains('\r') }

        if (!hasLineBreakMarkers) {
            for ((txt, ts) in entries) {
                val cleaned = txt.trim()
                if (cleaned.isNotEmpty()) {
                    lines += LyricLine(timestampMs = ts, text = cleaned)
                }
            }
        } else {
            val currentWords = ArrayList<LyricWord>()
            var currentLineTs: Long? = null

            fun flushLine() {
                if (currentWords.isEmpty()) return
                val fullText = currentWords.joinToString("") { it.text }.trim()
                if (fullText.isNotEmpty()) {
                    val finalizedWords = if (currentWords.size > 1) {
                        currentWords.mapIndexed { idx, w ->
                            val nextStart = currentWords.getOrNull(idx + 1)?.startTimeMs
                            w.copy(endTimeMs = nextStart?.coerceAtLeast(w.startTimeMs + 80L))
                        }.toStableList()
                    } else {
                        com.example.data.StableList()
                    }
                    lines += LyricLine(
                        timestampMs = currentLineTs ?: currentWords.firstOrNull()?.startTimeMs,
                        text = fullText,
                        words = finalizedWords
                    )
                }
                currentWords.clear()
                currentLineTs = null
            }

            for ((rawPiece, ts) in entries) {
                val normalized = rawPiece.replace("\r\n", "\n").replace('\r', '\n')
                val startsNewLine = normalized.startsWith("\n")
                if (startsNewLine) {
                    flushLine()
                }
                val body = normalized.trim('\n')
                if (body.isNotEmpty()) {
                    if (currentLineTs == null) currentLineTs = ts
                    if (ts != null) {
                        currentWords += LyricWord(text = body, startTimeMs = ts)
                    } else {
                        currentWords += LyricWord(text = body, startTimeMs = 0L)
                    }
                }
                if (normalized.endsWith("\n") && !startsNewLine) {
                    flushLine()
                }
            }
            flushLine()
        }

        return lines.sortedBy { it.timestampMs ?: Long.MAX_VALUE }.takeIf { it.isNotEmpty() }
    }

    // --- FLAC Metadata Block Walker ---

    private fun extractFromFlac(reader: SeekableReader, startOffset: Long): EmbeddedLyricsResult? {
        val totalSize = reader.size()
        var pos = startOffset + 4L // skip "fLaC"

        while (pos + 4L <= totalSize) {
            val blockHeader = reader.readBytesAt(pos, 4) ?: break
            if (blockHeader.size < 4) break

            val isLast = (blockHeader[0].toInt() and 0x80) != 0
            val blockType = blockHeader[0].toInt() and 0x7F
            val blockLength = readUInt24BE(blockHeader, 1).toLong()
            pos += 4L

            if (pos + blockLength > totalSize) break

            // Metadata block type 4 = VORBIS_COMMENT
            if (blockType == 4 && blockLength in 8L..MAX_METADATA_BLOCK_BYTES) {
                val commentBytes = reader.readBytesAt(pos, blockLength.toInt())
                if (commentBytes != null) {
                    val (lyrics, langTag) = parseVorbisCommentFields(commentBytes, offset = 0)
                    if (lyrics != null || langTag != null) {
                        return EmbeddedLyricsResult(
                            rawText = lyrics,
                            sourceOrigin = "Embedded",
                            embeddedLanguageTag = langTag
                        )
                    }
                }
            }

            pos += blockLength
            if (isLast) break
        }
        return null
    }

    // --- Ogg Vorbis / Ogg Opus Multi-Page Comment Extractor ---

    private fun extractFromOgg(reader: SeekableReader): EmbeddedLyricsResult? {
        val limit = minOf(reader.size(), MAX_OGG_SCAN_BYTES.toLong())
        var pos = 0L
        val currentPacket = ByteArrayOutputStream()
        var packetsChecked = 0

        while (pos + 27L <= limit && packetsChecked < 4) {
            val pageHeader = reader.readBytesAt(pos, 27) ?: break
            if (pageHeader.size < 27 || !matchesAscii(pageHeader, 0, "OggS")) break

            val headerType = pageHeader[5].toInt() and 0xFF
            val isContinued = (headerType and 0x01) != 0
            val segmentCount = pageHeader[26].toInt() and 0xFF
            if (pos + 27L + segmentCount > limit) break

            val segTable = reader.readBytesAt(pos + 27L, segmentCount) ?: break
            var dataPos = pos + 27L + segmentCount

            if (!isContinued && currentPacket.size() > 0) {
                // Previous packet finished cleanly
                extractVorbisFromOggPacket(currentPacket.toByteArray())?.let { return it }
                currentPacket.reset()
                packetsChecked++
            }

            for (i in 0 until segmentCount) {
                val segLen = segTable[i].toInt() and 0xFF
                if (dataPos + segLen > limit) return null

                if (segLen > 0 && currentPacket.size() + segLen <= MAX_METADATA_BLOCK_BYTES) {
                    val segBytes = reader.readBytesAt(dataPos, segLen) ?: return null
                    currentPacket.write(segBytes)
                }
                dataPos += segLen

                if (segLen < 255) {
                    // End of packet
                    extractVorbisFromOggPacket(currentPacket.toByteArray())?.let { return it }
                    currentPacket.reset()
                    packetsChecked++
                    if (packetsChecked >= 4) break
                }
            }

            pos = dataPos
        }

        if (currentPacket.size() > 0) {
            extractVorbisFromOggPacket(currentPacket.toByteArray())?.let { return it }
        }
        return null
    }

    private fun extractVorbisFromOggPacket(packet: ByteArray): EmbeddedLyricsResult? {
        if (packet.size < 16) return null
        // Ogg Vorbis comment header starts with 0x03 + "vorbis"
        val offset = when {
            packet[0] == 3.toByte() && matchesAscii(packet, 1, "vorbis") -> 7
            matchesAscii(packet, 0, "OpusTags") -> 8
            else -> return null
        }
        val (lyrics, langTag) = parseVorbisCommentFields(packet, offset)
        if (lyrics == null && langTag == null) return null
        return EmbeddedLyricsResult(
            rawText = lyrics,
            sourceOrigin = "Embedded",
            embeddedLanguageTag = langTag
        )
    }

    internal fun parseVorbisCommentBlock(bytes: ByteArray, offset: Int): String? =
        parseVorbisCommentFields(bytes, offset).first

    private fun parseVorbisCommentFields(bytes: ByteArray, offset: Int): Pair<String?, String?> {
        if (offset + 8 > bytes.size) return null to null
        var pos = offset
        val vendorLen = readUInt32LE(bytes, pos)
        if (vendorLen < 0L || pos + 4L + vendorLen + 4L > bytes.size) return null to null
        pos += 4 + vendorLen.toInt()

        val commentCount = readUInt32LE(bytes, pos).coerceAtMost(4096L).toInt()
        pos += 4

        var bestCandidate: String? = null
        var bestScore = -1
        var languageTag: String? = null

        for (i in 0 until commentCount) {
            if (pos + 4 > bytes.size) break
            val entryLen = readUInt32LE(bytes, pos)
            pos += 4
            if (entryLen <= 0L || pos + entryLen > bytes.size) break

            val lenInt = entryLen.toInt()
            // Quickly check '=' separator within first 32 bytes to avoid allocating huge base64 cover strings
            val eqLimit = minOf(pos + lenInt, pos + 40)
            var eqIdx = -1
            for (k in pos until eqLimit) {
                if (bytes[k] == '='.code.toByte()) {
                    eqIdx = k
                    break
                }
            }
            if (eqIdx > pos) {
                val key = String(bytes, pos, eqIdx - pos, Charsets.US_ASCII).trim().uppercase()
                val valueStart = eqIdx + 1
                val valueLen = (pos + lenInt) - valueStart
                val isLyricsKey = key in VORBIS_LYRICS_KEYS || key.startsWith("LYRICS-") || key.startsWith("UNSYNCEDLYRICS")
                if (isLyricsKey && valueLen in 1..MAX_METADATA_BLOCK_BYTES) {
                    val value = decodeUtf8Safe(bytes, valueStart, valueLen).trim()
                    if (value.isNotEmpty()) {
                        val score = scoreLyricsRichness(value)
                        if (score > bestScore) {
                            bestScore = score
                            bestCandidate = value
                        }
                    }
                } else if (key == "LANGUAGE" && languageTag == null && valueLen in 1..64) {
                    val value = decodeUtf8Safe(bytes, valueStart, valueLen).trim()
                    if (value.isNotEmpty()) {
                        languageTag = value
                    }
                }
            }
            pos += lenInt
        }
        return bestCandidate to languageTag
    }

    // --- MP4 / M4A / ALAC ISO-BMFF Box Walker ---

    private fun extractFromMp4(reader: SeekableReader): EmbeddedLyricsResult? {
        val totalSize = reader.size()
        val moovRange = findMp4Box(reader, 0L, totalSize, "moov") ?: return null
        val udtaRange = findMp4Box(reader, moovRange.first, moovRange.second, "udta") ?: return null
        val metaRange = findMp4Box(reader, udtaRange.first, udtaRange.second, "meta") ?: return null
        // MP4 'meta' is a FullBox: 4 bytes version/flags precede its child boxes (though some encoders omit them)
        val ilstRange = findMp4Box(reader, metaRange.first + 4L, metaRange.second, "ilst")
            ?: findMp4Box(reader, metaRange.first, metaRange.second, "ilst")
            ?: return null

        var pos = ilstRange.first
        var bestCandidate: String? = null
        var bestScore = -1
        var languageTag: String? = null

        while (pos + 8L <= ilstRange.second) {
            val box = readMp4BoxHeader(reader, pos, ilstRange.second) ?: break
            val isCopyrightLyr = box.typeBytes.size == 4 &&
                box.typeBytes[0] == 0xA9.toByte() &&
                box.typeBytes[1] == 'l'.code.toByte() &&
                box.typeBytes[2] == 'y'.code.toByte() &&
                box.typeBytes[3] == 'r'.code.toByte()
            val isFreeform = box.typeAscii == "----"

            if (isCopyrightLyr) {
                readMp4DataAtomText(reader, box.payloadStart, box.boxEnd)?.let { text ->
                    val score = scoreLyricsRichness(text)
                    if (score > bestScore) {
                        bestScore = score
                        bestCandidate = text
                    }
                }
            } else if (isFreeform) {
                val nameBox = findMp4Box(reader, box.payloadStart, box.boxEnd, "name")
                if (nameBox != null && nameBox.second - nameBox.first > 4L) {
                    val nameBytes = reader.readBytesAt(nameBox.first + 4L, (nameBox.second - nameBox.first - 4L).toInt().coerceAtMost(64))
                    val nameStr = nameBytes?.let { String(it, Charsets.UTF_8).trim().uppercase() }.orEmpty()
                    if (nameStr in VORBIS_LYRICS_KEYS) {
                        readMp4DataAtomText(reader, box.payloadStart, box.boxEnd)?.let { text ->
                            val score = scoreLyricsRichness(text)
                            if (score > bestScore) {
                                bestScore = score
                                bestCandidate = text
                            }
                        }
                    } else if (nameStr == "LANGUAGE" && languageTag == null) {
                        readMp4DataAtomText(reader, box.payloadStart, box.boxEnd)?.let { lang ->
                            if (lang.isNotBlank()) languageTag = lang.trim()
                        }
                    }
                }
            }
            pos = box.boxEnd
        }

        if (bestCandidate == null && languageTag == null) return null
        return EmbeddedLyricsResult(
            rawText = bestCandidate,
            sourceOrigin = "Embedded",
            embeddedLanguageTag = languageTag
        )
    }

    private fun readMp4DataAtomText(reader: SeekableReader, start: Long, end: Long): String? {
        val dataRange = findMp4Box(reader, start, end, "data") ?: return null
        val payloadLen = dataRange.second - dataRange.first
        // 'data' payload starts with 4-byte type indicator + 4-byte locale
        if (payloadLen <= 8L || payloadLen > MAX_METADATA_BLOCK_BYTES) return null
        val header = reader.readBytesAt(dataRange.first, 8) ?: return null
        val dataType = readUInt32BE(header, 0).toInt()
        val textBytes = reader.readBytesAt(dataRange.first + 8L, (payloadLen - 8L).toInt()) ?: return null
        val charset = if (dataType == 2) Charsets.UTF_16BE else Charsets.UTF_8
        return runCatching {
            String(textBytes, charset).trimStart('\uFEFF').trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private data class Mp4BoxHeader(
        val typeBytes: ByteArray,
        val typeAscii: String,
        val payloadStart: Long,
        val boxEnd: Long
    )

    private fun readMp4BoxHeader(reader: SeekableReader, pos: Long, limit: Long): Mp4BoxHeader? {
        if (pos + 8L > limit) return null
        val hdr = reader.readBytesAt(pos, 8) ?: return null
        if (hdr.size < 8) return null
        val size32 = readUInt32BE(hdr, 0)
        val typeBytes = hdr.copyOfRange(4, 8)
        val typeAscii = String(typeBytes, Charsets.ISO_8859_1)

        val payloadStart: Long
        val boxSize: Long
        when (size32) {
            0L -> {
                payloadStart = pos + 8L
                boxSize = limit - pos
            }

            1L -> {
                if (pos + 16L > limit) return null
                val ext = reader.readBytesAt(pos + 8L, 8) ?: return null
                payloadStart = pos + 16L
                boxSize = readInt64BE(ext, 0)
            }

            else -> {
                payloadStart = pos + 8L
                boxSize = size32
            }
        }
        val boxEnd = pos + boxSize
        if (boxSize < (payloadStart - pos) || boxEnd > limit || boxEnd <= pos) return null
        return Mp4BoxHeader(typeBytes, typeAscii, payloadStart, boxEnd)
    }

    private fun findMp4Box(reader: SeekableReader, start: Long, end: Long, targetType: String): Pair<Long, Long>? {
        var pos = start
        while (pos + 8L <= end) {
            val box = readMp4BoxHeader(reader, pos, end) ?: break
            if (box.typeAscii == targetType) {
                return box.payloadStart to box.boxEnd
            }
            pos = box.boxEnd
        }
        return null
    }

    // --- WAV (RIFF) & AIFF (FORM) Embedded ID3 Chunk Walkers ---

    private fun extractFromRiffWav(reader: SeekableReader): EmbeddedLyricsResult? {
        val totalSize = reader.size()
        var pos = 12L
        while (pos + 8L <= totalSize) {
            val chunkHdr = reader.readBytesAt(pos, 8) ?: break
            val id = String(chunkHdr, 0, 4, Charsets.ISO_8859_1)
            val size = readUInt32LE(chunkHdr, 4)
            val dataStart = pos + 8L
            if (id.equals("id3 ", ignoreCase = true) && dataStart + 10L <= totalSize) {
                extractFromId3v2(reader, offset = dataStart)?.let { return it }
            }
            val paddedSize = size + (size and 1L)
            if (paddedSize < 0L || dataStart + paddedSize > totalSize) break
            pos = dataStart + paddedSize
        }
        return null
    }

    private fun extractFromAiff(reader: SeekableReader): EmbeddedLyricsResult? {
        val totalSize = reader.size()
        var pos = 12L
        while (pos + 8L <= totalSize) {
            val chunkHdr = reader.readBytesAt(pos, 8) ?: break
            val id = String(chunkHdr, 0, 4, Charsets.ISO_8859_1)
            val size = readUInt32BE(chunkHdr, 4)
            val dataStart = pos + 8L
            if (id.equals("ID3 ", ignoreCase = true) && dataStart + 10L <= totalSize) {
                extractFromId3v2(reader, offset = dataStart)?.let { return it }
            }
            val paddedSize = size + (size and 1L)
            if (paddedSize < 0L || dataStart + paddedSize > totalSize) break
            pos = dataStart + paddedSize
        }
        return null
    }

    // --- Encoding & Binary Helpers ---

    private fun scoreLyricsRichness(raw: String): Int {
        val hasWordTag = raw.contains('<') && Regex("""<\d{1,2}:\d{2}""").containsMatchIn(raw)
        if (hasWordTag) return 3
        val hasLineTag = raw.contains('[') && Regex("""\[\d{1,2}:\d{2}""").containsMatchIn(raw)
        if (hasLineTag) return 2
        return 1
    }

    private fun skipNullTerminatedString(bytes: ByteArray, start: Int, end: Int, encoding: Int): Int {
        var i = start
        if (encoding == 1 || encoding == 2) {
            while (i + 1 < end) {
                if (bytes[i] == 0.toByte() && bytes[i + 1] == 0.toByte()) {
                    return i + 2
                }
                i += 2
            }
        } else {
            while (i < end) {
                if (bytes[i] == 0.toByte()) {
                    return i + 1
                }
                i++
            }
        }
        return end
    }

    private fun detectUtf16BomCharset(bytes: ByteArray, start: Int, end: Int): Charset? {
        if (end - start < 2) return null
        val b0 = bytes[start].toInt() and 0xFF
        val b1 = bytes[start + 1].toInt() and 0xFF
        return when {
            b0 == 0xFF && b1 == 0xFE -> Charsets.UTF_16LE
            b0 == 0xFE && b1 == 0xFF -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun decodeId3Text(
        bytes: ByteArray,
        offset: Int,
        length: Int,
        encoding: Int,
        fallbackUtf16Charset: Charset?
    ): String {
        if (length <= 0 || offset < 0 || offset + length > bytes.size) return ""
        return when (encoding) {
            1 -> {
                val bomCharset = detectUtf16BomCharset(bytes, offset, offset + length)
                val (cs, actualOffset, actualLen) = when {
                    bomCharset != null -> Triple(bomCharset, offset + 2, length - 2)
                    fallbackUtf16Charset != null -> Triple(fallbackUtf16Charset, offset, length)
                    else -> Triple(Charsets.UTF_16LE, offset, length)
                }
                runCatching { String(bytes, actualOffset, actualLen.coerceAtLeast(0), cs) }
                    .getOrDefault("")
                    .trimStart('\uFEFF')
                    .trimEnd('\u0000')
            }

            2 -> runCatching { String(bytes, offset, length, Charsets.UTF_16BE) }
                .getOrDefault("")
                .trimStart('\uFEFF')
                .trimEnd('\u0000')

            3 -> decodeUtf8Safe(bytes, offset, length).trimEnd('\u0000')

            else -> {
                // Many non-English taggers write valid UTF-8 into encoding=0 (ISO-8859-1) frames;
                // detect strict multi-byte UTF-8 first so Arabic/Persian/Bengali/CJK don't turn into mojibake.
                decodeStrictUtf8IfNonAscii(bytes, offset, length)
                    ?: runCatching { String(bytes, offset, length, Charsets.ISO_8859_1) }
                        .getOrDefault("")
                        .trimStart('\uFEFF')
                        .trimEnd('\u0000')
            }
        }
    }

    private fun decodeStrictUtf8IfNonAscii(bytes: ByteArray, offset: Int, length: Int): String? {
        var hasHighBit = false
        for (i in offset until offset + length) {
            if ((bytes[i].toInt() and 0x80) != 0) {
                hasHighBit = true
                break
            }
        }
        if (!hasHighBit) return null
        return runCatching {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes, offset, length))
                .toString()
                .trimStart('\uFEFF')
                .trimEnd('\u0000')
        }.getOrNull()
    }

    private fun decodeUtf8Safe(bytes: ByteArray, offset: Int, length: Int): String =
        runCatching { String(bytes, offset, length, Charsets.UTF_8).trimStart('\uFEFF') }.getOrDefault("")

    private fun deunsynchronize(bytes: ByteArray, start: Int): ByteArray {
        val out = ByteArrayOutputStream((bytes.size - start).coerceAtLeast(0))
        var i = start
        while (i < bytes.size) {
            val b = bytes[i]
            out.write(b.toInt() and 0xFF)
            if ((b.toInt() and 0xFF) == 0xFF && i + 1 < bytes.size && bytes[i + 1] == 0.toByte()) {
                i += 2
            } else {
                i++
            }
        }
        return out.toByteArray()
    }

    private fun isValidId3FrameIdOrPadding(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        if (bytes[0] == 0.toByte() && bytes[1] == 0.toByte()) return true
        return bytes.all { b ->
            val c = b.toInt() and 0xFF
            (c in 'A'.code..'Z'.code) || (c in '0'.code..'9'.code)
        }
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, text: String): Boolean {
        if (offset < 0 || offset + text.length > bytes.size) return false
        for (i in text.indices) {
            if (bytes[offset + i] != text[i].code.toByte()) return false
        }
        return true
    }

    private fun readSynchsafe32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)

    private fun readUInt24BE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            (bytes[offset + 2].toInt() and 0xFF)

    private fun readUInt32BE(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)

    private fun readUInt32LE(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    private fun readInt64BE(bytes: ByteArray, offset: Int): Long =
        (readUInt32BE(bytes, offset) shl 32) or readUInt32BE(bytes, offset + 4)

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = stream.read(buf, 0, minOf(buf.size, remaining))
            if (read <= 0) break
            out.write(buf, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }
}

private interface SeekableReader {
    fun size(): Long
    fun readBytesAt(offset: Long, length: Int): ByteArray?
}

private class FileChannelSeekableReader(
    private val channel: FileChannel
) : SeekableReader {
    private val cachedSize: Long = runCatching { channel.size() }.getOrDefault(0L)

    override fun size(): Long = cachedSize

    override fun readBytesAt(offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length <= 0 || offset >= cachedSize) return null
        val toRead = minOf(length.toLong(), cachedSize - offset).toInt()
        val buf = ByteArray(toRead)
        val bb = ByteBuffer.wrap(buf)
        var pos = offset
        while (bb.hasRemaining()) {
            val n = channel.read(bb, pos)
            if (n <= 0) break
            pos += n
        }
        val actual = bb.position()
        return if (actual == buf.size) buf else buf.copyOf(actual)
    }
}

private class ByteArraySeekableReader(
    private val data: ByteArray
) : SeekableReader {
    override fun size(): Long = data.size.toLong()

    override fun readBytesAt(offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length <= 0 || offset >= data.size) return null
        val start = offset.toInt()
        val end = minOf(data.size, start + length)
        return data.copyOfRange(start, end)
    }
}
