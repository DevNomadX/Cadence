package com.example.playback

import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.RawPlaybackEvent
import com.example.data.intelligence.SignalProcessor
import com.example.data.intelligence.SignalType

/**
 * High-level transition categories mapped from Media3 `Player.MEDIA_ITEM_TRANSITION_REASON_*`
 * plus Cadence's internal crossfade handoff marker.
 */
enum class TransitionReason {
    AUTO,
    REPEAT,
    SEEK,
    PLAYLIST_CHANGED,
    CROSSFADE_HANDOFF
}

/**
 * Normalized telemetry actions emitted by [PlaybackTelemetryTracker] for execution on IO.
 */
sealed class TelemetryAction {
    data class PlayStarted(
        val trackId: String,
        val timestampMs: Long
    ) : TelemetryAction()

    data class CompletionEvent(
        val event: RawPlaybackEvent
    ) : TelemetryAction()

    data class EarlySkipEvent(
        val event: RawPlaybackEvent
    ) : TelemetryAction()

    data class Checkpoint(
        val trackId: String,
        val positionMs: Long
    ) : TelemetryAction()

    data class ListeningTimeDelta(
        val deltaMs: Long
    ) : TelemetryAction()

    data class PlayEventLogged(
        val event: PlayEventRecord
    ) : TelemetryAction()
}

/**
 * Injectable sink allowing [CadencePlaybackService] to persist telemetry via Room/DataStore
 * in production and deterministic fakes in Robolectric tests.
 */
interface PlaybackTelemetrySink {
    suspend fun onPlayStarted(trackId: String, timestampMs: Long)
    suspend fun onPlaybackEvent(event: RawPlaybackEvent)
    suspend fun onPositionCheckpoint(trackId: String, positionMs: Long)
    suspend fun onListeningTimeAdded(deltaMs: Long) = Unit
    suspend fun onPlayEventLogged(event: PlayEventRecord) = Unit
}

/**
 * Pure Kotlin, main-thread-owned playback telemetry state machine for [CadencePlaybackService].
 *
 * Guarantees:
 * - Play start is recorded exactly once per listening session, only when `isPlaying` actually becomes true.
 * - Completion (> 80% active play or natural end with >= 5s active play) is recorded at most once per session.
 * - Early skip (< min(25%, 45s) after >= 5s active play) is recorded at most once per session across
 *   notification/headset/widget skips, queue taps, and picking another song or queue.
 * - Cold-start queue restore (`PLAYLIST_CHANGED` while not playing) emits zero events and never clobbers
 *   the saved playback position.
 * - Same-track queue edits (`PLAYLIST_CHANGED` with unchanged track ID) preserve the active session.
 * - Scrubbing only advances elapsed realtime while playing, never media position deltas.
 * - Crossfade handoffs are treated as natural transitions (completion, not skip).
 * - Error auto-skips never record skip penalties.
 */
