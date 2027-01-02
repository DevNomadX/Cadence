package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.Track
import com.example.data.lyrics.LyricLine
import com.example.data.lyrics.LyricsUiState
import com.example.data.lyrics.TrackLyrics
import com.example.data.toStableList
import com.example.playback.PlaybackProgress
import com.example.ui.components.LyricsSheetContent
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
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
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase5LyricsHeaderTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderHeader(
        title: String,
        artist: String,
        sourceLabel: String = "Word-synced • Embedded",
        fontScale: Float = 1.0f,
        appearanceMode: AppearanceMode = AppearanceMode.DARK
    ) {
        val track = Track(
            id = "p5_track",
            title = title,
            artist = artist,
            album = "Long Horizon",
            durationMs = 215_000L
        )
        val lyrics = TrackLyrics(
            trackId = track.id,
            lines = listOf(LyricLine(timestampMs = 0L, text = "First lyric line")).toStableList(),
            isSynced = true,
            isWordSynced = true,
            sourceLabel = sourceLabel
        )
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 0L, durationMs = track.durationMs))

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale)
            ) {
                CadenceTheme(palette = ExpressivePalette.COBALT, appearanceMode = appearanceMode) {
                    Box(modifier = Modifier.width(360.dp)) {
                        LyricsSheetContent(
                            track = track,
                            lyricsState = LyricsUiState.Available(lyrics),
                            progressFlow = progressFlow,
                            onSeekToMs = {},
                            isPlaying = false,
                            isSheetExpanded = true
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertHeaderStructure(label: String) {
        val titleNode = composeRule.onNodeWithTag("lyrics_header_title").assertIsDisplayed()
        val artistNode = composeRule.onNodeWithTag("lyrics_header_artist").assertIsDisplayed()
        val badgeNode = composeRule.onNodeWithTag("lyrics_source_badge").assertIsDisplayed()

        val titleBounds = titleNode.getUnclippedBoundsInRoot()
        val artistBounds = artistNode.getUnclippedBoundsInRoot()
        val badgeBounds = badgeNode.getUnclippedBoundsInRoot()

        val titleWidth = (titleBounds.right - titleBounds.left).value
        val artistWidth = (artistBounds.right - artistBounds.left).value
        assertEquals("[$label] Title and artist must share full column width", titleWidth, artistWidth, 1.5f)
        assertTrue("[$label] Title must have generous un-squeezed width (> 240dp at 360dp), was $titleWidth", titleWidth >= 240f)
        assertTrue("[$label] Artist must sit below title", artistBounds.top >= titleBounds.bottom - 1.dp)
        assertTrue("[$label] Source badge must sit below artist", badgeBounds.top >= artistBounds.bottom + 4.dp)

        val titleLayouts = mutableListOf<TextLayoutResult>()
        titleNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(titleLayouts)
        assertTrue("[$label] Title lineCount must be <= 2", titleLayouts.first().lineCount <= 2)

        val artistLayouts = mutableListOf<TextLayoutResult>()
        artistNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(artistLayouts)
        assertEquals("[$label] Artist must stay single line", 1, artistLayouts.first().lineCount)
    }

    @Test
    fun `very long title and long artist are never squeezed by source badge`() {
        renderHeader(
            title = "Symphony of Distant Lanterns Across the Midnight Harbor (Extended Studio Master)",
            artist = "The Northern Philharmonic Ensemble featuring Clara Vance & Miro Solis"
        )
        assertHeaderStructure("long_title_artist")
    }

    @Test
    fun `RTL Arabic title and artist keep full width with muted badge underneath`() {
        renderHeader(
            title = "أغنية المساء الطويلة في شوارع المدينة القديمة تحت ضوء القمر",
            artist = "فرقة الشرق للموسيقى الكلاسيكية الحديثة"
        )
        assertHeaderStructure("rtl_arabic")
    }

    @Test
    fun `large font 1_3x keeps title artist and source badge stacked without overlap`() {
        renderHeader(
            title = "Echoes of Rain on Glass Windows Late at Night",
            artist = "Alexander Bartholomew & The Evening Quartet",
            fontScale = 1.3f,
            appearanceMode = AppearanceMode.LIGHT
        )
        assertHeaderStructure("large_font_1_3x")
    }
}
