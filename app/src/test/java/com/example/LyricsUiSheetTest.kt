package com.example

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontWeight
import com.example.data.Track
import com.example.data.lyrics.LyricsParser
import com.example.data.lyrics.LyricsUiState
import com.example.playback.PlaybackProgress
import com.example.ui.components.LyricsSheetContent
import com.example.ui.theme.CadenceTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun `standard LRC active line advances from 0ms to 4000ms to 8000ms without locking auto-scroll`() {
        val rawLrc = """
            [00:00.00] Opening verse at zero
            [00:04.00] Second line at four seconds
            [00:08.00] Third line at eight seconds
        """.trimIndent()

        val parsed = LyricsParser.parse(rawLrc, trackId = "lrc-live-1", sourceOrigin = ".lrc")
        val track = Track(
            id = "lrc-live-1",
            title = "Live Sync Track",
            artist = "Cadence",
            album = "Offline",
            durationMs = 180_000L
        )
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 0L, durationMs = 180_000L))

        composeRule.setContent {
            CadenceTheme {
                LyricsSheetContent(
                    track = track,
                    lyricsState = LyricsUiState.Available(parsed),
                    progressFlow = progressFlow,
                    onSeekToMs = {},
                    isPlaying = false,
                    playbackSpeed = 1.0f
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_line_0").assertIsSelected()
        composeRule.onNodeWithTag("lyric_line_1").assertIsNotSelected()
        composeRule.onNodeWithTag("lyric_line_2").assertIsNotSelected()
        // Sync pill must never appear on initial open before the user drags the list
        composeRule.onNodeWithTag("lyrics_resume_sync_button").assertDoesNotExist()

        // Advance to 4000ms -> line 1 becomes active; auto-scroll stays unlocked (no Resume Sync pill)
        progressFlow.value = PlaybackProgress(positionMs = 4_000L, durationMs = 180_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_line_0").assertIsNotSelected()
        composeRule.onNodeWithTag("lyric_line_1").assertIsSelected()
        composeRule.onNodeWithTag("lyric_line_2").assertIsNotSelected()
        composeRule.onNodeWithTag("lyrics_resume_sync_button").assertDoesNotExist()

        // Advance to 8000ms -> line 2 becomes active; auto-scroll still unlocked
        progressFlow.value = PlaybackProgress(positionMs = 8_000L, durationMs = 180_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_line_0").assertIsNotSelected()
        composeRule.onNodeWithTag("lyric_line_1").assertIsNotSelected()
        composeRule.onNodeWithTag("lyric_line_2").assertIsSelected()
        composeRule.onNodeWithTag("lyrics_resume_sync_button").assertDoesNotExist()

        // Backward seek to 1200ms -> line 0 becomes active again
        progressFlow.value = PlaybackProgress(positionMs = 1_200L, durationMs = 180_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_line_0").assertIsSelected()
        composeRule.onNodeWithTag("lyric_line_2").assertIsNotSelected()
    }

    @Test
    fun `word-synced ELRC advances active line and word highlight spans via 48ms live ticker`() {
        val rawElrc = """
            [00:00.00] <00:00.200>First <00:01.200>synced <00:02.400>phrase<>
            [00:04.00] <00:04.100>Second <00:05.200>karaoke <00:06.400>verse<>
            [00:08.00] <00:08.100>Final <00:08.800>refrain<>
        """.trimIndent()

        val parsed = LyricsParser.parse(rawElrc, trackId = "elrc-live-1", sourceOrigin = "Embedded")
        val track = Track(
            id = "elrc-live-1",
            title = "Karaoke Flow",
            artist = "Cadence",
            album = "Offline",
            durationMs = 180_000L
        )
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 0L, durationMs = 180_000L))
        var livePlayerPositionMs = 0L
        val visibilitySignals = mutableListOf<Boolean>()

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                CadenceTheme {
                    LyricsSheetContent(
                        track = track,
                        lyricsState = LyricsUiState.Available(parsed),
                        progressFlow = progressFlow,
                        onSeekToMs = {},
                        isPlaying = true,
                        playbackSpeed = 1.0f,
                        onVisibilityChanged = { visibilitySignals += it },
                        onQueryLivePositionMs = { livePlayerPositionMs }
                    )
                }
            }

            composeRule.mainClock.advanceTimeBy(100L)
            assertTrue(visibilitySignals.contains(true))
            composeRule.onNodeWithTag("lyric_line_0").assertIsSelected()

            // At 0ms: word 0 and word 2 are both still upcoming (same upcoming color, Medium weight)
            val atZero = composeRule
                .onNodeWithTag("lyric_word_synced_active", useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .first()
            assertEquals(3, atZero.spanStyles.size)
            assertEquals(atZero.spanStyles[0].item.color, atZero.spanStyles[2].item.color)
            assertEquals(FontWeight.Medium, atZero.spanStyles[0].item.fontWeight)

            // Advance live player position to 1500ms (word 0 fully sung, word 1 active, word 2 upcoming)
            livePlayerPositionMs = 1_500L
            composeRule.mainClock.advanceTimeBy(120L)
            val at1500 = composeRule
                .onNodeWithTag("lyric_word_synced_active", useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .first()
            assertNotEquals(at1500.spanStyles[0].item.color, at1500.spanStyles[2].item.color)
            assertEquals(FontWeight.Bold, at1500.spanStyles[0].item.fontWeight)
            assertEquals(FontWeight.Medium, at1500.spanStyles[2].item.fontWeight)

            // Advance live player position to 4500ms -> line 1 active, word 0 highlighted, word 2 upcoming
            livePlayerPositionMs = 4_500L
            composeRule.mainClock.advanceTimeBy(120L)
            composeRule.onNodeWithTag("lyric_line_0").assertIsNotSelected()
            composeRule.onNodeWithTag("lyric_line_1").assertIsSelected()
            val at4500 = composeRule
                .onNodeWithTag("lyric_word_synced_active", useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .first()
            assertEquals("Second karaoke verse", at4500.text)
            assertNotEquals(at4500.spanStyles[0].item.color, at4500.spanStyles[2].item.color)
            assertEquals(FontWeight.ExtraBold, at4500.spanStyles[0].item.fontWeight)
            assertEquals(FontWeight.Medium, at4500.spanStyles[2].item.fontWeight)

            // Advance live player position to 9800ms -> line 2 active, both words including final word sung
            livePlayerPositionMs = 9_800L
            composeRule.mainClock.advanceTimeBy(120L)
            composeRule.onNodeWithTag("lyric_line_1").assertIsNotSelected()
            composeRule.onNodeWithTag("lyric_line_2").assertIsSelected()
            val at9800 = composeRule
                .onNodeWithTag("lyric_word_synced_active", useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .first()
            assertEquals("Final refrain", at9800.text)
            assertEquals(at9800.spanStyles[0].item.color, at9800.spanStyles[1].item.color)
            assertEquals(FontWeight.Bold, at9800.spanStyles[1].item.fontWeight)
            // Programmatic auto-scroll never self-locked
            composeRule.onNodeWithTag("lyrics_resume_sync_button").assertDoesNotExist()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `opening mid-track snaps directly to active row without polling while sheet is still animating or paused`() {
        val elrcLines = buildString {
            for (i in 0 until 45) {
                val sec = i * 4
                val mm = sec / 60
                val ss = sec % 60
                val ts = String.format("%02d:%02d.00", mm, ss)
                val w1 = String.format("%02d:%02d.100", mm, ss)
                val w2 = String.format("%02d:%02d.800", mm, ss)
                appendLine("[$ts] <$w1>يا <$w2>سطر $i<>")
            }
        }.trimIndent()

        val parsed = LyricsParser.parse(elrcLines, trackId = "ar-mid-1", sourceOrigin = "Embedded")
        val track = Track(
            id = "ar-mid-1",
            title = "أغنية طويلة",
            artist = "Cadence",
            album = "Offline",
            durationMs = 200_000L
        )
        // 2:20 = 140_000ms -> line index 35 (35 * 4s = 140s)
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 140_500L, durationMs = 200_000L))
        var pollCount = 0
        val visibilitySignals = mutableListOf<Boolean>()
        var expandedState = androidx.compose.runtime.mutableStateOf(false)
        var playingState = androidx.compose.runtime.mutableStateOf(false)

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                CadenceTheme {
                    LyricsSheetContent(
                        track = track,
                        lyricsState = LyricsUiState.Available(parsed),
                        progressFlow = progressFlow,
                        onSeekToMs = {},
                        isPlaying = playingState.value,
                        playbackSpeed = 1.0f,
                        isSheetExpanded = expandedState.value,
                        onVisibilityChanged = { visibilitySignals += it },
                        onQueryLivePositionMs = {
                            pollCount++
                            140_500L
                        }
                    )
                }
            }

            composeRule.mainClock.advanceTimeBy(150L)
            // Row 35 is immediately composed, displayed, and selected on Frame 1
            composeRule.onNodeWithTag("lyric_line_35")
                .assertIsDisplayed()
                .assertIsSelected()
            // Zero 48ms polling occurred while sheet was still sliding up & paused
            assertEquals(0, pollCount)
            assertTrue(visibilitySignals.none { it })

            // Sheet finishes expanding while still paused -> still zero 48ms polling
            composeRule.runOnUiThread { expandedState.value = true }
            composeRule.mainClock.advanceTimeBy(150L)
            composeRule.onNodeWithTag("lyric_line_35").assertIsSelected()
            assertEquals(0, pollCount)
            assertTrue(visibilitySignals.none { it })

            // Playback resumes once expanded -> 48ms ticker starts cleanly
            composeRule.runOnUiThread { playingState.value = true }
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.onNodeWithTag("lyric_line_35").assertIsSelected()
            assertTrue(pollCount > 0)
            assertTrue(visibilitySignals.contains(true))
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }
}
