package com.example.data.lyrics

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.LruCache
import com.example.data.Track
import com.example.data.toStableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.CRC32

/**
 * Offline lyrics loader that runs strictly on [Dispatchers.IO].
 *
 * Extraction sources & priority:
 * 1. Sidecar `.elrc` and `.lrc` files (direct `file://` paths & SAF `content://` sibling documents, BOM-aware UTF-8/UTF-16).
 * 2. Seekable container-aware embedded tags via [EmbeddedLyricsExtractor] (FLAC `VORBIS_COMMENT`,
 *    Ogg Vorbis/Opus, MP3/ID3v2 `USLT`/`SYLT`/`TXXX`, MP4/M4A/ALAC `©lyr`/`----`, WAV/AIFF `id3 `).
 * 3. Runtime Media3 [androidx.media3.common.Metadata] / [androidx.media3.common.MediaMetadata] fallback cache.
 *
 * Ranking prefers Word-synced > Line-synced > Plain unsynced, with bounded in-memory LRU caching
 * keyed by track ID and audio/sidecar fingerprints so unchanged tracks skip re-parsing and
 * container scans while edited, added, or deleted `.lrc`/`.elrc` files invalidate immediately.
 */
object OfflineLyricsLoader {

    private const val MAX_SIDECAR_BYTES = 512 * 1024 // 512 KB cap for .elrc / .lrc sidecar files
    private const val LYRICS_CACHE_CAPACITY = 64
    private const val MEDIA3_FALLBACK_CAPACITY = 16

    private data class LyricsCacheKey(
        val trackId: String,
        val uriString: String,
        val fileSizeBytes: Long,
        val dateAdded: Long,
        val sourceFingerprint: String,
        val media3Revision: Long
    )

    private data class CachedLyricsEntry(
        val lyrics: TrackLyrics?
    )

    private data class Media3CachedPayload(
        val rawText: String? = null,
        val syncedLines: List<LyricLine>? = null,
        val sourceOrigin: String = "Embedded",
        val revision: Long = 0L
    )

    private data class SidecarReadResult(
        val text: String,
        val originLabel: String,
        val fingerprint: String
    )

    private data class FastCacheKey(
        val trackId: String,
        val uriString: String,
        val fileSizeBytes: Long,
        val dateAdded: Long,
        val sourceFingerprint: String,
        val media3Revision: Long
    )

    private val cacheLock = Any()
    private val lyricsCache = LruCache<LyricsCacheKey, CachedLyricsEntry>(LYRICS_CACHE_CAPACITY)
    private val fastMemoryCache = LruCache<FastCacheKey, CachedLyricsEntry>(LYRICS_CACHE_CAPACITY)
    private val activeFingerprintByTrack = HashMap<String, String>()

