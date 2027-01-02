package com.example.data.intelligence

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import com.example.data.StableList
import com.example.data.StableMap
import com.example.data.Track
import com.example.data.language.SongLanguageDetector
import com.example.data.toStableList
import com.example.data.toStableMap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Explicit time-of-day category buckets used by [RecommendationCore] for deterministic
 * contextual weighting.
 */
@Keep
enum class TimeOfDayCategory {
    MORNING,    // 05:00 - 11:59
    AFTERNOON,  // 12:00 - 16:59
    EVENING,    // 17:00 - 20:59
    LATE_NIGHT; // 21:00 - 04:59

    companion object {
        fun fromHour(hourOfDay: Int): TimeOfDayCategory {
            val h = ((hourOfDay % 24) + 24) % 24
            return when (h) {
                in 5..11 -> MORNING
                in 12..16 -> AFTERNOON
                in 17..20 -> EVENING
                else -> LATE_NIGHT
            }
        }
    }
}

/**
 * Primitive Structure-of-Arrays (SoA) feature matrix for zero-boxing, low-GC inference on
 * constrained RAM devices. Every parallel array has identical length [size].
 */
@Keep
class TrackFeatureMatrix(
    val trackIds: Array<String>,
    val playCounts: IntArray,
    val completedPlayCounts: IntArray,
    val skipCounts: IntArray,
    val lastPlayedAtMs: LongArray,
    val durationMs: LongArray,
    val favoriteFlags: IntArray,
    val categoryBitmasks: IntArray,
    val bpmValues: IntArray = IntArray(trackIds.size) { 0 },
    val artistHashes: IntArray = IntArray(trackIds.size) { it },
    val languageHashes: IntArray = IntArray(trackIds.size) { 0 }
) {
    val size: Int get() = trackIds.size

    init {
        val n = trackIds.size
        require(playCounts.size == n) { "playCounts size mismatch: ${playCounts.size} != $n" }
        require(completedPlayCounts.size == n) { "completedPlayCounts size mismatch: ${completedPlayCounts.size} != $n" }
        require(skipCounts.size == n) { "skipCounts size mismatch: ${skipCounts.size} != $n" }
        require(lastPlayedAtMs.size == n) { "lastPlayedAtMs size mismatch: ${lastPlayedAtMs.size} != $n" }
        require(durationMs.size == n) { "durationMs size mismatch: ${durationMs.size} != $n" }
        require(favoriteFlags.size == n) { "favoriteFlags size mismatch: ${favoriteFlags.size} != $n" }
        require(categoryBitmasks.size == n) { "categoryBitmasks size mismatch: ${categoryBitmasks.size} != $n" }
        require(bpmValues.size == n) { "bpmValues size mismatch: ${bpmValues.size} != $n" }
        require(artistHashes.size == n) { "artistHashes size mismatch: ${artistHashes.size} != $n" }
        require(languageHashes.size == n) { "languageHashes size mismatch: ${languageHashes.size} != $n" }
    }

    companion object {
        const val CATEGORY_CALM_NOCTURNAL: Int = 1 shl 0
        const val CATEGORY_ACOUSTIC_FOCUS: Int = 1 shl 1
        const val CATEGORY_WARM_SOULFUL: Int = 1 shl 2
        const val CATEGORY_UPBEAT_ENERGETIC: Int = 1 shl 3

        /**
         * Packs a list of domain [Track] items into a deduplicated primitive [TrackFeatureMatrix],
         * discarding blank IDs and duplicate entries deterministically.
         */
        fun fromTracks(tracks: List<Track>): TrackFeatureMatrix {
            if (tracks.isEmpty()) {
                return TrackFeatureMatrix(
                    trackIds = emptyArray(),
                    playCounts = IntArray(0),
                    completedPlayCounts = IntArray(0),
                    skipCounts = IntArray(0),
                    lastPlayedAtMs = LongArray(0),
                    durationMs = LongArray(0),
                    favoriteFlags = IntArray(0),
                    categoryBitmasks = IntArray(0),
                    bpmValues = IntArray(0),
                    artistHashes = IntArray(0),
                    languageHashes = IntArray(0)
                )
            }

            val deduped = ArrayList<Track>(tracks.size)
            val seenIds = HashSet<String>(tracks.size * 2)
            for (i in tracks.indices) {
                val t = tracks[i]
                val cleanId = t.id.trim()
                if (cleanId.isNotEmpty() && seenIds.add(cleanId)) {
                    deduped.add(t)
                }
            }

            val n = deduped.size
            val ids = Array(n) { "" }
            val plays = IntArray(n)
            val completed = IntArray(n)
            val skips = IntArray(n)
            val lastPlayed = LongArray(n)
            val durations = LongArray(n)
            val favorites = IntArray(n)
            val categories = IntArray(n)
            val bpms = IntArray(n)
            val artists = IntArray(n)
            val languages = IntArray(n)

            for (i in 0 until n) {
                val t = deduped[i]
                ids[i] = t.id.trim()
                plays[i] = t.playCount.coerceAtLeast(0)
                completed[i] = t.completedPlayCount.coerceAtLeast(0)
                skips[i] = t.skipCount.coerceAtLeast(0)
                lastPlayed[i] = t.lastPlayedAt.coerceAtLeast(0L)
                durations[i] = t.durationMs.coerceAtLeast(0L)
                favorites[i] = if (t.isFavorite) 1 else 0
                categories[i] = encodeCategoryBitmask(t)
                bpms[i] = if (t.resolvedBpm > 0) t.resolvedBpm.coerceIn(45, 200) else 0
                artists[i] = LocalMoodAndAffinityEngine.normalizedArtistKey(t.artist).hashCode()
                languages[i] = normalizedLanguageHash(t.language)
            }

            return TrackFeatureMatrix(
                trackIds = ids,
                playCounts = plays,
                completedPlayCounts = completed,
                skipCounts = skips,
                lastPlayedAtMs = lastPlayed,
                durationMs = durations,
                favoriteFlags = favorites,
                categoryBitmasks = categories,
                bpmValues = bpms,
                artistHashes = artists,
                languageHashes = languages
            )
        }

        internal fun normalizedLanguageHash(language: String?): Int {
            if (!SongLanguageDetector.isConcreteLanguage(language)) return 0
            val clean = language!!.trim().lowercase(Locale.ROOT)
            if (clean == SongLanguageDetector.LANGUAGE_INSTRUMENTAL.lowercase(Locale.ROOT)) return 0
            val h = clean.hashCode()
            return if (h == 0) 1 else h
        }

        internal fun encodeCategoryBitmask(track: Track): Int {
            var mask = 0
            val tags = track.resolvedMoodTags()
            for (i in tags.indices) {
                when (tags[i]) {
                    SmartMoodTag.LATE_NIGHT -> mask = mask or CATEGORY_CALM_NOCTURNAL
                    SmartMoodTag.ACOUSTIC -> mask = mask or CATEGORY_ACOUSTIC_FOCUS
                    SmartMoodTag.SOULFUL -> mask = mask or CATEGORY_WARM_SOULFUL
                    SmartMoodTag.UPBEAT -> mask = mask or CATEGORY_UPBEAT_ENERGETIC
                    SmartMoodTag.LOSSLESS_HIFI -> Unit
                }
            }
            if (mask == 0) {
                mask = when {
                    track.resolvedBpm >= 118 -> CATEGORY_UPBEAT_ENERGETIC
                    track.resolvedBpm in 1..88 -> CATEGORY_CALM_NOCTURNAL or CATEGORY_ACOUSTIC_FOCUS
                    else -> CATEGORY_WARM_SOULFUL
                }
            }
            return mask
        }

        internal fun moodNameToCategoryBit(mood: String?): Int = when (mood?.trim()?.lowercase(Locale.ROOT)) {
            "nocturnal", "calm", "late_night", "melancholic", "chill", "ambient" -> CATEGORY_CALM_NOCTURNAL
            "organic", "focused", "acoustic", "minimal", "focus", "study" -> CATEGORY_ACOUSTIC_FOCUS
            "warm", "soulful", "cozy", "sunset" -> CATEGORY_WARM_SOULFUL
            "energetic", "uplifting", "upbeat", "energy", "workout", "bright" -> CATEGORY_UPBEAT_ENERGETIC
            else -> 0
        }

        internal fun smartMoodTagToCategoryBit(tag: SmartMoodTag): Int = when (tag) {
            SmartMoodTag.LATE_NIGHT -> CATEGORY_CALM_NOCTURNAL
            SmartMoodTag.ACOUSTIC -> CATEGORY_ACOUSTIC_FOCUS
            SmartMoodTag.SOULFUL -> CATEGORY_WARM_SOULFUL
            SmartMoodTag.UPBEAT -> CATEGORY_UPBEAT_ENERGETIC
            SmartMoodTag.LOSSLESS_HIFI -> 0
        }
    }
}

/**
 * Immutable result emitted by [RecommendationCore.generatePlaylist], exposing both the
 * ordered distinct track IDs and bucket allocation telemetry for deterministic testing.
 */
@Keep
@Immutable
data class RecommendationResult(
    val trackIds: StableList<String>,
    val scoresByTrackId: StableMap<String, Float>,
    val favoritesCount: Int,
    val forgottenGemsCount: Int,
    val underPlayedCount: Int,
    val waterfallFallbackCount: Int,
    val rankedTrackIds: StableList<String> = StableList()
)

/**
 * Explicit routine scoring profile passed into [RecommendationCore] so every "For This Moment"
 * routine mix scores tracks with its own target mood, tempo envelope, energy weighting, and
 * deterministic [routineId]-seeded tie-breaker.
 */
@Keep
@Immutable
data class RoutineScoringProfile(
    val routineId: String,
    val timeOfDay: TimeOfDayCategory,
    val preferredCategoryMask: Int,
    val targetBpmMin: Int,
    val targetBpmMax: Int,
    val energyWeight: Float,
    val warmHarmonicWeight: Float,
    val acousticCalmWeight: Float,
    val discoveryBalance: Float,
    val tuneMood: String,
    val tuneEnergy: String?
)

/**
 * Standalone, deterministic primitive-array recommendation engine — the single source of truth
 * for Cadence's affinity scoring, Daily Picks, Discover Routine Mixes, Mood Playlists, Made for You,
 * Smart Mix, Tune Mix, and Listening Insights. Completely isolated from Jetpack Compose UI,
 * Android Context, ViewModels, and Room DAOs.
 *
 * Key properties:
 * - Uses primitive arrays (`FloatArray`, `IntArray`, `LongArray`, `BooleanArray`) to eliminate
 *   boxing and garbage-collection spikes on low-RAM devices.
 * - Combines normalized completion rates, logarithmic recency decay, bounded [PlaybackSignal]
 *   history, and explicit [TimeOfDayCategory] weighting into clamped `0.0f..1.0f` affinity scores.
 * - Enforces the `60%` high-affinity favorites / `25%` forgotten gems / `15%` under-played
 *   distribution using a deterministic waterfall fallback so cold starts and small libraries
 *   (`< 10` tracks) always produce duplicate-free, bounded lists of size `min(targetSize, available)`.
 */
@Keep
object RecommendationCore {

    const val DAILY_PICKS_MAX_SIZE: Int = 6
    const val DAILY_PICKS_ROTATION_POOL_SIZE: Int = 30
    const val SESSION_SNAPSHOT_MAX_SIZE: Int = 10

    const val FAVORITES_BUCKET_RATIO: Float = 0.60f
    const val FORGOTTEN_GEMS_BUCKET_RATIO: Float = 0.25f
    const val UNDERPLAYED_BUCKET_RATIO: Float = 0.15f

    const val ONE_HOUR_MS: Long = 60L * 60L * 1000L
    const val ONE_DAY_MS: Long = 24L * ONE_HOUR_MS
    const val TWENTY_FOUR_HOURS_MS: Long = ONE_DAY_MS
    const val FORGOTTEN_GEM_MIN_AGE_MS: Long = 21L * ONE_DAY_MS
    const val HISTORY_HALF_LIFE_MS: Long = 30L * ONE_DAY_MS

    private const val BASE_PRIOR_SCORE: Float = 0.44f
    const val FEEDBACK_PENALTY_SCALE: Float = 0.45f
    private val UNKNOWN_ARTIST_HASH: Int = "unknown artist".hashCode()
    val EXCLUDED_INSIGHT_GENRES: Set<String> = setOf("audio", "unknown genre", "unknown", "<unknown>")
    val EXCLUDED_INSIGHT_ARTISTS: Set<String> = setOf("unknown artist", "<unknown>")

    /** Single Hi-Fi rule shared between Listening Insights and Weekly/Monthly Recap. */
    fun isHiFiTrack(track: Track): Boolean = track.isHiFi

    /** Single genre eligibility rule shared between Listening Insights, Recap, and engine history. */
    fun isEligibleInsightGenre(genre: String): Boolean {
        val clean = genre.trim().lowercase(Locale.ROOT)
        return clean.isNotEmpty() && clean !in EXCLUDED_INSIGHT_GENRES
    }

    /** Single artist eligibility rule shared between Listening Insights, Recap, and engine history. */
    fun isEligibleInsightArtist(artist: String): Boolean {
        val clean = artist.trim().lowercase(Locale.ROOT)
        return clean.isNotEmpty() && clean !in EXCLUDED_INSIGHT_ARTISTS
    }

    /**
     * Laplace-smoothed completion rate: `(completed + 1) / (plays + 2)`.
     * Returns `0.5` with zero plays and avoids extreme 0.0 / 1.0 swings on sparse history.
     */
    fun smoothedCompletionRate(completed: Double, plays: Double): Double {
        val safePlays = plays.coerceAtLeast(0.0)
        val safeCompleted = completed.coerceIn(0.0, safePlays)
        return ((safeCompleted + 1.0) / (safePlays + 2.0)).coerceIn(0.0, 1.0)
    }

