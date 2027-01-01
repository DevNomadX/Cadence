package com.example.data.intelligence

import com.example.data.Track
import com.example.data.db.TrackFeedbackDao
import com.example.data.db.TrackFeedbackEntity
import com.example.data.language.SongLanguageDetector
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** Domain representation of durable user recommendation feedback (e.g. "Less like this"). */
data class TrackFeedbackRecord(
    val trackId: String,
    val kind: String = TrackFeedbackDao.KIND_LESS_LIKE_THIS,
    val createdAtMs: Long
) {
    fun toEntity(): TrackFeedbackEntity = TrackFeedbackEntity(
        trackId = trackId,
        kind = kind,
        createdAtMs = createdAtMs
    )

    companion object {
        fun fromEntity(entity: TrackFeedbackEntity): TrackFeedbackRecord = TrackFeedbackRecord(
            trackId = entity.trackId,
            kind = entity.kind,
            createdAtMs = entity.createdAtMs
        )
    }
}

/**
 * Computes exponentially decaying suppression weights for "Less like this" feedback.
 * A fresh action strongly suppresses the track (weight ~1.0) and mildly suppresses the same
 * artist/genre so mixes respond immediately, then fades smoothly with a 30-day half-life.
 */
object TrackFeedbackDecay {
    const val HALF_LIFE_DAYS: Double = 30.0
    const val DIRECT_SUPPRESSION_THRESHOLD: Float = 0.25f
    private const val ONE_DAY_MS: Double = 86_400_000.0
    private val LN2: Double = ln(2.0)

    fun decayWeight(createdAtMs: Long, nowMs: Long): Float {
        val ageDays = ((nowMs - createdAtMs).coerceAtLeast(0L)).toDouble() / ONE_DAY_MS
        return exp(-LN2 * ageDays / HALF_LIFE_DAYS).toFloat().coerceIn(0f, 1f)
    }

    /** Returns map of trackId -> current decayed direct penalty weight (`0f..1f`). */
    fun buildDirectPenaltyMap(
        feedback: List<TrackFeedbackRecord>,
        nowMs: Long
    ): Map<String, Float> {
        if (feedback.isEmpty()) return emptyMap()
        val out = HashMap<String, Float>(feedback.size * 2)
        for (item in feedback) {
            if (item.kind != TrackFeedbackDao.KIND_LESS_LIKE_THIS) continue
            val w = decayWeight(item.createdAtMs, nowMs)
            if (w >= 0.01f) {
                val prev = out[item.trackId] ?: 0f
                if (w > prev) out[item.trackId] = w
            }
        }
        return out
    }

    /** Returns true when a track should be hidden immediately from active recommendation mixes. */
    fun isActivelySuppressed(trackId: String, directPenaltyMap: Map<String, Float>): Boolean =
        (directPenaltyMap[trackId] ?: 0f) >= DIRECT_SUPPRESSION_THRESHOLD

    /**
     * Computes a combined fading penalty (`0f..1f`) for [candidate]: strong for the flagged track
     * itself, mild for tracks sharing the flagged track's artist or genre.
     */
    fun softPenaltyForTrack(
        candidate: Track,
        directPenaltyMap: Map<String, Float>,
        tracksById: Map<String, Track>
    ): Float {
        if (directPenaltyMap.isEmpty()) return 0f
        var penalty = directPenaltyMap[candidate.id] ?: 0f
        val candArtist = normalizedArtist(candidate.artist)
        val candGenre = normalizedGenre(candidate.genre)

        for ((flaggedId, weight) in directPenaltyMap) {
            if (flaggedId == candidate.id) continue
            val flagged = tracksById[flaggedId] ?: continue
            if (candArtist.isNotEmpty() && candArtist == normalizedArtist(flagged.artist)) {
                penalty = maxOf(penalty, weight * 0.28f)
            } else if (candGenre.isNotEmpty() && candGenre == normalizedGenre(flagged.genre)) {
                penalty = maxOf(penalty, weight * 0.10f)
            }
        }
        return penalty.coerceIn(0f, 1f)
    }

