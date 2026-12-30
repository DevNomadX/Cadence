package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.example.data.Track
import com.example.playback.PlaybackProgress
import com.example.ui.FloatingMiniPlayerPill
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import com.example.ui.theme.buildMiniPlayerArtworkColors
import com.example.ui.theme.colorScheme
import com.example.ui.theme.contrastRatio
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class Stage1MiniPlayerColorsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `disabled or missing seed returns exact theme colors unchanged`() {
        listOf(false, true).forEach { dark ->
            val base = ExpressivePalette.BERRY.colorScheme(darkTheme = dark)
            val result = buildMiniPlayerArtworkColors(
                seedColor = null,
                darkTheme = dark,
                baseScheme = base
            )
            assertFalse(result.isTinted)
            assertEquals(base.surfaceContainerHigh, result.containerTint)
            assertEquals(base.outlineVariant, result.borderColor)
            assertEquals(base.primary, result.progressColor)
            assertEquals(base.onSurface, result.titleColor)
            assertEquals(base.onSurfaceVariant, result.subtitleColor)
            assertEquals(base.primary, result.playButtonContainer)
            assertEquals(base.onPrimary, result.playButtonContent)
        }
    }

    @Test
    fun `extreme artwork seeds produce subtle tint and readable contrast in light and dark mode`() {
        val extremeSeeds = listOf(
            Color(0xFF000000),
            Color(0xFFFFFFFF),
            Color(0xFFFFFF00),
            Color(0xFF00E5FF),
            Color(0xFFD500F9),
            Color(0xFF0B1F3A)
        )

        listOf(false, true).forEach { dark ->
            val base = ExpressivePalette.BERRY.colorScheme(darkTheme = dark)
            extremeSeeds.forEach { seed ->
                val colors = buildMiniPlayerArtworkColors(
                    seedColor = seed,
                    darkTheme = dark,
                    baseScheme = base
                )
                assertTrue(colors.isTinted)
                assertNotEquals(base.surfaceContainerHigh, colors.containerTint)
                assertTrue(
                    "Title contrast < 4.5 for seed=$seed dark=$dark",
                    contrastRatio(colors.titleColor, colors.containerTint) >= 4.5f
                )
                assertTrue(
                    "Subtitle contrast < 4.5 for seed=$seed dark=$dark",
                    contrastRatio(colors.subtitleColor, colors.containerTint) >= 4.5f
                )
                assertTrue(
                    "Play button icon contrast < 4.5 for seed=$seed dark=$dark",
                    contrastRatio(colors.playButtonContent, colors.playButtonContainer) >= 4.5f
                )
                assertTrue(
                    "Progress line contrast < 3.0 for seed=$seed dark=$dark",
                    contrastRatio(colors.progressColor, colors.containerTint) >= 3.0f
                )
            }
        }
    }

    @Test
    fun `mini player handles null and missing artwork safely with artwork colors enabled`() {
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 45_000L, durationMs = 180_000L))
        val missingArtTrack = Track(
            id = "missing_art_1",
            title = "Quiet Harbor",
            artist = "Harbor Lights",
            album = "Coastal",
            durationMs = 180_000L,
            artworkPath = "/non/existent/corrupt_cover.jpg"
        )

        composeRule.setContent {
            CadenceTheme(
                palette = ExpressivePalette.BERRY,
                appearanceMode = AppearanceMode.LIGHT,
                performanceMode = false
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    FloatingMiniPlayerPill(
                        track = missingArtTrack,
                        isPlaying = true,
                        artworkShape = ExpressiveArtworkShape.SCALLOP,
                        onExpand = {},
                        onTogglePlayPause = {},
                        onNext = {},
                        progressFlow = progressFlow,
                        artworkColorsEnabled = true,
                        darkTheme = false
                    )
                }
            }
        }

        composeRule.onNodeWithTag("mini_player_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_player_progress_bar", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `mini player handles null artwork safely with artwork colors enabled`() {
        val progressFlow = MutableStateFlow(PlaybackProgress(positionMs = 30_000L, durationMs = 120_000L))
        val nullArtTrack = Track(
            id = "null_art_1",
            title = "Still Water",
            artist = "North Pier",
            album = "Quiet",
            durationMs = 120_000L,
            artworkPath = null
        )

        composeRule.setContent {
            CadenceTheme(
                palette = ExpressivePalette.BERRY,
                appearanceMode = AppearanceMode.DARK,
                performanceMode = false
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    FloatingMiniPlayerPill(
                        track = nullArtTrack,
                        isPlaying = false,
                        artworkShape = ExpressiveArtworkShape.SCALLOP,
                        onExpand = {},
                        onTogglePlayPause = {},
                        onNext = {},
                        progressFlow = progressFlow,
                        artworkColorsEnabled = true,
                        darkTheme = true
                    )
                }
            }
        }

        composeRule.onNodeWithTag("mini_player_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_player_progress_bar", useUnmergedTree = true).assertIsDisplayed()
    }
}
