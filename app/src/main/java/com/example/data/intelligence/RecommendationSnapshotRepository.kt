package com.example.data.intelligence

import android.os.Build
import com.example.data.Track
import com.example.data.db.RecommendationSnapshotDao
import com.example.data.db.TrackDao
import com.example.data.toStableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.Calendar
import java.util.Locale

/**
 * Repository coordinating Cadence's decoupled [RecommendationCore] inference engine with Room's
 * immutable snapshot persistence layer ([RecommendationSnapshotDao]) off the main thread.
 *
 * Guarantees:
 * - Zero UI-thread I/O: all Room reads/writes execute on [ioDispatcher] and scoring runs on
 *   [computeDispatcher].
 * - Immutable snapshots: once locked for a `YYYY-MM-DD` date key (up to 6 distinct tracks) or
 *   `sessionId` key (up to 10 distinct tracks), subsequent reads or playback events never mutate
 *   or reshuffle the stored track order.
 * - Deleted-file read filter: SQL `INNER JOIN tracks` automatically omits any track ID that no
 *   longer exists in the live MediaStore/Room `tracks` table without modifying remaining tracks.
 */
class RecommendationSnapshotRepository(
    private val snapshotDao: RecommendationSnapshotDao,
    private val trackDao: TrackDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) {

    /**
     * Reactively observes the locked Daily Picks snapshot for [dateKey] (`YYYY-MM-DD`),
     * automatically omitting any track removed from the local `tracks` table.
     */
    fun observeDailyPicks(dateKey: String): Flow<List<Track>> =
        snapshotDao.observeDailyPicksTracks(dateKey)
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(ioDispatcher)

    /**
     * Returns the locked Daily Picks for [dateKey] (`YYYY-MM-DD`).
     * - If a snapshot is already locked for [dateKey], returns its existing live tracks in exact
     *   locked order without regenerating or mutating the snapshot.
     * - Otherwise computes up to 6 distinct track IDs via [RecommendationCore], persists them
     *   immutably under [dateKey], and returns the resolved tracks.
     */
    @Deprecated(
        message = "Bypasses track_feedback and historyProfile pre-lock threading; use ensureDailyPicksLocked() instead.",
        replaceWith = ReplaceWith("ensureDailyPicksLocked(dateKey, eligibleTracks, nowMs = nowMs, signals = signals)")
    )
    suspend fun getOrGenerateDailyPicks(
        dateKey: String,
        nowMs: Long = System.currentTimeMillis(),
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.AFTERNOON,
        signals: List<PlaybackSignal> = emptyList()
    ): List<Track> = withContext(ioDispatcher) {
        if (snapshotDao.hasDailyPicksSnapshot(dateKey)) {
            return@withContext snapshotDao.getDailyPicksTracksOnce(dateKey).map { it.toDomain() }
        }

        val libraryTracks = trackDao.getAllTracksOnce().map { it.toDomain() }
        if (libraryTracks.isEmpty()) return@withContext emptyList()

        val generated = withContext(computeDispatcher) {
            RecommendationCore.generateDailyPicks(
                tracks = libraryTracks,
                signals = signals,
                nowMs = nowMs,
                timeOfDay = timeOfDay
            )
        }
        snapshotDao.lockDailyPicksIfAbsent(
            dateKey = dateKey,
            trackIds = generated.trackIds,
            createdAtMs = nowMs
        )
        snapshotDao.getDailyPicksTracksOnce(dateKey).map { it.toDomain() }
    }

    /**
     * Explicitly locks up to 6 distinct track IDs for [dateKey] if not already locked.
     */
    suspend fun lockDailyPicksIfAbsent(
        dateKey: String,
        trackIds: List<String>,
        createdAtMs: Long = System.currentTimeMillis()
    ): Boolean = withContext(ioDispatcher) {
        snapshotDao.lockDailyPicksIfAbsent(
            dateKey = dateKey,
            trackIds = trackIds,
            createdAtMs = createdAtMs
        )
    }

    /**
     * Reads the current live tracks for an already-locked Daily Picks snapshot without mutating it.
     */
    suspend fun loadDailyPicksOnce(dateKey: String): List<Track> = withContext(ioDispatcher) {
        snapshotDao.getDailyPicksTracksOnce(dateKey).map { it.toDomain() }
    }

    /**
     * Locks up to 6 distinct Daily Picks for [dateKey] (`YYYY-MM-DD`) once per calendar day using
     * [RecommendationCore.generateDailyPicks] and returns the live Room tracks in exact locked order.
     *
     * Subsequent calls on the same [dateKey] (e.g., after play, pause, skip, or favorite updates)
     * NEVER mutate, reorder, remove, or append tracks; deleted files are automatically excluded by
     * SQL `INNER JOIN tracks`, and optional [eligibleTracks] preserves minimum-duration filtering.
     */
    suspend fun ensureDailyPicksLocked(
        dateKey: String,
        eligibleTracks: List<Track>,
        epochDay: Long = currentLocalEpochDay(),
        nowMs: Long = System.currentTimeMillis(),
        signals: List<PlaybackSignal> = emptyList(),
        historyProfile: ListeningHistoryProfile? = null,
        feedback: List<TrackFeedbackRecord> = emptyList(),
        refreshNonce: Int = 0,
        discoveryBalance: Float = 0.5f,
        engine: MusicIntelligenceEngine = MusicIntelligenceEngine()
    ): List<Track> = withContext(ioDispatcher) {
        if (eligibleTracks.isEmpty()) return@withContext emptyList()
        val directPenalties = TrackFeedbackDecay.buildDirectPenaltyMap(feedback, nowMs)
        val unsuppressedEligible = TrackFeedbackDecay.filterUnsuppressed(eligibleTracks, directPenalties)
        if (unsuppressedEligible.isEmpty()) return@withContext emptyList()

        val baseDateKey = if (refreshNonce <= 0) dateKey else "$dateKey:r$refreshNonce"
        val balanceKey = discoveryBalanceKey(discoveryBalance)
        val effectiveDateKey = if (balanceKey.isEmpty()) baseDateKey else "$baseDateKey:$balanceKey"
        val eligibleIds = unsuppressedEligible.mapTo(HashSet(unsuppressedEligible.size * 2)) { it.id }

        if (snapshotDao.hasDailyPicksSnapshot(effectiveDateKey)) {
            val rawIds = snapshotDao.getRawDailyPicksTrackIds(effectiveDateKey)
            val containsSuppressed = rawIds.any { TrackFeedbackDecay.isActivelySuppressed(it, directPenalties) }
            val shouldRegenerateShort = rawIds.size < RecommendationCore.DAILY_PICKS_MAX_SIZE &&
                unsuppressedEligible.size > rawIds.size
            if (!shouldRegenerateShort && !containsSuppressed) {
                return@withContext snapshotDao.getDailyPicksTracksOnce(effectiveDateKey)
                    .map { it.toDomain() }
                    .filter { it.id in eligibleIds }
            }
            snapshotDao.deleteDailyPicksSnapshot(effectiveDateKey)
        }

        val generated = withContext(computeDispatcher) {
            engine.buildDailyPicks(
                tracks = eligibleTracks,
                signals = signals,
                nowMs = nowMs,
                timeOfDay = TimeOfDayCategory.AFTERNOON,
                epochDay = epochDay,
                targetSize = RecommendationCore.DAILY_PICKS_MAX_SIZE,
                historyProfile = historyProfile,
                feedback = feedback,
                discoveryBalance = discoveryBalance
            )
        }
        snapshotDao.lockDailyPicksIfAbsent(
            dateKey = effectiveDateKey,
            trackIds = generated.trackIds,
            createdAtMs = nowMs
        )
        snapshotDao.getDailyPicksTracksOnce(effectiveDateKey)
            .map { it.toDomain() }
            .filter { it.id in eligibleIds }
    }

    /**
     * Reactively observes the locked Context-Aware / Mood Session snapshot for [sessionId],
     * automatically omitting any track removed from the local `tracks` table.
     */
    fun observeSessionSnapshot(sessionId: String): Flow<List<Track>> =
        snapshotDao.observeSessionTracks(sessionId)
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(ioDispatcher)

    /**
     * Returns the locked Context-Aware / Mood Session tracks for [sessionId].
     * - If [sessionId] is already locked in Room, returns its existing live tracks in exact locked
     *   order without mutating or reshuffling.
     * - Otherwise computes up to 10 distinct track IDs via [RecommendationCore], persists them
     *   immutably under [sessionId], and returns the resolved tracks.
     */
    @Deprecated(
        message = "Bypasses track_feedback and historyProfile pre-lock threading; use ensureSessionLocked() or createLockedTunedSession() instead.",
        replaceWith = ReplaceWith("createLockedTunedSession(sessionId, contextKey, eligibleTracks, tuneConfig, nowMs = nowMs, timeOfDay = timeOfDay, signals = signals)")
    )
    suspend fun getOrCreateSessionSnapshot(
        sessionId: String,
        contextKey: String,
        nowMs: Long = System.currentTimeMillis(),
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.fromHour(
            LocalMoodAndAffinityEngine.currentLocalHour(nowMs)
        ),
        signals: List<PlaybackSignal> = emptyList()
    ): List<Track> = withContext(ioDispatcher) {
        if (snapshotDao.hasSessionSnapshot(sessionId)) {
            return@withContext snapshotDao.getSessionTracksOnce(sessionId).map { it.toDomain() }
        }

        val libraryTracks = trackDao.getAllTracksOnce().map { it.toDomain() }
        if (libraryTracks.isEmpty()) return@withContext emptyList()

        val generated = withContext(computeDispatcher) {
            RecommendationCore.generateSessionMix(
                tracks = libraryTracks,
                signals = signals,
                nowMs = nowMs,
                timeOfDay = timeOfDay
            )
        }
        snapshotDao.lockSessionIfAbsent(
            sessionId = sessionId,
            contextKey = contextKey,
            trackIds = generated.trackIds,
            createdAtMs = nowMs
        )
        snapshotDao.getSessionTracksOnce(sessionId).map { it.toDomain() }
    }

    /**
     * Locks up to 10 distinct [candidateTrackIds] for [sessionId] if not already locked, and returns
     * the live Room tracks in exact locked order. Never mutates or reshuffles an already-locked session.
     */
    suspend fun ensureSessionLocked(
        sessionId: String,
        contextKey: String,
        candidateTrackIds: List<String>,
        eligibleTrackIds: Set<String>? = null,
        suppressedTrackIds: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis()
    ): List<Track> = withContext(ioDispatcher) {
        val capped = candidateTrackIds
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in suppressedTrackIds }
            .distinct()
            .take(RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE)
            .toList()
        if (snapshotDao.hasSessionSnapshot(sessionId)) {
            val rawIds = snapshotDao.getRawSessionTrackIds(sessionId)
            val containsSuppressed = suppressedTrackIds.isNotEmpty() && rawIds.any { it in suppressedTrackIds }
            val shouldRegenerateShort = rawIds.size < RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE &&
                capped.size > rawIds.size
            if (!shouldRegenerateShort && !containsSuppressed) {
                val existing = snapshotDao.getSessionTracksOnce(sessionId).map { it.toDomain() }
                return@withContext if (eligibleTrackIds != null) {
                    existing.filter { it.id in eligibleTrackIds && it.id !in suppressedTrackIds }
                } else {
                    existing.filterNot { it.id in suppressedTrackIds }
                }
            }
            snapshotDao.deleteSessionSnapshot(sessionId)
        }
        if (capped.isEmpty()) return@withContext emptyList()

        snapshotDao.lockSessionIfAbsent(
            sessionId = sessionId,
            contextKey = contextKey,
            trackIds = capped,
            createdAtMs = nowMs
        )
        val locked = snapshotDao.getSessionTracksOnce(sessionId).map { it.toDomain() }
        if (eligibleTrackIds != null) {
            locked.filter { it.id in eligibleTrackIds && it.id !in suppressedTrackIds }
        } else {
            locked.filterNot { it.id in suppressedTrackIds }
        }
    }

    /**
     * Generates a fresh 10-track Tune Mix session via [RecommendationCore], locks it immutably in
     * Room under [sessionId], and returns both the locked tracks and structured [MusicIntelligenceOutput].
     */
    suspend fun createLockedTunedSession(
        sessionId: String,
        contextKey: String,
        eligibleTracks: List<Track>,
        tuneConfig: DiscoverTuneConfig,
        seedTrackId: String? = null,
        excludedTrackIds: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.fromHour(
            LocalMoodAndAffinityEngine.currentLocalHour(nowMs)
        ),
        signals: List<PlaybackSignal> = emptyList(),
        historyProfile: ListeningHistoryProfile? = null,
        feedback: List<TrackFeedbackRecord> = emptyList(),
        engine: MusicIntelligenceEngine = MusicIntelligenceEngine()
    ): Pair<List<Track>, MusicIntelligenceOutput> = withContext(ioDispatcher) {
        val clean = eligibleTracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        val directPenalties = TrackFeedbackDecay.buildDirectPenaltyMap(feedback, nowMs)
        val unsuppressed = TrackFeedbackDecay.filterUnsuppressed(clean, directPenalties)
        if (unsuppressed.isEmpty()) {
            val emptyOutput = RecommendationCore.buildTunedSmartMixOutput(
                orderedTracks = emptyList(),
                scoresByTrackId = emptyMap(),
                tuneConfig = tuneConfig,
                seedTrack = null,
                timeOfDay = timeOfDay
            )
            return@withContext emptyList<Track>() to emptyOutput
        }

        val (generated, _) = withContext(computeDispatcher) {
            engine.buildSmartMixSession(
                eligibleTracks = clean,
                tuneConfig = tuneConfig,
                seedTrackId = seedTrackId,
                excludedTrackIds = excludedTrackIds,
                signals = signals,
                nowMs = nowMs,
                timeOfDay = timeOfDay,
                targetSize = RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE,
                historyProfile = historyProfile,
                feedback = feedback
            )
        }
        snapshotDao.lockSessionIfAbsent(
            sessionId = sessionId,
            contextKey = contextKey,
            trackIds = generated.trackIds,
            createdAtMs = nowMs
        )
        val eligibleIds = unsuppressed.mapTo(HashSet(unsuppressed.size * 2)) { it.id }
        val lockedTracks = snapshotDao.getSessionTracksOnce(sessionId)
            .map { it.toDomain() }
            .filter { it.id in eligibleIds }
        val seedTrack = seedTrackId?.let { id -> unsuppressed.firstOrNull { it.id == id } }
        val output = withContext(computeDispatcher) {
            RecommendationCore.buildTunedSmartMixOutput(
                orderedTracks = lockedTracks,
                scoresByTrackId = generated.scoresByTrackId,
                tuneConfig = tuneConfig,
                seedTrack = seedTrack,
                timeOfDay = timeOfDay
            )
        }
        lockedTracks to output
    }

    /**
     * Explicitly locks up to 10 distinct track IDs for [sessionId] if not already locked.
     */
    suspend fun lockSessionSnapshotIfAbsent(
        sessionId: String,
        contextKey: String,
        trackIds: List<String>,
        createdAtMs: Long = System.currentTimeMillis()
    ): Boolean = withContext(ioDispatcher) {
        snapshotDao.lockSessionIfAbsent(
            sessionId = sessionId,
            contextKey = contextKey,
            trackIds = trackIds,
            createdAtMs = createdAtMs
        )
    }

    /**
     * Locks every routine mix in Room under its own distinct date + routineId session key
     * (`"${dateKey}_${routineId}"`, or `"${dateKey}_${routineId}_r${refreshNonce}"` on explicit refresh),
     * preserving up to 10 distinct tracks per routine snapshot immutably off the UI thread.
     */
    suspend fun ensureRoutineMixesLocked(
        dateKey: String,
        routineMixes: List<RoutineMix>,
        eligibleTrackIds: Set<String>? = null,
        suppressedTrackIds: Set<String> = emptySet(),
        refreshNonce: Int = 0,
        discoveryBalance: Float = 0.5f,
        nowMs: Long = System.currentTimeMillis(),
        routineRefreshNonces: Map<String, Int> = emptyMap()
    ): List<RoutineMix> = withContext(ioDispatcher) {
        routineMixes.mapNotNull { mix ->
            val effectiveNonce = refreshNonce + (routineRefreshNonces[mix.type.id] ?: 0).coerceAtLeast(0)
            val lockedTracks = ensureSessionLocked(
                sessionId = routineSessionId(
                    dateKey = dateKey,
                    routineId = mix.type.id,
                    refreshNonce = effectiveNonce,
                    discoveryBalance = discoveryBalance
                ),
                contextKey = "routine_${mix.type.id}",
                candidateTrackIds = mix.tracks.map { it.id },
                eligibleTrackIds = eligibleTrackIds,
                suppressedTrackIds = suppressedTrackIds,
                nowMs = nowMs
            )
            if (lockedTracks.isEmpty()) null else mix.copy(tracks = lockedTracks.toStableList())
        }
    }

    /**
     * Reads the current live tracks for an already-locked Session snapshot without mutating it.
     */
    suspend fun loadSessionSnapshotOnce(sessionId: String): List<Track> = withContext(ioDispatcher) {
        snapshotDao.getSessionTracksOnce(sessionId).map { it.toDomain() }
    }

    /**
     * Deletes Daily Picks and Session snapshots older than [maxAgeMs] (defaults to 7 days).
     */
    suspend fun pruneOldSnapshots(
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = SEVEN_DAYS_MS
    ) = withContext(ioDispatcher) {
        val cutoffMs = (nowMs - maxAgeMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        snapshotDao.pruneExpiredDailyPicks(cutoffMs)
        snapshotDao.pruneExpiredSessions(cutoffMs)
    }

    companion object {
        const val SEVEN_DAYS_MS: Long = 7L * 24L * 60L * 60L * 1000L
        /**
         * Returns a stable snapshot key suffix fragment (e.g. `"b0"`, `"b100"`) when
         * [discoveryBalance] deviates from neutral `0.5f` by at least `0.05f`, or `""` at default.
         */
        fun discoveryBalanceKey(discoveryBalance: Float): String {
            if (!discoveryBalance.isFinite()) return ""
            val clamped = discoveryBalance.coerceIn(0f, 1f)
            if (kotlin.math.abs(clamped - 0.5f) < 0.05f) return ""
            return "b${kotlin.math.round(clamped * 100f).toInt()}"
        }

        /**
         * Builds the locked Room `sessionId` key for a "For This Moment" routine mix,
         * keyed by calendar date, `routineId`, optional refresh nonce, and custom discovery balance.
         */
        fun routineSessionId(
            dateKey: String,
            routineId: String,
            refreshNonce: Int = 0,
            discoveryBalance: Float = 0.5f
        ): String {
            val cleanDate = dateKey.trim()
            val cleanRoutine = routineId.trim()
            val base = if (refreshNonce <= 0) {
                "${cleanDate}_${cleanRoutine}"
            } else {
                "${cleanDate}_${cleanRoutine}_r$refreshNonce"
            }
            val balanceKey = discoveryBalanceKey(discoveryBalance)
            return if (balanceKey.isEmpty()) base else "${base}_$balanceKey"
        }

        /**
         * Formats [nowMs] into a deterministic local calendar key (`YYYY-MM-DD`).
         */
        fun formatDateKey(nowMs: Long = System.currentTimeMillis()): String {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val localDate = Instant.ofEpochMilli(nowMs)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
                return String.format(
                    Locale.US,
                    "%04d-%02d-%02d",
                    localDate.year,
                    localDate.monthValue,
                    localDate.dayOfMonth
                )
            }
            val cal = Calendar.getInstance()
            cal.timeInMillis = nowMs
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH) + 1
            val day = cal.get(Calendar.DAY_OF_MONTH)
            return String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
        }
    }
}