    /**
     * Builds a trackId -> soft feedback penalty (`0f..1f`) map for [tracks], including mild
     * artist/genre penalties derived from flagged tracks in [directPenaltyMap].
     */
    fun buildSoftPenaltyMap(
        tracks: List<Track>,
        directPenaltyMap: Map<String, Float>
    ): Map<String, Float> {
        if (directPenaltyMap.isEmpty() || tracks.isEmpty()) return emptyMap()
        val tracksById = tracks.associateBy { it.id }
        val out = HashMap<String, Float>(tracks.size)
        for (track in tracks) {
            val penalty = softPenaltyForTrack(track, directPenaltyMap, tracksById)
            if (penalty >= 0.01f) {
                out[track.id] = penalty
            }
        }
        return out
    }

    /** Removes tracks that are actively suppressed by [directPenaltyMap]. */
    fun filterUnsuppressed(
        tracks: List<Track>,
        directPenaltyMap: Map<String, Float>
    ): List<Track> =
        if (directPenaltyMap.isEmpty()) tracks
        else tracks.filterNot { isActivelySuppressed(it.id, directPenaltyMap) }
}

/** Result of comparing two tempos while accounting for half-time and double-time equivalence. */
data class TempoMatch(
    val similarity: Float,
    val isHalfOrDouble: Boolean,
    val effectiveDeltaBpm: Int
) {
    companion object {
        val UNKNOWN = TempoMatch(similarity = 0f, isHalfOrDouble = false, effectiveDeltaBpm = -1)
    }
}

object TempoSimilarity {
    private const val SIGMA_BPM = 18.0

    fun compare(bpmA: Int, bpmB: Int): TempoMatch {
        if (bpmA <= 0 || bpmB <= 0) return TempoMatch.UNKNOWN
        val directDelta = abs(bpmA - bpmB)
        val doubleADelta = abs(bpmA * 2 - bpmB)
        val doubleBDelta = abs(bpmA - bpmB * 2)
        val halfDoubleDelta = minOf(doubleADelta, doubleBDelta)

        val directSim = exp(-(directDelta / SIGMA_BPM) * (directDelta / SIGMA_BPM)).toFloat()
        val harmonicSim = (0.88 * exp(-(halfDoubleDelta / SIGMA_BPM) * (halfDoubleDelta / SIGMA_BPM))).toFloat()

        return if (harmonicSim > directSim && halfDoubleDelta < directDelta) {
            TempoMatch(
                similarity = harmonicSim.coerceIn(0f, 1f),
                isHalfOrDouble = true,
                effectiveDeltaBpm = halfDoubleDelta
            )
        } else {
            TempoMatch(
                similarity = directSim.coerceIn(0f, 1f),
                isHalfOrDouble = false,
                effectiveDeltaBpm = directDelta
            )
        }
    }
}

/** Tracks completed within the same listening session (<= 30 min gap between completions). */
object SessionCoCompletionAnalyzer {
    const val SESSION_GAP_MS: Long = 30L * 60L * 1_000L

    /**
     * Returns raw co-completion counts between [seedTrackId] and every other track completed
     * in the same listening session.
     */
    fun computeCoCompletionCounts(
        seedTrackId: String,
        playEvents: List<PlayEventRecord>,
        sessionGapMs: Long = SESSION_GAP_MS
    ): Map<String, Int> {
        if (seedTrackId.isBlank() || playEvents.isEmpty()) return emptyMap()
        val completed = playEvents
            .asSequence()
            .filter { it.outcome == PlayEventRecord.OUTCOME_COMPLETED && it.trackId.isNotBlank() }
            .sortedBy { it.startedAt }
            .toList()
        if (completed.size < 2) return emptyMap()

        val counts = HashMap<String, Int>()
        var sessionStartIdx = 0
        while (sessionStartIdx < completed.size) {
            var sessionEndIdx = sessionStartIdx
            while (sessionEndIdx + 1 < completed.size) {
                val prevEnd = completed[sessionEndIdx].startedAt + completed[sessionEndIdx].heardMs.coerceAtLeast(0L)
                val nextStart = completed[sessionEndIdx + 1].startedAt
                if (nextStart - prevEnd <= sessionGapMs) {
                    sessionEndIdx++
                } else {
                    break
                }
            }
            val sessionIds = HashSet<String>(sessionEndIdx - sessionStartIdx + 1)
            for (i in sessionStartIdx..sessionEndIdx) {
                sessionIds += completed[i].trackId
            }
            if (seedTrackId in sessionIds && sessionIds.size > 1) {
                for (otherId in sessionIds) {
                    if (otherId != seedTrackId) {
                        counts[otherId] = (counts[otherId] ?: 0) + 1
                    }
                }
            }
            sessionStartIdx = sessionEndIdx + 1
        }
        return counts
    }
}

