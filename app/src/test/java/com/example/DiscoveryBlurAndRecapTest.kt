package com.example

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.StableList
import com.example.data.Track
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.SmartMoodTag
import com.example.data.recap.ListeningRecapRenderer
import com.example.data.recap.RecapPeriod
import com.example.ui.components.BlurRenderMode
import com.example.ui.components.resolveSheetContainerColor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DiscoveryBlurAndRecapTest {

    private fun track(
        id: String,
        title: String,
        artist: String,
        genre: String,
        moodTag: SmartMoodTag,
        artworkPath: String? = null,
        isLossless: Boolean = false
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album $id",
        genre = genre,
        durationMs = 210_000L,
        localUriString = "content://media/external/audio/$id",
        folderPath = "/Music",
        moodTags = StableList(listOf(moodTag)),
        artworkPath = artworkPath,
        codec = if (isLossless) "FLAC" else "MP3"
    )

    private fun event(
        trackId: String,
        startedAt: Long,
        heardMs: Long,
        outcome: String = PlayEventRecord.OUTCOME_COMPLETED
    ) = PlayEventRecord(
        trackId = trackId,
        startedAt = startedAt,
        heardMs = heardMs,
        durationMs = 210_000L,
        outcome = outcome,
        source = PlayEventRecord.SOURCE_PLAYER
    )

    @Test
    fun `PreferencesRepository persists discoveryBalance and pauseListeningHistory with clamping`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = PreferencesRepository(context)
        repo.clearAllForTesting()

        assertEquals(0.5f, repo.discoveryBalanceFlow.first(), 0.001f)
        assertFalse(repo.pauseListeningHistoryFlow.first())

        repo.setDiscoveryBalance(0.85f)
        repo.setPauseListeningHistoryEnabled(true)

        assertEquals(0.85f, repo.discoveryBalanceFlow.first(), 0.001f)
        assertEquals(0.85f, PreferencesRepository.readStartupDiscoveryBalance(context), 0.001f)
        assertTrue(repo.pauseListeningHistoryFlow.first())
        assertTrue(repo.isPauseListeningHistoryEnabled())
        assertTrue(PreferencesRepository.readStartupPauseListeningHistory(context))

        // Clamp out-of-range and handle non-finite values safely
        repo.setDiscoveryBalance(1.8f)
        assertEquals(1.0f, repo.discoveryBalanceFlow.first(), 0.001f)

        repo.setDiscoveryBalance(-0.4f)
        assertEquals(0.0f, repo.discoveryBalanceFlow.first(), 0.001f)

        repo.setDiscoveryBalance(Float.NaN)
        assertEquals(PreferencesRepository.DEFAULT_DISCOVERY_BALANCE, repo.discoveryBalanceFlow.first(), 0.001f)

        repo.clearAllForTesting()
    }

    @Test
    fun `resolveSheetContainerColor makes Android 12 blur more translucent than tint fallback`() {
        val base = Color(0xFF1E1A22)
        val noneColor = resolveSheetContainerColor(base, BlurRenderMode.NONE)
        val fallbackColor = resolveSheetContainerColor(base, BlurRenderMode.TINT_FALLBACK)
        val blurColor = resolveSheetContainerColor(base, BlurRenderMode.RENDER_EFFECT_BLUR)

        assertEquals(1.0f, noneColor.alpha, 0.001f)
        assertTrue("Expected fallback alpha < 1f", fallbackColor.alpha < 1.0f)
        assertTrue(
            "Expected RENDER_EFFECT_BLUR alpha (${blurColor.alpha}) < TINT_FALLBACK alpha (${fallbackColor.alpha})",
            blurColor.alpha < fallbackColor.alpha
        )
    }

    @Test
    fun `buildPeriodRecap filters play_events strictly by 7-day and 30-day windows`() {
        val nowMs = 1_767_200_000_000L // fixed timestamp
        val day = RecommendationCore.ONE_DAY_MS

        val tWeekly = track("w1", "Weekly Hit", "Recent Artist", "Lo-Fi", SmartMoodTag.LATE_NIGHT, "/art/w1.jpg", isLossless = true)
        val tMonthlyOnly = track("m1", "Monthly Favorite", "Older Artist", "Jazz", SmartMoodTag.SOULFUL, "/art/m1.jpg", isLossless = false)
        val tAncient = track("old1", "Ancient Song", "Old Artist", "Rock", SmartMoodTag.UPBEAT, "/art/old.jpg", isLossless = true)

        val tracks = listOf(tWeekly, tMonthlyOnly, tAncient)
        val events = listOf(
            // Inside 7-day window
            event("w1", startedAt = nowMs - 1L * day, heardMs = 20 * 60_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED),
            event("w1", startedAt = nowMs - 3L * day, heardMs = 15 * 60_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED),
            // Error event inside window must be ignored
            event("w1", startedAt = nowMs - 2L * day, heardMs = 99 * 60_000L, outcome = PlayEventRecord.OUTCOME_ERROR),
            // Inside 30-day window but outside 7-day window
            event("m1", startedAt = nowMs - 10L * day, heardMs = 40 * 60_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED),
            event("m1", startedAt = nowMs - 15L * day, heardMs = 30 * 60_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED),
            event("m1", startedAt = nowMs - 20L * day, heardMs = 25 * 60_000L, outcome = PlayEventRecord.OUTCOME_PARTIAL),
            // Outside 30-day window (must be excluded from both)
            event("old1", startedAt = nowMs - 45L * day, heardMs = 180 * 60_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED),
            // Future timestamp (must be excluded)
            event("old1", startedAt = nowMs + 2L * day, heardMs = 60 * 60_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED)
        )

        val weekly = ListeningRecapRenderer.buildPeriodRecap(RecapPeriod.WEEKLY, events, tracks, nowMs)
        assertEquals(RecapPeriod.WEEKLY, weekly.period)
        assertEquals(2, weekly.completedPlays)
        assertEquals(35 * 60_000L, weekly.totalListeningMs)
        assertEquals("35m", weekly.totalListeningFormatted)
        assertEquals("Weekly Hit", weekly.topTrackTitle)
        assertEquals("Recent Artist", weekly.topArtist)
        assertEquals("Lo-Fi", weekly.topGenre)
        assertEquals("Nocturnal", weekly.topMood)
        assertEquals("/art/w1.jpg", weekly.topArtworkPath)
        assertEquals(1, weekly.topTracks.size)

        val monthly = ListeningRecapRenderer.buildPeriodRecap(RecapPeriod.MONTHLY, events, tracks, nowMs)
        assertEquals(RecapPeriod.MONTHLY, monthly.period)
        assertEquals(4, monthly.completedPlays)
        assertEquals(130 * 60_000L, monthly.totalListeningMs)
        assertEquals("2h 10m", monthly.totalListeningFormatted)
        assertEquals("Monthly Favorite", monthly.topTrackTitle)
        assertEquals("Older Artist", monthly.topArtist)
        assertEquals("Jazz", monthly.topGenre)
        assertEquals("Soulful", monthly.topMood)
        assertEquals(2, monthly.topTracks.size)
        assertEquals(50, monthly.hiFiPercentage)

        // Verify weekly bitmap renders cleanly with weekly period eyebrow
        val bmp = ListeningRecapRenderer.renderBitmap(weekly, displayTypeface = Typeface.DEFAULT)
        try {
            assertEquals(ListeningRecapRenderer.CARD_WIDTH_PX, bmp.width)
            assertEquals(ListeningRecapRenderer.CARD_HEIGHT_PX, bmp.height)
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun `buildPeriodRecap handles empty play_events gracefully`() {
        val recap = ListeningRecapRenderer.buildPeriodRecap(
            period = RecapPeriod.WEEKLY,
            playEvents = emptyList(),
            tracks = listOf(track("1", "Song", "Artist", "Pop", SmartMoodTag.UPBEAT)),
            nowMs = 1_767_200_000_000L
        )
        assertEquals(0, recap.completedPlays)
        assertEquals(0L, recap.totalListeningMs)
        assertEquals("< 1m", recap.totalListeningFormatted)
        assertEquals("Various", recap.topArtist)
        assertEquals("Local library", recap.topGenre)
        assertEquals("Balanced", recap.topMood)
        assertTrue(recap.topTracks.isEmpty())
    }
}
