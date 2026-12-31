package com.example.data.intelligence

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import com.example.data.db.PlayEventEntity
import kotlin.math.max

/**
 * Pure domain record mirroring a row in Room's `play_events` table.
 */
@Keep
@Immutable
data class PlayEventRecord(
    val trackId: String,
    val startedAt: Long,
    val heardMs: Long,
    val durationMs: Long,
    val outcome: String,
    val source: String
) {
    fun toEntity(): PlayEventEntity = PlayEventEntity(
        trackId = trackId,
        startedAt = startedAt,
        heardMs = heardMs.coerceAtLeast(0L),
        durationMs = durationMs.coerceAtLeast(0L),
        outcome = outcome,
        source = source
    )

    companion object {
        const val OUTCOME_COMPLETED = "completed"
        const val OUTCOME_EARLY_SKIP = "early_skip"
        const val OUTCOME_PARTIAL = "partial"
        const val OUTCOME_ERROR = "error"

        const val SOURCE_PLAYER = "player"
        const val SOURCE_AUTO = "auto"
        const val SOURCE_REPEAT = "repeat"
        const val SOURCE_SEEK = "seek"
        const val SOURCE_PLAYLIST_CHANGED = "queue_change"
        const val SOURCE_CROSSFADE = "crossfade"
        const val SOURCE_WIDGET = "widget"

        fun fromEntity(entity: PlayEventEntity): PlayEventRecord = PlayEventRecord(
            trackId = entity.trackId,
            startedAt = entity.startedAt,
            heardMs = entity.heardMs.coerceAtLeast(0L),
            durationMs = entity.durationMs.coerceAtLeast(0L),
            outcome = entity.outcome,
            source = entity.source
        )
    }
}

/**
 * Per-track exponentially decayed listening totals computed from individual `play_events` rows.
 */
@Keep
@Immutable
data class TrackDecayStats(
    val effectivePlays: Double,
    val effectiveCompleted: Double,
    val effectiveSkips: Double,
    val eventCount: Int,
    val latestEventMs: Long
)

/**
 * Aggregated listening history signals derived from `play_events`.
 * Safely indicates when enough events exist to override fallback rules.
 */
@Keep
@Immutable
data class ListeningHistoryProfile(
    val eventCount: Int = 0,
    val totalHeardMs: Long = 0L,
    val trackDecayStats: Map<String, TrackDecayStats> = emptyMap(),
    val timeOfDayCategoryBoosts: Map<TimeOfDayCategory, Map<Int, Float>> = emptyMap(),
    val hasEnoughHistoryForDecay: Boolean = false,
    val hasEnoughHistoryForTimeHabits: Boolean = false
) {
    fun decayStatsFor(trackId: String): TrackDecayStats? =
        if (hasEnoughHistoryForDecay) trackDecayStats[trackId] else null

    /**
     * Returns the learned time-of-day category weight in `-0.08f..0.14f` when the user has
     * sufficient history in [timeOfDay], or `null` so callers fall back to default rules.
     */
    fun timeOfDayWeightOrNull(timeOfDay: TimeOfDayCategory, categoryMask: Int): Float? {
        if (!hasEnoughHistoryForTimeHabits) return null
        val slotBoosts = timeOfDayCategoryBoosts[timeOfDay] ?: return null
        if (slotBoosts.isEmpty()) return null
        var weight = 0f
        var matched = false
        for ((bit, boost) in slotBoosts) {
            if ((categoryMask and bit) != 0) {
                weight += boost
                matched = true
            }
        }
        return if (matched) weight.coerceIn(-0.08f, 0.14f) else 0f
    }

    companion object {
        val EMPTY = ListeningHistoryProfile()
    }
}

/**
 * Pure Kotlin analyzer transforming retained `play_events` (180 days, max 20,000 rows) into:
 * - Per-event 30-day half-life decay stats per track
 * - Real active listening time (`heardMs`) with safe fallback to legacy measured DataStore totals
 * - Learned time-of-day mood/category habits per [TimeOfDayCategory] with safe fallback until
 *   enough history exists
 */
