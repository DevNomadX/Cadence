package com.example.data.library

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Lightweight, seekable, zero-dependency BPM metadata extractor supporting:
 * - **MP3 / ID3v2.2, v2.3, v2.4** (`TBPM`, `TBP`, and `TXXX` with description `BPM`/`TBPM`)
 * - **FLAC** (`VORBIS_COMMENT` `BPM` / `TEMPO`, skipping `PICTURE` blocks in O(1))
 * - **Ogg Vorbis / Opus** (`\x03vorbis` / `OpusTags` `BPM` / `TEMPO`)
 * - **MP4 / M4A / ALAC** (`moov -> udta -> meta -> ilst` -> `tmpo` or freeform `----` `BPM`)
 * - **WAV (`RIFF`) & AIFF (`FORM`)** embedded `id3 ` / `ID3 ` chunks
 *
 * Returns `0` whenever no valid BPM tag (`30..300`) is present.
 */
internal object EmbeddedBpmExtractor {

    private const val MIN_VALID_BPM = 30
    private const val MAX_VALID_BPM = 300
    private const val MAX_METADATA_BLOCK_BYTES = 512 * 1024
    private const val MAX_OGG_SCAN_BYTES = 512 * 1024
    private const val MAX_STREAM_FALLBACK_BYTES = 512 * 1024

    fun extractFromFile(file: File): Int {
        if (!file.isFile || !file.canRead()) return 0
        return runCatching {
            FileInputStream(file).use { fis ->
                extractFromReader(BpmFileChannelReader(fis.channel))
            }
        }.getOrDefault(0)
    }

