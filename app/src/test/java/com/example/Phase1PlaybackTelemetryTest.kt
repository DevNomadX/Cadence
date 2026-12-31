package com.example

import android.app.Application
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.Track
import com.example.data.db.CadenceDatabase
import com.example.data.db.TrackEntity
import com.example.data.intelligence.RawPlaybackEvent
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.SignalProcessor
import com.example.data.intelligence.SignalType
import com.example.data.intelligence.TimeOfDayCategory
import com.example.data.intelligence.TrackFeatureMatrix
import com.example.data.library.LibraryRepository
import com.example.playback.CadencePlaybackService
import com.example.playback.PlaybackTelemetrySink
import com.example.playback.PlaybackTelemetryTracker
import com.example.playback.TelemetryAction
import com.example.playback.TransitionReason
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase1PlaybackTelemetryTest {

    private class FakeClock(
        var elapsedMs: Long = 10_000L,
        var wallMs: Long = 1_760_000_000_000L
    ) {
        fun advance(ms: Long) {
            elapsedMs += ms
            wallMs += ms
        }
    }

    private fun advanceInSteps(
        tracker: PlaybackTelemetryTracker,
        clock: FakeClock,
        trackId: String,
        durationMs: Long,
        totalMs: Long,
        stepMs: Long = 1_000L,
        startPositionMs: Long = 0L
    ): List<TelemetryAction> {
        val emitted = mutableListOf<TelemetryAction>()
        var elapsed = 0L
        while (elapsed < totalMs) {
            val delta = minOf(stepMs, totalMs - elapsed)
            clock.advance(delta)
            elapsed += delta
            emitted += tracker.onTick(
                trackId = trackId,
                durationMs = durationMs,
                positionMs = startPositionMs + elapsed
            )
        }
        return emitted
    }

    @Test
    fun `startup queue restore emits zero telemetry events and preserves saved position`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        val onRestore = tracker.onMediaItemTransition(
            newTrackId = "t1",
            newDurationMs = 200_000L,
            reason = TransitionReason.PLAYLIST_CHANGED,
            isPlayingNow = false
        )
        assertTrue("Queue restore must not emit any events, got $onRestore", onRestore.isEmpty())

        val onPaused = tracker.onIsPlayingChanged(
            isPlaying = false,
            trackId = "t1",
            durationMs = 200_000L,
            positionMs = 0L
        )
        assertTrue("Restored paused state must not emit checkpoint, got $onPaused", onPaused.isEmpty())
    }

    @Test
    fun `play is recorded exactly once across pause resume and same-track queue edits`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        // Start playback
        val started = tracker.onIsPlayingChanged(true, "t1", 180_000L, 0L)
        assertEquals(1, started.filterIsInstance<TelemetryAction.PlayStarted>().size)

        // Listen 8s, pause, resume
        advanceInSteps(tracker, clock, "t1", 180_000L, 8_000L)
        val paused = tracker.onIsPlayingChanged(false, "t1", 180_000L, 8_000L)
        assertEquals(1, paused.filterIsInstance<TelemetryAction.Checkpoint>().size)

        clock.advance(30_000L)
        val resumed = tracker.onIsPlayingChanged(true, "t1", 180_000L, 8_000L)
        assertEquals(0, resumed.filterIsInstance<TelemetryAction.PlayStarted>().size)

        // Queue reorder / append keeping same track active
        val edited = tracker.onMediaItemTransition("t1", 180_000L, TransitionReason.PLAYLIST_CHANGED, isPlayingNow = true)
        assertTrue("Same-track queue edit must preserve session, got $edited", edited.isEmpty())
    }

    @Test
    fun `early skip recorded once on notification seek and on switching queue`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        // Notification/headset/queue-tap skip (SEEK) at 12s of 200s
        tracker.onIsPlayingChanged(true, "t1", 200_000L, 0L)
        advanceInSteps(tracker, clock, "t1", 200_000L, 12_000L)
        val seekSkip = tracker.onMediaItemTransition("t2", 180_000L, TransitionReason.SEEK, isPlayingNow = true)
        val skips1 = seekSkip.filterIsInstance<TelemetryAction.EarlySkipEvent>()
        assertEquals(1, skips1.size)
        assertEquals("t1", skips1.first().event.trackId)
        assertEquals(1, seekSkip.filterIsInstance<TelemetryAction.PlayStarted>().size)
        assertEquals("t2", seekSkip.filterIsInstance<TelemetryAction.PlayStarted>().first().trackId)

        // Switching to a different queue/song (PLAYLIST_CHANGED) at 10s of 180s
        advanceInSteps(tracker, clock, "t2", 180_000L, 10_000L)
        val queueSkip = tracker.onMediaItemTransition("t3", 210_000L, TransitionReason.PLAYLIST_CHANGED, isPlayingNow = false)
        val skips2 = queueSkip.filterIsInstance<TelemetryAction.EarlySkipEvent>()
        assertEquals(1, skips2.size)
        assertEquals("t2", skips2.first().event.trackId)
        // Not yet playing t3 (still buffering), so no PlayStarted yet
        assertEquals(0, queueSkip.filterIsInstance<TelemetryAction.PlayStarted>().size)

        // Buffering finishes -> t3 starts playing once
        val t3Start = tracker.onIsPlayingChanged(true, "t3", 210_000L, 0L)
        assertEquals(1, t3Start.filterIsInstance<TelemetryAction.PlayStarted>().size)
    }

    @Test
    fun `early skip ignored under 5s and above 45s cap on long tracks`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        // 3s tap -> ignored
        tracker.onIsPlayingChanged(true, "short_tap", 200_000L, 0L)
        advanceInSteps(tracker, clock, "short_tap", 200_000L, 3_000L)
        val tapActions = tracker.onMediaItemTransition("long_track", 600_000L, TransitionReason.SEEK, isPlayingNow = true)
        assertEquals(0, tapActions.filterIsInstance<TelemetryAction.EarlySkipEvent>().size)

        // 50s on 10-min track -> past 45s cap, neutral
        advanceInSteps(tracker, clock, "long_track", 600_000L, 50_000L)
        val longActions = tracker.onMediaItemTransition("next", 180_000L, TransitionReason.SEEK, isPlayingNow = true)
        assertEquals(0, longActions.filterIsInstance<TelemetryAction.EarlySkipEvent>().size)
    }

    @Test
    fun `scrubbing never inflates active play time into completion`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        tracker.onIsPlayingChanged(true, "t1", 200_000L, 0L)
        advanceInSteps(tracker, clock, "t1", 200_000L, 8_000L)
        // User scrubs from 8s to 190s (95%)
        tracker.onSeek("t1", isSameTrack = true, positionMs = 190_000L, isUserSeek = true)
        val afterScrub = tracker.onTick("t1", 200_000L, 190_500L)
        assertEquals(0, afterScrub.filterIsInstance<TelemetryAction.CompletionEvent>().size)

        // Skipping right after scrubbing still registers as early skip (8s active play)
        val skipped = tracker.onMediaItemTransition("t2", 200_000L, TransitionReason.SEEK, isPlayingNow = true)
        assertEquals(1, skipped.filterIsInstance<TelemetryAction.EarlySkipEvent>().size)
    }

    @Test
    fun `completion recorded exactly once across 80 percent threshold and natural end`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        tracker.onIsPlayingChanged(true, "t1", 100_000L, 0L)
        val ticks = advanceInSteps(tracker, clock, "t1", 100_000L, 82_000L)
        val completions = ticks.filterIsInstance<TelemetryAction.CompletionEvent>()
        assertEquals(1, completions.size)

        val autoNext = tracker.onMediaItemTransition("t2", 100_000L, TransitionReason.AUTO, isPlayingNow = true)
        assertEquals(0, autoNext.filterIsInstance<TelemetryAction.CompletionEvent>().size)
        assertEquals(0, autoNext.filterIsInstance<TelemetryAction.EarlySkipEvent>().size)
        assertEquals(1, autoNext.filterIsInstance<TelemetryAction.PlayStarted>().size)
    }

    @Test
    fun `crossfade handoff counts as completion not skip and repeat starts new play`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        tracker.onIsPlayingChanged(true, "t1", 100_000L, 0L)
        advanceInSteps(tracker, clock, "t1", 100_000L, 20_000L)
        // Crossfade handoff from t1 to t2 (even if active play was shorter than 80%, e.g. user scrubbed near end)
        val handoff = tracker.onMediaItemTransition("t2", 100_000L, TransitionReason.CROSSFADE_HANDOFF, isPlayingNow = true)
        assertEquals(1, handoff.filterIsInstance<TelemetryAction.CompletionEvent>().size)
        assertEquals(0, handoff.filterIsInstance<TelemetryAction.EarlySkipEvent>().size)
        assertEquals(1, handoff.filterIsInstance<TelemetryAction.PlayStarted>().size)

        // Repeat One restarts same track ID as a new session with completion + new play
        advanceInSteps(tracker, clock, "t2", 100_000L, 25_000L)
        val repeated = tracker.onMediaItemTransition("t2", 100_000L, TransitionReason.REPEAT, isPlayingNow = true)
        assertEquals(1, repeated.filterIsInstance<TelemetryAction.CompletionEvent>().size)
        assertEquals(1, repeated.filterIsInstance<TelemetryAction.PlayStarted>().size)
        assertEquals(0, repeated.filterIsInstance<TelemetryAction.EarlySkipEvent>().size)
    }

    @Test
    fun `player error suppresses early skip penalty on auto skip`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        tracker.onIsPlayingChanged(true, "bad_file", 200_000L, 0L)
        advanceInSteps(tracker, clock, "bad_file", 200_000L, 10_000L)
        tracker.onPlayerError()
        val recoveryTransition = tracker.onMediaItemTransition("good_file", 200_000L, TransitionReason.SEEK, isPlayingNow = true)
        assertEquals(0, recoveryTransition.filterIsInstance<TelemetryAction.EarlySkipEvent>().size)
        assertEquals(1, recoveryTransition.filterIsInstance<TelemetryAction.PlayStarted>().size)
    }

    @Test
    fun `state ended followed by replay records a fresh play`() {
        val clock = FakeClock()
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { clock.elapsedMs },
            wallTimeMs = { clock.wallMs }
        )

        tracker.onIsPlayingChanged(true, "t1", 100_000L, 0L)
        advanceInSteps(tracker, clock, "t1", 100_000L, 30_000L)
        val ended = tracker.onPlaybackEnded("t1", 100_000L)
        assertEquals(1, ended.filterIsInstance<TelemetryAction.CompletionEvent>().size)

        val replayed = tracker.onIsPlayingChanged(true, "t1", 100_000L, 0L)
        assertEquals(1, replayed.filterIsInstance<TelemetryAction.PlayStarted>().size)
    }

    @Test
    fun `service tracks telemetry via listener without UI controller attached`() = runBlocking {
        val controller = Robolectric.buildService(CadencePlaybackService::class.java).create()
        val service = controller.get()
        try {
            val clock = FakeClock()
            val tracker = PlaybackTelemetryTracker(
                elapsedRealtimeMs = { clock.elapsedMs },
                wallTimeMs = { clock.wallMs }
            )
            val recordedPlays = mutableListOf<String>()
            val recordedEvents = mutableListOf<RawPlaybackEvent>()
            val sink = object : PlaybackTelemetrySink {
                override suspend fun onPlayStarted(trackId: String, timestampMs: Long) {
                    recordedPlays.add(trackId)
                }

                override suspend fun onPlaybackEvent(event: RawPlaybackEvent) {
                    recordedEvents.add(event)
                }

                override suspend fun onPositionCheckpoint(trackId: String, positionMs: Long) = Unit
            }
            service.setTelemetryForTesting(tracker, sink)

            val player = service.playerForTesting!!
            val item1 = MediaItem.Builder().setMediaId("svc_t1").setUri(Uri.parse("file:///t1.mp3")).build()
            val item2 = MediaItem.Builder().setMediaId("svc_t2").setUri(Uri.parse("file:///t2.mp3")).build()
            player.setMediaItems(listOf(item1, item2))

            // Simulate cold-start restore -> zero events
            service.listenerForTesting.onMediaItemTransition(item1, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
            delay(50L)
            assertTrue(recordedPlays.isEmpty())
            assertTrue(recordedEvents.isEmpty())

            // Simulate playback start without PlaybackController connected
            service.listenerForTesting.onIsPlayingChanged(true)
            // Also directly drive transition for deterministic fake-clock skip check
            clock.advance(5_000L)
            tracker.onTick("svc_t1", 200_000L, 5_000L)
            clock.advance(5_000L)
            tracker.onTick("svc_t1", 200_000L, 10_000L)
            service.listenerForTesting.onMediaItemTransition(item2, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)

            delay(100L)
            assertEquals("Service must record play once without UI", listOf("svc_t1"), recordedPlays)
            assertEquals(1, recordedEvents.size)
            assertEquals("svc_t1", recordedEvents.first().trackId)
            assertEquals(SignalType.EARLY_SKIP_PENALTY, SignalProcessor.process(recordedEvents.first())?.type)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `persisted Room counters are not double counted by RecommendationCore`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, CadenceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = PreferencesRepository(app)
            val repo = LibraryRepository(app, prefs, injectedDatabase = db)
            val baseTrack = Track(
                id = "dc_1",
                title = "Single Count Track",
                artist = "Test Artist",
                album = "Album",
                genre = "Ambient",
                durationMs = 200_000L,
                playCount = 4,
                completedPlayCount = 4,
                skipCount = 0,
                lastPlayedAt = 1_760_000_000_000L - 86_400_000L
            )
            db.trackDao().upsertTracks(listOf(TrackEntity.fromDomain(baseTrack)))

            val nowMs = 1_760_000_000_000L
            repo.recordTrackPlay("dc_1", nowMs)
            val skipEvent = RawPlaybackEvent(
                trackId = "dc_1",
                activePlayDurationMs = 12_000L,
                trackDurationMs = 200_000L,
                wasUserSkip = true,
                timestampMs = nowMs + 12_000L
            )
            val skipSignal = repo.processPlaybackEvent(skipEvent)
            assertEquals(SignalType.EARLY_SKIP_PENALTY, skipSignal?.type)

            val fromRoom = repo.getAllTracksOnce().single { it.id == "dc_1" }
            assertEquals(5, fromRoom.playCount)
            assertEquals(4, fromRoom.completedPlayCount)
            assertEquals(1, fromRoom.skipCount)

            // Scoring directly from Room counters (empty extra signals) matches exact single-skip score
            val roomOnlyScore = RecommendationCore.computeAffinityScores(
                matrix = TrackFeatureMatrix.fromTracks(listOf(fromRoom)),
                signals = emptyList(),
                nowMs = nowMs + 60_000L,
                timeOfDay = TimeOfDayCategory.AFTERNOON
            ).single()

            // Confirm adding the already-persisted signal again would unfairly lower the score
            val doubleCountedScore = RecommendationCore.computeAffinityScores(
                matrix = TrackFeatureMatrix.fromTracks(listOf(fromRoom)),
                signals = listOf(skipSignal!!),
                nowMs = nowMs + 60_000L,
                timeOfDay = TimeOfDayCategory.AFTERNOON
            ).single()

            assertTrue(
                "Expected roomOnlyScore > 0f, was $roomOnlyScore",
                roomOnlyScore > 0f
            )
            assertTrue(
                "Passing already-persisted signals double-counts penalty ($doubleCountedScore < $roomOnlyScore)",
                roomOnlyScore > doubleCountedScore
            )
        } finally {
            db.close()
        }
    }
}