    /**
     * Exponential decay with a 30-day half-life: `0.5 ^ (ageMs / 30 days)`.
     * Returns `1.0` when [lastPlayedAtMs] is missing or not before [nowMs].
     */
    fun decayFactor30d(lastPlayedAtMs: Long, nowMs: Long): Double {
        if (lastPlayedAtMs <= 0L || nowMs <= lastPlayedAtMs) return 1.0
        val ageDays = (nowMs - lastPlayedAtMs).toDouble() / ONE_DAY_MS.toDouble()
        return 0.5.pow(ageDays / 30.0).coerceIn(0.0, 1.0)
    }

    /**
     * Computes deterministic normalized affinity scores (`0.0f..1.0f`) aligned 1:1 with
     * [matrix] indices using primitive arrays exclusively.
     */
    fun computeAffinityScores(
        matrix: TrackFeatureMatrix,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long,
        timeOfDay: TimeOfDayCategory,
        historyProfile: ListeningHistoryProfile? = null,
        feedbackPenalties: Map<String, Float> = emptyMap()
    ): FloatArray {
        val n = matrix.size
        if (n == 0) return FloatArray(0)

        val signalCompletions = IntArray(n)
        val signalSkips = IntArray(n)
        val signalFavoriteFlags = IntArray(n)
        val signalDeltaSums = FloatArray(n)
        val effectiveLastPlayed = LongArray(n) { matrix.lastPlayedAtMs[it] }

        accumulateSignalsIntoPrimitives(
            matrix = matrix,
            signals = signals,
            signalCompletions = signalCompletions,
            signalSkips = signalSkips,
            signalFavoriteFlags = signalFavoriteFlags,
            signalDeltaSums = signalDeltaSums,
            effectiveLastPlayed = effectiveLastPlayed
        )

        var maxEffectivePlays = 1.0
        for (i in 0 until n) {
            val eventStats = historyProfile?.decayStatsFor(matrix.trackIds[i])
            val decayedPlays = if (eventStats != null) {
                eventStats.effectivePlays + signalCompletions[i] + signalSkips[i]
            } else {
                val totalCompleted = matrix.completedPlayCounts[i] + signalCompletions[i]
                val totalSkips = matrix.skipCounts[i] + signalSkips[i]
                val totalPlays = max(matrix.playCounts[i], totalCompleted + totalSkips)
                totalPlays.toDouble() * decayFactor30d(effectiveLastPlayed[i], nowMs)
            }
            if (decayedPlays > maxEffectivePlays) {
                maxEffectivePlays = decayedPlays
            }
        }
        val logMaxPlaysDenom = ln(maxEffectivePlays + 2.0)
        val log25 = ln(25.0)

        val scores = FloatArray(n)
        for (i in 0 until n) {
            val base = computeSingleTrackScore(
                playCount = matrix.playCounts[i],
                completedCount = matrix.completedPlayCounts[i] + signalCompletions[i],
                skipCount = matrix.skipCounts[i] + signalSkips[i],
                isFavorite = matrix.favoriteFlags[i] != 0 || signalFavoriteFlags[i] != 0,
                signalDeltaSum = signalDeltaSums[i],
                lastPlayedAtMs = effectiveLastPlayed[i],
                categoryMask = matrix.categoryBitmasks[i],
                nowMs = nowMs,
                timeOfDay = timeOfDay,
                logMaxPlaysDenom = logMaxPlaysDenom,
                log25 = log25,
                eventDecayStats = historyProfile?.decayStatsFor(matrix.trackIds[i]),
                signalCompletionsExtra = signalCompletions[i],
                signalSkipsExtra = signalSkips[i],
                historyProfile = historyProfile
            )
            val fbPenalty = (feedbackPenalties[matrix.trackIds[i]] ?: 0f).coerceIn(0f, 1f)
            scores[i] = if (fbPenalty > 0f) {
                (base - fbPenalty * FEEDBACK_PENALTY_SCALE).coerceIn(0f, 1f)
            } else {
                base
            }
        }

        return scores
    }