/**
 * Orders a list of tracks so tempo and energy change smoothly while keeping same-artist spacing.
 * Always returns an exact permutation of [tracks] (zero drops, zero duplicates).
 */
object MixFlowSequencer {
    fun orderSmoothly(
        tracks: List<Track>,
        anchorTrack: Track? = null,
        preferArtistSpacing: Boolean = true
    ): List<Track> {
        if (tracks.size <= 2) return tracks

        val remaining = ArrayList(tracks)
        val ordered = ArrayList<Track>(tracks.size)
        var current = if (anchorTrack != null) {
            // Pick the best opener relative to the seed anchor (avoiding same artist if possible)
            val bestIdx = findBestNextIndex(
                prev = anchorTrack,
                prevPrevArtist = normalizedArtist(anchorTrack.artist),
                remaining = remaining,
                preferArtistSpacing = preferArtistSpacing
            )
            remaining.removeAt(bestIdx)
        } else {
            // Start from the track nearest the group's median energy/tempo so flow progresses cleanly
            val startIdx = findSmoothStartIndex(remaining)
            remaining.removeAt(startIdx)
        }
        ordered += current

        var prevArtist = ""
        while (remaining.isNotEmpty()) {
            val nextIdx = findBestNextIndex(
                prev = current,
                prevPrevArtist = prevArtist,
                remaining = remaining,
                preferArtistSpacing = preferArtistSpacing
            )
            prevArtist = normalizedArtist(current.artist)
            current = remaining.removeAt(nextIdx)
            ordered += current
        }
        return ordered
    }