class PlaybackTelemetryTracker(
    private val elapsedRealtimeMs: () -> Long,
    private val wallTimeMs: () -> Long = { System.currentTimeMillis() },
    private val maxTickDeltaMs: Long = MAX_TICK_DELTA_MS,
    private val checkpointIntervalMs: Long = CHECKPOINT_INTERVAL_MS
) {
    private var sessionTrackId: String? = null
    private var sessionDurationMs: Long = 0L
    private var sessionActivePlayMs: Long = 0L
    private var sessionStartedAtMs: Long = 0L
    private var sessionSource: String = PlayEventRecord.SOURCE_PLAYER
    private var unflushedListeningMs: Long = 0L
    private var lastTickElapsedMs: Long = 0L
    private var lastCheckpointElapsedMs: Long = 0L
    private var isPlaying: Boolean = false
    private var hasStartedPlayingInSession: Boolean = false
    private var playRecorded: Boolean = false
    private var completionRecorded: Boolean = false
    private var skipRecorded: Boolean = false
    private var errorOccurred: Boolean = false
    private var sessionEnded: Boolean = false
    private var playEventLogged: Boolean = false

    val currentTrackId: String?
        get() = sessionTrackId

    val currentActivePlayMs: Long
        get() = sessionActivePlayMs

    val hasActiveSessionPlayback: Boolean
        get() = hasStartedPlayingInSession

    fun onIsPlayingChanged(
        isPlaying: Boolean,
        trackId: String?,
        durationMs: Long,
        positionMs: Long,
        source: String? = null
    ): List<TelemetryAction> {
        val actions = ArrayList<TelemetryAction>(2)
        if (isPlaying) {
            val cleanId = trackId?.takeIf { it.isNotBlank() } ?: return emptyList()
            if (cleanId != sessionTrackId || sessionEnded) {
                startFreshSession(cleanId, durationMs, source ?: PlayEventRecord.SOURCE_PLAYER)
            } else {
                if (durationMs > 0L) {
                    sessionDurationMs = durationMs
                }
                if (source != null && !playRecorded) {
                    sessionSource = source
                }
            }
            val nowElapsed = elapsedRealtimeMs()
            this.isPlaying = true
            hasStartedPlayingInSession = true
            lastTickElapsedMs = nowElapsed
            if (lastCheckpointElapsedMs == 0L) {
                lastCheckpointElapsedMs = nowElapsed
            }
            if (!playRecorded) {
                playRecorded = true
                val startedAt = wallTimeMs()
                sessionStartedAtMs = startedAt
                actions.add(TelemetryAction.PlayStarted(cleanId, startedAt))
            }
        } else {
            if (this.isPlaying) {
                accumulateActivePlayDelta()
            }
            this.isPlaying = false
            lastTickElapsedMs = 0L
            drainListeningTime(actions)
            val activeId = sessionTrackId
            if (hasStartedPlayingInSession && activeId != null && !sessionEnded) {
                actions.add(TelemetryAction.Checkpoint(activeId, positionMs.coerceAtLeast(0L)))
                lastCheckpointElapsedMs = elapsedRealtimeMs()
            }
        }
        return actions
    }

    fun onTick(
        trackId: String?,
        durationMs: Long,
        positionMs: Long
    ): List<TelemetryAction> {
        if (!isPlaying) return emptyList()
        val cleanId = trackId?.takeIf { it.isNotBlank() } ?: return emptyList()
        val actions = ArrayList<TelemetryAction>(2)
        if (cleanId != sessionTrackId || sessionEnded) {
            startFreshSession(cleanId, durationMs, PlayEventRecord.SOURCE_PLAYER)
            val nowElapsed = elapsedRealtimeMs()
            val startedAt = wallTimeMs()
            isPlaying = true
            hasStartedPlayingInSession = true
            lastTickElapsedMs = nowElapsed
            lastCheckpointElapsedMs = nowElapsed
            playRecorded = true
            sessionStartedAtMs = startedAt
            actions.add(TelemetryAction.PlayStarted(cleanId, startedAt))
            return actions
        }

        if (durationMs > 0L) {
            sessionDurationMs = durationMs
        }
        accumulateActivePlayDelta()

        if (!errorOccurred &&
            !completionRecorded &&
            sessionDurationMs > 0L &&
            sessionActivePlayMs > (sessionDurationMs * SignalProcessor.COMPLETION_RATIO_THRESHOLD).toLong()
        ) {
            evaluateCompletion(cleanId, forceNaturalEnd = false)?.let { actions.add(it) }
        }

        val nowElapsed = elapsedRealtimeMs()
        if (lastCheckpointElapsedMs == 0L || nowElapsed - lastCheckpointElapsedMs >= checkpointIntervalMs) {
            lastCheckpointElapsedMs = nowElapsed
            drainListeningTime(actions)
            actions.add(TelemetryAction.Checkpoint(cleanId, positionMs.coerceAtLeast(0L)))
        }
        return actions
    }

    fun onSeek(
        trackId: String?,
        isSameTrack: Boolean,
        positionMs: Long,
        isUserSeek: Boolean
    ): List<TelemetryAction> {
        val cleanId = trackId?.takeIf { it.isNotBlank() }
        val actions = ArrayList<TelemetryAction>(2)
        if (isPlaying && isSameTrack && cleanId != null && cleanId == sessionTrackId) {
            accumulateActivePlayDelta()
        }
        if (isUserSeek && isSameTrack && cleanId != null && cleanId == sessionTrackId && hasStartedPlayingInSession) {
            lastCheckpointElapsedMs = elapsedRealtimeMs()
            drainListeningTime(actions)
            actions.add(TelemetryAction.Checkpoint(cleanId, positionMs.coerceAtLeast(0L)))
        }
        return actions
    }

    fun onPlayerError(): List<TelemetryAction> {
        val actions = ArrayList<TelemetryAction>(2)
        if (isPlaying) {
            accumulateActivePlayDelta()
        }
        drainListeningTime(actions)
        errorOccurred = true
        isPlaying = false
        lastTickElapsedMs = 0L
        val activeId = sessionTrackId
        if (activeId != null && hasStartedPlayingInSession && !sessionEnded) {
            val outcome = if (completionRecorded) {
                PlayEventRecord.OUTCOME_COMPLETED
            } else {
                PlayEventRecord.OUTCOME_ERROR
            }
            emitPlayEventIfNeeded(actions, activeId, outcome)
        }
        return actions
    }

    fun onPlaybackEnded(
        trackId: String?,
        durationMs: Long
    ): List<TelemetryAction> {
        if (isPlaying) {
            accumulateActivePlayDelta()
        }
        isPlaying = false
        lastTickElapsedMs = 0L
        if (durationMs > 0L) {
            sessionDurationMs = durationMs
        }
        val activeId = sessionTrackId ?: trackId?.takeIf { it.isNotBlank() }
        val actions = ArrayList<TelemetryAction>(3)
        drainListeningTime(actions)
        if (activeId != null &&
            !errorOccurred &&
            !completionRecorded &&
            (hasStartedPlayingInSession || playRecorded)
        ) {
            evaluateCompletion(activeId, forceNaturalEnd = true)?.let { actions.add(it) }
        }
        if (activeId != null && (hasStartedPlayingInSession || playRecorded)) {
            val outcome = when {
                completionRecorded -> PlayEventRecord.OUTCOME_COMPLETED
                errorOccurred -> PlayEventRecord.OUTCOME_ERROR
                else -> PlayEventRecord.OUTCOME_PARTIAL
            }
            emitPlayEventIfNeeded(actions, activeId, outcome)
        }
        sessionEnded = true
        return actions
    }

    fun onMediaItemTransition(
        newTrackId: String?,
        newDurationMs: Long,
        reason: TransitionReason,
        isPlayingNow: Boolean,
        sourceOverride: String? = null
    ): List<TelemetryAction> {
        val cleanNewId = newTrackId?.takeIf { it.isNotBlank() }

        // Same track stayed current during queue edit/reorder/append: preserve active session.
        if (reason == TransitionReason.PLAYLIST_CHANGED &&
            cleanNewId != null &&
            cleanNewId == sessionTrackId &&
            !sessionEnded
        ) {
            if (newDurationMs > 0L) {
                sessionDurationMs = newDurationMs
            }
            return emptyList()
        }

        val actions = ArrayList<TelemetryAction>(4)
        val outgoingId = sessionTrackId
        if (outgoingId != null && !sessionEnded) {
            if (isPlaying) {
                accumulateActivePlayDelta()
            }
            drainListeningTime(actions)
            val isNatural = reason == TransitionReason.AUTO ||
                reason == TransitionReason.REPEAT ||
                reason == TransitionReason.CROSSFADE_HANDOFF
            val isUserChange = reason == TransitionReason.SEEK ||
                reason == TransitionReason.PLAYLIST_CHANGED

            if (!errorOccurred) {
                if (isNatural && !completionRecorded && (hasStartedPlayingInSession || playRecorded)) {
                    evaluateCompletion(outgoingId, forceNaturalEnd = true)?.let { actions.add(it) }
                } else if (isUserChange &&
                    !completionRecorded &&
                    !skipRecorded &&
                    hasStartedPlayingInSession
                ) {
                    evaluateEarlySkip(outgoingId)?.let { actions.add(it) }
                }
            }
            if (hasStartedPlayingInSession || playRecorded) {
                val outcome = when {
                    errorOccurred -> PlayEventRecord.OUTCOME_ERROR
                    completionRecorded -> PlayEventRecord.OUTCOME_COMPLETED
                    skipRecorded -> PlayEventRecord.OUTCOME_EARLY_SKIP
                    else -> PlayEventRecord.OUTCOME_PARTIAL
                }
                emitPlayEventIfNeeded(actions, outgoingId, outcome)
            }
        } else {
            drainListeningTime(actions)
        }

        val incomingSource = sourceOverride ?: sourceForTransition(reason)
        startFreshSession(cleanNewId, newDurationMs, incomingSource)
        if (cleanNewId != null && isPlayingNow) {
            val nowElapsed = elapsedRealtimeMs()
            val startedAt = wallTimeMs()
            isPlaying = true
            hasStartedPlayingInSession = true
            lastTickElapsedMs = nowElapsed
            lastCheckpointElapsedMs = nowElapsed
            playRecorded = true
            sessionStartedAtMs = startedAt
            actions.add(TelemetryAction.PlayStarted(cleanNewId, startedAt))
        }
        return actions
    }

    fun onStop(positionMs: Long): List<TelemetryAction> {
        val actions = ArrayList<TelemetryAction>(3)
        if (isPlaying) {
            accumulateActivePlayDelta()
        }
        drainListeningTime(actions)
        val activeId = sessionTrackId
        val shouldFinalize = (hasStartedPlayingInSession || playRecorded) && activeId != null && !sessionEnded
        isPlaying = false
        lastTickElapsedMs = 0L
        if (shouldFinalize && activeId != null) {
            val outcome = when {
                errorOccurred -> PlayEventRecord.OUTCOME_ERROR
                completionRecorded -> PlayEventRecord.OUTCOME_COMPLETED
                skipRecorded -> PlayEventRecord.OUTCOME_EARLY_SKIP
                else -> PlayEventRecord.OUTCOME_PARTIAL
            }
            emitPlayEventIfNeeded(actions, activeId, outcome)
            actions.add(TelemetryAction.Checkpoint(activeId, positionMs.coerceAtLeast(0L)))
        }
        return actions
    }

    private fun startFreshSession(
        trackId: String?,
        durationMs: Long,
        source: String = PlayEventRecord.SOURCE_PLAYER
    ) {
        sessionTrackId = trackId
        sessionDurationMs = durationMs.coerceAtLeast(0L)
        sessionActivePlayMs = 0L
        sessionStartedAtMs = 0L
        sessionSource = source
        lastTickElapsedMs = 0L
        lastCheckpointElapsedMs = 0L
        isPlaying = false
        hasStartedPlayingInSession = false
        playRecorded = false
        completionRecorded = false
        skipRecorded = false
        errorOccurred = false
        sessionEnded = false
        playEventLogged = false
    }

    private fun emitPlayEventIfNeeded(
        actions: MutableList<TelemetryAction>,
        trackId: String,
        outcome: String
    ) {
        if (playEventLogged || trackId.isBlank()) return
        playEventLogged = true
        val startedAt = if (sessionStartedAtMs > 0L) sessionStartedAtMs else wallTimeMs()
        actions.add(
            TelemetryAction.PlayEventLogged(
                PlayEventRecord(
                    trackId = trackId,
                    startedAt = startedAt,
                    heardMs = sessionActivePlayMs.coerceAtLeast(0L),
                    durationMs = sessionDurationMs.coerceAtLeast(0L),
                    outcome = outcome,
                    source = sessionSource
                )
            )
        )
    }

    private fun sourceForTransition(reason: TransitionReason): String = when (reason) {
        TransitionReason.AUTO -> PlayEventRecord.SOURCE_AUTO
        TransitionReason.REPEAT -> PlayEventRecord.SOURCE_REPEAT
        TransitionReason.SEEK -> PlayEventRecord.SOURCE_SEEK
        TransitionReason.PLAYLIST_CHANGED -> PlayEventRecord.SOURCE_PLAYLIST_CHANGED
        TransitionReason.CROSSFADE_HANDOFF -> PlayEventRecord.SOURCE_CROSSFADE
    }

    private fun accumulateActivePlayDelta() {
        val nowElapsed = elapsedRealtimeMs()
        if (lastTickElapsedMs > 0L && nowElapsed >= lastTickElapsedMs) {
            val delta = (nowElapsed - lastTickElapsedMs).coerceAtMost(maxTickDeltaMs)
            sessionActivePlayMs += delta
            unflushedListeningMs += delta
        }
        lastTickElapsedMs = nowElapsed
    }

    private fun drainListeningTime(actions: MutableList<TelemetryAction>) {
        if (unflushedListeningMs > 0L) {
            actions.add(TelemetryAction.ListeningTimeDelta(unflushedListeningMs))
            unflushedListeningMs = 0L
        }
    }

    private fun evaluateCompletion(
        trackId: String,
        forceNaturalEnd: Boolean
    ): TelemetryAction.CompletionEvent? {
        if (completionRecorded) return null
        val dur = sessionDurationMs.coerceAtLeast(0L)
        val effectiveActiveMs = if (forceNaturalEnd && dur > 0L && sessionActivePlayMs >= SignalProcessor.MIN_ACTIVE_PLAY_MS) {
            maxOf(sessionActivePlayMs, dur)
        } else {
            sessionActivePlayMs
        }
        val rawEvent = RawPlaybackEvent(
            trackId = trackId,
            activePlayDurationMs = effectiveActiveMs,
            trackDurationMs = dur,
            wasScrubJump = false,
            wasUserSkip = false,
            timestampMs = wallTimeMs()
        )
        val signal = SignalProcessor.process(rawEvent)
        if (signal?.type == SignalType.COMPLETION_BOOST) {
            completionRecorded = true
            return TelemetryAction.CompletionEvent(rawEvent)
        }
        return null
    }

    private fun evaluateEarlySkip(trackId: String): TelemetryAction.EarlySkipEvent? {
        if (completionRecorded || skipRecorded) return null
        val rawEvent = RawPlaybackEvent(
            trackId = trackId,
            activePlayDurationMs = sessionActivePlayMs,
            trackDurationMs = sessionDurationMs.coerceAtLeast(0L),
            wasScrubJump = false,
            wasUserSkip = true,
            timestampMs = wallTimeMs()
        )
        val signal = SignalProcessor.process(rawEvent)
        if (signal?.type == SignalType.EARLY_SKIP_PENALTY) {
            skipRecorded = true
            return TelemetryAction.EarlySkipEvent(rawEvent)
        }
        return null
    }

    companion object {
        const val TICK_INTERVAL_MS: Long = 1_000L
        const val MAX_TICK_DELTA_MS: Long = 5_000L
        const val CHECKPOINT_INTERVAL_MS: Long = 5_000L
    }
}