    fun extractFromUri(context: Context, uriString: String): Int {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return 0
        if (uri.scheme == "file" || uri.scheme == null) {
            return extractFromFile(File(uri.path ?: uriString))
        }

        val seekable = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    if (fis.channel.size() >= 12L) {
                        extractFromReader(BpmFileChannelReader(fis.channel))
                    } else 0
                }
            }
        }.getOrNull()
        if (seekable != null) return seekable

        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = ByteArray(MAX_STREAM_FALLBACK_BYTES)
                var total = 0
                while (total < out.size) {
                    val read = stream.read(out, total, out.size - total)
                    if (read <= 0) break
                    total += read
                }
                if (total == out.size) out else out.copyOf(total)
            }
        }.getOrNull() ?: return 0
        return extractFromBytes(bytes)
    }

    internal fun extractFromBytes(bytes: ByteArray): Int {
        if (bytes.size < 12) return 0
        return extractFromReader(BpmByteArrayReader(bytes))
    }

    internal fun parseBpmValue(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val cleaned = raw
            .trimStart('\uFEFF')
            .trim('\u0000', ' ', '\t', '\r', '\n')
        if (cleaned.isEmpty()) return 0

        val match = BPM_NUMBER_REGEX.find(cleaned) ?: return 0
        val parsed = match.value.toDoubleOrNull() ?: return 0
        if (!parsed.isFinite()) return 0
        val rounded = parsed.roundToInt()
        return if (rounded in MIN_VALID_BPM..MAX_VALID_BPM) rounded else 0
    }

    private fun extractFromReader(reader: BpmSeekableReader): Int {
        val totalSize = reader.size()
        if (totalSize < 12L) return 0
        val magic = reader.readBytesAt(0L, 12) ?: return 0
        if (magic.size < 12) return 0

        if (matchesAscii(magic, 0, "ID3")) {
            val id3Bpm = extractFromId3v2(reader, 0L)
            if (id3Bpm > 0) return id3Bpm
            val id3Size = readSynchsafe32(magic, 6).toLong() + 10L
            if (id3Size in 10L until totalSize - 8L) {
                val after = reader.readBytesAt(id3Size, 4)
                if (after != null && matchesAscii(after, 0, "fLaC")) {
                    val flacBpm = extractFromFlac(reader, id3Size)
                    if (flacBpm > 0) return flacBpm
                }
            }
        }

        if (matchesAscii(magic, 0, "fLaC")) {
            return extractFromFlac(reader, 0L)
        }
        if (matchesAscii(magic, 0, "OggS")) {
            return extractFromOgg(reader)
        }
        if (matchesAscii(magic, 4, "ftyp") || matchesAscii(magic, 4, "moov") || matchesAscii(magic, 4, "mdat")) {
            return extractFromMp4(reader)
        }
        if (matchesAscii(magic, 0, "RIFF") && matchesAscii(magic, 8, "WAVE")) {
            return extractFromRiffWav(reader)
        }
        if (matchesAscii(magic, 0, "FORM") && (matchesAscii(magic, 8, "AIFF") || matchesAscii(magic, 8, "AIFC"))) {
            return extractFromAiff(reader)
        }
        if (totalSize >= 20L) {
            val footer = reader.readBytesAt(totalSize - 10L, 10)
            if (footer != null && matchesAscii(footer, 0, "3DI")) {
                val tagSize = readSynchsafe32(footer, 6).toLong()
                val headerOffset = totalSize - 20L - tagSize
                if (headerOffset >= 0L) {
                    return extractFromId3v2(reader, headerOffset)
                }
            }
        }
        return 0
    }

    private fun extractFromId3v2(reader: BpmSeekableReader, offset: Long): Int {
        val header = reader.readBytesAt(offset, 10) ?: return 0
        if (header.size < 10 || !matchesAscii(header, 0, "ID3")) return 0
        val majorVersion = header[3].toInt() and 0xFF
        if (majorVersion !in 2..4) return 0
        val flags = header[5].toInt() and 0xFF
        val hasExtendedHeader = (flags and 0x40) != 0
        val isUnsyncTag = (flags and 0x80) != 0
        val tagSize = readSynchsafe32(header, 6).toLong()
        if (tagSize <= 0L) return 0

        val tagEnd = minOf(reader.size(), offset + 10L + tagSize)
        var pos = offset + 10L

        if (isUnsyncTag && tagSize <= MAX_METADATA_BLOCK_BYTES.toLong()) {
            val raw = reader.readBytesAt(pos, tagSize.toInt()) ?: return 0
            val decoded = deunsynchronize(raw)
            return scanId3FramesInBuffer(decoded, 0, decoded.size, majorVersion, hasExtendedHeader)
        }

        if (hasExtendedHeader && pos + 6L <= tagEnd) {
            val extHeader = reader.readBytesAt(pos, 6) ?: return 0
            val extSize = if (majorVersion == 4) {
                readSynchsafe32(extHeader, 0).toLong()
            } else {
                readUInt32BE(extHeader, 0) + 4L
            }
            if (extSize > 0L) pos += extSize
        }

        val frameHeaderSize = if (majorVersion == 2) 6 else 10
        while (pos + frameHeaderSize <= tagEnd) {
            val fh = reader.readBytesAt(pos, frameHeaderSize) ?: break
            if (fh.size < frameHeaderSize) break
            if (fh[0] == 0.toByte() && fh[1] == 0.toByte()) break

            val frameId = if (majorVersion == 2) {
                String(fh, 0, 3, Charsets.ISO_8859_1)
            } else {
                String(fh, 0, 4, Charsets.ISO_8859_1)
            }
            val frameSize = when (majorVersion) {
                2 -> readUInt24BE(fh, 3)
                4 -> readSynchsafe32(fh, 4)
                else -> readUInt32BE(fh, 4).toInt()
            }
            if (frameSize <= 0 || pos + frameHeaderSize + frameSize > tagEnd) break

            val isBpmFrame = frameId == "TBPM" || frameId == "TBP" || frameId == "TXXX"
            if (isBpmFrame && frameSize <= 4096) {
                val payload = reader.readBytesAt(pos + frameHeaderSize, frameSize)
                if (payload != null) {
                    val bpm = parseId3BpmPayload(frameId, payload)
                    if (bpm > 0) return bpm
                }
            }
            pos += frameHeaderSize + frameSize
        }
        return 0
    }

    private fun scanId3FramesInBuffer(
        bytes: ByteArray,
        start: Int,
        end: Int,
        majorVersion: Int,
        hasExtendedHeader: Boolean
    ): Int {
        var pos = start
        if (hasExtendedHeader && pos + 6 <= end) {
            val extSize = if (majorVersion == 4) {
                readSynchsafe32(bytes, pos)
            } else {
                readUInt32BE(bytes, pos).toInt() + 4
            }
            if (extSize > 0) pos += extSize
        }
        val frameHeaderSize = if (majorVersion == 2) 6 else 10
        while (pos + frameHeaderSize <= end) {
            if (bytes[pos] == 0.toByte() && bytes[pos + 1] == 0.toByte()) break
            val frameId = String(bytes, pos, if (majorVersion == 2) 3 else 4, Charsets.ISO_8859_1)
            val frameSize = when (majorVersion) {
                2 -> readUInt24BE(bytes, pos + 3)
                4 -> readSynchsafe32(bytes, pos + 4)
                else -> readUInt32BE(bytes, pos + 4).toInt()
            }
            val payloadStart = pos + frameHeaderSize
            if (frameSize <= 0 || payloadStart + frameSize > end) break
            if (frameId == "TBPM" || frameId == "TBP" || frameId == "TXXX") {
                val bpm = parseId3BpmPayload(frameId, bytes.copyOfRange(payloadStart, payloadStart + frameSize))
                if (bpm > 0) return bpm
            }
            pos = payloadStart + frameSize
        }
        return 0
    }

    private fun parseId3BpmPayload(frameId: String, payload: ByteArray): Int {
        if (payload.size < 2) return 0
        val encoding = payload[0].toInt() and 0xFF
        val text = decodeId3Text(payload, 1, payload.size - 1, encoding)
        if (frameId == "TBPM" || frameId == "TBP") {
            return parseBpmValue(text)
        }
        if (frameId == "TXXX") {
            val nullIdx = text.indexOf('\u0000')
            if (nullIdx >= 0) {
                val desc = text.substring(0, nullIdx).trim().uppercase(Locale.ROOT)
                if (desc == "BPM" || desc == "TBPM" || desc == "TEMPO") {
                    return parseBpmValue(text.substring(nullIdx + 1))
                }
            }
        }
        return 0
    }

    private fun extractFromFlac(reader: BpmSeekableReader, startOffset: Long): Int {
        var pos = startOffset + 4L
        val total = reader.size()
        var iterations = 0
        while (pos + 4L <= total && iterations < 128) {
            iterations++
            val header = reader.readBytesAt(pos, 4) ?: break
            if (header.size < 4) break
            val isLast = (header[0].toInt() and 0x80) != 0
            val blockType = header[0].toInt() and 0x7F
            val length = readUInt24BE(header, 1)
            pos += 4L
            if (length < 0 || pos + length > total) break

            if (blockType == 4 && length in 8..MAX_METADATA_BLOCK_BYTES) {
                val block = reader.readBytesAt(pos, length)
                if (block != null) {
                    val bpm = parseVorbisComments(block, 0)
                    if (bpm > 0) return bpm
                }
            }
            pos += length
            if (isLast) break
        }
        return 0
    }

    private fun extractFromOgg(reader: BpmSeekableReader): Int {
        val scanLimit = minOf(reader.size(), MAX_OGG_SCAN_BYTES.toLong())
        var pos = 0L
        val packetBuf = ArrayList<Byte>(4096)
        var pages = 0

        while (pos + 27L <= scanLimit && pages < 64) {
            pages++
            val pageHeader = reader.readBytesAt(pos, 27) ?: break
            if (!matchesAscii(pageHeader, 0, "OggS")) break
            val numSegments = pageHeader[26].toInt() and 0xFF
            if (pos + 27L + numSegments > scanLimit) break
            val segTable = reader.readBytesAt(pos + 27L, numSegments) ?: break
            var bodySize = 0
            var endsPacket = false
            for (seg in segTable) {
                val v = seg.toInt() and 0xFF
                bodySize += v
                if (v < 255) endsPacket = true
            }
            val bodyStart = pos + 27L + numSegments
            if (bodyStart + bodySize > scanLimit) break
            val body = reader.readBytesAt(bodyStart, bodySize) ?: break
            if (packetBuf.size + body.size <= MAX_METADATA_BLOCK_BYTES) {
                for (b in body) packetBuf.add(b)
            }
            if (endsPacket) {
                val packet = packetBuf.toByteArray()
                packetBuf.clear()
                if (packet.size >= 8 && packet[0] == 0x03.toByte() && matchesAscii(packet, 1, "vorbis")) {
                    val bpm = parseVorbisComments(packet, 7)
                    if (bpm > 0) return bpm
                } else if (packet.size >= 9 && matchesAscii(packet, 0, "OpusTags")) {
                    val bpm = parseVorbisComments(packet, 8)
                    if (bpm > 0) return bpm
                }
            }
            pos = bodyStart + bodySize
        }
        return 0
    }

    private fun parseVorbisComments(bytes: ByteArray, start: Int): Int {
        var pos = start
        if (pos + 4 > bytes.size) return 0
        val vendorLen = readUInt32LE(bytes, pos).toInt()
        pos += 4
        if (vendorLen < 0 || pos + vendorLen + 4 > bytes.size) return 0
        pos += vendorLen
        val count = readUInt32LE(bytes, pos).toInt()
        pos += 4
        if (count <= 0 || count > 4096) return 0
        for (i in 0 until count) {
            if (pos + 4 > bytes.size) break
            val len = readUInt32LE(bytes, pos).toInt()
            pos += 4
            if (len < 0 || pos + len > bytes.size) break
            val comment = String(bytes, pos, len, Charsets.UTF_8)
            pos += len
            val eqIdx = comment.indexOf('=')
            if (eqIdx > 0) {
                val key = comment.substring(0, eqIdx).trim().uppercase(Locale.ROOT)
                if (key == "BPM" || key == "TEMPO" || key == "TBPM") {
                    val bpm = parseBpmValue(comment.substring(eqIdx + 1))
                    if (bpm > 0) return bpm
                }
            }
        }
        return 0
    }

    private fun extractFromMp4(reader: BpmSeekableReader): Int {
        val moovRange = findMp4Atom(reader, 0L, reader.size(), "moov") ?: return 0
        val udtaRange = findMp4Atom(reader, moovRange.first, moovRange.second, "udta") ?: return 0
        val metaRange = findMp4Atom(reader, udtaRange.first, udtaRange.second, "meta") ?: return 0
        val ilstStart = metaRange.first + 4L // skip FullBox version + flags
        val ilstRange = findMp4Atom(reader, ilstStart, metaRange.second, "ilst") ?: return 0
        return scanMp4Ilst(reader, ilstRange.first, ilstRange.second)
    }

    internal fun findMp4AtomBoundsForTest(
        data: ByteArray,
        start: Long,
        end: Long,
        targetType: String
    ): Pair<Long, Long>? = findMp4Atom(
        reader = BpmByteArrayReader(data),
        start = start,
        end = end,
        targetType = targetType
    )

    private fun findMp4Atom(
        reader: BpmSeekableReader,
        start: Long,
        end: Long,
        targetType: String
    ): Pair<Long, Long>? {
        if (start < 0L || end <= start) return null
        var pos = start
        var steps = 0
        while (end - pos >= 8L && steps < 256) {
            steps++
            val header = reader.readBytesAt(pos, 8) ?: return null
            if (header.size < 8) return null
            var atomSize = readUInt32BE(header, 0)
            var headerSize = 8L
            if (atomSize == 1L) {
                if (end - pos < 16L) return null
                val ext = reader.readBytesAt(pos + 8L, 8) ?: return null
                if (ext.size < 8) return null
                atomSize = readInt64BE(ext, 0)
                headerSize = 16L
            } else if (atomSize == 0L) {
                atomSize = end - pos
            }
            if (atomSize < headerSize || atomSize > end - pos) return null
            val type = String(header, 4, 4, Charsets.ISO_8859_1)
            if (type == targetType) {
                return (pos + headerSize) to (pos + atomSize)
            }
            pos += atomSize
        }
        return null
    }

    private fun scanMp4Ilst(reader: BpmSeekableReader, start: Long, end: Long): Int {
        if (start < 0L || end <= start) return 0
        var pos = start
        var steps = 0
        while (end - pos >= 8L && steps < 256) {
            steps++
            val header = reader.readBytesAt(pos, 8) ?: break
            if (header.size < 8) break
            val atomSize = readUInt32BE(header, 0)
            if (atomSize < 8L || atomSize > end - pos) break
            val type = String(header, 4, 4, Charsets.ISO_8859_1)
            val contentStart = pos + 8L
            val contentEnd = pos + atomSize

            if (type == "tmpo" && atomSize <= 256L) {
                val dataRange = findMp4Atom(reader, contentStart, contentEnd, "data")
                if (dataRange != null) {
                    val valueStart = dataRange.first + 8L // type + locale (8 bytes)
                    val valueLen = (dataRange.second - valueStart).toInt()
                    if (valueLen in 1..16) {
                        val raw = reader.readBytesAt(valueStart, valueLen)
                        if (raw != null) {
                            val bpm = when (raw.size) {
                                1 -> raw[0].toInt() and 0xFF
                                2 -> ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
                                4 -> readUInt32BE(raw, 0).toInt()
                                else -> parseBpmValue(String(raw, Charsets.UTF_8))
                            }
                            if (bpm in MIN_VALID_BPM..MAX_VALID_BPM) return bpm
                        }
                    }
                }
            } else if (type == "----" && atomSize <= 2048L) {
                val nameRange = findMp4Atom(reader, contentStart, contentEnd, "name")
                val dataRange = findMp4Atom(reader, contentStart, contentEnd, "data")
                if (nameRange != null && dataRange != null) {
                    val nameStart = nameRange.first + 4L
                    val nameBytes = reader.readBytesAt(nameStart, (nameRange.second - nameStart).toInt().coerceAtLeast(0))
                    val name = nameBytes?.let { String(it, Charsets.UTF_8).trim().uppercase(Locale.ROOT) }.orEmpty()
                    if (name == "BPM" || name == "TBPM" || name == "TEMPO") {
                        val valueStart = dataRange.first + 8L
                        val valueBytes = reader.readBytesAt(valueStart, (dataRange.second - valueStart).toInt().coerceAtLeast(0))
                        val bpm = parseBpmValue(valueBytes?.let { String(it, Charsets.UTF_8) })
                        if (bpm > 0) return bpm
                    }
                }
            }
            pos += atomSize
        }
        return 0
    }

    private fun extractFromRiffWav(reader: BpmSeekableReader): Int {
        var pos = 12L
        val total = reader.size()
        var steps = 0
        while (pos + 8L <= total && steps < 128) {
            steps++
            val header = reader.readBytesAt(pos, 8) ?: break
            val chunkId = String(header, 0, 4, Charsets.ISO_8859_1)
            val chunkSize = readUInt32LE(header, 4)
            pos += 8L
            if (chunkSize < 0L || pos + chunkSize > total) break
            if (chunkId.equals("id3 ", ignoreCase = true)) {
                val bpm = extractFromId3v2(reader, pos)
                if (bpm > 0) return bpm
            }
            pos += chunkSize + (chunkSize and 1L)
        }
        return 0
    }

    private fun extractFromAiff(reader: BpmSeekableReader): Int {
        var pos = 12L
        val total = reader.size()
        var steps = 0
        while (pos + 8L <= total && steps < 128) {
            steps++
            val header = reader.readBytesAt(pos, 8) ?: break
            val chunkId = String(header, 0, 4, Charsets.ISO_8859_1)
            val chunkSize = readUInt32BE(header, 4)
            pos += 8L
            if (chunkSize < 0L || pos + chunkSize > total) break
            if (chunkId.equals("id3 ", ignoreCase = true)) {
                val bpm = extractFromId3v2(reader, pos)
                if (bpm > 0) return bpm
            }
            pos += chunkSize + (chunkSize and 1L)
        }
        return 0
    }

    private fun decodeId3Text(bytes: ByteArray, offset: Int, length: Int, encoding: Int): String {
        if (length <= 0) return ""
        return when (encoding) {
            1 -> {
                var actualOffset = offset
                var actualLen = length
                var cs: Charset = Charsets.UTF_16
                if (length >= 2) {
                    val b0 = bytes[offset].toInt() and 0xFF
                    val b1 = bytes[offset + 1].toInt() and 0xFF
                    if (b0 == 0xFF && b1 == 0xFE) {
                        cs = Charsets.UTF_16LE
                        actualOffset += 2
                        actualLen -= 2
                    } else if (b0 == 0xFE && b1 == 0xFF) {
                        cs = Charsets.UTF_16BE
                        actualOffset += 2
                        actualLen -= 2
                    }
                }
                String(bytes, actualOffset, actualLen.coerceAtLeast(0), cs).trimStart('\uFEFF')
            }
            2 -> String(bytes, offset, length, Charsets.UTF_16BE).trimStart('\uFEFF')
            3 -> String(bytes, offset, length, Charsets.UTF_8).trimStart('\uFEFF')
            else -> String(bytes, offset, length, Charsets.ISO_8859_1).trimStart('\uFEFF')
        }
    }

    private fun deunsynchronize(bytes: ByteArray): ByteArray {
        val out = ByteArray(bytes.size)
        var outIdx = 0
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i]
            out[outIdx++] = b
            if ((b.toInt() and 0xFF) == 0xFF && i + 1 < bytes.size && bytes[i + 1] == 0.toByte()) {
                i += 2
            } else {
                i++
            }
        }
        return out.copyOf(outIdx)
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

    private val BPM_NUMBER_REGEX = Regex("\\d+(?:\\.\\d+)?")
}

private interface BpmSeekableReader {
    fun size(): Long
    fun readBytesAt(offset: Long, length: Int): ByteArray?
}

private class BpmFileChannelReader(private val channel: FileChannel) : BpmSeekableReader {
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

private class BpmByteArrayReader(private val data: ByteArray) : BpmSeekableReader {
    override fun size(): Long = data.size.toLong()

    override fun readBytesAt(offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length <= 0 || offset >= data.size) return null
        val start = offset.toInt()
        val end = minOf(data.size, start + length)
        return data.copyOfRange(start, end)
    }
}
