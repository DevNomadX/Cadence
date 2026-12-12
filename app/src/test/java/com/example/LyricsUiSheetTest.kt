package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.Track
import com.example.data.lyrics.LyricsParser
import com.example.data.lyrics.LyricsUiState
import com.example.playback.PlaybackProgress
import com.example.ui.components.LyricsSheetContent
import com.example.ui.theme.CadenceTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LyricsUiSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `renders Arabic word-synced lyrics cleanly with single-Text AnnotatedString and tap-to-seek`() {
        val rawElrc = """
            [00:03.72] v1: <00:03.729>يا<00:04.525> تهبي <00:04.812>رياح<00:05.244> الحياة<>
            [00:08.00] bg: <00:08.100>آه <00:08.700>يا ليلي<>
        """.trimIndent()

        val parsed = LyricsParser.parse(rawElrc, trackId = "ar-ui-1", sourceOrigin = "Embedded")
        val track = Track(
            id = "ar-ui-1",
            title = "رياح الحياة",
            artist = "Cadence Artist",
            album = "Offline",
            durationMs = 180_000L
        )
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 4_600L, durationMs = 180_000L))
        var seekTargetMs = -1L

        composeRule.setContent {
            CadenceTheme {
                LyricsSheetContent(
                    track = track,
                    lyricsState = LyricsUiState.Available(parsed),
                    progressFlow = progressFlow,
                    onSeekToMs = { seekTargetMs = it },
                    isPlaying = false,
                    playbackSpeed = 1.0f
                )
            }
        }

        // Source badge shows accurate Word-synced origin
        composeRule.onNodeWithTag("lyrics_source_badge")
            .assertIsDisplayed()
            .assertTextContains("Word-synced • Embedded")

        // Active Arabic line renders in a single Text node with clean text and zero raw tags
        composeRule.onNodeWithTag("lyric_line_0")
            .assertIsDisplayed()
            .assertTextContains("يا تهبي رياح الحياة")
        composeRule.onNodeWithTag("lyric_word_synced_active", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("يا تهبي رياح الحياة")

        composeRule.onNodeWithText("v1:", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("<00:03.729>", substring = true).assertDoesNotExist()

        // Tap second (background vocal) line to seek directly to 8000ms
        composeRule.onNodeWithTag("lyric_line_1")
            .assertIsDisplayed()
            .performClick()

        assertEquals(8_000L, seekTargetMs)
    }
}
