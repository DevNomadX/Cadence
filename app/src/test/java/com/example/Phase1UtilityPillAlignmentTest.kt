package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.SleepTimerOption
import com.example.data.StableList
import com.example.data.ThemePreferences
import com.example.data.Track
import com.example.data.toStableList
import com.example.playback.PlaybackProgress
import com.example.ui.player.NowPlayingUiState
import com.example.ui.player.SleepTimerState
import com.example.ui.screens.NowPlayingScreen
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w960dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase1UtilityPillAlignmentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testTrack = Track(
        id = "phase1_track",
        title = "Midnight Drift",
        artist = "Kora Vale",
        album = "Evening Tapes",
        genre = "Ambient",
        durationMs = 248_000L,
        bpm = 86,
        playCount = 5,
        isFavorite = true
    )
    private val unmatchedPalette = ExpressivePalette.entries.first { it != testTrack.suggestedPalette }

    private fun renderAndAssertPills(
        width: Dp,
        height: Dp,
        fontScale: Float,
        sleepTimerFlow: MutableStateFlow<SleepTimerState> = MutableStateFlow(SleepTimerState()),
        palette: ExpressivePalette = ExpressivePalette.MATCHA
    ) {
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 64_000L, durationMs = testTrack.durationMs))
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale)
            ) {
                CadenceTheme(palette = palette, appearanceMode = AppearanceMode.LIGHT) {
                    Box(modifier = Modifier.size(width = width, height = height)) {
                        NowPlayingScreen(
                            uiState = NowPlayingUiState(
                                currentTrack = testTrack,
                                isPlaying = true,
                                isInitialLibraryLoaded = true,
                                queueTracks = listOf(testTrack).toStableList(),
                                currentQueueIndex = 0
                            ),
                            themePrefs = ThemePreferences(
                                palette = palette,
                                appearanceMode = AppearanceMode.LIGHT,
                                artworkShape = ExpressiveArtworkShape.SCALLOP
                            ),
                            progressFlow = progressFlow,
                            sleepTimerFlow = sleepTimerFlow,
                            playlists = StableList(),
                            onTogglePlayPause = {},
                            onNext = {},
                            onPrevious = {},
                            onSeek = {},
                            onToggleShuffle = {},
                            onCycleRepeat = {},
                            onToggleFavorite = {},
                            onMatchMood = {},
                            onCollapse = {},
                            onRequestLyrics = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertPillGeometry(label = "${width}x${height}@${fontScale}x")
    }

    private fun assertPillGeometry(label: String): Triple<Float, Float, Float> {
        val strip = composeRule.onNodeWithTag("utility_pill_strip").assertIsDisplayed().getUnclippedBoundsInRoot()
        val lyrics = composeRule.onNodeWithTag("lyrics_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val timer = composeRule.onNodeWithTag("timer_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val mood = composeRule.onNodeWithTag("match_mood_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val play = composeRule.onNodeWithTag("play_pause_button").assertIsDisplayed().getUnclippedBoundsInRoot()

        val stripW = (strip.right - strip.left).value
        val lyricsW = (lyrics.right - lyrics.left).value
        val timerW = (timer.right - timer.left).value
        val moodW = (mood.right - mood.left).value

        assertTrue("[$label] Pill strip width must be <= 400dp, was $stripW", stripW <= 400.5f)
        assertEquals("[$label] Lyrics and Timer width must match", lyricsW, timerW, 1.5f)
        assertEquals("[$label] Timer and Match Mood width must match", timerW, moodW, 1.5f)
        assertEquals("[$label] Lyrics pill height must be 48dp", 48f, (lyrics.bottom - lyrics.top).value, 1f)
        assertEquals("[$label] Timer pill height must be 48dp", 48f, (timer.bottom - timer.top).value, 1f)
        assertEquals("[$label] Match Mood pill height must be 48dp", 48f, (mood.bottom - mood.top).value, 1f)
        assertEquals("[$label] Gap Lyrics->Timer must be 8dp", 8f, (timer.left - lyrics.right).value, 1f)
        assertEquals("[$label] Gap Timer->Match Mood must be 8dp", 8f, (mood.left - timer.right).value, 1f)

        val topHeader = composeRule.onNodeWithTag("now_playing_top_header").assertIsDisplayed().getUnclippedBoundsInRoot()
        val leftInset = (lyrics.left - topHeader.left).value
        val rightInset = (topHeader.right - mood.right).value
        assertEquals("[$label] Left and right outer margins must be symmetric relative to controls above", leftInset, rightInset, 1.5f)
        if ((topHeader.right - topHeader.left).value <= 400.5f) {
            assertEquals("[$label] Lyrics pill left edge must match controls above", topHeader.left.value, lyrics.left.value, 1.5f)
            assertEquals("[$label] Match Mood pill right edge must match controls above", topHeader.right.value, mood.right.value, 1.5f)
        }

        val timerCenterX = (timer.left.value + timer.right.value) / 2f
        val playCenterX = (play.left.value + play.right.value) / 2f
        assertEquals("[$label] Timer centerX must match Play/Pause centerX", playCenterX, timerCenterX, 1.5f)
        return Triple(lyricsW, timerW, moodW)
    }

    @Test
    fun `narrow 360dp portrait normal font keeps equal pills centered under PlayPause`() {
        renderAndAssertPills(width = 360.dp, height = 640.dp, fontScale = 1.0f)
    }

    @Test
    fun `narrow 360dp portrait large font keeps equal pills centered under PlayPause`() {
        renderAndAssertPills(width = 360.dp, height = 640.dp, fontScale = 1.3f)
    }

    @Test
    fun `standard 393dp portrait normal font keeps equal pills centered under PlayPause`() {
        renderAndAssertPills(width = 393.dp, height = 840.dp, fontScale = 1.0f)
    }

    @Test
    fun `realme c25s 411dp portrait normal font aligns pill edges symmetrically with controls above`() {
        renderAndAssertPills(width = 411.dp, height = 914.dp, fontScale = 1.0f)
    }

    @Test
    fun `wide 900dp layout normal font caps strip at 400dp and centers Timer under PlayPause`() {
        renderAndAssertPills(width = 900.dp, height = 720.dp, fontScale = 1.0f)
    }

    @Test
    fun `wide 900dp layout large font caps strip at 400dp and centers Timer under PlayPause`() {
        renderAndAssertPills(width = 900.dp, height = 720.dp, fontScale = 1.3f)
    }

    @Test
    fun `dynamic label changes do not resize or shift any utility pill`() {
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 64_000L, durationMs = testTrack.durationMs))
        val sleepTimerFlow = MutableStateFlow(SleepTimerState())
        var activePalette by mutableStateOf(unmatchedPalette)

        composeRule.setContent {
            CadenceTheme(palette = activePalette, appearanceMode = AppearanceMode.LIGHT) {
                Box(modifier = Modifier.size(width = 360.dp, height = 640.dp)) {
                    NowPlayingScreen(
                        uiState = NowPlayingUiState(
                            currentTrack = testTrack,
                            isPlaying = true,
                            isInitialLibraryLoaded = true,
                            queueTracks = listOf(testTrack).toStableList(),
                            currentQueueIndex = 0
                        ),
                        themePrefs = ThemePreferences(
                            palette = activePalette,
                            appearanceMode = AppearanceMode.LIGHT,
                            artworkShape = ExpressiveArtworkShape.SCALLOP
                        ),
                        progressFlow = progressFlow,
                        sleepTimerFlow = sleepTimerFlow,
                        playlists = StableList(),
                        onTogglePlayPause = {},
                        onNext = {},
                        onPrevious = {},
                        onSeek = {},
                        onToggleShuffle = {},
                        onCycleRepeat = {},
                        onToggleFavorite = {},
                        onMatchMood = { activePalette = testTrack.suggestedPalette },
                        onCollapse = {},
                        onRequestLyrics = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val baseLyrics = composeRule.onNodeWithTag("lyrics_pill").getUnclippedBoundsInRoot()
        val baseTimer = composeRule.onNodeWithTag("timer_pill").getUnclippedBoundsInRoot()
        val baseMood = composeRule.onNodeWithTag("match_mood_pill").getUnclippedBoundsInRoot()
        assertPillGeometry("baseline_360dp")

        // Switch timer to countdown and match mood to synced
        sleepTimerFlow.value = SleepTimerState(option = SleepTimerOption.FIFTEEN_MIN, remainingMs = 895_000L)
        activePalette = testTrack.suggestedPalette
        composeRule.waitForIdle()

        val cdLyrics = composeRule.onNodeWithTag("lyrics_pill").getUnclippedBoundsInRoot()
        val cdTimer = composeRule.onNodeWithTag("timer_pill").getUnclippedBoundsInRoot()
        val cdMood = composeRule.onNodeWithTag("match_mood_pill").getUnclippedBoundsInRoot()
        assertPillGeometry("countdown_and_synced_360dp")

        assertEquals(baseLyrics.left.value, cdLyrics.left.value, 0.5f)
        assertEquals(baseLyrics.right.value, cdLyrics.right.value, 0.5f)
        assertEquals(baseTimer.left.value, cdTimer.left.value, 0.5f)
        assertEquals(baseTimer.right.value, cdTimer.right.value, 0.5f)
        assertEquals(baseMood.left.value, cdMood.left.value, 0.5f)
        assertEquals(baseMood.right.value, cdMood.right.value, 0.5f)

        // Switch timer to END_OF_TRACK ("Track end")
        sleepTimerFlow.value = SleepTimerState(option = SleepTimerOption.END_OF_TRACK, remainingMs = null)
        composeRule.waitForIdle()

        val endTimer = composeRule.onNodeWithTag("timer_pill").getUnclippedBoundsInRoot()
        val endMood = composeRule.onNodeWithTag("match_mood_pill").getUnclippedBoundsInRoot()
        assertEquals(baseTimer.left.value, endTimer.left.value, 0.5f)
        assertEquals(baseTimer.right.value, endTimer.right.value, 0.5f)
        assertEquals(baseMood.left.value, endMood.left.value, 0.5f)
        assertEquals(baseMood.right.value, endMood.right.value, 0.5f)
    }
}