object PlayEventHistoryAnalyzer {

    const val RETENTION_DAYS: Long = 180L
    const val RETENTION_MS: Long = RETENTION_DAYS * RecommendationCore.ONE_DAY_MS
    const val MAX_ROWS: Int = 20_000

    /** Minimum non-error `play_events` required before per-event decay overrides track counters. */
    const val MIN_EVENTS_FOR_DECAY: Int = 10

    /** Minimum non-error `play_events` required before learned time-of-day habits activate. */
    const val MIN_EVENTS_FOR_TIME_HABITS: Int = 20

    /** Minimum non-error events inside a single [TimeOfDayCategory] slot to override its defaults. */
    const val MIN_EVENTS_PER_SLOT: Int = 3

    private val CATEGORY_BITS = intArrayOf(
        TrackFeatureMatrix.CATEGORY_CALM_NOCTURNAL,
        TrackFeatureMatrix.CATEGORY_ACOUSTIC_FOCUS,
        TrackFeatureMatrix.CATEGORY_WARM_SOULFUL,
        TrackFeatureMatrix.CATEGORY_UPBEAT_ENERGETIC
    )

    private class MutableDecayAccumulator {
        var effectivePlays: Double = 0.0
        var effectiveCompleted: Double = 0.0
        var effectiveSkips: Double = 0.0
        var eventCount: Int = 0
        var latestEventMs: Long = 0L
    }

    /**
     * Resolves real listening milliseconds displayed in Listening Insights.
     * Never multiplies duration by play count and never falls back to catalog duration.
     * Once enough `play_events` are logged, uses real summed `heardMs` while preserving any
     * larger pre-upgrade measured DataStore total so upgrading never reduces recorded history.
     */
    fun resolveEffectiveListeningMs(
        historyHeardMs: Long,
        fallbackMeasuredMs: Long,
        historyEventCount: Int
    ): Long {
        val safeHistory = historyHeardMs.coerceAtLeast(0L)
        val safeFallback = fallbackMeasuredMs.coerceAtLeast(0L)
        return if (historyEventCount >= MIN_EVENTS_FOR_DECAY) {
            max(safeHistory, safeFallback)
        } else {
            safeFallback
        }
    }

