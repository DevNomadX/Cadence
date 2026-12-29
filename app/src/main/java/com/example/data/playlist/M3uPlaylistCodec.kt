package com.example.data.playlist

import com.example.data.Track
import java.io.File
import java.util.Locale

data class M3uEntry(
    val pathOrUri: String,
    val displayTitle: String? = null,
    val durationSec: Int? = null
)

/**
 * Pure-Kotlin M3U / M3U8 playlist parser, serializer, and local-library track matcher.
 * Zero external dependencies and zero storage permissions (used with SAF document pickers).
 */
object M3uPlaylistCodec {

    private val EXTINF_REGEX = Regex("^#EXTINF:\\s*(-?\\d+)\\s*(?:,\\s*(.*))?$", RegexOption.IGNORE_CASE)

    fun parseM3u(rawContent: String): List<M3uEntry> {
        val sanitized = rawContent.removePrefix("\uFEFF")
        val lines = sanitized.lineSequence()
        val entries = mutableListOf<M3uEntry>()

        var pendingTitle: String? = null
        var pendingDurationSec: Int? = null

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                val match = EXTINF_REGEX.matchEntire(line)
                if (match != null) {
                    val dur = match.groupValues[1].toIntOrNull()
                    pendingDurationSec = dur?.takeIf { it > 0 }
                    pendingTitle = match.groupValues[2].trim().takeIf { it.isNotEmpty() }
                }
                continue
            }
            entries += M3uEntry(
                pathOrUri = line,
                displayTitle = pendingTitle,
                durationSec = pendingDurationSec
            )
            pendingTitle = null
            pendingDurationSec = null
        }

        return entries
    }

    fun serializeM3u(tracks: List<Track>): String = buildString {
        appendLine("#EXTM3U")
        for (track in tracks) {
            val durationSec = (track.durationMs / 1000L).toInt().coerceAtLeast(-1)
            val artist = track.artist.trim()
            val title = track.title.trim().ifBlank { "Untitled" }
            val extTitle = if (artist.isNotEmpty() && !artist.equals("Unknown Artist", ignoreCase = true)) {
                "$artist - $title"
            } else {
                title
            }
            appendLine("#EXTINF:$durationSec,$extTitle")
            appendLine(track.localUriString.orEmpty().ifBlank { "${track.folderPath}/${track.title}" })
        }
    }

    /**
     * Resolves parsed M3U entries against the user's local library without duplicates:
     * 1. Exact localUriString match
     * 2. Normalized filename (without extension) match
     * 3. Normalized `#EXTINF` title / `Artist - Title` match
     */
    fun matchEntriesToLibrary(
        entries: List<M3uEntry>,
        library: List<Track>
    ): List<Track> {
        if (entries.isEmpty() || library.isEmpty()) return emptyList()

        val byUri = library.mapNotNull { t ->
            t.localUriString?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)?.let { it to t }
        }.toMap()
        val byFileStem = library.mapNotNull { t ->
            t.localUriString?.let(::extractNormalizedFileStem)?.let { it to t }
        }.toMap()
        val byArtistTitle = library.associateBy { normalizeKey("${it.artist} - ${it.title}") }
        val byTitle = library.associateBy { normalizeKey(it.title) }

        val matchedIds = mutableSetOf<String>()
        val result = mutableListOf<Track>()

        for (entry in entries) {
            val key = entry.pathOrUri.trim().lowercase(Locale.ROOT)
            val fileStem = extractNormalizedFileStem(entry.pathOrUri)
            val extTitleNorm = entry.displayTitle?.let(::normalizeKey)

            val candidate = byUri[key]
                ?: fileStem?.let { byFileStem[it] }
                ?: extTitleNorm?.let { byArtistTitle[it] }
                ?: extTitleNorm?.let { byTitle[it] }
                ?: fileStem?.let { byTitle[normalizeKey(it)] }

            if (candidate != null && matchedIds.add(candidate.id)) {
                result += candidate
            }
        }

        return result
    }

    internal fun extractNormalizedFileStem(pathOrUri: String): String? {
        val cleaned = pathOrUri.trim()
            .substringBefore('?')
            .substringBefore('#')
            .replace('\\', '/')
        if (cleaned.isEmpty()) return null
        val name = File(cleaned).name.ifBlank { cleaned.substringAfterLast('/') }
        if (name.isBlank()) return null
        val withoutExt = name.substringBeforeLast('.')
        return normalizeKey(withoutExt).takeIf { it.isNotEmpty() }
    }

    private fun normalizeKey(raw: String): String =
        raw.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
}
