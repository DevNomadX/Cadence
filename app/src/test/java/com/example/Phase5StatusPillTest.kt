package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.RepeatMode
import com.example.data.SleepTimerOption
import com.example.data.Track
import com.example.playback.AudioOutputState
import com.example.playback.PlaybackProgress
import com.example.ui.components.BlurRenderMode
import com.example.ui.components.LocalBlurEffectsEnabled
import com.example.ui.components.resolveUnifiedGlassSurfaceColor
import com.example.ui.player.SleepTimerState
import com.example.ui.screens.NowPlayingTopBar
import com.example.ui.screens.StatusPillSecondaryKind
import com.example.ui.screens.resolveStatusPillSecondaryState
import com.example.ui.screens.resolveUpcomingTrackTitle
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressivePalette
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.colorScheme
import com.example.ui.theme.contrastRatio
import com.example.ui.theme.ensureReadableContrast
import com.example.ui.theme.opaqueOver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class Phase5StatusPillTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testTrack(id: String, title: String) = Track(
        id = id,
        title = title,
        artist = "Artist $id",
        album = "Album $id",
        durationMs = 180_000L,
        suggestedPalette = ExpressivePalette.DEFAULT
    )

    @Test
    fun priorityOrder_loadingBeatsSleepNextAndSource() {
        val state = resolveStatusPillSecondaryState(
            hasTrack = true,
            isPreparing = true,
            sleepRemainingMs = 25_000L,
            positionMs = 175_000L,
            durationMs = 180_000L,
            nextTrackTitle = "Next Song",
            queueSourceLabel = "Daily Picks",
            fallbackSourceLabel = "Album"
        )
        assertEquals(StatusPillSecondaryKind.LOADING, state.kind)
    }

    @Test
    fun priorityOrder_sleepTimerUnderMinuteBeatsNextAndSource() {
        val at59s = resolveStatusPillSecondaryState(
            hasTrack = true,
            isPreparing = false,
            sleepRemainingMs = 59_500L,
            positionMs = 170_000L,
            durationMs = 180_000L,
            nextTrackTitle = "Next Song",
            queueSourceLabel = "Daily Picks",
            fallbackSourceLabel = "Album"
        )
        assertEquals(StatusPillSecondaryKind.SLEEP_TIMER_SECONDS, at59s.kind)
        assertEquals(59, at59s.sleepSecondsRemaining)

        // Exactly 60s is NOT "< 1m", so Next wins in final 15s
        val at60s = resolveStatusPillSecondaryState(
            hasTrack = true,
            isPreparing = false,
            sleepRemainingMs = 60_000L,
            positionMs = 170_000L,
            durationMs = 180_000L,
            nextTrackTitle = "Next Song",
            queueSourceLabel = "Daily Picks",
            fallbackSourceLabel = "Album"
        )
        assertEquals(StatusPillSecondaryKind.NEXT_TRACK, at60s.kind)
        assertEquals("Next Song", at60s.nextTrackTitle)
    }

    @Test
    fun priorityOrder_nextTrackOnlyInLast15SecondsAndFallsBackToSource() {
        val early = resolveStatusPillSecondaryState(
            hasTrack = true,
            isPreparing = false,
            sleepRemainingMs = null,
            positionMs = 164_999L,
            durationMs = 180_000L,
            nextTrackTitle = "Upcoming Track",
            queueSourceLabel = "Song Radio",
            fallbackSourceLabel = "Album"
        )
        assertEquals(StatusPillSecondaryKind.SOURCE, early.kind)
        assertEquals("Song Radio", early.sourceText)

        val insideWindow = resolveStatusPillSecondaryState(
            hasTrack = true,
            isPreparing = false,
            sleepRemainingMs = null,
            positionMs = 165_000L,
            durationMs = 180_000L,
            nextTrackTitle = "Upcoming Track",
            queueSourceLabel = "Song Radio",
            fallbackSourceLabel = "Album"
        )
        assertEquals(StatusPillSecondaryKind.NEXT_TRACK, insideWindow.kind)
        assertEquals("Upcoming Track", insideWindow.nextTrackTitle)

        val fallback = resolveStatusPillSecondaryState(
            hasTrack = true,
            isPreparing = false,
            sleepRemainingMs = null,
            positionMs = 20_000L,
            durationMs = 180_000L,
            nextTrackTitle = null,
            queueSourceLabel = "   ",
            fallbackSourceLabel = "Fallback Album"
        )
        assertEquals(StatusPillSecondaryKind.SOURCE, fallback.kind)
        assertEquals("Fallback Album", fallback.sourceText)
    }

    @Test
    fun resolveUpcomingTrackTitle_respectsRepeatModes() {
        val queue = listOf(testTrack("1", "One"), testTrack("2", "Two"))
        assertEquals("Two", resolveUpcomingTrackTitle(queue, 0, RepeatMode.OFF))
        assertNull(resolveUpcomingTrackTitle(queue, 1, RepeatMode.OFF))
        assertEquals("One", resolveUpcomingTrackTitle(queue, 1, RepeatMode.ALL))
        assertNull(resolveUpcomingTrackTitle(queue, 0, RepeatMode.ONE))
        assertNull(resolveUpcomingTrackTitle(listOf(queue.first()), 0, RepeatMode.ALL))
    }

    @Test
    fun preferencesRepository_persistsAndCapsQueueSourceLabel() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = PreferencesRepository(context)
        repo.clearAllForTesting()

        repo.setQueueSourceLabel("  Midnight Synth Mix  ")
        assertEquals("Midnight Synth Mix", PreferencesRepository.readStartupQueueSourceLabel(context))
        assertEquals("Midnight Synth Mix", repo.queueSourceLabelFlow.first())

        val tooLong = "A".repeat(PreferencesRepository.MAX_QUEUE_SOURCE_LABEL_LENGTH + 25)
        repo.setQueueSourceLabel(tooLong)
        assertEquals(
            PreferencesRepository.MAX_QUEUE_SOURCE_LABEL_LENGTH,
            PreferencesRepository.readStartupQueueSourceLabel(context).length
        )
    }

    @Test
    fun topBarStatusPill_fits360dpOpensQueueAndUpdatesPriorityMessages() {
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 30_000L, durationMs = 180_000L))
        val sleepFlow = MutableStateFlow(SleepTimerState())
        var queueOpened = 0

        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.COBALT, appearanceMode = AppearanceMode.DARK) {
                CompositionLocalProvider(
                    LocalPerformanceMode provides false,
                    LocalBlurEffectsEnabled provides true
                ) {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .padding(horizontal = 20.dp)
                    ) {
                        NowPlayingTopBar(
                            hasTrack = true,
                            isPlaying = true,
                            isPreparing = false,
                            audioOutputState = AudioOutputState(),
                            onCollapse = {},
                            onOpenAudioOutput = {},
                            onOpenQueue = { queueOpened++ },
                            progressFlow = progressFlow,
                            sleepTimerFlow = sleepFlow,
                            fallbackDurationMs = 180_000L,
                            nextTrackTitle = "Solar Drift With A Very Long Title",
                            queueSourceLabel = "Very Long Playlist Source Label",
                            fallbackSourceLabel = "Queue"
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("now_playing_status_line1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("NOW PLAYING", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Very Long Playlist Source Label", useUnmergedTree = true).assertIsDisplayed()

        val minimize = composeRule.onNodeWithTag("collapse_now_playing_button").getUnclippedBoundsInRoot()
        val pill = composeRule.onNodeWithTag("now_playing_status_pill").getUnclippedBoundsInRoot()
        val output = composeRule.onNodeWithTag("audio_output_button").getUnclippedBoundsInRoot()
        assertTrue("Status pill touch target must be >= 48dp", (pill.bottom - pill.top).value >= 47f)
        assertTrue("Status pill must not overlap minimize button", pill.left > minimize.right)
        assertTrue("Status pill must not overlap audio output button", pill.right < output.left)

        composeRule.onNodeWithTag("now_playing_status_pill").assertHasNoClickAction()
        composeRule.onNodeWithTag("queue_button").performClick()
        assertEquals(1, queueOpened)

        // Transition into last 15s -> shows Next: <title>
        progressFlow.value = PlaybackProgress(positionMs = 170_000L, durationMs = 180_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Next: Solar Drift With A Very Long Title", useUnmergedTree = true).assertIsDisplayed()

        // Sleep timer < 1m overrides Next track preview
        sleepFlow.value = SleepTimerState(option = SleepTimerOption.FIFTEEN_MIN, remainingMs = 42_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sleep in 42s", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun topBarStatusPill_performanceModeAndWaveformContrastSafe() {
        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.PEACH_BLOSSOM, appearanceMode = AppearanceMode.LIGHT) {
                CompositionLocalProvider(
                    LocalPerformanceMode provides true,
                    LocalBlurEffectsEnabled provides true
                ) {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .padding(horizontal = 20.dp)
                    ) {
                        NowPlayingTopBar(
                            hasTrack = true,
                            isPlaying = true,
                            isPreparing = false,
                            audioOutputState = AudioOutputState(),
                            onCollapse = {},
                            onOpenAudioOutput = {},
                            onOpenQueue = {},
                            queueSourceLabel = "Song Radio",
                            fallbackSourceLabel = "Queue"
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("now_playing_status_waveform", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Song Radio", useUnmergedTree = true).assertIsDisplayed()

        // Verify waveform contrast helper guarantees >= 3.0f across all palettes in light and dark mode
        ExpressivePalette.entries.forEach { palette ->
            listOf(false, true).forEach { dark ->
                val scheme = palette.colorScheme(dark)
                val glass = resolveUnifiedGlassSurfaceColor(
                    surfaceContainerHigh = scheme.surfaceContainerHigh,
                    primary = scheme.primary,
                    background = scheme.background,
                    mode = BlurRenderMode.RENDER_EFFECT_BLUR
                )
                val effectiveBg = glass.opaqueOver(scheme.background, glass.alpha)
                val tint = ensureReadableContrast(
                    preferred = scheme.primary,
                    background = effectiveBg,
                    minRatio = 3.0f
                )
                val ratio = contrastRatio(tint, effectiveBg)
                assertTrue(
                    "Waveform tint contrast for ${palette.id} dark=$dark was $ratio (<3.0)",
                    ratio >= 3.0f
                )
            }
        }
    }
}
