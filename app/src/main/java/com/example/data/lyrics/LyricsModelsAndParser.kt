package com.example.data.lyrics

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import com.example.data.StableList
import com.example.data.toStableList

/**
 * Single timed word or syllable token inside an Enhanced LRC (`ELRC`) or ID3v2 `SYLT` line.
 * [text] preserves exact surrounding spacing so concatenating tokens inside a single
 * `AnnotatedString` preserves native Android BiDi shaping and Arabic/Persian cursive ligatures.
 */
@Keep
@Immutable
data class LyricWord(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long? = null
)

@Keep
@Immutable
data class LyricLine(
    val timestampMs: Long? = null,
    val text: String,
    val endTimestampMs: Long? = null,
    val words: StableList<LyricWord> = StableList(),
    val isBackgroundVocal: Boolean = false,
    val vocalAgent: String? = null
) {
    val startTimeMs: Long?
        get() = timestampMs

    val endTimeMs: Long?
        get() = endTimestampMs

    val isWordSynced: Boolean
        get() = words.isNotEmpty()
}

@Keep
@Immutable
data class TrackLyrics(
    val trackId: String,
    val lines: StableList<LyricLine> = StableList(),
    val isSynced: Boolean = false,
    val isWordSynced: Boolean = false,
    val sourceLabel: String = "",
    val embeddedLanguageTag: String? = null
)

@Keep
@Immutable
sealed interface LyricsUiState {
    @Keep
    @Immutable
    data object Idle : LyricsUiState

    @Keep
    @Immutable
    data class Loading(val trackId: String) : LyricsUiState

    @Keep
    @Immutable
    data class Available(val lyrics: TrackLyrics) : LyricsUiState

    @Keep
    @Immutable
    data class Empty(val trackId: String, val trackTitle: String) : LyricsUiState
}

/**
 * Pure Kotlin parser supporting:
 * 1. Enhanced LRC (`ELRC`) word/syllable-synced lines (`<mm:ss.xxx>`, `<hh:mm:ss.xxx>`, `<>`),
 *    Apple Music / Musixmatch vocal prefixes (`v1:`, `v2:`, `bg:`, `[bg:...]`), and `[offset:+/-ms]`.
 * 2. Standard line-synced LRC including multi-timestamp lines (`[00:12.00][01:05.30]Chorus`).
 * 3. Plain / unsynced embedded lyrics with clean paragraph preservation.
 */
object LyricsParser {

    // Matches [mm:ss], [mm:ss.xx], [mm:ss.xxx], [mm:ss:xx], [hh:mm:ss.xxx]
    private val LINE_TIMESTAMP_REGEX = Regex(
        """\[(?:(\d{1,2}):)?(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]"""
    )

    // Matches <mm:ss>, <mm:ss.xx>, <mm:ss.xxx>, <hh:mm:ss.xxx>
    private val WORD_TIMESTAMP_REGEX = Regex(
        """<(?:(\d{1,2}):)?(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>"""
    )

    // Matches metadata tags like [ti:Title], [ar:Artist], [offset:-500], [re:tool], [ve:1.0]
    private val META_TAG_REGEX = Regex(
        """^\[(ti|ar|al|au|by|offset|re|ve|length|tool|la|id|lr|sign)\s*:\s*(.*?)]\s*$""",
        RegexOption.IGNORE_CASE
    )

    // Matches vocal agent prefixes at start of line body: "v1:", "v2:", "bg:"
    private val LEADING_VOCAL_PREFIX_REGEX = Regex(
        """^\s*(v\d+|bg)\s*:\s*""",
        RegexOption.IGNORE_CASE
    )

    // Matches bracketed background vocal wrapper: "[bg: ...]"
    private val BRACKETED_BG_REGEX = Regex(
        """^\s*\[bg\s*:\s*(.*)]\s*$""",
        RegexOption.IGNORE_CASE
    )

    // Fallback sanitizer for stray empty `<>`, malformed timestamp tags, or leaked inline [bg:...]
    private val EMPTY_OR_MALFORMED_ANGLE_TAG_REGEX = Regex(
        """<\s*(?:\d{0,2}:?\d{0,3}(?::\d{0,2})?(?:[.:]\d{0,4})?)?\s*>"""
    )
    private val INLINE_BG_PREFIX_REGEX = Regex("""\[bg\s*:\s*""", RegexOption.IGNORE_CASE)

    private const val DEFAULT_FINAL_WORD_DURATION_MS = 850L
    private const val MAX_INFERRED_WORD_DURATION_MS = 3_500L
    private const val MIN_WORD_DURATION_MS = 80L
    internal const val MAX_TIMESTAMPS_PER_LINE = 16
    internal const val MAX_TOTAL_WORDS = 20_000