    fun buildProfile(
        events: List<PlayEventRecord>,
        trackCategoryMaskById: Map<String, Int>,
        nowMs: Long = System.currentTimeMillis(),
        hourOfTimestamp: (Long) -> Int = { ts -> LocalMoodAndAffinityEngine.currentLocalHour(ts) }
    ): ListeningHistoryProfile {
        if (events.isEmpty()) return ListeningHistoryProfile.EMPTY

        val cutoffMs = nowMs - RETENTION_MS
        val decayMap = HashMap<String, MutableDecayAccumulator>()
        val slotEventCounts = HashMap<TimeOfDayCategory, Int>()
        val slotCategoryAffinity = HashMap<TimeOfDayCategory, MutableMap<Int, Double>>()
        val slotTotalWeight = HashMap<TimeOfDayCategory, Double>()
        val globalCategoryAffinity = HashMap<Int, Double>()
        var globalTotalWeight = 0.0
        var totalHeardMs = 0L
        var validEventCount = 0

        for (event in events) {
            if (event.trackId.isBlank()) continue
            if (event.startedAt in 1L until cutoffMs) continue

            totalHeardMs += event.heardMs.coerceAtLeast(0L)
            if (event.outcome == PlayEventRecord.OUTCOME_ERROR) continue

            validEventCount++
            val decay = RecommendationCore.decayFactor30d(event.startedAt, nowMs)
            val acc = decayMap.getOrPut(event.trackId) { MutableDecayAccumulator() }
            acc.effectivePlays += decay
            when (event.outcome) {
                PlayEventRecord.OUTCOME_COMPLETED -> acc.effectiveCompleted += decay
                PlayEventRecord.OUTCOME_EARLY_SKIP -> acc.effectiveSkips += decay
            }
            acc.eventCount++
            if (event.startedAt > acc.latestEventMs) {
                acc.latestEventMs = event.startedAt
            }

            // Aggregate time-of-day category engagement for tracks still present in the library
            val mask = trackCategoryMaskById[event.trackId] ?: 0
            if (mask != 0 && event.startedAt > 0L) {
                val outcomeMultiplier = when (event.outcome) {
                    PlayEventRecord.OUTCOME_COMPLETED -> 1.5
                    PlayEventRecord.OUTCOME_EARLY_SKIP -> -0.8
                    else -> 0.5
                }
                val signedWeight = decay * outcomeMultiplier
                val absWeight = decay * when (event.outcome) {
                    PlayEventRecord.OUTCOME_COMPLETED -> 1.5
                    PlayEventRecord.OUTCOME_EARLY_SKIP -> 0.8
                    else -> 0.5
                }
                val slot = TimeOfDayCategory.fromHour(hourOfTimestamp(event.startedAt))
                slotEventCounts[slot] = (slotEventCounts[slot] ?: 0) + 1
                slotTotalWeight[slot] = (slotTotalWeight[slot] ?: 0.0) + absWeight
                globalTotalWeight += absWeight

                val slotCats = slotCategoryAffinity.getOrPut(slot) { HashMap() }
                for (bit in CATEGORY_BITS) {
                    if ((mask and bit) != 0) {
                        slotCats[bit] = (slotCats[bit] ?: 0.0) + signedWeight
                        globalCategoryAffinity[bit] = (globalCategoryAffinity[bit] ?: 0.0) + signedWeight
                    }
                }
            }
        }

        val hasEnoughForDecay = validEventCount >= MIN_EVENTS_FOR_DECAY
        val hasEnoughForTimeHabits = validEventCount >= MIN_EVENTS_FOR_TIME_HABITS

        val immutableDecay = if (hasEnoughForDecay) {
            decayMap.mapValues { (_, acc) ->
                TrackDecayStats(
                    effectivePlays = acc.effectivePlays,
                    effectiveCompleted = acc.effectiveCompleted,
                    effectiveSkips = acc.effectiveSkips,
                    eventCount = acc.eventCount,
                    latestEventMs = acc.latestEventMs
                )
            }
        } else {
            emptyMap()
        }

        val learnedBoosts = if (hasEnoughForTimeHabits && globalTotalWeight > 0.0) {
            val result = HashMap<TimeOfDayCategory, Map<Int, Float>>()
            for (slot in TimeOfDayCategory.entries) {
                val count = slotEventCounts[slot] ?: 0
                val slotDenom = slotTotalWeight[slot] ?: 0.0
                if (count < MIN_EVENTS_PER_SLOT || slotDenom <= 0.0) continue
                val slotCats = slotCategoryAffinity[slot].orEmpty()
                val boosts = HashMap<Int, Float>()
                for (bit in CATEGORY_BITS) {
                    val slotRate = (slotCats[bit] ?: 0.0) / slotDenom
                    val globalRate = (globalCategoryAffinity[bit] ?: 0.0) / globalTotalWeight
                    val delta = (slotRate - globalRate).toFloat()
                    // Blend absolute positive preference in slot with lift over global baseline
                    val blended = (slotRate.toFloat() * 0.08f + delta * 0.14f)
                        .coerceIn(-0.08f, 0.14f)
                    if (blended != 0f) {
                        boosts[bit] = blended
                    }
                }
                if (boosts.isNotEmpty()) {
                    result[slot] = boosts
                }
            }
            result
        } else {
            emptyMap()
        }

        return ListeningHistoryProfile(
            eventCount = validEventCount,
            totalHeardMs = totalHeardMs,
            trackDecayStats = immutableDecay,
            timeOfDayCategoryBoosts = learnedBoosts,
            hasEnoughHistoryForDecay = hasEnoughForDecay,
            hasEnoughHistoryForTimeHabits = hasEnoughForTimeHabits && learnedBoosts.isNotEmpty()
        )
    }
}