    private fun findSmoothStartIndex(tracks: List<Track>): Int {
        val energies = tracks.map { energyProxy(it) }.sorted()
        val median = energies[energies.size / 2]
        var bestIdx = 0
        var bestDelta = Float.MAX_VALUE
        for (i in tracks.indices) {
            val delta = abs(energyProxy(tracks[i]) - median)
            if (delta < bestDelta) {
                bestDelta = delta
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun findBestNextIndex(
        prev: Track,
        prevPrevArtist: String,
        remaining: List<Track>,
        preferArtistSpacing: Boolean
    ): Int {
        val prevArtist = normalizedArtist(prev.artist)
        var bestIdx = 0
        var bestCost = Float.MAX_VALUE
        for (i in remaining.indices) {
            val cand = remaining[i]
            var cost = transitionCost(prev, cand)
            if (preferArtistSpacing) {
                val candArtist = normalizedArtist(cand.artist)
                if (candArtist.isNotEmpty()) {
                    if (candArtist == prevArtist) cost += 2.5f
                    else if (candArtist == prevPrevArtist) cost += 0.9f
                }
            }
            if (cost < bestCost) {
                bestCost = cost
                bestIdx = i
            }
        }
        return bestIdx
    }

    /** Lower cost = smoother transition between [a] and [b]. */
    fun transitionCost(a: Track, b: Track): Float {
        var cost = 0f
        var signals = 0

        val tempo = TempoSimilarity.compare(a.resolvedBpm, b.resolvedBpm)
        if (tempo.effectiveDeltaBpm >= 0) {
            cost += (1f - tempo.similarity) * 1.1f
            signals++
        }

        if (a.hasMeasuredLoudness && b.hasMeasuredLoudness) {
            cost += abs(a.loudness - b.loudness) * 1.0f
            signals++
        }

        if (a.hasMeasuredBrightness && b.hasMeasuredBrightness) {
            cost += abs(a.brightness - b.brightness) * 0.65f
            signals++
        }

        val energyDelta = abs(energyProxy(a) - energyProxy(b))
        cost += energyDelta * 0.7f
        signals++

        return cost / signals.coerceAtLeast(1)
    }

    /** Computes a bounded `0f..1f` energy proxy combining available tempo and measured loudness. */
    fun energyProxy(track: Track): Float {
        val bpmNorm = if (track.resolvedBpm > 0) {
            ((track.resolvedBpm - 60f) / 110f).coerceIn(0f, 1f)
        } else {
            -1f
        }
        val loud = if (track.hasMeasuredLoudness) track.loudness else -1f
        return when {
            bpmNorm >= 0f && loud >= 0f -> 0.55f * bpmNorm + 0.45f * loud
            bpmNorm >= 0f -> bpmNorm
            loud >= 0f -> loud
            else -> 0.5f
        }
    }
}

/**
 * Generates short, strictly truthful "Why this song?" recommendation explanations.
 * Never claims BPM if unknown, never claims loudness/brightness if unmeasured, and never claims
 * session co-plays unless backed by real `play_events`.
 */
object RecommendationReasonBuilder {
    fun buildReason(
        track: Track,
        seedTrack: Track? = null,
        coCompletionCount: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        if (seedTrack != null) {
            if (coCompletionCount >= 2) return "Often played together"
            if (coCompletionCount == 1) return "Played in same session"

            val seedArtist = normalizedArtist(seedTrack.artist)
            val trackArtist = normalizedArtist(track.artist)
            if (seedArtist.isNotEmpty() && seedArtist == trackArtist) return "Same artist"

            val seedGenre = normalizedGenre(seedTrack.genre)
            val trackGenre = normalizedGenre(track.genre)
            if (seedGenre.isNotEmpty() && seedGenre == trackGenre) {
                return "${track.genre.trim()} match"
            }

            val seedLang = concreteLanguage(seedTrack.language)
            val trackLang = concreteLanguage(track.language)
            if (seedLang != null && trackLang != null && seedLang.equals(trackLang, ignoreCase = true)) {
                return "Same language · $trackLang"
            }

            val tempo = TempoSimilarity.compare(seedTrack.resolvedBpm, track.resolvedBpm)
            if (tempo.effectiveDeltaBpm in 0..12) {
                return if (tempo.isHalfOrDouble) {
                    "Half/double tempo · ${track.resolvedBpm} BPM"
                } else {
                    "Similar tempo · ${track.resolvedBpm} BPM"
                }
            }

            if (seedTrack.hasMeasuredLoudness && track.hasMeasuredLoudness &&
                abs(seedTrack.loudness - track.loudness) <= 0.14f
            ) {
                return if (seedTrack.hasMeasuredBrightness && track.hasMeasuredBrightness &&
                    abs(seedTrack.brightness - track.brightness) <= 0.16f
                ) {
                    "Similar loudness & tone"
                } else {
                    "Similar loudness"
                }
            }

            if (seedTrack.hasMeasuredBrightness && track.hasMeasuredBrightness &&
                abs(seedTrack.brightness - track.brightness) <= 0.15f
            ) {
                return "Similar brightness"
            }
        }

        val oneDayMs = RecommendationCore.ONE_DAY_MS
        val ageMs = if (track.lastPlayedAt > 0L) (nowMs - track.lastPlayedAt).coerceAtLeast(0L) else -1L
        return when {
            ageMs >= 21L * oneDayMs && (track.isFavorite || track.completedPlayCount >= 2) -> "Forgotten gem"
            track.completedPlayCount >= 2 -> "${track.completedPlayCount} full listens"
            track.isFavorite && track.resolvedBpm > 0 -> "Favorite · ${track.resolvedBpm} BPM"
            track.isFavorite -> "Saved favorite"
            track.playCount == 0 -> if (track.isHiFi) "Unplayed · Hi-Fi" else "Unplayed gem"
            track.genre.isNotBlank() && !track.genre.equals("Audio", ignoreCase = true) -> track.genre.trim()
            track.resolvedBpm > 0 -> "${track.resolvedBpm} BPM"
            else -> track.album.takeIf { it.isNotBlank() && !it.equals("Unknown Album", ignoreCase = true) }
                ?: "Library pick"
        }
    }
}

data class SongRadioResult(
    val seedTrack: Track,
    val tracks: List<Track>,
    val reasonsByTrackId: Map<String, String>
)

/**
 * Builds an offline Song Radio queue from any seed track using:
 * - Tempo similarity (handling half/double tempo)
 * - Measured loudness similarity (when both tracks are analyzed)
 * - Measured brightness similarity (when both tracks are analyzed)
 * - Genre & mood overlap
 * - Artist affinity (balanced by spacing in [MixFlowSequencer])
 * - Concrete language match
 * - Real same-session co-completions from `play_events`
 * - Fading "Less like this" penalties (30-day half-life)
 */
/**
 * Shared similarity scorer used by both [SongRadioBuilder] and Discover's "Similar Vibe"
 * section so tempo (including half/double), measured loudness/brightness, genre/mood overlap,
 * artist, language, same-session co-completions, and feedback penalties stay aligned.
 */
internal object TrackSimilarityScorer {
    fun score(
        seedTrack: Track,
        candidate: Track,
        seedArtist: String = normalizedArtist(seedTrack.artist),
        seedGenre: String = normalizedGenre(seedTrack.genre),
        seedLang: String? = concreteLanguage(seedTrack.language),
        seedMoods: Set<SmartMoodTag> = seedTrack.resolvedMoodTags().filter { it != SmartMoodTag.LOSSLESS_HIFI }.toSet(),
        coCompletionCount: Int = 0,
        feedbackPenalty: Float = 0f,
        moodVectorSimilarity: Float? = null
    ): Float {
        var weightedScore = 0f
        var maxPossibleWeight = 0f

        // Tempo (with half/double handling)
        val tempo = TempoSimilarity.compare(seedTrack.resolvedBpm, candidate.resolvedBpm)
        if (tempo.effectiveDeltaBpm >= 0) {
            weightedScore += tempo.similarity * 0.28f
            maxPossibleWeight += 0.28f
        }

        // Loudness (only when both tracks are measured)
        if (seedTrack.hasMeasuredLoudness && candidate.hasMeasuredLoudness) {
            val sim = (1f - abs(seedTrack.loudness - candidate.loudness)).coerceIn(0f, 1f)
            weightedScore += sim * 0.16f
            maxPossibleWeight += 0.16f
        }

        // Brightness (only when both tracks are measured)
        if (seedTrack.hasMeasuredBrightness && candidate.hasMeasuredBrightness) {
            val sim = (1f - abs(seedTrack.brightness - candidate.brightness)).coerceIn(0f, 1f)
            weightedScore += sim * 0.14f
            maxPossibleWeight += 0.14f
        }

        // Genre & mood tags
        val candGenre = normalizedGenre(candidate.genre)
        if (seedGenre.isNotEmpty() || candGenre.isNotEmpty()) {
            val genreSim = if (seedGenre.isNotEmpty() && seedGenre == candGenre) 1f else 0f
            weightedScore += genreSim * 0.18f
            maxPossibleWeight += 0.18f
        }
        if (seedMoods.isNotEmpty()) {
            val candMoods = candidate.resolvedMoodTags().filter { it != SmartMoodTag.LOSSLESS_HIFI }.toSet()
            if (candMoods.isNotEmpty()) {
                val overlap = seedMoods.intersect(candMoods).size.toFloat() /
                    seedMoods.union(candMoods).size.toFloat()
                weightedScore += overlap * 0.08f
                maxPossibleWeight += 0.08f
            }
        }

        // Optional cosine mood vector similarity (used by Discover Continue the Vibe)
        if (moodVectorSimilarity != null && moodVectorSimilarity.isFinite()) {
            weightedScore += moodVectorSimilarity.coerceIn(0f, 1f) * 0.18f
            maxPossibleWeight += 0.18f
        }

        // Artist
        val candArtist = normalizedArtist(candidate.artist)
        if (seedArtist.isNotEmpty() && candArtist.isNotEmpty()) {
            if (seedArtist == candArtist) weightedScore += 0.16f
            maxPossibleWeight += 0.16f
        }

        // Language
        val candLang = concreteLanguage(candidate.language)
        if (seedLang != null && candLang != null) {
            if (seedLang.equals(candLang, ignoreCase = true)) weightedScore += 0.12f
            maxPossibleWeight += 0.12f
        }

        val baseNormalized = if (maxPossibleWeight > 0f) weightedScore / maxPossibleWeight else 0f

        // Session co-completions strictly boost tracks completed in the same session as seed
        val coBoost = if (coCompletionCount > 0) {
            (ln(1.0 + coCompletionCount.toDouble()) / ln(4.0)).toFloat().coerceIn(0f, 1f) * 0.28f
        } else {
            0f
        }

        return baseNormalized + coBoost - feedbackPenalty.coerceIn(0f, 1f) * 0.65f
    }
}

object SongRadioBuilder {
    const val DEFAULT_MAX_RADIO_TRACKS: Int = 25

    fun buildRadio(
        seedTrack: Track,
        libraryTracks: List<Track>,
        playEvents: List<PlayEventRecord> = emptyList(),
        feedback: List<TrackFeedbackRecord> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        maxTracks: Int = DEFAULT_MAX_RADIO_TRACKS
    ): SongRadioResult {
        val cleanLib = libraryTracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        val tracksById = cleanLib.associateBy { it.id }
        val coCounts = SessionCoCompletionAnalyzer.computeCoCompletionCounts(seedTrack.id, playEvents)
        val directPenalties = TrackFeedbackDecay.buildDirectPenaltyMap(feedback, nowMs)

        val seedArtist = normalizedArtist(seedTrack.artist)
        val seedGenre = normalizedGenre(seedTrack.genre)
        val seedLang = concreteLanguage(seedTrack.language)
        val seedMoods = seedTrack.resolvedMoodTags().filter { it != SmartMoodTag.LOSSLESS_HIFI }.toSet()

        val scored = cleanLib
            .asSequence()
            .filter { it.id != seedTrack.id }
            .filterNot { TrackFeedbackDecay.isActivelySuppressed(it.id, directPenalties) }
            .map { cand ->
                val feedbackPenalty = TrackFeedbackDecay.softPenaltyForTrack(cand, directPenalties, tracksById)
                val finalScore = TrackSimilarityScorer.score(
                    seedTrack = seedTrack,
                    candidate = cand,
                    seedArtist = seedArtist,
                    seedGenre = seedGenre,
                    seedLang = seedLang,
                    seedMoods = seedMoods,
                    coCompletionCount = coCounts[cand.id] ?: 0,
                    feedbackPenalty = feedbackPenalty
                )
                cand to finalScore
            }
            .sortedWith(compareByDescending<Pair<Track, Float>> { it.second }.thenBy { it.first.id })
            .take(maxTracks.coerceAtLeast(1))
            .map { it.first }
            .toList()

        val smoothlyOrdered = MixFlowSequencer.orderSmoothly(
            tracks = scored,
            anchorTrack = seedTrack,
            preferArtistSpacing = true
        )

        val reasons = smoothlyOrdered.associate { track ->
            track.id to RecommendationReasonBuilder.buildReason(
                track = track,
                seedTrack = seedTrack,
                coCompletionCount = coCounts[track.id] ?: 0,
                nowMs = nowMs
            )
        }

        return SongRadioResult(
            seedTrack = seedTrack,
            tracks = smoothlyOrdered,
            reasonsByTrackId = reasons
        )
    }
}

private fun normalizedArtist(raw: String): String {
    val clean = raw.trim().lowercase(Locale.ROOT)
    return if (clean.isEmpty() || clean == "unknown artist" || clean == "<unknown>") "" else clean
}

private fun normalizedGenre(raw: String): String {
    val clean = raw.trim().lowercase(Locale.ROOT)
    return if (clean.isEmpty() || clean == "audio" || clean == "unknown" || clean == "<unknown>") "" else clean
}

private fun concreteLanguage(raw: String?): String? =
    raw?.trim()?.takeIf {
        SongLanguageDetector.isConcreteLanguage(it) &&
            !it.equals(SongLanguageDetector.LANGUAGE_INSTRUMENTAL, ignoreCase = true)
    }