    private data class WordTemplate(
        val text: String,
        val rawStartMs: Long,
        val rawEndMs: Long?
    )

    private data class LineTemplate(
        val rawLineTsMs: Long,
        val rawExplicitEndMs: Long?,
        val text: String,
        val words: List<WordTemplate>,
        val isBackgroundVocal: Boolean,
        val vocalAgent: String?
    )

    fun parse(
        rawText: String,
        trackId: String,
        sourceOrigin: String = "",
        explicitSourceLabel: String? = null
    ): TrackLyrics {
        val cleaned = rawText
            .trimStart('\uFEFF')
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()

        if (cleaned.isEmpty()) {
            return TrackLyrics(
                trackId = trackId,
                lines = StableList(),
                isSynced = false,
                isWordSynced = false,
                sourceLabel = explicitSourceLabel ?: sourceOrigin
            )
        }

        // First pass: extract global [offset:+/-ms] header so it applies even if placed anywhere
        var globalOffsetMs = 0L
        cleaned.lineSequence().forEach { line ->
            val metaMatch = META_TAG_REGEX.matchEntire(line.trim())
            if (metaMatch != null && metaMatch.groupValues[1].equals("offset", ignoreCase = true)) {
                val parsedOffset = metaMatch.groupValues[2].trim().toLongOrNull()
                if (parsedOffset != null) {
                    globalOffsetMs = parsedOffset
                }
            }
        }

        val timedLines = ArrayList<LyricLine>()
        val plainLines = ArrayList<LyricLine>()
        var lastPlainWasBlank = true
        var totalWords = 0

        cleaned.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                // Preserve paragraph breaks in plain lyrics (single empty spacer between verses)
                if (timedLines.isEmpty() && plainLines.isNotEmpty() && !lastPlainWasBlank) {
                    plainLines += LyricLine(timestampMs = null, text = "")
                    lastPlainWasBlank = true
                }
                return@forEach
            }

            if (META_TAG_REGEX.matches(trimmed)) return@forEach