    private val media3Lock = Any()
    private var media3RevisionCounter = 0L
    private val media3FallbackMap = object : LinkedHashMap<String, Media3CachedPayload>(MEDIA3_FALLBACK_CAPACITY + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Media3CachedPayload>?): Boolean =
            size > MEDIA3_FALLBACK_CAPACITY
    }

    /**
     * Records lyrics discovered by Media3 during playback (`onMetadata` / `onMediaMetadataChanged`)
     * as an in-memory fallback when direct file extraction cannot access a virtual/provider stream.
     */
    fun cacheMedia3MetadataLyrics(
        trackId: String,
        rawText: String,
        sourceOrigin: String = "Embedded"
    ) {
        val trimmed = rawText.trim()
        if (trackId.isBlank() || trimmed.isEmpty()) return
        synchronized(media3Lock) {
            val existing = media3FallbackMap[trackId]
            if (existing?.rawText == trimmed) return
            media3RevisionCounter++
            media3FallbackMap[trackId] = Media3CachedPayload(
                rawText = trimmed,
                sourceOrigin = sourceOrigin,
                revision = media3RevisionCounter
            )
        }
    }

    /**
     * Records binary synchronized lyrics (e.g. Media3 `SYLT` BinaryFrame) discovered during playback.
     */
    fun cacheMedia3SyncedLines(
        trackId: String,
        syncedLines: List<LyricLine>,
        sourceOrigin: String = "Embedded SYLT"
    ) {
        if (trackId.isBlank() || syncedLines.isEmpty()) return
        synchronized(media3Lock) {
            media3RevisionCounter++
            media3FallbackMap[trackId] = Media3CachedPayload(
                syncedLines = syncedLines,
                sourceOrigin = sourceOrigin,
                revision = media3RevisionCounter
            )
        }
    }

    /** Returns true if Media3 has cached fallback lyrics for [trackId]. */
    fun hasMedia3CachedLyrics(trackId: String): Boolean =
        synchronized(media3Lock) { media3FallbackMap.containsKey(trackId) }

    /**
     * Pure in-memory LRU cache lookup safe to call on the main thread before opening the
     * Lyrics sheet. Never touches storage, ContentResolver, or media extractors.
     * Callers should still revalidate via [loadLyricsForTrack] on IO to pick up external edits.
     */
    fun peekCachedLyrics(track: Track): TrackLyrics? {
        val uriString = track.localUriString?.takeIf { it.isNotBlank() }.orEmpty()
        val media3Rev = synchronized(media3Lock) { media3FallbackMap[track.id]?.revision ?: 0L }
        return synchronized(cacheLock) {
            val activeFp = activeFingerprintByTrack[track.id] ?: return@synchronized null
            val fastKey = FastCacheKey(
                trackId = track.id,
                uriString = uriString,
                fileSizeBytes = track.fileSizeBytes,
                dateAdded = track.dateAdded,
                sourceFingerprint = activeFp,
                media3Revision = media3Rev
            )
            fastMemoryCache.get(fastKey)?.lyrics
        }
    }

    /** Evicts all cached lyrics entries for [trackId]. */
    fun invalidateTrack(trackId: String) {
        if (trackId.isBlank()) return
        synchronized(cacheLock) {
            evictTrackLocked(trackId)
        }
    }

    /** Clears both parsed LRU cache and Media3 fallback cache (useful for tests & rescan). */
    fun clearCache() {
        synchronized(cacheLock) {
            lyricsCache.evictAll()
            fastMemoryCache.evictAll()
            activeFingerprintByTrack.clear()
        }
        synchronized(media3Lock) {
            media3FallbackMap.clear()
        }
    }

    suspend fun loadLyricsForTrack(context: Context, track: Track): TrackLyrics? =
        withContext(Dispatchers.IO) {
            val uriString = track.localUriString?.takeIf { it.isNotBlank() }
            val media3Payload = synchronized(media3Lock) { media3FallbackMap[track.id] }

            if (uriString == null && media3Payload == null) {
                return@withContext null
            }

            val audioFingerprint = uriString?.let { resolveAudioFingerprint(context, it) } ?: "no_audio"
            val sidecarResult = uriString?.let { readSidecarLyrics(context, it) }
            val sidecarFingerprint = sidecarResult?.fingerprint ?: "no_sidecar"
            val sourceFingerprint = "$audioFingerprint|$sidecarFingerprint"

            val cacheKey = LyricsCacheKey(
                trackId = track.id,
                uriString = uriString.orEmpty(),
                fileSizeBytes = track.fileSizeBytes,
                dateAdded = track.dateAdded,
                sourceFingerprint = sourceFingerprint,
                media3Revision = media3Payload?.revision ?: 0L
            )

            synchronized(cacheLock) {
                val previousFingerprint = activeFingerprintByTrack[track.id]
                if (previousFingerprint != null && previousFingerprint != sourceFingerprint) {
                    evictTrackLocked(track.id)
                } else {
                    lyricsCache.get(cacheKey)?.let { cached ->
                        return@withContext cached.lyrics
                    }
                }
            }

            var bestSidecar: TrackLyrics? = null
            if (sidecarResult != null) {
                val parsed = LyricsParser.parse(
                    rawText = sidecarResult.text,
                    trackId = track.id,
                    sourceOrigin = sidecarResult.originLabel
                )
                if (parsed.lines.isNotEmpty()) {
                    bestSidecar = parsed
                }
            }

            // Fast path: if sidecar already provides word-synced lyrics, skip container scan
            if (bestSidecar?.isWordSynced == true) {
                putInCache(cacheKey, bestSidecar)
                return@withContext bestSidecar
            }

            var bestEmbedded: TrackLyrics? = null
            if (uriString != null) {
                EmbeddedLyricsExtractor.extractFromUri(context, uriString)?.let { extracted ->
                    val parsed = convertEmbeddedResult(track.id, extracted)
                    if (parsed != null && parsed.lines.isNotEmpty()) {
                        bestEmbedded = parsed
                    }
                }
            }

            val media3Candidate = media3Payload?.let { payload ->
                convertMedia3Payload(track.id, payload)
            }

            val chosen = selectBestCandidate(
                sidecar = bestSidecar,
                embedded = bestEmbedded,
                media3 = media3Candidate
            )

            putInCache(cacheKey, chosen)
            chosen
        }

    /**
     * Parses raw lyrics text (Enhanced LRC, standard LRC, or plain text) into [TrackLyrics].
     * Preserves backwards compatibility with explicit [sourceLabel] callers while upgrading
     * all parsing to [LyricsParser].
     */
    fun parseLyricsText(
        rawText: String,
        trackId: String,
        sourceLabel: String = ""
    ): TrackLyrics {
        return LyricsParser.parse(
            rawText = rawText,
            trackId = trackId,
            sourceOrigin = "",
            explicitSourceLabel = sourceLabel.takeIf { it.isNotBlank() }
        )
    }

    private fun evictTrackLocked(trackId: String) {
        activeFingerprintByTrack.remove(trackId)
        val staleLyricsKeys = lyricsCache.snapshot().keys.filter { it.trackId == trackId }
        for (key in staleLyricsKeys) {
            lyricsCache.remove(key)
        }
        val staleFastKeys = fastMemoryCache.snapshot().keys.filter { it.trackId == trackId }
        for (key in staleFastKeys) {
            fastMemoryCache.remove(key)
        }
    }

    private fun putInCache(key: LyricsCacheKey, value: TrackLyrics?) {
        val entry = CachedLyricsEntry(value)
        val fastKey = FastCacheKey(
            trackId = key.trackId,
            uriString = key.uriString,
            fileSizeBytes = key.fileSizeBytes,
            dateAdded = key.dateAdded,
            sourceFingerprint = key.sourceFingerprint,
            media3Revision = key.media3Revision
        )
        synchronized(cacheLock) {
            val prev = activeFingerprintByTrack[key.trackId]
            if (prev != null && prev != key.sourceFingerprint) {
                evictTrackLocked(key.trackId)
            }
            activeFingerprintByTrack[key.trackId] = key.sourceFingerprint
            lyricsCache.put(key, entry)
            fastMemoryCache.put(fastKey, entry)
        }
    }

    private fun convertEmbeddedResult(
        trackId: String,
        result: EmbeddedLyricsResult
    ): TrackLyrics? {
        if (!result.rawText.isNullOrBlank()) {
            val parsed = LyricsParser.parse(
                rawText = result.rawText,
                trackId = trackId,
                sourceOrigin = result.sourceOrigin
            )
            if (parsed.lines.isNotEmpty()) {
                return parsed.copy(embeddedLanguageTag = result.embeddedLanguageTag)
            }
        }
        val syncedLines = result.syncedLines
        if (!syncedLines.isNullOrEmpty()) {
            val sorted = syncedLines.sortedBy { it.timestampMs ?: 0L }
            val hasTimestamps = sorted.any { it.timestampMs != null }
            val hasWordSync = sorted.any { it.isWordSynced }
            return TrackLyrics(
                trackId = trackId,
                lines = sorted.toStableList(),
                isSynced = hasTimestamps,
                isWordSynced = hasWordSync,
                sourceLabel = LyricsParser.formatSourceLabel(
                    origin = result.sourceOrigin,
                    isSynced = hasTimestamps,
                    isWordSynced = hasWordSync
                ),
                embeddedLanguageTag = result.embeddedLanguageTag
            )
        }
        return null
    }

    private fun convertMedia3Payload(
        trackId: String,
        payload: Media3CachedPayload
    ): TrackLyrics? {
        if (!payload.rawText.isNullOrBlank()) {
            val parsed = LyricsParser.parse(
                rawText = payload.rawText,
                trackId = trackId,
                sourceOrigin = payload.sourceOrigin
            )
            if (parsed.lines.isNotEmpty()) return parsed
        }
        val synced = payload.syncedLines
        if (!synced.isNullOrEmpty()) {
            val sorted = synced.sortedBy { it.timestampMs ?: 0L }
            val hasTimestamps = sorted.any { it.timestampMs != null }
            val hasWordSync = sorted.any { it.isWordSynced }
            return TrackLyrics(
                trackId = trackId,
                lines = sorted.toStableList(),
                isSynced = hasTimestamps,
                isWordSynced = hasWordSync,
                sourceLabel = LyricsParser.formatSourceLabel(
                    origin = payload.sourceOrigin,
                    isSynced = hasTimestamps,
                    isWordSynced = hasWordSync
                )
            )
        }
        return null
    }

    /**
     * Ranks candidates:
     * 1. Word-synced (sidecar > embedded > media3)
     * 2. Line-synced (sidecar > embedded > media3)
     * 3. Plain unsynced (embedded > sidecar > media3)
     */
    private fun selectBestCandidate(
        sidecar: TrackLyrics?,
        embedded: TrackLyrics?,
        media3: TrackLyrics?
    ): TrackLyrics? {
        val candidates = listOfNotNull(
            sidecar?.let { it to 0 },
            embedded?.let { it to 1 },
            media3?.let { it to 2 }
        ).filter { (lyrics, _) -> lyrics.lines.isNotEmpty() }

        if (candidates.isEmpty()) return null

        return candidates.maxByOrNull { (lyrics, sourceRank) ->
            when {
                lyrics.isWordSynced -> 300 - sourceRank
                lyrics.isSynced -> 200 - sourceRank
                else -> 100 - if (sourceRank == 1) 0 else sourceRank + 1
            }
        }?.first
    }

    private fun resolveAudioFingerprint(context: Context, uriString: String): String {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return "invalid_uri"
        val directPath = when {
            uri.scheme == "file" -> uri.path
            uri.scheme == null -> uriString
            else -> null
        }
        if (!directPath.isNullOrBlank()) {
            val audioFile = File(directPath)
            return if (audioFile.isFile) {
                "f:${audioFile.length()}:${audioFile.lastModified()}"
            } else {
                "f:missing"
            }
        }
        if (uri.scheme == "content") {
            val meta = queryContentUriMeta(context, uri)
            if (meta != null) return "c:$meta"
        }
        return "u:${uriString.hashCode()}"
    }

    private fun queryContentUriMeta(context: Context, uri: Uri): String? {
        return runCatching {
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else -1L
                "$size:$mod"
            }
        }.getOrNull()
    }

    private fun computeSidecarFingerprint(
        originLabel: String,
        length: Long,
        lastModified: Long,
        bytes: ByteArray
    ): String {
        val crc = CRC32().apply { update(bytes) }.value
        return "$originLabel:$length:$lastModified:$crc"
    }

    private fun readSidecarLyrics(context: Context, uriString: String): SidecarReadResult? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val extensions = listOf(".elrc" to ".elrc", ".lrc" to ".lrc")

        // 1. Direct file:// or absolute path
        val directPath = when {
            uri.scheme == "file" -> uri.path
            uri.scheme == null -> uriString
            else -> null
        }
        if (!directPath.isNullOrBlank()) {
            val audioFile = File(directPath)
            val parent = audioFile.parentFile
            if (parent != null) {
                for ((ext, originLabel) in extensions) {
                    val candidate = File(parent, "${audioFile.nameWithoutExtension}$ext")
                    if (candidate.isFile && candidate.canRead()) {
                        val beforeLen = candidate.length()
                        val beforeMod = candidate.lastModified()
                        if (beforeLen in 1L..MAX_SIDECAR_BYTES) {
                            val bytes = runCatching {
                                FileInputStream(candidate).use { stream ->
                                    readBoundedBytes(stream, MAX_SIDECAR_BYTES + 1)
                                }
                            }.getOrNull()?.takeIf { it.size in 1..MAX_SIDECAR_BYTES }
                            val text = bytes?.let { decodeTextWithBom(it) }?.trim()
                            if (bytes != null && !text.isNullOrEmpty()) {
                                return SidecarReadResult(
                                    text = text,
                                    originLabel = originLabel,
                                    fingerprint = computeSidecarFingerprint(
                                        originLabel = originLabel,
                                        length = bytes.size.toLong(),
                                        lastModified = candidate.lastModified().takeIf { it > 0L } ?: beforeMod,
                                        bytes = bytes
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. SAF content:// sibling lookup if document ID carries a file path with extension
        if (uri.scheme == "content" && DocumentsContract.isDocumentUri(context, uri)) {
            runCatching {
                val docId = DocumentsContract.getDocumentId(uri)
                val dotIdx = docId.lastIndexOf('.')
                if (dotIdx > 0) {
                    val baseDocId = docId.substring(0, dotIdx)
                    for ((ext, originLabel) in extensions) {
                        val siblingUri = DocumentsContract.buildDocumentUriUsingTree(uri, baseDocId + ext)
                        val bytes = runCatching {
                            context.contentResolver.openInputStream(siblingUri)?.use { stream ->
                                readBoundedBytes(stream, MAX_SIDECAR_BYTES)
                            }
                        }.getOrNull()
                        val text = bytes?.let { decodeTextWithBom(it) }?.trim()
                        if (bytes != null && !text.isNullOrEmpty()) {
                            val meta = queryContentUriMeta(context, siblingUri).orEmpty()
                            val crc = CRC32().apply { update(bytes) }.value
                            return SidecarReadResult(
                                text = text,
                                originLabel = originLabel,
                                fingerprint = "$originLabel:saf:$meta:$crc"
                            )
                        }
                    }
                }
            }
        }

        return null
    }

    internal fun decodeTextWithBom(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val charset: Charset
        val offset: Int
        when {
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() -> {
                charset = Charsets.UTF_8
                offset = 3
            }

            bytes.size >= 2 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xFE.toByte() -> {
                charset = Charsets.UTF_16LE
                offset = 2
            }

            bytes.size >= 2 &&
                bytes[0] == 0xFE.toByte() &&
                bytes[1] == 0xFF.toByte() -> {
                charset = Charsets.UTF_16BE
                offset = 2
            }

            else -> {
                charset = Charsets.UTF_8
                offset = 0
            }
        }
        return runCatching {
            String(bytes, offset, bytes.size - offset, charset).trimStart('\uFEFF')
        }.getOrDefault("")
    }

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