    /**
     * Computes a detailed [TrackAffinityBreakdown] for a single [Track] using the exact same
     * primitive scoring equations as [computeAffinityScores].
     */
    fun computeAffinityBreakdown(
        track: Track,
        nowMs: Long = System.currentTimeMillis(),
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.fromHour(
            LocalMoodAndAffinityEngine.currentLocalHour(nowMs)
        ),
        maxLibraryPlays: Int = 10,
        sessionSkipped: Boolean = false,
        historyProfile: ListeningHistoryProfile? = null
    ): TrackAffinityBreakdown {
        val plays = track.playCount.coerceAtLeast(0)
        val completed = track.completedPlayCount.coerceAtLeast(0)
        val skips = track.skipCount.coerceAtLeast(0)
        val totalPlays = max(plays, completed + skips)
        val eventStats = historyProfile?.decayStatsFor(track.id)
        val effPlays: Double
        val effCompleted: Double
        val effSkips: Double
        if (eventStats != null) {
            effPlays = eventStats.effectivePlays
            effCompleted = eventStats.effectiveCompleted
            effSkips = eventStats.effectiveSkips
        } else {
            val decay = decayFactor30d(track.lastPlayedAt, nowMs)
            effPlays = totalPlays.toDouble() * decay
            effCompleted = completed.toDouble() * decay
            effSkips = skips.toDouble() * decay
        }
        val safeMaxPlays = max(1.0, max(maxLibraryPlays.toDouble(), effPlays))
        val logMaxPlaysDenom = ln(safeMaxPlays + 2.0)
        val log25 = ln(25.0)

        val completionRate = smoothedCompletionRate(effCompleted, effPlays).toFloat()
        val completionDepth = if (effCompleted > 0.0) {
            (ln(effCompleted + 1.0) / logMaxPlaysDenom).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val playVolume = if (effPlays > 0.0) {
            (ln(effPlays + 1.0) / logMaxPlaysDenom).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val completionSignal = (
            (completionRate - 0.5f) * 0.24f +
                completionDepth * 0.20f +
                playVolume * 0.06f +
                (if (track.isFavorite) 0.18f else 0f)
            ).coerceIn(-0.14f, 0.46f)

        val skipRatio = if (effPlays > 0.0) {
            (effSkips / (effPlays + 2.0)).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val sessionSkipExtra = if (sessionSkipped) 0.14f else 0f
        val skipPenalty = (
            skipRatio * 0.24f +
                effSkips.coerceAtMost(6.0).toFloat() * 0.03f +
                sessionSkipExtra
            ).coerceIn(0f, 0.46f)

        val categoryMask = TrackFeatureMatrix.encodeCategoryBitmask(track)
        val timeOfDayBoost = historyProfile?.timeOfDayWeightOrNull(timeOfDay, categoryMask)
            ?: computeTimeOfDayWeight(categoryMask, timeOfDay)
        val recencyAdjustment = computeLogarithmicRecency(
            lastPlayedAtMs = eventStats?.latestEventMs?.takeIf { it > 0L } ?: track.lastPlayedAt,
            nowMs = nowMs,
            isHighAffinity = track.isFavorite || completed >= 2 || (totalPlays >= 3 && skips <= completed + 1),
            totalCompleted = completed,
            totalSkips = skips,
            log25 = log25
        )

        val raw = BASE_PRIOR_SCORE + completionSignal - skipPenalty + timeOfDayBoost + recencyAdjustment
        val finalScore = if (raw.isFinite()) raw.coerceIn(0f, 1f) else BASE_PRIOR_SCORE

        return TrackAffinityBreakdown(
            score = finalScore,
            completionSignal = if (completionSignal.isFinite()) completionSignal else 0f,
            skipPenalty = if (skipPenalty.isFinite()) skipPenalty else 0f,
            timeOfDayBoost = if (timeOfDayBoost.isFinite()) timeOfDayBoost else 0f,
            recencyAdjustment = if (recencyAdjustment.isFinite()) recencyAdjustment else 0f
        )
    }

    /**
     * Generates a deterministic, duplicate-free playlist targeting `60%` high-affinity favorites,
     * `25%` forgotten gems, and `15%` under-played tracks using a waterfall fallback when any
     * bucket runs dry or during cold starts.
     *
     * Output length is strictly capped at `min(targetSize, availableValidTracks)`.
     */
    fun generatePlaylist(
        matrix: TrackFeatureMatrix,
        targetSize: Int,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long,
        timeOfDay: TimeOfDayCategory
    ): RecommendationResult = generateTunedPlaylist(
        matrix = matrix,
        targetSize = targetSize,
        signals = signals,
        nowMs = nowMs,
        timeOfDay = timeOfDay
    )

    /**
     * Full-featured deterministic primitive-array playlist generator unifying Daily Picks,
     * Discover Routine Mixes, Mood Playlists, Made for You, Smart Mix, and Tune Mix.
     */
    fun generateTunedPlaylist(
        matrix: TrackFeatureMatrix,
        targetSize: Int,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long,
        timeOfDay: TimeOfDayCategory,
        tuneConfig: DiscoverTuneConfig? = null,
        preferredCategoryMask: Int = 0,
        seedTrackId: String? = null,
        excludedTrackIds: Set<String> = emptySet(),
        rotationSeed: Long? = null,
        rotationWeight: Float = 0f,
        maxPerArtist: Int = 0,
        strictArtistCap: Boolean = false,
        routineProfile: RoutineScoringProfile? = null,
        tieBreakSeed: Long = 0L,
        historyProfile: ListeningHistoryProfile? = null,
        feedbackPenalties: Map<String, Float> = emptyMap()
    ): RecommendationResult {
        val n = matrix.size
        val effectiveTarget = min(targetSize.coerceAtLeast(0), n)
        if (effectiveTarget == 0) {
            return RecommendationResult(
                trackIds = StableList(),
                scoresByTrackId = StableMap(),
                favoritesCount = 0,
                forgottenGemsCount = 0,
                underPlayedCount = 0,
                waterfallFallbackCount = 0
            )
        }

        val effectiveTimeOfDay = routineProfile?.timeOfDay ?: timeOfDay
        val effectivePreferredMask = if (preferredCategoryMask != 0) {
            preferredCategoryMask
        } else {
            routineProfile?.preferredCategoryMask ?: 0
        }
        val effectiveTieBreakSeed = if (tieBreakSeed != 0L) {
            tieBreakSeed
        } else {
            routineProfile?.routineId?.hashCode()?.toLong() ?: 0L
        }
        val effectiveRotationSeed = rotationSeed ?: routineProfile?.routineId?.hashCode()?.toLong()
        val effectiveRotationWeight = when {
            rotationWeight > 0f -> rotationWeight
            routineProfile != null -> 0.14f
            else -> 0f
        }

        val baseScores = computeAffinityScores(
            matrix = matrix,
            signals = signals,
            nowMs = nowMs,
            timeOfDay = effectiveTimeOfDay,
            historyProfile = historyProfile,
            feedbackPenalties = feedbackPenalties
        )

        // Compute effective per-track history incorporating bounded signals for accurate balance & bucketing
        val signalCompletions = IntArray(n)
        val signalSkips = IntArray(n)
        val signalFavoriteFlags = IntArray(n)
        val signalDeltaSums = FloatArray(n)
        val effectiveLastPlayed = LongArray(n) { matrix.lastPlayedAtMs[it] }
        accumulateSignalsIntoPrimitives(
            matrix = matrix,
            signals = signals,
            signalCompletions = signalCompletions,
            signalSkips = signalSkips,
            signalFavoriteFlags = signalFavoriteFlags,
            signalDeltaSums = signalDeltaSums,
            effectiveLastPlayed = effectiveLastPlayed
        )

        val discoveryBalance = tuneConfig?.discoveryBalance?.coerceIn(0f, 1f) ?: 0.5f
        val hasCustomBalance = tuneConfig != null &&
            discoveryBalance.isFinite() &&
            abs(discoveryBalance - 0.5f) >= 0.05f

        val dominantLanguageHash = resolveDominantLanguageHash(matrix)

        // Apply optional contextual tuning, discovery balance, routine mood/tempo profile, category preference, seed anchor, language cohesion, and deterministic rotation
        val effectiveScores = if (
            tuneConfig == null &&
            routineProfile == null &&
            effectivePreferredMask == 0 &&
            seedTrackId == null &&
            excludedTrackIds.isEmpty() &&
            effectiveRotationSeed == null &&
            dominantLanguageHash == 0
        ) {
            baseScores
        } else {
            val tuned = FloatArray(n)
            val tuneMoodMask = TrackFeatureMatrix.moodNameToCategoryBit(tuneConfig?.selectedMood ?: routineProfile?.tuneMood)
            val energyKey = (tuneConfig?.energyFilter ?: routineProfile?.tuneEnergy)?.trim()?.lowercase(Locale.ROOT)
            val cleanRotationWeight = effectiveRotationWeight.coerceIn(0f, 0.80f)
            val tasteWeight = 1f - cleanRotationWeight
            val seedIdx = if (seedTrackId != null) {
                matrix.trackIds.indexOfFirst { it == seedTrackId }
            } else {
                -1
            }
            val seedMask = if (seedIdx >= 0) matrix.categoryBitmasks[seedIdx] else 0
            val seedBpm = if (seedIdx >= 0) matrix.bpmValues[seedIdx] else 0
            val seedLangHash = if (seedIdx >= 0) matrix.languageHashes[seedIdx] else 0

            for (i in 0 until n) {
                var s = baseScores[i]
                val mask = matrix.categoryBitmasks[i]
                val bpm = matrix.bpmValues[i]
                val langHash = matrix.languageHashes[i]

                if (effectivePreferredMask != 0) {
                    val overlap = mask and effectivePreferredMask
                    s += if (overlap != 0) 0.16f else -0.07f
                }
                if (tuneMoodMask != 0) {
                    s += if ((mask and tuneMoodMask) != 0) 0.18f else -0.07f
                }
                if (energyKey != null) {
                    s += when (energyKey) {
                        "low" -> when {
                            (bpm in 1..95) || (mask and (TrackFeatureMatrix.CATEGORY_CALM_NOCTURNAL or TrackFeatureMatrix.CATEGORY_ACOUSTIC_FOCUS)) != 0 -> 0.16f
                            bpm == 0 -> 0f
                            else -> -0.14f
                        }
                        "high" -> when {
                            bpm >= 114 || (mask and TrackFeatureMatrix.CATEGORY_UPBEAT_ENERGETIC) != 0 -> 0.18f
                            bpm == 0 -> 0f
                            else -> -0.14f
                        }
                        "medium" -> when {
                            bpm in 88..118 || (mask and TrackFeatureMatrix.CATEGORY_WARM_SOULFUL) != 0 -> 0.12f
                            bpm == 0 -> 0f
                            else -> -0.05f
                        }
                        else -> 0f
                    }
                }
                if (routineProfile != null) {
                    val tempoBonus = when {
                        bpm in routineProfile.targetBpmMin..routineProfile.targetBpmMax -> 0.16f
                        bpm > 0 -> {
                            val dist = if (bpm < routineProfile.targetBpmMin) {
                                routineProfile.targetBpmMin - bpm
                            } else {
                                bpm - routineProfile.targetBpmMax
                            }
                            (0.08f - (dist / 45f) * 0.20f).coerceIn(-0.14f, 0.08f)
                        }
                        else -> 0f
                    }
                    s += tempoBonus
                    if ((mask and TrackFeatureMatrix.CATEGORY_UPBEAT_ENERGETIC) != 0) {
                        s += routineProfile.energyWeight
                    }
                    if ((mask and TrackFeatureMatrix.CATEGORY_WARM_SOULFUL) != 0) {
                        s += routineProfile.warmHarmonicWeight
                    }
                    if ((mask and (TrackFeatureMatrix.CATEGORY_CALM_NOCTURNAL or TrackFeatureMatrix.CATEGORY_ACOUSTIC_FOCUS)) != 0) {
                        s += routineProfile.acousticCalmWeight
                    }
                }
                if (seedIdx >= 0) {
                    if (i == seedIdx) {
                        s = 0.99f
                    } else {
                        if (seedMask != 0 && (mask and seedMask) != 0) s += 0.10f
                        if (seedBpm > 0 && bpm > 0 && abs(bpm - seedBpm) <= 14) s += 0.08f
                        if (seedLangHash != 0 && langHash == seedLangHash) s += 0.07f
                    }
                } else if (dominantLanguageHash != 0 && langHash == dominantLanguageHash) {
                    // Gentle soft affinity nudge so Daily Picks / Smart Mix feel linguistically cohesive
                    s += 0.03f
                }
                if (hasCustomBalance && i != seedIdx) {
                    val totalCompleted = matrix.completedPlayCounts[i] + signalCompletions[i]
                    val totalSkips = matrix.skipCounts[i] + signalSkips[i]
                    val totalPlays = max(matrix.playCounts[i], totalCompleted + totalSkips)
                    val isFav = matrix.favoriteFlags[i] != 0 || signalFavoriteFlags[i] != 0
                    val ageMs = if (effectiveLastPlayed[i] > 0L) (nowMs - effectiveLastPlayed[i]).coerceAtLeast(0L) else -1L
                    s += computeDiscoveryBalanceScoreDelta(
                        discoveryBalance = discoveryBalance,
                        totalPlays = totalPlays,
                        totalCompleted = totalCompleted,
                        totalSkips = totalSkips,
                        isFavorite = isFav,
                        ageMs = ageMs
                    )
                }
                if (excludedTrackIds.isNotEmpty() && matrix.trackIds[i] in excludedTrackIds) {
                    s -= 0.24f
                }
                val clampedBase = if (s.isFinite()) s.coerceIn(0f, 1f) else BASE_PRIOR_SCORE
                tuned[i] = if (effectiveRotationSeed != null && cleanRotationWeight > 0f && i != seedIdx) {
                    val roll = deterministicUnitRoll(effectiveRotationSeed, matrix.trackIds[i])
                    (clampedBase * tasteWeight + roll * cleanRotationWeight).coerceIn(0f, 1f)
                } else {
                    clampedBase
                }
            }
            tuned
        }

        // Build and sort master candidate index array deterministically (score DESC, routine tie-break / trackId ASC)
        val masterIndices = IntArray(n) { it }
        sortIndicesByScoreDesc(masterIndices, effectiveScores, matrix.trackIds, effectiveTieBreakSeed)

        // Partition indices into primitive bucket arrays while preserving sorted score order
        val favBucket = IntArray(n)
        var favLen = 0
        val forgottenBucket = IntArray(n)
        var forgottenLen = 0
        val underplayedBucket = IntArray(n)
        var underplayedLen = 0

        for (pos in 0 until n) {
            val idx = masterIndices[pos]
            val totalCompleted = matrix.completedPlayCounts[idx] + signalCompletions[idx]
            val totalSkips = matrix.skipCounts[idx] + signalSkips[idx]
            val totalPlays = max(matrix.playCounts[idx], totalCompleted + totalSkips)
            val isFavorite = matrix.favoriteFlags[idx] != 0 || signalFavoriteFlags[idx] != 0
            val lastPlayed = effectiveLastPlayed[idx]
            val ageMs = if (lastPlayed > 0L) (nowMs - lastPlayed).coerceAtLeast(0L) else -1L

            val isHighAffinity = isFavorite ||
                totalCompleted >= 2 ||
                (totalPlays >= 2 && totalSkips <= totalCompleted + 1)

            val isForgottenGem = ageMs >= FORGOTTEN_GEM_MIN_AGE_MS &&
                isHighAffinity &&
                totalSkips <= max(1, totalCompleted)

            val isUnderPlayed = totalPlays <= 1 && totalSkips <= 1 && !isForgottenGem && !isFavorite

            val isFavoriteCandidate = (isHighAffinity || effectiveScores[idx] >= 0.56f) &&
                !isForgottenGem &&
                (!isUnderPlayed || isFavorite) &&
                totalSkips <= max(1, totalCompleted + 1)

            if (isFavoriteCandidate) {
                favBucket[favLen++] = idx
            }
            if (isForgottenGem) {
                forgottenBucket[forgottenLen++] = idx
            }
            if (isUnderPlayed) {
                underplayedBucket[underplayedLen++] = idx
            }
        }

        // Compute target quotas (default 60 / 25 / 15; shifts smoothly from Familiar 85/10/5 to Fresh 15/25/60)
        val (favRatio, forgottenRatio) = resolveDiscoveryBucketRatios(discoveryBalance)
        val (favQuota, forgottenQuota, underplayedQuota) = computeBucketQuotas(
            targetSize = effectiveTarget,
            favRatio = favRatio,
            forgottenRatio = forgottenRatio
        )

        val selectedIndices = IntArray(effectiveTarget)
        val selectedFlags = BooleanArray(n)
        var selectedCount = 0
        val artistCounts = if (maxPerArtist > 0) HashMap<Int, Int>(effectiveTarget * 2) else null

        fun canSelectArtist(idx: Int, enforceArtistCap: Boolean): Boolean {
            if (!enforceArtistCap || maxPerArtist <= 0 || artistCounts == null) return true
            val hash = matrix.artistHashes[idx]
            return (artistCounts[hash] ?: 0) < maxPerArtist
        }

        fun markSelected(idx: Int) {
            selectedFlags[idx] = true
            selectedIndices[selectedCount++] = idx
            if (artistCounts != null) {
                val hash = matrix.artistHashes[idx]
                artistCounts[hash] = (artistCounts[hash] ?: 0) + 1
            }
        }

        fun pullFromBucket(bucket: IntArray, bucketLen: Int, quota: Int, enforceArtistCap: Boolean): Int {
            var added = 0
            var cursor = 0
            while (cursor < bucketLen && added < quota && selectedCount < effectiveTarget) {
                val idx = bucket[cursor++]
                if (!selectedFlags[idx] && canSelectArtist(idx, enforceArtistCap)) {
                    markSelected(idx)
                    added++
                }
            }
            return added
        }

        // Pin explicit seed track at index 0 when requested
        if (seedTrackId != null) {
            val seedIdx = matrix.trackIds.indexOfFirst { it == seedTrackId }
            if (seedIdx >= 0 && selectedCount < effectiveTarget) {
                markSelected(seedIdx)
            }
        }

        // Primary 60 / 25 / 15 allocation
        val enforceCap = maxPerArtist > 0
        val favoritesPicked = pullFromBucket(favBucket, favLen, (favQuota - selectedCount).coerceAtLeast(0), enforceCap)
        val forgottenPicked = pullFromBucket(forgottenBucket, forgottenLen, forgottenQuota, enforceCap)
        val underplayedPicked = pullFromBucket(underplayedBucket, underplayedLen, underplayedQuota, enforceCap)

        // Deterministic Waterfall Fallback: cascade through remaining buckets -> master sorted list
        // Fresh balance refills from under-played/forgotten before favorites.
        var fallbackPicked = 0
        if (hasCustomBalance && discoveryBalance >= 0.65f) {
            if (selectedCount < effectiveTarget) {
                fallbackPicked += pullFromBucket(underplayedBucket, underplayedLen, effectiveTarget - selectedCount, enforceCap)
            }
            if (selectedCount < effectiveTarget) {
                fallbackPicked += pullFromBucket(forgottenBucket, forgottenLen, effectiveTarget - selectedCount, enforceCap)
            }
            if (selectedCount < effectiveTarget) {
                fallbackPicked += pullFromBucket(favBucket, favLen, effectiveTarget - selectedCount, enforceCap)
            }
        } else {
            if (selectedCount < effectiveTarget) {
                fallbackPicked += pullFromBucket(favBucket, favLen, effectiveTarget - selectedCount, enforceCap)
            }
            if (selectedCount < effectiveTarget) {
                fallbackPicked += pullFromBucket(forgottenBucket, forgottenLen, effectiveTarget - selectedCount, enforceCap)
            }
            if (selectedCount < effectiveTarget) {
                fallbackPicked += pullFromBucket(underplayedBucket, underplayedLen, effectiveTarget - selectedCount, enforceCap)
            }
        }
        if (selectedCount < effectiveTarget) {
            fallbackPicked += pullFromBucket(masterIndices, n, effectiveTarget - selectedCount, enforceCap)
        }
        if (selectedCount < effectiveTarget && enforceCap && !strictArtistCap) {
            fallbackPicked += pullFromBucket(masterIndices, n, effectiveTarget - selectedCount, false)
        }

        // Light adjacent-artist spacing when artist diversity cap is active (keeps seed at index 0)
        if (enforceCap && selectedCount > 2) {
            spaceAdjacentArtistsInPlace(selectedIndices, selectedCount, matrix.artistHashes, preserveFirst = seedTrackId != null)
        }

        val orderedIds = ArrayList<String>(selectedCount)
        val scoreMap = LinkedHashMap<String, Float>(selectedCount)
        for (i in 0 until selectedCount) {
            val idx = selectedIndices[i]
            val id = matrix.trackIds[idx]
            orderedIds.add(id)
            scoreMap[id] = effectiveScores[idx]
        }
        val rankedIds = List(n) { matrix.trackIds[masterIndices[it]] }

        return RecommendationResult(
            trackIds = orderedIds.toStableList(),
            scoresByTrackId = scoreMap.toStableMap(),
            favoritesCount = favoritesPicked,
            forgottenGemsCount = forgottenPicked,
            underPlayedCount = underplayedPicked,
            waterfallFallbackCount = fallbackPicked,
            rankedTrackIds = rankedIds.toStableList()
        )
    }

    /**
     * Resolves `(favoritesRatio, forgottenGemsRatio)` for [discoveryBalance] (`0f` Familiar ↔ `1f` Fresh).
     * Under-played / fresh ratio is `1f - favoritesRatio - forgottenGemsRatio`.
     * - `0.0` (Familiar): `85%` favorites / `10%` forgotten / `5%` fresh
     * - `0.5` (Balanced): `60%` favorites / `25%` forgotten / `15%` fresh
     * - `1.0` (Fresh):    `15%` favorites / `25%` forgotten / `60%` fresh
     */
    fun resolveDiscoveryBucketRatios(discoveryBalance: Float): Pair<Float, Float> {
        val safeBalance = if (discoveryBalance.isFinite()) discoveryBalance.coerceIn(0f, 1f) else 0.5f
        if (abs(safeBalance - 0.5f) < 0.05f) {
            return FAVORITES_BUCKET_RATIO to FORGOTTEN_GEMS_BUCKET_RATIO
        }
        return if (safeBalance < 0.5f) {
            val t = ((0.5f - safeBalance) / 0.5f).coerceIn(0f, 1f)
            val fav = (FAVORITES_BUCKET_RATIO + t * 0.25f).coerceIn(0.60f, 0.85f)
            val forgotten = (FORGOTTEN_GEMS_BUCKET_RATIO - t * 0.15f).coerceIn(0.10f, 0.25f)
            fav to forgotten
        } else {
            val t = ((safeBalance - 0.5f) / 0.5f).coerceIn(0f, 1f)
            val fav = (FAVORITES_BUCKET_RATIO - t * 0.45f).coerceIn(0.15f, 0.60f)
            fav to FORGOTTEN_GEMS_BUCKET_RATIO
        }
    }

    /**
     * Score adjustment shifting affinity order toward familiar favorites (`< 0.5f`) or
     * fresh/under-played cuts (`> 0.5f`). Leaves `0.5f ± 0.05f` and heavily-skipped tracks untouched.
     */
    internal fun computeDiscoveryBalanceScoreDelta(
        discoveryBalance: Float,
        totalPlays: Int,
        totalCompleted: Int,
        totalSkips: Int,
        isFavorite: Boolean,
        ageMs: Long
    ): Float {
        if (!discoveryBalance.isFinite()) return 0f
        val safeBalance = discoveryBalance.coerceIn(0f, 1f)
        if (abs(safeBalance - 0.5f) < 0.05f) return 0f
        if (totalSkips > max(1, totalCompleted + 1)) return 0f

        val completedTerm = (totalCompleted.coerceAtLeast(0).toFloat() / 3f).coerceIn(0f, 1f)
        val recentBoost = if (ageMs in 0L..(14L * ONE_DAY_MS)) 0.20f else 0f
        val familiaritySignal = (
            (if (isFavorite) 0.70f else 0f) +
                completedTerm * 0.65f +
                recentBoost
            ).coerceIn(0f, 1f)
        val freshnessSignal = when {
            totalPlays <= 0 && !isFavorite -> 1.0f
            totalPlays == 1 && !isFavorite -> 0.70f
            ageMs >= FORGOTTEN_GEM_MIN_AGE_MS -> 0.50f
            else -> 0f
        }

        return if (safeBalance < 0.5f) {
            val t = ((0.5f - safeBalance) / 0.5f).coerceIn(0f, 1f)
            val unplayedPenalty = if (totalPlays <= 0 && !isFavorite) 0.18f else 0f
            t * (0.24f * familiaritySignal - unplayedPenalty)
        } else {
            val t = ((safeBalance - 0.5f) / 0.5f).coerceIn(0f, 1f)
            t * (0.28f * freshnessSignal - 0.22f * familiaritySignal)
        }
    }

    /**
     * Blends the user's global Discovery Balance (`65%`) with a routine mix's inherent balance (`35%`)
     * when customized; preserves the exact routine profile balance when user balance is neutral.
     */
    fun blendRoutineDiscoveryBalance(profileBalance: Float, userBalance: Float): Float {
        val safeProfile = if (profileBalance.isFinite()) profileBalance.coerceIn(0f, 1f) else 0.5f
        val safeUser = if (userBalance.isFinite()) userBalance.coerceIn(0f, 1f) else 0.5f
        if (abs(safeUser - 0.5f) < 0.05f) return safeProfile
        return (safeProfile * 0.35f + safeUser * 0.65f).coerceIn(0f, 1f)
    }

    /**
     * Largest-remainder (Hamilton) quota rounding across Favorites / Forgotten Gems / Under-played.
     * Ties break toward under-played first, then forgotten gems, then favorites.
     * For 6 tracks at 60/25/15: exact (3.6, 1.5, 0.9) -> floors (3, 1, 0), rem (0.6, 0.5, 0.9) -> (4, 1, 1).
     */
    internal fun computeBucketQuotas(
        targetSize: Int,
        favRatio: Float,
        forgottenRatio: Float = FORGOTTEN_GEMS_BUCKET_RATIO
    ): Triple<Int, Int, Int> {
        val total = targetSize.coerceAtLeast(0)
        if (total == 0) return Triple(0, 0, 0)

        val safeFavRatio = favRatio.coerceIn(0f, 1f).toDouble()
        val safeForgottenRatio = forgottenRatio.coerceIn(0f, 1f).toDouble()
            .coerceAtMost((1.0 - safeFavRatio).coerceAtLeast(0.0))
        val safeUnderRatio = (1.0 - safeFavRatio - safeForgottenRatio).coerceAtLeast(0.0)

        val exact = doubleArrayOf(
            total * safeFavRatio,
            total * safeForgottenRatio,
            total * safeUnderRatio
        )
        val quotas = IntArray(3) { kotlin.math.floor(exact[it]).toInt() }
        val remainders = DoubleArray(3) { exact[it] - quotas[it] }
        var remaining = total - (quotas[0] + quotas[1] + quotas[2])

        // Priority order for ties: under-played (2), forgotten (1), favorites (0)
        val tiePriority = intArrayOf(2, 1, 0)
        while (remaining > 0) {
            var bestBucket = 2
            var bestRem = -1.0
            for (bucket in tiePriority) {
                if (remainders[bucket] > bestRem + 1e-9) {
                    bestRem = remainders[bucket]
                    bestBucket = bucket
                }
            }
            quotas[bestBucket]++
            remainders[bestBucket] = -1.0
            remaining--
        }
        return Triple(quotas[0], quotas[1], quotas[2])
    }

    /**
     * Convenience overload operating directly on domain [Track] lists.
     */
    fun generatePlaylist(
        tracks: List<Track>,
        targetSize: Int,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long,
        timeOfDay: TimeOfDayCategory
    ): RecommendationResult = generatePlaylist(
        matrix = TrackFeatureMatrix.fromTracks(tracks),
        targetSize = targetSize,
        signals = signals,
        nowMs = nowMs,
        timeOfDay = timeOfDay
    )

    /**
     * Generates up to [DAILY_PICKS_MAX_SIZE] (6) distinct Daily Picks track IDs.
     * Ranks the full library first by affinity score, takes the top [DAILY_PICKS_ROTATION_POOL_SIZE]
     * (30) tracks, partitions them into the three buckets (Favorites / Forgotten Gems / Under-played),
     * and rotates each bucket deterministically by [epochDay] so the same day always produces the
     * exact same picks while subsequent days rotate cleanly through top-ranked candidates.
     */
    fun generateDailyPicks(
        tracks: List<Track>,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long,
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.AFTERNOON,
        epochDay: Long? = null,
        targetSize: Int = DAILY_PICKS_MAX_SIZE,
        historyProfile: ListeningHistoryProfile? = null,
        feedback: List<TrackFeedbackRecord> = emptyList(),
        discoveryBalance: Float = 0.5f
    ): RecommendationResult {
        val rawClean = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        val boundedTarget = targetSize.coerceIn(1, DAILY_PICKS_MAX_SIZE)
        if (rawClean.isEmpty()) {
            return RecommendationResult(
                trackIds = StableList(),
                scoresByTrackId = StableMap(),
                favoritesCount = 0,
                forgottenGemsCount = 0,
                underPlayedCount = 0,
                waterfallFallbackCount = 0,
                rankedTrackIds = StableList()
            )
        }

        val directPenalties = TrackFeedbackDecay.buildDirectPenaltyMap(feedback, nowMs)
        val softPenalties = TrackFeedbackDecay.buildSoftPenaltyMap(rawClean, directPenalties)
        val clean = TrackFeedbackDecay.filterUnsuppressed(rawClean, directPenalties)
        if (clean.isEmpty()) {
            return RecommendationResult(
                trackIds = StableList(),
                scoresByTrackId = StableMap(),
                favoritesCount = 0,
                forgottenGemsCount = 0,
                underPlayedCount = 0,
                waterfallFallbackCount = 0,
                rankedTrackIds = StableList()
            )
        }

        val fullMatrix = TrackFeatureMatrix.fromTracks(clean)
        val effectiveTarget = min(boundedTarget, fullMatrix.size)
        val safeBalance = if (discoveryBalance.isFinite()) discoveryBalance.coerceIn(0f, 1f) else 0.5f
        val hasCustomBalance = abs(safeBalance - 0.5f) >= 0.05f
        if (epochDay == null) {
            return generateTunedPlaylist(
                matrix = fullMatrix,
                targetSize = effectiveTarget,
                signals = signals,
                nowMs = nowMs,
                timeOfDay = timeOfDay,
                tuneConfig = if (hasCustomBalance) DiscoverTuneConfig(discoveryBalance = safeBalance) else null,
                maxPerArtist = LocalMoodAndAffinityEngine.MAX_SONGS_PER_ARTIST,
                historyProfile = historyProfile,
                feedbackPenalties = softPenalties
            )
        }

        // Accumulate signals once so balance scoring and bucket membership stay consistent.
        val n = fullMatrix.size
        val signalCompletions = IntArray(n)
        val signalSkips = IntArray(n)
        val signalFavoriteFlags = IntArray(n)
        val signalDeltaSums = FloatArray(n)
        val effectiveLastPlayed = LongArray(n) { fullMatrix.lastPlayedAtMs[it] }
        accumulateSignalsIntoPrimitives(
            matrix = fullMatrix,
            signals = signals,
            signalCompletions = signalCompletions,
            signalSkips = signalSkips,
            signalFavoriteFlags = signalFavoriteFlags,
            signalDeltaSums = signalDeltaSums,
            effectiveLastPlayed = effectiveLastPlayed
        )

        // Step 1: Rank full unsuppressed library by affinity score + optional discovery balance shift.
        val baseScores = computeAffinityScores(
            matrix = fullMatrix,
            signals = signals,
            nowMs = nowMs,
            timeOfDay = timeOfDay,
            historyProfile = historyProfile,
            feedbackPenalties = softPenalties
        )
        val dominantLangHash = resolveDominantLanguageHash(fullMatrix)
        val effectiveScores = if (dominantLangHash == 0 && !hasCustomBalance) {
            baseScores
        } else {
            FloatArray(n) { i ->
                var boosted = baseScores[i] + if (dominantLangHash != 0 && fullMatrix.languageHashes[i] == dominantLangHash) 0.03f else 0f
                if (hasCustomBalance) {
                    val totalCompleted = fullMatrix.completedPlayCounts[i] + signalCompletions[i]
                    val totalSkips = fullMatrix.skipCounts[i] + signalSkips[i]
                    val totalPlays = max(fullMatrix.playCounts[i], totalCompleted + totalSkips)
                    val isFav = fullMatrix.favoriteFlags[i] != 0 || signalFavoriteFlags[i] != 0
                    val ageMs = if (effectiveLastPlayed[i] > 0L) (nowMs - effectiveLastPlayed[i]).coerceAtLeast(0L) else -1L
                    boosted += computeDiscoveryBalanceScoreDelta(
                        discoveryBalance = safeBalance,
                        totalPlays = totalPlays,
                        totalCompleted = totalCompleted,
                        totalSkips = totalSkips,
                        isFavorite = isFav,
                        ageMs = ageMs
                    )
                }
                if (boosted.isFinite()) boosted.coerceIn(0f, 1f) else BASE_PRIOR_SCORE
            }
        }
        val rankedAll = IntArray(n) { it }
        sortIndicesByScoreDesc(rankedAll, effectiveScores, fullMatrix.trackIds, tieBreakSeed = 0L)

        // Step 2: Keep only the top 30 ranked tracks as the rotation pool.
        val poolSize = min(DAILY_PICKS_ROTATION_POOL_SIZE, n)
        val poolIndices = IntArray(poolSize) { rankedAll[it] }

        val favBucket = ArrayList<Int>(poolSize)
        val forgottenBucket = ArrayList<Int>(poolSize)
        val underplayedBucket = ArrayList<Int>(poolSize)

        for (idx in poolIndices) {
            val totalCompleted = fullMatrix.completedPlayCounts[idx] + signalCompletions[idx]
            val totalSkips = fullMatrix.skipCounts[idx] + signalSkips[idx]
            val totalPlays = max(fullMatrix.playCounts[idx], totalCompleted + totalSkips)
            val isFavorite = fullMatrix.favoriteFlags[idx] != 0 || signalFavoriteFlags[idx] != 0
            val lastPlayed = effectiveLastPlayed[idx]
            val ageMs = if (lastPlayed > 0L) (nowMs - lastPlayed).coerceAtLeast(0L) else -1L

            val isHighAffinity = isFavorite ||
                totalCompleted >= 2 ||
                (totalPlays >= 2 && totalSkips <= totalCompleted + 1)
            val isForgottenGem = ageMs >= FORGOTTEN_GEM_MIN_AGE_MS &&
                isHighAffinity &&
                totalSkips <= max(1, totalCompleted)
            val isUnderPlayed = totalPlays <= 1 && totalSkips <= 1 && !isForgottenGem && !isFavorite
            val isFavoriteCandidate = (isHighAffinity || effectiveScores[idx] >= 0.56f) &&
                !isForgottenGem &&
                (!isUnderPlayed || isFavorite) &&
                totalSkips <= max(1, totalCompleted + 1)

            if (isFavoriteCandidate) favBucket.add(idx)
            if (isForgottenGem) forgottenBucket.add(idx)
            if (isUnderPlayed) underplayedBucket.add(idx)
        }

        val (favRatio, forgottenRatio) = resolveDiscoveryBucketRatios(safeBalance)
        val (favQuota, forgottenQuota, underplayedQuota) = computeBucketQuotas(
            targetSize = effectiveTarget,
            favRatio = favRatio,
            forgottenRatio = forgottenRatio
        )

        // Step 3: Cyclically rotate each bucket deterministically by epochDay.
        val rotatedFav = rotateBucketByDay(favBucket, epochDay, max(1, favQuota))
        val rotatedForgotten = rotateBucketByDay(forgottenBucket, epochDay, max(1, forgottenQuota))
        val rotatedUnderplayed = rotateBucketByDay(underplayedBucket, epochDay, max(1, underplayedQuota))
        val rotatedPool = rotateBucketByDay(poolIndices.toList(), epochDay, max(1, effectiveTarget))

        val maxPerArtist = LocalMoodAndAffinityEngine.MAX_SONGS_PER_ARTIST
        val selectedIndices = IntArray(effectiveTarget)
        val selectedFlags = BooleanArray(n)
        var selectedCount = 0
        val artistCounts = HashMap<Int, Int>(effectiveTarget * 2)

        fun canSelectArtist(idx: Int, enforceCap: Boolean): Boolean {
            if (!enforceCap) return true
            val hash = fullMatrix.artistHashes[idx]
            return (artistCounts[hash] ?: 0) < maxPerArtist
        }

        fun markSelected(idx: Int) {
            selectedFlags[idx] = true
            selectedIndices[selectedCount++] = idx
            val hash = fullMatrix.artistHashes[idx]
            artistCounts[hash] = (artistCounts[hash] ?: 0) + 1
        }

        fun pullFrom(bucket: List<Int>, quota: Int, enforceCap: Boolean): Int {
            var added = 0
            for (idx in bucket) {
                if (added >= quota || selectedCount >= effectiveTarget) break
                if (!selectedFlags[idx] && canSelectArtist(idx, enforceCap)) {
                    markSelected(idx)
                    added++
                }
            }
            return added
        }

        val favoritesPicked: Int
        val forgottenPicked: Int
        val underplayedPicked: Int
        var fallbackPicked = 0
        if (hasCustomBalance && safeBalance >= 0.65f) {
            underplayedPicked = pullFrom(rotatedUnderplayed, underplayedQuota, enforceCap = true)
            forgottenPicked = pullFrom(rotatedForgotten, forgottenQuota, enforceCap = true)
            favoritesPicked = pullFrom(rotatedFav, favQuota, enforceCap = true)
            if (selectedCount < effectiveTarget) fallbackPicked += pullFrom(rotatedUnderplayed, effectiveTarget - selectedCount, true)
            if (selectedCount < effectiveTarget) fallbackPicked += pullFrom(rotatedForgotten, effectiveTarget - selectedCount, true)
            if (selectedCount < effectiveTarget) fallbackPicked += pullFrom(rotatedFav, effectiveTarget - selectedCount, true)
        } else {
            favoritesPicked = pullFrom(rotatedFav, favQuota, enforceCap = true)
            forgottenPicked = pullFrom(rotatedForgotten, forgottenQuota, enforceCap = true)
            underplayedPicked = pullFrom(rotatedUnderplayed, underplayedQuota, enforceCap = true)
            if (selectedCount < effectiveTarget) fallbackPicked += pullFrom(rotatedFav, effectiveTarget - selectedCount, true)
            if (selectedCount < effectiveTarget) fallbackPicked += pullFrom(rotatedForgotten, effectiveTarget - selectedCount, true)
            if (selectedCount < effectiveTarget) fallbackPicked += pullFrom(rotatedUnderplayed, effectiveTarget - selectedCount, true)
        }
        if (selectedCount < effectiveTarget) fallbackPicked += pullFrom(rotatedPool, effectiveTarget - selectedCount, true)
        if (selectedCount < effectiveTarget) fallbackPicked += pullFrom(rotatedPool, effectiveTarget - selectedCount, false)

        if (selectedCount > 2) {
            spaceAdjacentArtistsInPlace(selectedIndices, selectedCount, fullMatrix.artistHashes, preserveFirst = false)
        }

        val orderedIds = ArrayList<String>(selectedCount)
        val scoreMap = LinkedHashMap<String, Float>(selectedCount)
        for (i in 0 until selectedCount) {
            val idx = selectedIndices[i]
            val id = fullMatrix.trackIds[idx]
            orderedIds.add(id)
            scoreMap[id] = effectiveScores[idx]
        }
        val rankedIds = List(n) { fullMatrix.trackIds[rankedAll[it]] }

        return RecommendationResult(
            trackIds = orderedIds.toStableList(),
            scoresByTrackId = scoreMap.toStableMap(),
            favoritesCount = favoritesPicked,
            forgottenGemsCount = forgottenPicked,
            underPlayedCount = underplayedPicked,
            waterfallFallbackCount = fallbackPicked,
            rankedTrackIds = rankedIds.toStableList()
        )
    }

    private fun rotateBucketByDay(bucket: List<Int>, epochDay: Long, step: Int): List<Int> {
        val size = bucket.size
        if (size <= 1) return bucket
        val safeStep = step.coerceAtLeast(1)
        val dayMod = ((epochDay % size) + size) % size
        val offset = ((dayMod * safeStep) % size).toInt()
        if (offset == 0) return bucket
        return List(size) { i -> bucket[(offset + i) % size] }
    }

    /**
     * Generates up to [SESSION_SNAPSHOT_MAX_SIZE] (10) distinct Context-Aware / Mood Session track IDs.
     */
    fun generateSessionMix(
        tracks: List<Track>,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long,
        timeOfDay: TimeOfDayCategory,
        tuneConfig: DiscoverTuneConfig? = null,
        preferredCategoryMask: Int = 0,
        seedTrackId: String? = null,
        excludedTrackIds: Set<String> = emptySet(),
        rotationSeed: Long? = null,
        targetSize: Int = SESSION_SNAPSHOT_MAX_SIZE,
        historyProfile: ListeningHistoryProfile? = null,
        feedbackPenalties: Map<String, Float> = emptyMap()
    ): RecommendationResult = generateTunedPlaylist(
        matrix = TrackFeatureMatrix.fromTracks(tracks),
        targetSize = targetSize.coerceIn(1, SESSION_SNAPSHOT_MAX_SIZE),
        signals = signals,
        nowMs = nowMs,
        timeOfDay = timeOfDay,
        tuneConfig = tuneConfig,
        preferredCategoryMask = preferredCategoryMask,
        seedTrackId = seedTrackId,
        excludedTrackIds = excludedTrackIds,
        rotationSeed = rotationSeed,
        rotationWeight = if (rotationSeed != null) 0.08f else 0f,
        maxPerArtist = LocalMoodAndAffinityEngine.MAX_SONGS_PER_ARTIST,
        historyProfile = historyProfile,
        feedbackPenalties = feedbackPenalties
    )

    /**
     * Builds Discover & Home Mood Playlists (Late Night, Acoustic, Soulful, Upbeat) directly
     * from [RecommendationCore] scoring, capped at [maxTracksPerMood] (default 10) distinct tracks
     * with strict max 2 per artist.
     */
    const val MIN_MOOD_COLLECTION_TRACKS = 5
    const val MAX_DAILY_MOOD_COLLECTIONS = 6

    private data class MoodCollectionSpec(
        val id: String,
        val backingMood: SmartMoodTag,
        val title: String,
        val subtitle: String,
        val predicate: (Track) -> Boolean
    )

    private val deepFocusGenres = listOf(
        "ambient", "focus", "instrumental", "piano", "classical",
        "jazz", "lo-fi", "lofi", "study", "soundtrack", "minimal", "downtempo"
    )
    private val goldenHourGenres = listOf(
        "soul", "r&b", "rnb", "indie", "folk", "bossa", "neo-soul",
        "smooth jazz", "singer-songwriter", "acoustic", "warm"
    )
    private val highVoltageGenres = listOf(
        "dance", "edm", "house", "techno", "electronic", "rock", "punk",
        "metal", "hip-hop", "hip hop", "rap", "trap", "workout", "club", "dnb"
    )

    private fun trackMatchesAnyGenreOrTitle(track: Track, terms: List<String>): Boolean {
        val hay = "${track.genre} ${track.title}".lowercase(Locale.ROOT)
        return terms.any { term -> hay.contains(term) }
    }

    private val moodCollectionPool: List<MoodCollectionSpec> = listOf(
        MoodCollectionSpec(
            id = SmartMoodTag.LATE_NIGHT.id,
            backingMood = SmartMoodTag.LATE_NIGHT,
            title = "Nostalgic Nights",
            subtitle = "Nocturnal & ambient flow",
            predicate = { SmartMoodTag.LATE_NIGHT in it.resolvedMoodTags() }
        ),
        MoodCollectionSpec(
            id = SmartMoodTag.ACOUSTIC.id,
            backingMood = SmartMoodTag.ACOUSTIC,
            title = "Acoustic Sessions",
            subtitle = "Warm organic & stripped",
            predicate = { SmartMoodTag.ACOUSTIC in it.resolvedMoodTags() }
        ),
        MoodCollectionSpec(
            id = SmartMoodTag.SOULFUL.id,
            backingMood = SmartMoodTag.SOULFUL,
            title = "Soulful Warmth",
            subtitle = "Velvet vocals & deep groove",
            predicate = { SmartMoodTag.SOULFUL in it.resolvedMoodTags() }
        ),
        MoodCollectionSpec(
            id = SmartMoodTag.UPBEAT.id,
            backingMood = SmartMoodTag.UPBEAT,
            title = "Upbeat Energy",
            subtitle = "High-tempo energy lift",
            predicate = { SmartMoodTag.UPBEAT in it.resolvedMoodTags() }
        ),
        MoodCollectionSpec(
            id = SmartMoodTag.LOSSLESS_HIFI.id,
            backingMood = SmartMoodTag.LOSSLESS_HIFI,
            title = "Studio Lossless",
            subtitle = "Bit-perfect studio fidelity",
            predicate = { it.isLosslessFormat || it.isHiRes }
        ),
        MoodCollectionSpec(
            id = "deep_focus",
            backingMood = SmartMoodTag.ACOUSTIC,
            title = "Deep Focus",
            subtitle = "Steady, distraction-free flow",
            predicate = { t ->
                val tags = t.resolvedMoodTags()
                val calmTempo = t.resolvedBpm <= 112
                ((SmartMoodTag.ACOUSTIC in tags || SmartMoodTag.LATE_NIGHT in tags) && calmTempo) ||
                    trackMatchesAnyGenreOrTitle(t, deepFocusGenres)
            }
        ),
        MoodCollectionSpec(
            id = "slow_burn",
            backingMood = SmartMoodTag.LATE_NIGHT,
            title = "Slow Burn",
            subtitle = "Unrushed tempos after dark",
            predicate = { t ->
                val tags = t.resolvedMoodTags()
                t.resolvedBpm in 1..92 ||
                    ((SmartMoodTag.LATE_NIGHT in tags || SmartMoodTag.SOULFUL in tags) && t.resolvedBpm == 0)
            }
        ),
        MoodCollectionSpec(
            id = "golden_hour",
            backingMood = SmartMoodTag.SOULFUL,
            title = "Golden Hour",
            subtitle = "Warm mid-tempo comfort",
            predicate = { t ->
                val tags = t.resolvedMoodTags()
                ((SmartMoodTag.SOULFUL in tags || SmartMoodTag.ACOUSTIC in tags) &&
                    (t.resolvedBpm == 0 || t.resolvedBpm in 80..118)) ||
                    trackMatchesAnyGenreOrTitle(t, goldenHourGenres)
            }
        ),
        MoodCollectionSpec(
            id = "high_voltage",
            backingMood = SmartMoodTag.UPBEAT,
            title = "High Voltage",
            subtitle = "Fast cuts & bright punch",
            predicate = { t ->
                t.resolvedBpm >= 118 ||
                    (SmartMoodTag.UPBEAT in t.resolvedMoodTags() && trackMatchesAnyGenreOrTitle(t, highVoltageGenres))
            }
        ),
        MoodCollectionSpec(
            id = "fresh_arrivals",
            backingMood = SmartMoodTag.UPBEAT,
            title = "Fresh Arrivals",
            subtitle = "Recent adds & unplayed gems",
            predicate = { t ->
                t.playCount <= 1 || t.dateAdded > 0L
            }
        )
    )

    private fun mixDailyCollectionHash(epochDay: Long, collectionId: String): Long {
        var z = (epochDay * -7046029254386353131L) xor (collectionId.hashCode().toLong() * 0x9E3779B97F4A7C15UL.toLong())
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        return z xor (z ushr 31)
    }

    /**
     * Builds up to 6 date-seeded Mood Collections from a 10-collection virtual pool, hiding any
     * collection with fewer than [MIN_MOOD_COLLECTION_TRACKS] (5) matching tracks and relaxing
     * the 2-per-artist diversity cap when smaller libraries need extra picks to fill out a card.
     */
    fun buildMoodPlaylists(
        tracks: List<Track>,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.fromHour(
            LocalMoodAndAffinityEngine.currentLocalHour(nowMs)
        ),
        maxTracksPerMood: Int = SESSION_SNAPSHOT_MAX_SIZE,
        historyProfile: ListeningHistoryProfile? = null,
        feedbackPenalties: Map<String, Float> = emptyMap(),
        discoveryBalance: Float = 0.5f,
        epochDay: Long = currentLocalEpochDay(nowMs),
        minTracksPerMood: Int = MIN_MOOD_COLLECTION_TRACKS,
        maxCollections: Int = MAX_DAILY_MOOD_COLLECTIONS
    ): List<MoodSmartPlaylist> {
        val clean = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        if (clean.isEmpty()) return emptyList()
        val trackById = clean.associateBy { it.id }
        val limit = maxTracksPerMood.coerceIn(1, 20)
        val minRequired = minTracksPerMood.coerceAtLeast(1)
        val collectionLimit = maxCollections.coerceAtLeast(1)
        val safeBalance = if (discoveryBalance.isFinite()) discoveryBalance.coerceIn(0f, 1f) else 0.5f
        val tuneConfig = if (abs(safeBalance - 0.5f) >= 0.05f) {
            DiscoverTuneConfig(discoveryBalance = safeBalance)
        } else {
            null
        }

        val qualifying = moodCollectionPool.mapNotNull { spec ->
            val matching = if (spec.id == "fresh_arrivals") {
                val recentCutoffMs = nowMs - 60L * ONE_DAY_MS
                val recent = clean.filter { it.dateAdded >= recentCutoffMs || it.playCount <= 1 }
                if (recent.size >= minRequired) {
                    recent.sortedWith(compareByDescending<Track> { it.dateAdded }.thenBy { it.playCount })
                } else {
                    emptyList()
                }
            } else {
                clean.filter(spec.predicate)
            }
            if (matching.size < minRequired) null else spec to matching
        }

        val selected = qualifying
            .sortedWith(
                compareBy<Pair<MoodCollectionSpec, List<Track>>> { (spec, _) ->
                    mixDailyCollectionHash(epochDay, spec.id)
                }.thenBy { (spec, _) -> spec.id }
            )
            .take(collectionLimit)

        return selected.mapNotNull { (spec, matching) ->
            val result = generateTunedPlaylist(
                matrix = TrackFeatureMatrix.fromTracks(matching),
                targetSize = min(limit, matching.size),
                signals = signals,
                nowMs = nowMs,
                timeOfDay = timeOfDay,
                tuneConfig = tuneConfig,
                preferredCategoryMask = TrackFeatureMatrix.smartMoodTagToCategoryBit(spec.backingMood),
                maxPerArtist = LocalMoodAndAffinityEngine.MAX_SONGS_PER_ARTIST,
                strictArtistCap = false,
                historyProfile = historyProfile,
                feedbackPenalties = feedbackPenalties
            )
            val resolvedTracks = result.trackIds.mapNotNull { trackById[it] }
            if (resolvedTracks.size < minRequired) return@mapNotNull null

            MoodSmartPlaylist(
                mood = spec.backingMood,
                title = spec.title,
                subtitle = spec.subtitle,
                tracks = resolvedTracks.toStableList(),
                totalMatchCount = matching.size,
                collectionId = spec.id
            )
        }
    }

    /**
     * Returns the explicit mood, tempo, and energy [RoutineScoringProfile] for [type] so each
     * "For This Moment" routine mix ranks tracks distinctly rather than sharing default weights.
     */
    fun profileForRoutine(type: RoutineMixType): RoutineScoringProfile = when (type) {
        RoutineMixType.WEEKEND_ENERGY -> RoutineScoringProfile(
            routineId = type.id,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            preferredCategoryMask = TrackFeatureMatrix.CATEGORY_UPBEAT_ENERGETIC,
            targetBpmMin = 114,
            targetBpmMax = 155,
            energyWeight = 0.24f,
            warmHarmonicWeight = 0.04f,
            acousticCalmWeight = -0.10f,
            discoveryBalance = type.tuneDiscoveryBalance,
            tuneMood = type.tuneMood,
            tuneEnergy = type.tuneEnergy
        )
        RoutineMixType.AFTERNOON_MOMENTUM -> RoutineScoringProfile(
            routineId = type.id,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            preferredCategoryMask = TrackFeatureMatrix.CATEGORY_WARM_SOULFUL or TrackFeatureMatrix.CATEGORY_UPBEAT_ENERGETIC,
            targetBpmMin = 96,
            targetBpmMax = 120,
            energyWeight = 0.10f,
            warmHarmonicWeight = 0.12f,
            acousticCalmWeight = -0.04f,
            discoveryBalance = type.tuneDiscoveryBalance,
            tuneMood = type.tuneMood,
            tuneEnergy = type.tuneEnergy
        )
        RoutineMixType.EVENING_UNWIND -> RoutineScoringProfile(
            routineId = type.id,
            timeOfDay = TimeOfDayCategory.EVENING,
            preferredCategoryMask = TrackFeatureMatrix.CATEGORY_WARM_SOULFUL or TrackFeatureMatrix.CATEGORY_ACOUSTIC_FOCUS,
            targetBpmMin = 78,
            targetBpmMax = 104,
            energyWeight = -0.08f,
            warmHarmonicWeight = 0.22f,
            acousticCalmWeight = 0.10f,
            discoveryBalance = type.tuneDiscoveryBalance,
            tuneMood = type.tuneMood,
            tuneEnergy = type.tuneEnergy
        )
        RoutineMixType.LATE_NIGHT_WIND_DOWN -> RoutineScoringProfile(
            routineId = type.id,
            timeOfDay = TimeOfDayCategory.LATE_NIGHT,
            preferredCategoryMask = TrackFeatureMatrix.CATEGORY_CALM_NOCTURNAL or TrackFeatureMatrix.CATEGORY_ACOUSTIC_FOCUS,
            targetBpmMin = 55,
            targetBpmMax = 92,
            energyWeight = -0.16f,
            warmHarmonicWeight = 0.04f,
            acousticCalmWeight = 0.24f,
            discoveryBalance = type.tuneDiscoveryBalance,
            tuneMood = type.tuneMood,
            tuneEnergy = type.tuneEnergy
        )
        RoutineMixType.MORNING_FOCUS -> RoutineScoringProfile(
            routineId = type.id,
            timeOfDay = TimeOfDayCategory.MORNING,
            preferredCategoryMask = TrackFeatureMatrix.CATEGORY_ACOUSTIC_FOCUS,
            targetBpmMin = 86,
            targetBpmMax = 110,
            energyWeight = 0.04f,
            warmHarmonicWeight = 0.06f,
            acousticCalmWeight = 0.18f,
            discoveryBalance = type.tuneDiscoveryBalance,
            tuneMood = type.tuneMood,
            tuneEnergy = type.tuneEnergy
        )
    }

    /**
     * Normalized cover artwork key used for cross-card cover diversity across Discover's
     * "For This Moment" routine carousel.
     */
    internal fun routineArtworkKey(track: Track): String {
        val path = track.artworkPath?.trim().orEmpty()
        if (path.isNotEmpty()) return "path:$path"
        if (track.artworkResId != null) return "res:${track.artworkResId}"
        val album = track.album.trim().lowercase(Locale.ROOT)
        if (album.isNotEmpty() && album != "unknown album") return "album:$album"
        return "track:${track.id}"
    }

    /**
     * Builds Discover's context-aware "For This Moment" Routine Mixes through [RecommendationCore],
     * placing the active routine first, scoring each routine with its own explicit mood/tempo/energy
     * [RoutineScoringProfile] + `routineId.hashCode()`-seeded deterministic tie-breaking, and
     * enforcing cross-card #1 lead-track & cover-artwork diversity across all routine cards.
     */
    internal fun buildRoutineReasonLine(
        type: RoutineMixType,
        tracks: List<Track>
    ): String {
        if (tracks.isEmpty()) return ""
        val genreCounts = HashMap<String, Int>()
        val genreLabels = HashMap<String, String>()
        var minBpm = Int.MAX_VALUE
        var maxBpm = 0
        var favorites = 0
        var fresh = 0

        for (track in tracks) {
            val cleanGenre = track.genre.trim()
            if (isEligibleInsightGenre(cleanGenre)) {
                val gKey = cleanGenre.lowercase(Locale.ROOT)
                genreCounts[gKey] = (genreCounts[gKey] ?: 0) + 1
                genreLabels.putIfAbsent(gKey, cleanGenre)
            }
            val bpm = track.resolvedBpm
            if (bpm > 0) {
                if (bpm < minBpm) minBpm = bpm
                if (bpm > maxBpm) maxBpm = bpm
            }
            if (track.isFavorite) favorites++
            if (track.playCount <= 1) fresh++
        }

        val topGenreKey = genreCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .firstOrNull()?.key
        val topGenre = topGenreKey?.let { genreLabels[it] }

        val parts = ArrayList<String>(3)
        if (!topGenre.isNullOrBlank()) {
            parts.add(topGenre)
        }
        if (maxBpm > 0 && minBpm != Int.MAX_VALUE) {
            parts.add(if (minBpm == maxBpm) "$minBpm BPM" else "$minBpm–$maxBpm BPM")
        }
        when {
            favorites >= 2 -> parts.add("$favorites favorites")
            fresh >= 2 -> parts.add("$fresh fresh picks")
        }

        return if (parts.isNotEmpty()) {
            parts.joinToString(" • ")
        } else {
            val windowHint = when (type) {
                RoutineMixType.MORNING_FOCUS -> "morning flow"
                RoutineMixType.AFTERNOON_MOMENTUM -> "midday lift"
                RoutineMixType.EVENING_UNWIND -> "evening unwind"
                RoutineMixType.LATE_NIGHT_WIND_DOWN -> "late-night calm"
                RoutineMixType.WEEKEND_ENERGY -> "weekend energy"
            }
            if (tracks.size == 1) "1 track matched for $windowHint" else "${tracks.size} tracks matched for $windowHint"
        }
    }

    fun buildRoutineMixes(
        tracks: List<Track>,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        localHourOfDay: Int = LocalMoodAndAffinityEngine.currentLocalHour(nowMs),
        dayOfWeek: Int = currentLocalDayOfWeek(nowMs),
        maxTracksPerMix: Int = SESSION_SNAPSHOT_MAX_SIZE,
        shuffleNonce: Int = 0,
        historyProfile: ListeningHistoryProfile? = null,
        feedbackPenalties: Map<String, Float> = emptyMap(),
        userDiscoveryBalance: Float = 0.5f,
        routineRefreshNonces: Map<String, Int> = emptyMap()
    ): StableList<RoutineMix> {
        val clean = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        if (clean.isEmpty()) return StableList()

        val trackById = clean.associateBy { it.id }
        val matrix = TrackFeatureMatrix.fromTracks(clean)
        val activeType = RoutineMixCurator.resolveActiveRoutineType(localHourOfDay, dayOfWeek)
        val orderedTypes = buildOrderedRoutineTypes(activeType)
        val cap = min(clean.size, maxTracksPerMix.coerceIn(1, SESSION_SNAPSHOT_MAX_SIZE))
        val epochDay = currentLocalEpochDay(nowMs)

        val usedLeadTrackIds = HashSet<String>(orderedTypes.size * 2)
        val usedLeadArtworkKeys = HashSet<String>(orderedTypes.size * 2)

        val mixes = orderedTypes.map { type ->
            val profile = profileForRoutine(type)
            val routineTune = DiscoverTuneConfig(
                selectedMood = profile.tuneMood,
                energyFilter = profile.tuneEnergy,
                discoveryBalance = blendRoutineDiscoveryBalance(profile.discoveryBalance, userDiscoveryBalance)
            )
            val effectiveNonce = shuffleNonce + (routineRefreshNonces[type.id] ?: 0).coerceAtLeast(0)
            val routineSeed = buildRoutineSeed(epochDay, profile.routineId, effectiveNonce)
            val rec = generateTunedPlaylist(
                matrix = matrix,
                targetSize = cap,
                signals = signals,
                nowMs = nowMs,
                timeOfDay = profile.timeOfDay,
                tuneConfig = routineTune,
                preferredCategoryMask = profile.preferredCategoryMask,
                excludedTrackIds = usedLeadTrackIds,
                rotationSeed = routineSeed,
                rotationWeight = 0.14f,
                maxPerArtist = LocalMoodAndAffinityEngine.MAX_SONGS_PER_ARTIST,
                routineProfile = profile,
                tieBreakSeed = profile.routineId.hashCode().toLong(),
                historyProfile = historyProfile,
                feedbackPenalties = feedbackPenalties
            )
            val orderedTracks = rec.trackIds.mapNotNull { trackById[it] }
            val rankedCandidates = rec.rankedTrackIds.mapNotNull { trackById[it] }
                .ifEmpty { orderedTracks }
            val diverseOrdered = selectDiverseRoutineLeadTrack(
                type = type,
                orderedTracks = orderedTracks,
                rankedCandidates = rankedCandidates,
                usedLeadTrackIds = usedLeadTrackIds,
                usedLeadArtworkKeys = usedLeadArtworkKeys,
                cap = cap,
                maxPerArtist = LocalMoodAndAffinityEngine.MAX_SONGS_PER_ARTIST
            )
            diverseOrdered.firstOrNull()?.let { lead ->
                usedLeadTrackIds.add(lead.id)
                usedLeadArtworkKeys.add(routineArtworkKey(lead))
            }

            RoutineMix(
                type = type,
                title = type.title,
                subtitle = type.description,
                timeWindowLabel = type.timeWindowLabel,
                isActiveNow = type == activeType,
                tracks = diverseOrdered.toStableList(),
                tuneConfig = routineTune,
                reasonLine = buildRoutineReasonLine(type, diverseOrdered)
            )
        }
        return mixes.toStableList()
    }

    /**
     * Derives [ListeningInsights] (`Top Mood`, `Top Genre`, `Top Artist`, `Listening Time`,
     * `Hi-Fi Library %`, `Completed Plays`) directly from Room track metadata & telemetry counters.
     *
     * [totalListeningMs] must be real active listening milliseconds measured during playback;
     * it never multiplies track duration by play count and never falls back to catalog duration.
     */
    fun computeListeningInsights(
        tracks: List<Track>,
        totalListeningMs: Long = 0L
    ): ListeningInsights {
        val clean = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        if (clean.isEmpty()) return ListeningInsights()

        val moodWeights = HashMap<String, Double>()
        val genreWeights = HashMap<String, Double>()
        val artistWeights = HashMap<String, Double>()
        val artistDisplayByKey = HashMap<String, String>()
        val genreDisplayByKey = HashMap<String, String>()

        var hiFiCount = 0
        var completedTotal = 0

        for (i in clean.indices) {
            val t = clean[i]
            val plays = t.playCount.coerceAtLeast(0)
            val completed = t.completedPlayCount.coerceAtLeast(0)

            completedTotal += completed
            if (isHiFiTrack(t)) {
                hiFiCount++
            }

            val affinityWeight = (plays.toDouble() + completed * 2.0 + if (t.isFavorite) 3.0 else 0.0)
                .coerceAtLeast(0.25)

            val moodLabel = resolvePrimaryInsightMood(t)
            moodWeights[moodLabel] = (moodWeights[moodLabel] ?: 0.0) + affinityWeight

            val cleanGenre = t.genre.trim()
            if (isEligibleInsightGenre(cleanGenre)) {
                val gKey = cleanGenre.lowercase(Locale.ROOT)
                genreWeights[gKey] = (genreWeights[gKey] ?: 0.0) + affinityWeight
                genreDisplayByKey.putIfAbsent(gKey, cleanGenre)
            }

            val cleanArtist = t.artist.trim()
            if (isEligibleInsightArtist(cleanArtist)) {
                val aKey = cleanArtist.lowercase(Locale.ROOT)
                artistWeights[aKey] = (artistWeights[aKey] ?: 0.0) + affinityWeight
                artistDisplayByKey.putIfAbsent(aKey, cleanArtist)
            }
        }

        val topMoodRaw = moodWeights.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .firstOrNull()?.key ?: "Calm"
        val topGenreKey = genreWeights.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .firstOrNull()?.key
        val topArtistKey = artistWeights.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .firstOrNull()?.key

        val hiFiPct = ((hiFiCount.toDouble() / clean.size.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(0, 100)

        return ListeningInsights(
            topMood = topMoodRaw,
            topGenre = topGenreKey?.let { genreDisplayByKey[it] } ?: "",
            topArtist = topArtistKey?.let { artistDisplayByKey[it] } ?: "",
            totalListeningMs = totalListeningMs.coerceAtLeast(0L),
            totalTrackCount = clean.size,
            hiFiTrackCount = hiFiCount,
            hiFiPercentage = hiFiPct,
            completedPlaysTotal = completedTotal
        )
    }

    /**
     * Builds a structured [MusicIntelligenceOutput] directly from a locked [RecommendationCore]
     * session snapshot so Tune Mix and Discover Smart Mix share the exact same single source of truth.
     */
    fun buildTunedSmartMixOutput(
        orderedTracks: List<Track>,
        scoresByTrackId: Map<String, Float>,
        tuneConfig: DiscoverTuneConfig,
        seedTrack: Track? = null,
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.AFTERNOON
    ): MusicIntelligenceOutput {
        if (orderedTracks.isEmpty()) {
            return MusicIntelligenceOutput(
                schemaVersion = MusicIntelligenceEngine.SCHEMA_VERSION,
                playlistProfile = PlaylistProfile("Empty Local Mix", "matcha", 0.0),
                moodClassifications = emptyList(),
                tempoDescriptors = TempoDescriptors(BpmRange(0, 0), "downtempo_chill", "steady", true),
                recommendedTracks = emptyList(),
                rawJson = "{}"
            )
        }

        val bpms = IntArray(orderedTracks.size)
        var minBpm = Int.MAX_VALUE
        var maxBpm = 0
        var sumBpm = 0
        var knownBpmCount = 0
        var anyInferred = false
        for (i in orderedTracks.indices) {
            val t = orderedTracks[i]
            val b = if (t.resolvedBpm > 0) t.resolvedBpm.coerceIn(45, 200) else 0
            bpms[i] = b
            if (b > 0) {
                knownBpmCount++
                if (b < minBpm) minBpm = b
                if (b > maxBpm) maxBpm = b
                sumBpm += b
            } else {
                anyInferred = true
            }
        }
        val avgBpm = if (knownBpmCount > 0) {
            (sumBpm.toDouble() / knownBpmCount.toDouble()).roundToInt()
        } else {
            0
        }
        val resolvedMinBpm = if (knownBpmCount > 0) minBpm else 0
        val resolvedMaxBpm = if (knownBpmCount > 0) maxBpm else 0
        val descriptor = when {
            avgBpm <= 0 -> "curated_flow"
            avgBpm < 70 -> "largo_ambient"
            avgBpm <= 94 -> "downtempo_chill"
            avgBpm <= 114 -> "midtempo_groove"
            avgBpm <= 132 -> "upbeat_driving"
            else -> "fast_intense"
        }

        val primaryMood = tuneConfig.selectedMood?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: resolvePrimaryInsightMood(orderedTracks.first()).lowercase(Locale.ROOT)
        val pacingCurve = when {
            primaryMood in setOf("nocturnal", "calm", "late_night") || timeOfDay == TimeOfDayCategory.LATE_NIGHT -> "wind_down"
            primaryMood in setOf("energetic", "uplifting", "upbeat") || timeOfDay == TimeOfDayCategory.MORNING -> "gradual_build"
            primaryMood in setOf("focused", "minimal", "acoustic") -> "steady"
            else -> "wave"
        }
        val palette = when (primaryMood) {
            "warm", "soulful" -> "desert_copper"
            "organic", "calm", "acoustic" -> "matcha"
            "nocturnal", "late_night", "melancholic", "cinematic" -> "cobalt"
            "minimal", "focused" -> "obsidian_mono"
            "uplifting", "energetic", "upbeat" -> "citrus"
            else -> "berry"
        }
        val title = if (seedTrack != null) {
            "${seedTrack.title} · Smart Mix"
        } else {
            when (primaryMood) {
                "nocturnal", "late_night" -> "Indigo After Hours"
                "calm" -> "Quiet Horizon"
                "warm", "soulful" -> "Golden Amber Glow"
                "focused", "minimal" -> "Minimal Deep Focus"
                "organic", "acoustic" -> "Botanical Acoustics"
                "energetic", "upbeat" -> "Citrus Kinetic Pulse"
                "uplifting" -> "Sunlit Momentum"
                else -> "Cadence Smart Mix"
            }
        }

        var scoreSum = 0.0
        val recommendations = ArrayList<RecommendedTrack>(orderedTracks.size)
        for (i in orderedTracks.indices) {
            val t = orderedTracks[i]
            val sc = (scoresByTrackId[t.id] ?: 0.65f).toDouble().coerceIn(0.0, 1.0)
            scoreSum += sc
            val trackMood = resolvePrimaryInsightMood(t).lowercase(Locale.ROOT)
            val trackBpm = bpms[i]
            val trackTempo = when {
                trackBpm <= 0 -> "unknown"
                trackBpm < 70 -> "largo_ambient"
                trackBpm <= 94 -> "downtempo_chill"
                trackBpm <= 114 -> "midtempo_groove"
                trackBpm <= 132 -> "upbeat_driving"
                else -> "fast_intense"
            }
            val reason = when {
                seedTrack != null && t.id == seedTrack.id ->
                    if (trackBpm > 0) "Seed anchor, $trackBpm BPM match" else "Seed anchor · $trackMood match"
                t.isFavorite ->
                    if (trackBpm > 0) "Favorite track · $trackBpm BPM $trackMood fit" else "Favorite track · $trackMood fit"
                t.completedPlayCount >= 2 -> "${t.completedPlayCount} full listens · $trackMood flow"
                trackBpm > 0 -> "Aligned $trackMood mix at $trackBpm BPM"
                else -> "Aligned $trackMood mix"
            }
            recommendations.add(
                RecommendedTrack(
                    rank = i + 1,
                    trackId = t.id,
                    score = (sc * 100.0).roundToInt() / 100.0,
                    moodTag = trackMood,
                    tempoDescriptor = trackTempo,
                    reason = reason
                )
            )
        }

        val avgScore = scoreSum / orderedTracks.size.toDouble()
        val bpmSpreadPenalty = if (knownBpmCount >= 2) {
            ((resolvedMaxBpm - resolvedMinBpm) / 140.0).coerceIn(0.0, 0.25)
        } else {
            0.0
        }
        val cohesion = (avgScore - bpmSpreadPenalty * 0.4 + 0.10).coerceIn(0.35, 0.98)

        val energyLevel = if (avgBpm > 0) {
            when {
                avgBpm < 90 -> "low"
                avgBpm <= 116 -> "medium"
                else -> "high"
            }
        } else {
            when (primaryMood) {
                "energetic", "uplifting", "upbeat" -> "high"
                "nocturnal", "late_night", "calm", "melancholic", "minimal" -> "low"
                else -> "medium"
            }
        }
        val valence = when (primaryMood) {
            "nocturnal", "late_night", "melancholic" -> "dark"
            "warm", "soulful", "uplifting", "energetic", "upbeat", "organic" -> "bright"
            else -> "neutral"
        }

        return MusicIntelligenceOutput(
            schemaVersion = MusicIntelligenceEngine.SCHEMA_VERSION,
            playlistProfile = PlaylistProfile(
                suggestedTitle = title,
                suggestedPalette = palette,
                cohesionScore = (cohesion * 100.0).roundToInt() / 100.0
            ),
            moodClassifications = listOf(
                MoodClassification(
                    mood = primaryMood,
                    confidence = cohesion.coerceIn(0.45, 0.98),
                    energyLevel = energyLevel,
                    valence = valence
                )
            ),
            tempoDescriptors = TempoDescriptors(
                dominantBpmRange = BpmRange(min = resolvedMinBpm, max = resolvedMaxBpm),
                descriptor = descriptor,
                pacingCurve = pacingCurve,
                tempoInferred = anyInferred
            ),
            recommendedTracks = recommendations,
            rawJson = "{}"
        )
    }

    internal fun computeTimeOfDayWeight(categoryMask: Int, timeOfDay: TimeOfDayCategory): Float {
        val isCalm = (categoryMask and TrackFeatureMatrix.CATEGORY_CALM_NOCTURNAL) != 0
        val isAcoustic = (categoryMask and TrackFeatureMatrix.CATEGORY_ACOUSTIC_FOCUS) != 0
        val isWarm = (categoryMask and TrackFeatureMatrix.CATEGORY_WARM_SOULFUL) != 0
        val isUpbeat = (categoryMask and TrackFeatureMatrix.CATEGORY_UPBEAT_ENERGETIC) != 0

        var weight = 0f
        when (timeOfDay) {
            TimeOfDayCategory.MORNING -> {
                if (isUpbeat) weight += 0.08f
                if (isAcoustic) weight += 0.06f
                if (isWarm) weight += 0.03f
                if (isCalm && !isUpbeat && !isAcoustic) weight -= 0.04f
            }
            TimeOfDayCategory.AFTERNOON -> {
                if (isUpbeat) weight += 0.09f
                if (isWarm) weight += 0.04f
                if (isAcoustic) weight += 0.03f
                if (isCalm && !isUpbeat) weight -= 0.04f
            }
            TimeOfDayCategory.EVENING -> {
                if (isWarm) weight += 0.09f
                if (isAcoustic) weight += 0.05f
                if (isCalm) weight += 0.04f
                if (isUpbeat && !isWarm) weight -= 0.03f
            }
            TimeOfDayCategory.LATE_NIGHT -> {
                if (isCalm) weight += 0.11f
                if (isAcoustic) weight += 0.06f
                if (isWarm) weight += 0.05f
                if (isUpbeat && !isCalm && !isWarm) weight -= 0.06f
            }
        }
        return weight.coerceIn(-0.08f, 0.14f)
    }

    private fun computeSingleTrackScore(
        playCount: Int,
        completedCount: Int,
        skipCount: Int,
        isFavorite: Boolean,
        signalDeltaSum: Float,
        lastPlayedAtMs: Long,
        categoryMask: Int,
        nowMs: Long,
        timeOfDay: TimeOfDayCategory,
        logMaxPlaysDenom: Double,
        log25: Double,
        eventDecayStats: TrackDecayStats? = null,
        signalCompletionsExtra: Int = 0,
        signalSkipsExtra: Int = 0,
        historyProfile: ListeningHistoryProfile? = null
    ): Float {
        val totalPlays = max(playCount, completedCount + skipCount)
        val effPlays: Double
        val effCompleted: Double
        val effSkips: Double
        if (eventDecayStats != null) {
            effPlays = eventDecayStats.effectivePlays + signalCompletionsExtra + signalSkipsExtra
            effCompleted = eventDecayStats.effectiveCompleted + signalCompletionsExtra
            effSkips = eventDecayStats.effectiveSkips + signalSkipsExtra
        } else {
            val decay = decayFactor30d(lastPlayedAtMs, nowMs)
            effPlays = totalPlays.toDouble() * decay
            effCompleted = completedCount.toDouble() * decay
            effSkips = skipCount.toDouble() * decay
        }

        // 1. Smoothed completion rate & decayed engagement depth
        val completionRate = smoothedCompletionRate(effCompleted, effPlays).toFloat()
        val completionDepth = if (effCompleted > 0.0) {
            (ln(effCompleted + 1.0) / logMaxPlaysDenom).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val playVolume = if (effPlays > 0.0) {
            (ln(effPlays + 1.0) / logMaxPlaysDenom).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val completionContribution = (
            (completionRate - 0.5f) * 0.24f +
                completionDepth * 0.20f +
                playVolume * 0.06f +
                (if (isFavorite) 0.18f else 0f)
            ).coerceIn(-0.14f, 0.46f)

        // 2. Bounded decayed early-skip penalty
        val skipRatio = if (effPlays > 0.0) {
            (effSkips / (effPlays + 2.0)).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val skipPenalty = (
            skipRatio * 0.24f +
                effSkips.coerceAtMost(6.0).toFloat() * 0.03f
            ).coerceIn(0f, 0.42f)

        // 3. Direct bounded signal delta
        val boundedSignalDelta = signalDeltaSum.coerceIn(-0.30f, 0.35f) * 0.35f

        // 4. Logarithmic recency decay (24h cooldown) & forgotten-gem rediscovery lift (21d+)
        val highAffinityFlag = isFavorite || completedCount >= 2 || (totalPlays >= 3 && skipCount <= completedCount + 1)
        val recencyContribution = computeLogarithmicRecency(
            lastPlayedAtMs = eventDecayStats?.latestEventMs?.takeIf { it > 0L } ?: lastPlayedAtMs,
            nowMs = nowMs,
            isHighAffinity = highAffinityFlag,
            totalCompleted = completedCount,
            totalSkips = skipCount,
            log25 = log25
        )

        // 5. Learned time-of-day habit weighting (with fallback to default rules)
        val timeWeight = historyProfile?.timeOfDayWeightOrNull(timeOfDay, categoryMask)
            ?: computeTimeOfDayWeight(categoryMask, timeOfDay)

        val raw = BASE_PRIOR_SCORE +
            completionContribution -
            skipPenalty +
            boundedSignalDelta +
            recencyContribution +
            timeWeight

        return if (raw.isFinite()) raw.coerceIn(0f, 1f) else BASE_PRIOR_SCORE
    }

    private fun computeLogarithmicRecency(
        lastPlayedAtMs: Long,
        nowMs: Long,
        isHighAffinity: Boolean,
        totalCompleted: Int,
        totalSkips: Int,
        log25: Double
    ): Float {
        val ageMs = if (lastPlayedAtMs > 0L) (nowMs - lastPlayedAtMs).coerceAtLeast(0L) else -1L
        return when {
            ageMs in 0L until TWENTY_FOUR_HOURS_MS -> {
                val hoursAgo = ageMs.toDouble() / ONE_HOUR_MS.toDouble()
                val logDecay = (1.0 - (ln(hoursAgo + 1.0) / log25)).coerceIn(0.0, 1.0)
                -(0.06f + (logDecay * 0.18).toFloat())
            }
            ageMs >= FORGOTTEN_GEM_MIN_AGE_MS && isHighAffinity && totalSkips <= max(1, totalCompleted) -> {
                val ageCycles = (ageMs.toDouble() / FORGOTTEN_GEM_MIN_AGE_MS.toDouble()).coerceIn(1.0, 6.0)
                (0.08 + 0.05 * ln(ageCycles + 1.0)).toFloat().coerceAtMost(0.16f)
            }
            else -> 0f
        }
    }

    internal fun resolvePrimaryInsightMood(track: Track): String {
        val tags = track.resolvedMoodTags()
        val firstMood = tags.firstOrNull { it != SmartMoodTag.LOSSLESS_HIFI }
        return when (firstMood) {
            SmartMoodTag.LATE_NIGHT -> "Nocturnal"
            SmartMoodTag.ACOUSTIC -> "Acoustic"
            SmartMoodTag.SOULFUL -> "Soulful"
            SmartMoodTag.UPBEAT -> "Upbeat"
            else -> when {
                track.resolvedBpm >= 118 -> "Upbeat"
                track.resolvedBpm in 1..86 -> "Calm"
                else -> "Warm"
            }
        }
    }

    private fun buildOrderedRoutineTypes(active: RoutineMixType): List<RoutineMixType> {
        val complements = when (active) {
            RoutineMixType.MORNING_FOCUS -> listOf(
                RoutineMixType.AFTERNOON_MOMENTUM,
                RoutineMixType.EVENING_UNWIND,
                RoutineMixType.LATE_NIGHT_WIND_DOWN
            )
            RoutineMixType.AFTERNOON_MOMENTUM -> listOf(
                RoutineMixType.EVENING_UNWIND,
                RoutineMixType.MORNING_FOCUS,
                RoutineMixType.WEEKEND_ENERGY
            )
            RoutineMixType.EVENING_UNWIND -> listOf(
                RoutineMixType.LATE_NIGHT_WIND_DOWN,
                RoutineMixType.AFTERNOON_MOMENTUM,
                RoutineMixType.WEEKEND_ENERGY
            )
            RoutineMixType.LATE_NIGHT_WIND_DOWN -> listOf(
                RoutineMixType.EVENING_UNWIND,
                RoutineMixType.MORNING_FOCUS,
                RoutineMixType.WEEKEND_ENERGY
            )
            RoutineMixType.WEEKEND_ENERGY -> listOf(
                RoutineMixType.AFTERNOON_MOMENTUM,
                RoutineMixType.EVENING_UNWIND,
                RoutineMixType.LATE_NIGHT_WIND_DOWN
            )
        }
        return listOf(active) + complements
    }

    private fun buildRoutineSeed(epochDay: Long, routineId: String, shuffleNonce: Int): Long {
        val idHash = routineId.hashCode().toLong()
        return (epochDay * 1_000_003L) xor (idHash * -7046029254386353131L) xor (shuffleNonce.toLong() * 2654435761L)
    }

    private fun matchesRoutineLeadSignature(type: RoutineMixType, track: Track): Boolean = when (type) {
        RoutineMixType.LATE_NIGHT_WIND_DOWN -> track.resolvedBpm in 1..100
        RoutineMixType.WEEKEND_ENERGY -> track.resolvedBpm >= 112
        RoutineMixType.EVENING_UNWIND -> track.resolvedBpm in 1..108 ||
            SmartMoodTag.SOULFUL in track.resolvedMoodTags() ||
            SmartMoodTag.ACOUSTIC in track.resolvedMoodTags()
        RoutineMixType.AFTERNOON_MOMENTUM -> track.resolvedBpm in 90..124 ||
            SmartMoodTag.SOULFUL in track.resolvedMoodTags() ||
            SmartMoodTag.UPBEAT in track.resolvedMoodTags()
        RoutineMixType.MORNING_FOCUS -> track.resolvedBpm in 1..114 ||
            SmartMoodTag.ACOUSTIC in track.resolvedMoodTags()
    }

    /**
     * Selects a #1 lead track for [type] that enforces cross-card lead-track and cover-artwork
     * diversity strictly within ranked results, skipping heavily skipped tracks and honoring
     * [maxPerArtist]. Never pulls random tracks from the unranked library.
     */
    private fun selectDiverseRoutineLeadTrack(
        type: RoutineMixType,
        orderedTracks: List<Track>,
        rankedCandidates: List<Track>,
        usedLeadTrackIds: Set<String>,
        usedLeadArtworkKeys: Set<String>,
        cap: Int,
        maxPerArtist: Int
    ): List<Track> {
        if (orderedTracks.isEmpty()) return orderedTracks

        fun isNotHeavilySkipped(track: Track): Boolean =
            track.skipCount <= max(1, track.completedPlayCount + 1)

        fun promoteFromOrdered(idx: Int): List<Track> {
            if (idx <= 0) return orderedTracks
            val mutable = ArrayList(orderedTracks)
            val lead = mutable.removeAt(idx)
            mutable.add(0, lead)
            return mutable
        }

        fun canPromoteExternalWithinArtistCap(candidate: Track): Boolean {
            if (maxPerArtist <= 0) return true
            val candidateArtist = LocalMoodAndAffinityEngine.normalizedArtistKey(candidate.artist)
            val keptCount = min(cap - 1, orderedTracks.size)
            var count = 0
            for (i in 0 until keptCount) {
                val t = orderedTracks[i]
                if (t.id == candidate.id) continue
                if (LocalMoodAndAffinityEngine.normalizedArtistKey(t.artist) == candidateArtist) {
                    count++
                }
            }
            return count < maxPerArtist
        }

        fun promoteExternal(candidate: Track): List<Track> {
            val existingIdx = orderedTracks.indexOfFirst { it.id == candidate.id }
            if (existingIdx >= 0) return promoteFromOrdered(existingIdx)
            val mutable = ArrayList<Track>(min(cap, orderedTracks.size + 1))
            mutable.add(candidate)
            for (t in orderedTracks) {
                if (mutable.size >= cap) break
                if (t.id != candidate.id) mutable.add(t)
            }
            return mutable
        }

        // Priority 1: Signature match + unused lead track + unused cover artwork inside current mix
        val sigFreshArtIdx = orderedTracks.indexOfFirst {
            matchesRoutineLeadSignature(type, it) &&
                it.id !in usedLeadTrackIds &&
                routineArtworkKey(it) !in usedLeadArtworkKeys
        }
        if (sigFreshArtIdx >= 0) return promoteFromOrdered(sigFreshArtIdx)

        // Priority 2: Signature match + unused lead + unused cover in ranked candidates (no heavy skips, artist-capped)
        val rankedSigFreshArt = rankedCandidates.firstOrNull {
            isNotHeavilySkipped(it) &&
                matchesRoutineLeadSignature(type, it) &&
                it.id !in usedLeadTrackIds &&
                routineArtworkKey(it) !in usedLeadArtworkKeys &&
                canPromoteExternalWithinArtistCap(it)
        }
        if (rankedSigFreshArt != null) return promoteExternal(rankedSigFreshArt)

        // Priority 3: Any unused lead track + unused cover artwork inside current mix
        val anyFreshArtIdx = orderedTracks.indexOfFirst {
            it.id !in usedLeadTrackIds && routineArtworkKey(it) !in usedLeadArtworkKeys
        }
        if (anyFreshArtIdx >= 0) return promoteFromOrdered(anyFreshArtIdx)

        // Priority 4: Any unused lead + unused cover in ranked candidates (no heavy skips, artist-capped)
        val rankedFreshArt = rankedCandidates.firstOrNull {
            isNotHeavilySkipped(it) &&
                it.id !in usedLeadTrackIds &&
                routineArtworkKey(it) !in usedLeadArtworkKeys &&
                canPromoteExternalWithinArtistCap(it)
        }
        if (rankedFreshArt != null) return promoteExternal(rankedFreshArt)

        // Priority 5: Signature match + unused lead track (when library shares single album art)
        val sigFreshIdIdx = orderedTracks.indexOfFirst {
            matchesRoutineLeadSignature(type, it) && it.id !in usedLeadTrackIds
        }
        if (sigFreshIdIdx >= 0) return promoteFromOrdered(sigFreshIdIdx)

        // Priority 6: Any unused lead track inside current mix
        val anyFreshIdIdx = orderedTracks.indexOfFirst { it.id !in usedLeadTrackIds }
        if (anyFreshIdIdx >= 0) return promoteFromOrdered(anyFreshIdIdx)

        // Priority 7: Tiny-library fallback (< 4 tracks total) — prefer routine signature
        val sigFallbackIdx = orderedTracks.indexOfFirst { matchesRoutineLeadSignature(type, it) }
        return if (sigFallbackIdx > 0) promoteFromOrdered(sigFallbackIdx) else orderedTracks
    }

    private fun deterministicTieHash(seed: Long, trackId: String): Long {
        var h = seed * -7046029254386353131L + 1442695040888963407L
        for (i in trackId.indices) {
            h = (h xor trackId[i].code.toLong()) * 6364136223846793005L + 1442695040888963407L
        }
        h = (h xor (h ushr 30)) * -4658895280553007687L
        h = (h xor (h ushr 27)) * -7723592293110705685L
        return h xor (h ushr 31)
    }

    private fun deterministicUnitRoll(seed: Long, trackId: String): Float {
        val h = deterministicTieHash(seed, trackId)
        val positive24 = (h ushr 40) and ((1L shl 24) - 1L)
        return positive24.toFloat() / (1L shl 24).toFloat()
    }

    private fun spaceAdjacentArtistsInPlace(
        indices: IntArray,
        count: Int,
        artistHashes: IntArray,
        preserveFirst: Boolean
    ) {
        val start = if (preserveFirst) 1 else 0
        for (i in (start + 1) until count) {
            val prevArtist = artistHashes[indices[i - 1]]
            if (prevArtist == UNKNOWN_ARTIST_HASH) continue
            if (artistHashes[indices[i]] == prevArtist) {
                var swapIdx = -1
                val limit = min(count - 1, i + 4)
                for (j in (i + 1)..limit) {
                    if (artistHashes[indices[j]] != prevArtist) {
                        swapIdx = j
                        break
                    }
                }
                if (swapIdx > i) {
                    val tmp = indices[i]
                    indices[i] = indices[swapIdx]
                    indices[swapIdx] = tmp
                }
            }
        }
    }

    private fun accumulateSignalsIntoPrimitives(
        matrix: TrackFeatureMatrix,
        signals: List<PlaybackSignal>,
        signalCompletions: IntArray,
        signalSkips: IntArray,
        signalFavoriteFlags: IntArray,
        signalDeltaSums: FloatArray,
        effectiveLastPlayed: LongArray
    ) {
        if (signals.isEmpty() || matrix.size == 0) return
        val indexById = HashMap<String, Int>(matrix.size * 2)
        for (i in 0 until matrix.size) {
            indexById[matrix.trackIds[i]] = i
        }
        for (sIdx in signals.indices) {
            val s = signals[sIdx]
            val trackIndex = indexById[s.trackId] ?: continue
            signalDeltaSums[trackIndex] += s.affinityDelta
            when (s.type) {
                SignalType.COMPLETION_BOOST -> {
                    signalCompletions[trackIndex] += 1
                    if (s.timestampMs > effectiveLastPlayed[trackIndex]) {
                        effectiveLastPlayed[trackIndex] = s.timestampMs
                    }
                }
                SignalType.EARLY_SKIP_PENALTY -> {
                    signalSkips[trackIndex] += 1
                }
                SignalType.MANUAL_FAVORITE_BOOST -> {
                    signalFavoriteFlags[trackIndex] = 1
                }
            }
        }
    }

    /**
     * Allocation-light, deterministic O(N log N) top-down merge sort over primitive [IntArray] indices.
     * Sorts by score descending, with optional [tieBreakSeed]-seeded deterministic hash tie-break
     * (falling back to trackId lexicographically ascending).
     */
    private fun sortIndicesByScoreDesc(
        indices: IntArray,
        scores: FloatArray,
        trackIds: Array<String>,
        tieBreakSeed: Long = 0L
    ) {
        val n = indices.size
        if (n <= 1) return
        val scratch = IntArray(n)
        mergeSort(indices, scratch, 0, n, scores, trackIds, tieBreakSeed)
    }

    private fun mergeSort(
        arr: IntArray,
        scratch: IntArray,
        left: Int,
        right: Int,
        scores: FloatArray,
        trackIds: Array<String>,
        tieBreakSeed: Long
    ) {
        val len = right - left
        if (len <= 16) {
            for (i in (left + 1) until right) {
                val key = arr[i]
                var j = i - 1
                while (j >= left && compareTrackIndex(key, arr[j], scores, trackIds, tieBreakSeed) < 0) {
                    arr[j + 1] = arr[j]
                    j--
                }
                arr[j + 1] = key
            }
            return
        }
        val mid = left + (len ushr 1)
        mergeSort(arr, scratch, left, mid, scores, trackIds, tieBreakSeed)
        mergeSort(arr, scratch, mid, right, scores, trackIds, tieBreakSeed)

        var i = left
        var j = mid
        var k = left
        while (i < mid && j < right) {
            if (compareTrackIndex(arr[i], arr[j], scores, trackIds, tieBreakSeed) <= 0) {
                scratch[k++] = arr[i++]
            } else {
                scratch[k++] = arr[j++]
            }
        }
        while (i < mid) scratch[k++] = arr[i++]
        while (j < right) scratch[k++] = arr[j++]
        System.arraycopy(scratch, left, arr, left, len)
    }

    private fun compareTrackIndex(
        a: Int,
        b: Int,
        scores: FloatArray,
        trackIds: Array<String>,
        tieBreakSeed: Long
    ): Int {
        val sa = scores[a]
        val sb = scores[b]
        if (sa != sb) {
            return if (sa > sb) -1 else 1
        }
        if (tieBreakSeed != 0L) {
            val ha = deterministicTieHash(tieBreakSeed, trackIds[a])
            val hb = deterministicTieHash(tieBreakSeed, trackIds[b])
            if (ha != hb) {
                return if (ha < hb) -1 else 1
            }
        }
        return trackIds[a].compareTo(trackIds[b])
    }

    /**
     * Resolves the listener's dominant concrete language hash from played or favorited tracks
     * using zero-boxing primitive arrays. Returns `0` when fewer than 2 engaged tracks share a
     * concrete language (avoiding spurious nudges on cold-start or single-track libraries).
     */
    private fun resolveDominantLanguageHash(matrix: TrackFeatureMatrix): Int {
        val n = matrix.size
        if (n < 2) return 0
        val counts = HashMap<Int, Int>(8)
        for (i in 0 until n) {
            val langHash = matrix.languageHashes[i]
            if (langHash == 0) continue
            val weight = (if (matrix.favoriteFlags[i] != 0) 2 else 0) +
                matrix.completedPlayCounts[i].coerceAtMost(5) +
                (if (matrix.playCounts[i] > 0) 1 else 0)
            if (weight > 0) {
                counts[langHash] = (counts[langHash] ?: 0) + weight
            }
        }
        var bestHash = 0
        var bestWeight = 0
        var engagedWithBest = 0
        for ((hash, weight) in counts) {
            if (weight > bestWeight || (weight == bestWeight && hash < bestHash)) {
                bestHash = hash
                bestWeight = weight
            }
        }
        if (bestHash == 0 || bestWeight < 2) return 0
        for (i in 0 until n) {
            if (matrix.languageHashes[i] == bestHash &&
                (matrix.favoriteFlags[i] != 0 || matrix.playCounts[i] > 0 || matrix.completedPlayCounts[i] > 0)
            ) {
                engagedWithBest++
                if (engagedWithBest >= 2) return bestHash
            }
        }
        return 0
    }
}