            val lineMatches = LINE_TIMESTAMP_REGEX.findAll(trimmed).toList()
            if (lineMatches.isNotEmpty()) {
                val cappedMatches = if (lineMatches.size > MAX_TIMESTAMPS_PER_LINE) {
                    lineMatches.take(MAX_TIMESTAMPS_PER_LINE)
                } else {
                    lineMatches
                }
                val rawTimestamps = cappedMatches.map { match -> parseTimestampMatch(match) }
                val bodyRaw = LINE_TIMESTAMP_REGEX.replace(trimmed, "").trim()
                if (bodyRaw.isEmpty()) return@forEach

                val firstRawTs = rawTimestamps.first()
                val remainingWordBudget = (MAX_TOTAL_WORDS - totalWords).coerceAtLeast(0)
                val template = parseTimedLineTemplate(
                    bodyRaw = bodyRaw,
                    rawLineTsMs = firstRawTs,
                    maxWords = remainingWordBudget
                ) ?: return@forEach

                for (rawLineTs in rawTimestamps) {
                    val shiftFromFirst = rawLineTs - firstRawTs
                    val includeWords = template.words.isNotEmpty() &&
                        totalWords + template.words.size <= MAX_TOTAL_WORDS
                    val materialized = materializeLine(
                        template = template,
                        rawLineTsMs = rawLineTs,
                        wordShiftMs = shiftFromFirst,
                        globalOffsetMs = globalOffsetMs,
                        includeWords = includeWords
                    )
                    timedLines += materialized
                    if (includeWords) {
                        totalWords += materialized.words.size
                    }
                }
            } else {
                // Plain unsynced line (still sanitize any leaked <...> or v1: prefixes defensively)
                val (agent, isBg, stripped) = extractVocalPrefix(trimmed)
                val sanitized = sanitizeFallbackText(stripped)
                if (sanitized.isNotEmpty()) {
                    plainLines += LyricLine(
                        timestampMs = null,
                        text = sanitized,
                        isBackgroundVocal = isBg,
                        vocalAgent = agent
                    )
                    lastPlainWasBlank = false
                }
            }
        }

        // Trim any trailing blank paragraph separator from plain lyrics
        while (plainLines.isNotEmpty() && plainLines.last().text.isEmpty()) {
            plainLines.removeAt(plainLines.lastIndex)
        }

        if (timedLines.isNotEmpty()) {
            val sorted = timedLines.sortedBy { it.timestampMs ?: 0L }
            val finalized = finalizeLineAndWordEndTimes(sorted)
            val hasWordSync = finalized.any { it.isWordSynced }
            val resolvedLabel = explicitSourceLabel?.takeIf { it.isNotBlank() }
                ?: formatSourceLabel(
                    origin = sourceOrigin,
                    isSynced = true,
                    isWordSynced = hasWordSync
                )
            return TrackLyrics(
                trackId = trackId,
                lines = finalized.toStableList(),
                isSynced = true,
                isWordSynced = hasWordSync,
                sourceLabel = resolvedLabel
            )
        }

        val resolvedLabel = explicitSourceLabel?.takeIf { it.isNotBlank() }
            ?: formatSourceLabel(
                origin = sourceOrigin,
                isSynced = false,
                isWordSynced = false
            )
        return TrackLyrics(
            trackId = trackId,
            lines = plainLines.toStableList(),
            isSynced = false,
            isWordSynced = false,
            sourceLabel = resolvedLabel
        )
    }

    internal fun formatSourceLabel(
        origin: String,
        isSynced: Boolean,
        isWordSynced: Boolean
    ): String {
        val cleanOrigin = origin.trim()
        return when {
            isWordSynced -> if (cleanOrigin.isNotEmpty()) "Word-synced • $cleanOrigin" else "Word-synced"
            isSynced -> if (cleanOrigin.isNotEmpty()) "Synced • $cleanOrigin" else "Synced .lrc"
            cleanOrigin.isNotEmpty() -> cleanOrigin
            else -> "Lyrics"
        }
    }

    private fun parseTimedLineTemplate(
        bodyRaw: String,
        rawLineTsMs: Long,
        maxWords: Int
    ): LineTemplate? {
        val (vocalAgent, isBg, bodyWithoutAgent) = extractVocalPrefix(bodyRaw)
        if (maxWords <= 0) {
            val cleanText = sanitizeFallbackText(bodyWithoutAgent)
            if (cleanText.isEmpty()) return null
            return LineTemplate(
                rawLineTsMs = rawLineTsMs,
                rawExplicitEndMs = null,
                text = cleanText,
                words = emptyList(),
                isBackgroundVocal = isBg,
                vocalAgent = vocalAgent
            )
        }

        val wordMatches = WORD_TIMESTAMP_REGEX.findAll(bodyWithoutAgent)
            .take(maxWords + 1)
            .toList()

        if (wordMatches.isEmpty()) {
            val cleanText = sanitizeFallbackText(bodyWithoutAgent)
            if (cleanText.isEmpty()) return null
            return LineTemplate(
                rawLineTsMs = rawLineTsMs,
                rawExplicitEndMs = null,
                text = cleanText,
                words = emptyList(),
                isBackgroundVocal = isBg,
                vocalAgent = vocalAgent
            )
        }

        val rawWords = ArrayList<WordTemplate>(minOf(wordMatches.size + 1, maxWords))
        var explicitEndRawMs: Long? = null

        // Any text appearing before the very first inline <mm:ss.xxx> tag uses the line's timestamp
        val leadingSegment = cleanWordSegment(bodyWithoutAgent.substring(0, wordMatches.first().range.first))
        if (leadingSegment.isNotBlank() && rawWords.size < maxWords) {
            val firstWordRawTs = parseTimestampMatch(wordMatches.first())
            rawWords += WordTemplate(
                text = leadingSegment.trimStart(),
                rawStartMs = rawLineTsMs,
                rawEndMs = firstWordRawTs.takeIf { it > rawLineTsMs }
            )
        }

        var truncatedAtWordCap = false
        for (i in wordMatches.indices) {
            val currentMatch = wordMatches[i]
            val currentRawStartMs = parseTimestampMatch(currentMatch)
            val segStart = currentMatch.range.last + 1
            val segEnd = if (i + 1 < wordMatches.size) {
                wordMatches[i + 1].range.first
            } else {
                bodyWithoutAgent.length
            }
            val rawSegment = if (segStart <= segEnd) bodyWithoutAgent.substring(segStart, segEnd) else ""
            val cleanedSegment = cleanWordSegment(rawSegment)

            if (cleanedSegment.isEmpty()) {
                // Trailing closing timestamp tag (e.g., "... word<00:08.500>") marks end of previous word/line
                if (i == wordMatches.lastIndex && rawWords.isNotEmpty() && !truncatedAtWordCap) {
                    explicitEndRawMs = currentRawStartMs
                    val prev = rawWords.last()
                    rawWords[rawWords.lastIndex] = prev.copy(
                        rawEndMs = currentRawStartMs.coerceAtLeast(prev.rawStartMs + MIN_WORD_DURATION_MS)
                    )
                }
                continue
            }

            if (rawWords.size >= maxWords) {
                truncatedAtWordCap = true
                break
            }

            // Preserve intra-line whitespace for Arabic/Latin spacing, trimming only outer edges of the line
            var tokenText = cleanedSegment
            if (rawWords.isEmpty()) {
                tokenText = tokenText.trimStart()
            }
            if (i == wordMatches.lastIndex) {
                tokenText = tokenText.trimEnd()
            }
            if (tokenText.isEmpty()) continue

            rawWords += WordTemplate(
                text = tokenText,
                rawStartMs = currentRawStartMs,
                rawEndMs = null
            )
        }

        // Trim any trailing whitespace from the final token
        if (rawWords.isNotEmpty()) {
            val last = rawWords.last()
            val trimmedLast = last.text.trimEnd()
            if (trimmedLast.isEmpty()) {
                rawWords.removeAt(rawWords.lastIndex)
            } else if (trimmedLast != last.text) {
                rawWords[rawWords.lastIndex] = last.copy(text = trimmedLast)
            }
        }

        if (rawWords.isEmpty()) {
            val fallback = sanitizeFallbackText(bodyWithoutAgent)
            if (fallback.isEmpty()) return null
            return LineTemplate(
                rawLineTsMs = rawLineTsMs,
                rawExplicitEndMs = null,
                text = fallback,
                words = emptyList(),
                isBackgroundVocal = isBg,
                vocalAgent = vocalAgent
            )
        }

        // Fill word end times from the next word's start time when not explicitly set
        for (i in 0 until rawWords.lastIndex) {
            val current = rawWords[i]
            val next = rawWords[i + 1]
            if (current.rawEndMs == null) {
                rawWords[i] = current.copy(
                    rawEndMs = next.rawStartMs.coerceAtLeast(current.rawStartMs + MIN_WORD_DURATION_MS)
                )
            }
        }

        val joinedText = if (truncatedAtWordCap) {
            sanitizeFallbackText(bodyWithoutAgent)
        } else {
            rawWords.joinToString(separator = "") { it.text }.trim()
        }
        if (joinedText.isEmpty()) return null

        return LineTemplate(
            rawLineTsMs = rawLineTsMs,
            rawExplicitEndMs = explicitEndRawMs,
            text = joinedText,
            words = rawWords,
            isBackgroundVocal = isBg,
            vocalAgent = vocalAgent
        )
    }

    private fun materializeLine(
        template: LineTemplate,
        rawLineTsMs: Long,
        wordShiftMs: Long,
        globalOffsetMs: Long,
        includeWords: Boolean
    ): LyricLine {
        val adjustedLineTs = applyOffset(rawLineTsMs, globalOffsetMs)
        if (!includeWords || template.words.isEmpty()) {
            return LyricLine(
                timestampMs = adjustedLineTs,
                text = template.text,
                isBackgroundVocal = template.isBackgroundVocal,
                vocalAgent = template.vocalAgent
            )
        }

        val shiftedWords = ArrayList<LyricWord>(template.words.size)
        for (word in template.words) {
            val startMs = applyOffset(word.rawStartMs + wordShiftMs, globalOffsetMs)
            val endMs = word.rawEndMs?.let { rawEnd ->
                applyOffset(rawEnd + wordShiftMs, globalOffsetMs)
            }
            shiftedWords += LyricWord(
                text = word.text,
                startTimeMs = startMs,
                endTimeMs = endMs
            )
        }
        val adjustedExplicitEnd = template.rawExplicitEndMs?.let { rawEnd ->
            applyOffset(rawEnd + wordShiftMs, globalOffsetMs)
        }
        val effectiveLineTs = minOf(adjustedLineTs, shiftedWords.first().startTimeMs)
        return LyricLine(
            timestampMs = effectiveLineTs,
            endTimestampMs = adjustedExplicitEnd,
            text = template.text,
            words = shiftedWords.toStableList(),
            isBackgroundVocal = template.isBackgroundVocal,
            vocalAgent = template.vocalAgent
        )
    }

    private fun finalizeLineAndWordEndTimes(sortedLines: List<LyricLine>): List<LyricLine> {
        return sortedLines.mapIndexed { idx, line ->
            val nextLineStart = sortedLines.getOrNull(idx + 1)?.timestampMs
            val explicitEnd = line.endTimestampMs?.takeIf { it > 0L && it >= (line.timestampMs ?: 0L) }
            val resolvedLineEnd = explicitEnd ?: nextLineStart ?: Long.MAX_VALUE

            if (line.words.isEmpty()) {
                line.copy(endTimestampMs = resolvedLineEnd)
            } else {
                val lastWord = line.words.last()
                val explicitLastWordEnd = lastWord.endTimeMs?.takeIf { it > lastWord.startTimeMs }
                val resolvedLastWordEnd = explicitLastWordEnd ?: run {
                    val inferred = if (nextLineStart != null && nextLineStart > lastWord.startTimeMs) {
                        minOf(nextLineStart, lastWord.startTimeMs + MAX_INFERRED_WORD_DURATION_MS)
                    } else {
                        lastWord.startTimeMs + DEFAULT_FINAL_WORD_DURATION_MS
                    }
                    inferred.coerceAtLeast(lastWord.startTimeMs + MIN_WORD_DURATION_MS)
                }

                val updatedWords = if (resolvedLastWordEnd != lastWord.endTimeMs) {
                    val mutable = line.words.toMutableList()
                    mutable[mutable.lastIndex] = lastWord.copy(endTimeMs = resolvedLastWordEnd)
                    mutable.toStableList()
                } else {
                    line.words
                }

                val finalLineEnd = when {
                    explicitEnd != null -> maxOf(explicitEnd, resolvedLastWordEnd)
                    nextLineStart != null -> maxOf(nextLineStart, resolvedLastWordEnd)
                    else -> Long.MAX_VALUE
                }

                line.copy(
                    endTimestampMs = finalLineEnd,
                    words = updatedWords
                )
            }
        }
    }

    private fun extractVocalPrefix(input: String): Triple<String?, Boolean, String> {
        val trimmed = input.trim()
        val bracketBg = BRACKETED_BG_REGEX.matchEntire(trimmed)
        if (bracketBg != null) {
            return Triple("bg", true, bracketBg.groupValues[1].trim())
        }
        val prefixMatch = LEADING_VOCAL_PREFIX_REGEX.find(trimmed)
        if (prefixMatch != null) {
            val agent = prefixMatch.groupValues[1].lowercase()
            val remainder = trimmed.substring(prefixMatch.range.last + 1)
            return Triple(agent, agent == "bg", remainder)
        }
        return Triple(null, false, trimmed)
    }

    private fun cleanWordSegment(segment: String): String {
        var cleaned = segment.replace("<>", "")
        cleaned = EMPTY_OR_MALFORMED_ANGLE_TAG_REGEX.replace(cleaned, "")
        // Handle stray inline [bg:...] wrappers cleanly without destroying text inside
        if (INLINE_BG_PREFIX_REGEX.containsMatchIn(cleaned)) {
            cleaned = INLINE_BG_PREFIX_REGEX.replace(cleaned, "")
            cleaned = cleaned.replace("]", "")
        }
        return cleaned
    }

    private fun sanitizeFallbackText(input: String): String {
        var text = WORD_TIMESTAMP_REGEX.replace(input, "")
        text = text.replace("<>", "")
        text = EMPTY_OR_MALFORMED_ANGLE_TAG_REGEX.replace(text, "")
        if (INLINE_BG_PREFIX_REGEX.containsMatchIn(text)) {
            text = INLINE_BG_PREFIX_REGEX.replace(text, "").replace("]", "")
        }
        text = LEADING_VOCAL_PREFIX_REGEX.replace(text, "")
        return text.trim()
    }

    private fun parseTimestampMatch(match: MatchResult): Long {
        val hours = match.groupValues[1].toLongOrNull() ?: 0L
        val minutes = match.groupValues[2].toLongOrNull() ?: 0L
        val seconds = match.groupValues[3].toLongOrNull() ?: 0L
        val fracRaw = match.groupValues.getOrNull(4).orEmpty()
        val ms = when (fracRaw.length) {
            1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
            2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
            3 -> fracRaw.toLongOrNull() ?: 0L
            else -> 0L
        }
        return hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + ms
    }

    internal const val MAX_LRC_OFFSET_MS = 600_000L

    internal fun applyOffset(rawTimestampMs: Long, offsetMs: Long): Long {
        val safeRaw = rawTimestampMs.coerceAtLeast(0L)
        val safeOffset = offsetMs.coerceIn(-MAX_LRC_OFFSET_MS, MAX_LRC_OFFSET_MS)
        val shifted = if (safeOffset > 0L && safeRaw > Long.MAX_VALUE - safeOffset) {
            Long.MAX_VALUE
        } else {
            safeRaw + safeOffset
        }
        return shifted.coerceAtLeast(0L)
    }
}
