package com.example

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.ArtworkBlurCache
import com.example.ui.components.BlurRenderMode
import com.example.ui.components.CadenceGlassTokens
import com.example.ui.components.LyricsBlurredArtworkBackdrop
import com.example.ui.components.NowPlayingBlurredArtworkBackdrop
import com.example.ui.components.resolveSheetContainerColor
import com.example.ui.components.resolveUnifiedGlassBase
import com.example.ui.components.resolveUnifiedGlassBorderColor
import com.example.ui.components.resolveUnifiedGlassSurfaceColor
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressivePalette
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.colorScheme
import com.example.ui.theme.contrastRatio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi") // Intentionally API 28 (<31) to prove cached blur works on all supported Android versions
class Phase4GlassAndBlurTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        ArtworkBlurCache.clear()
    }

    @Test
    fun `unified glass tokens and sheet opacity match Phase 4 contract`() {
        assertEquals(0.08f, CadenceGlassTokens.PRIMARY_TINT_MIX, 0.001f)
        assertEquals(0.88f, CadenceGlassTokens.SURFACE_ALPHA_BLUR, 0.001f)
        assertEquals(1.0f, CadenceGlassTokens.SURFACE_ALPHA_SOLID, 0.001f)
        assertEquals(0.12f, CadenceGlassTokens.BORDER_ALPHA, 0.001f)

        val base = Color(0xFF22181E)
        assertEquals(1.0f, resolveSheetContainerColor(base, BlurRenderMode.NONE).alpha, 0.001f)
        assertTrue(resolveSheetContainerColor(base, BlurRenderMode.TINT_FALLBACK).alpha >= 0.94f)
        assertTrue(resolveSheetContainerColor(base, BlurRenderMode.RENDER_EFFECT_BLUR).alpha >= 0.94f)
    }

    @Test
    fun `all 10 palettes light and dark maintain AA contrast on unified glass and modal sheets`() {
        val palettes = ExpressivePalette.entries
        assertEquals("Expected all 10 palettes", 10, palettes.size)

        palettes.forEach { palette ->
            listOf(false, true).forEach { dark ->
                val scheme = palette.colorScheme(darkTheme = dark)
                val label = "${palette.id} dark=$dark"

                // 1. Unified glass surface (solid and translucent over background/surface)
                val glassSolid = resolveUnifiedGlassSurfaceColor(
                    surfaceContainerHigh = scheme.surfaceContainerHigh,
                    primary = scheme.primary,
                    background = scheme.background,
                    mode = BlurRenderMode.NONE
                )
                val glassBlurOverBg = resolveUnifiedGlassSurfaceColor(
                    surfaceContainerHigh = scheme.surfaceContainerHigh,
                    primary = scheme.primary,
                    background = scheme.background,
                    mode = BlurRenderMode.RENDER_EFFECT_BLUR
                ).compositeOver(scheme.background)

                listOf("glassSolid" to glassSolid, "glassBlurOverBg" to glassBlurOverBg).forEach { (surfaceName, bg) ->
                    val onSurfaceRatio = contrastRatio(scheme.onSurface, bg)
                    val onVariantRatio = contrastRatio(scheme.onSurfaceVariant, bg)
                    assertTrue(
                        "onSurface contrast $onSurfaceRatio < 4.5 for $label on $surfaceName",
                        onSurfaceRatio >= 4.5f
                    )
                    assertTrue(
                        "onSurfaceVariant contrast $onVariantRatio < 4.5 for $label on $surfaceName",
                        onVariantRatio >= 4.5f
                    )
                }

                // 2. Unified border alpha check
                val border = resolveUnifiedGlassBorderColor(scheme)
                assertEquals(0.12f, border.alpha, 0.005f)

                // 3. Base glass uses 8% primary mix
                val expectedBase = androidx.compose.ui.graphics.lerp(
                    scheme.surfaceContainerHigh,
                    scheme.primary,
                    0.08f
                )
                val actualBase = resolveUnifiedGlassBase(scheme.surfaceContainerHigh, scheme.primary)
                assertEquals("red mismatch $label", expectedBase.red, actualBase.red, 0.005f)
                assertEquals("green mismatch $label", expectedBase.green, actualBase.green, 0.005f)
                assertEquals("blue mismatch $label", expectedBase.blue, actualBase.blue, 0.005f)

                // 4. Modal bottom sheet containers across all blur modes (over background & opposite scrim)
                val sheetBase = scheme.surfaceContainerLow
                listOf(
                    BlurRenderMode.NONE,
                    BlurRenderMode.TINT_FALLBACK,
                    BlurRenderMode.RENDER_EFFECT_BLUR
                ).forEach { mode ->
                    val sheetColor = resolveSheetContainerColor(sheetBase, mode)
                    val composited = sheetColor.compositeOver(scheme.background)
                    val onSurfaceRatio = contrastRatio(scheme.onSurface, composited)
                    val onVariantRatio = contrastRatio(scheme.onSurfaceVariant, composited)
                    assertTrue(
                        "sheet onSurface contrast $onSurfaceRatio < 4.5 for $label mode=$mode",
                        onSurfaceRatio >= 4.5f
                    )
                    assertTrue(
                        "sheet onSurfaceVariant contrast $onVariantRatio < 4.5 for $label mode=$mode",
                        onVariantRatio >= 4.5f
                    )
                }
            }
        }
    }

    @Test
    fun `shared ArtworkBlurCache serves both Now Playing and Lyrics on API 28 and hides in Performance Mode`() {
        val sampleUri = "content://cadence/test_art_phase4"
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.rgb(80, 120, 180))
        }.asImageBitmap()
        ArtworkBlurCache.putForTest(sampleUri, bmp)
        assertNotNull(ArtworkBlurCache.get(sampleUri))

        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.BERRY, appearanceMode = AppearanceMode.DARK) {
                CompositionLocalProvider(LocalPerformanceMode provides false) {
                    Box(modifier = Modifier.size(360.dp, 640.dp)) {
                        NowPlayingBlurredArtworkBackdrop(
                            artworkUri = sampleUri,
                            blurEnabled = true
                        )
                        LyricsBlurredArtworkBackdrop(
                            artworkUri = sampleUri,
                            blurEnabled = true,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                }
            }
        }

        // Both backdrops render the shared cached artwork bitmap even on API 28 (<31)
        composeRule.onNodeWithTag("now_playing_blur_backdrop").assertIsDisplayed()
        composeRule.onNodeWithTag("lyrics_sheet_blur_backdrop").assertIsDisplayed()

        ArtworkBlurCache.clear()
        assertNull(ArtworkBlurCache.get(sampleUri))
    }

    @Test
    fun `backdrops render nothing when Performance Mode is ON or Blur is OFF`() {
        val sampleUri = "content://cadence/test_art_perf"
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).asImageBitmap()
        ArtworkBlurCache.putForTest(sampleUri, bmp)

        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.MATCHA, appearanceMode = AppearanceMode.DARK) {
                CompositionLocalProvider(LocalPerformanceMode provides true) {
                    Box(modifier = Modifier.size(360.dp, 640.dp)) {
                        NowPlayingBlurredArtworkBackdrop(
                            artworkUri = sampleUri,
                            blurEnabled = true
                        )
                        LyricsBlurredArtworkBackdrop(
                            artworkUri = sampleUri,
                            blurEnabled = true,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                }
            }
        }

        assertEquals(0, composeRule.onAllNodesWithTag("now_playing_blur_backdrop").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("now_playing_tint_fallback_backdrop").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("lyrics_sheet_blur_backdrop").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("lyrics_sheet_tint_fallback_backdrop").fetchSemanticsNodes().size)
    }
}
