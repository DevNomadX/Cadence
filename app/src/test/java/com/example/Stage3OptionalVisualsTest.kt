package com.example

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.ThemePreferences
import com.example.ui.components.BlurRenderMode
import com.example.ui.components.resolveBlurRenderMode
import com.example.ui.components.resolveFrostedSurfaceColor
import com.example.ui.screens.AppearanceThemeSubScreen
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressivePalette
import com.example.ui.theme.buildArtworkColorScheme
import com.example.ui.theme.colorScheme
import com.example.ui.theme.contrastRatio
import com.example.ui.theme.extractDominantColor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage3OptionalVisualsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `ThemePreferences default both Stage 3 toggles OFF and gate blur on Performance Mode`() {
        val defaults = ThemePreferences()
        assertFalse(defaults.artworkColorsEnabled)
        assertFalse(defaults.blurEffectsEnabled)
        assertFalse(defaults.effectiveBlurEffects)

        val blurOn = defaults.copy(blurEffectsEnabled = true, performanceModeEnabled = false)
        assertTrue(blurOn.effectiveBlurEffects)

        val blurBlockedByPerf = defaults.copy(blurEffectsEnabled = true, performanceModeEnabled = true)
        assertFalse(blurBlockedByPerf.effectiveBlurEffects)
    }

    @Test
    fun `PreferencesRepository persists artwork colors and blur flags in DataStore`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = PreferencesRepository(context)
        repo.clearAllForTesting()

        val initial = repo.themePreferencesFlow.first()
        assertFalse(initial.artworkColorsEnabled)
        assertFalse(initial.blurEffectsEnabled)

        repo.setArtworkColorsEnabled(true)
        repo.setBlurEffectsEnabled(true)

        val updated = repo.themePreferencesFlow.first()
        assertTrue(updated.artworkColorsEnabled)
        assertTrue(updated.blurEffectsEnabled)

        val snapshot = PreferencesRepository.readStartupThemeSnapshot(context)
        assertTrue(snapshot.artworkColorsEnabled)
        assertTrue(snapshot.blurEffectsEnabled)

        repo.clearAllForTesting()
    }

    @Test
    fun `extractDominantColor selects vibrant hue over white black borders and handles edge inputs`() {
        assertNull(extractDominantColor(intArrayOf()))
        assertNull(extractDominantColor(IntArray(16) { 0x00000000 }))

        val borderAndVibrant = IntArray(40) { idx ->
            when {
                idx < 15 -> 0xFF000000.toInt() // black border
                idx < 30 -> 0xFFFFFFFF.toInt() // white border
                else -> 0xFFD9265E.toInt() // vibrant crimson
            }
        }
        val dominant = extractDominantColor(borderAndVibrant)
        assertNotNull(dominant)
        assertTrue("Expected crimson red channel dominance", dominant!!.red > dominant.green && dominant.red > dominant.blue)

        val monochrome = IntArray(12) { 0xFF6A6A6A.toInt() }
        val monoColor = extractDominantColor(monochrome)
        assertNotNull(monoColor)
        assertEquals(monoColor!!.red, monoColor.green, 0.02f)
    }

    @Test
    fun `buildArtworkColorScheme enforces WCAG AA contrast across light and dark modes`() {
        val seeds = listOf(
            Color(0xFFFFEE00), // bright neon yellow
            Color(0xFF0A195C), // deep navy
            Color(0xFFE11D48), // vivid rose
            Color(0xFF101010), // near-black
            Color(0xFFFAFAFA)  // near-white
        )

        seeds.forEach { seed ->
            listOf(false, true).forEach { darkTheme ->
                val base = ExpressivePalette.BERRY.colorScheme(darkTheme)
                val derived = buildArtworkColorScheme(seedColor = seed, darkTheme = darkTheme, fallbackScheme = base)

                assertTrue(
                    "onBackground contrast failed for seed=$seed dark=$darkTheme",
                    contrastRatio(derived.onBackground, derived.background) >= 4.5f
                )
                assertTrue(
                    "onSurface contrast failed for seed=$seed dark=$darkTheme",
                    contrastRatio(derived.onSurface, derived.surfaceContainerLow) >= 4.5f
                )
                assertTrue(
                    "onPrimary contrast failed for seed=$seed dark=$darkTheme",
                    contrastRatio(derived.onPrimary, derived.primary) >= 4.5f
                )
                assertTrue(
                    "onPrimaryContainer contrast failed for seed=$seed dark=$darkTheme",
                    contrastRatio(derived.onPrimaryContainer, derived.primaryContainer) >= 4.5f
                )
                assertTrue(
                    "onSecondaryContainer contrast failed for seed=$seed dark=$darkTheme",
                    contrastRatio(derived.onSecondaryContainer, derived.secondaryContainer) >= 4.5f
                )
                assertTrue(
                    "onTertiaryContainer contrast failed for seed=$seed dark=$darkTheme",
                    contrastRatio(derived.onTertiaryContainer, derived.tertiaryContainer) >= 4.5f
                )
            }
        }
    }

    @Test
    fun `resolveBlurRenderMode enforces toggle Performance Mode and Android 12 API gating`() {
        assertEquals(BlurRenderMode.NONE, resolveBlurRenderMode(false, false, Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(BlurRenderMode.NONE, resolveBlurRenderMode(true, true, Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(BlurRenderMode.TINT_FALLBACK, resolveBlurRenderMode(true, false, Build.VERSION_CODES.R))
        assertEquals(BlurRenderMode.TINT_FALLBACK, resolveBlurRenderMode(true, false, Build.VERSION_CODES.N))
        assertEquals(BlurRenderMode.RENDER_EFFECT_BLUR, resolveBlurRenderMode(true, false, Build.VERSION_CODES.S))
        assertEquals(BlurRenderMode.RENDER_EFFECT_BLUR, resolveBlurRenderMode(true, false, Build.VERSION_CODES.UPSIDE_DOWN_CAKE))

        val tint = Color(0xFF202024)
        val bg = Color(0xFF101014)
        assertEquals(1f, resolveFrostedSurfaceColor(tint, bg, BlurRenderMode.NONE).alpha, 0.005f)
        assertEquals(0.88f, resolveFrostedSurfaceColor(tint, bg, BlurRenderMode.TINT_FALLBACK).alpha, 0.005f)
        assertEquals(0.88f, resolveFrostedSurfaceColor(tint, bg, BlurRenderMode.RENDER_EFFECT_BLUR).alpha, 0.005f)
    }

    @Test
    fun `AppearanceThemeSubScreen shows Stage 3 toggles OFF by default and disables blur in Performance Mode`() {
        var artworkColorsToggled: Boolean? = null
        var blurToggled: Boolean? = null

        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.BERRY, appearanceMode = AppearanceMode.DARK) {
                Box(modifier = Modifier.width(360.dp).height(800.dp)) {
                    AppearanceThemeSubScreen(
                        themePrefs = ThemePreferences(
                            artworkColorsEnabled = false,
                            blurEffectsEnabled = true,
                            performanceModeEnabled = true
                        ),
                        effectiveDark = true,
                        systemPreviewScheme = ExpressivePalette.DYNAMIC.colorScheme(true),
                        currentTrack = null,
                        isPlaying = false,
                        onClose = {},
                        onSelectPalette = {},
                        onSelectAppearance = {},
                        onSelectArtworkShape = {},
                        onToggleArtworkColors = { artworkColorsToggled = it },
                        onToggleBlurEffects = { blurToggled = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("appearance_subscreen_list")
            .performScrollToNode(hasTestTag("toggle_artwork_colors"))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("toggle_artwork_colors").assertIsDisplayed().assertIsOff().performClick()
        assertEquals(true, artworkColorsToggled)

        composeRule.onNodeWithTag("toggle_blur_effects")
            .assertIsDisplayed()
            .assertIsOff()
            .assertIsNotEnabled()
        composeRule.onNodeWithText("OFF IN PERF", useUnmergedTree = true).assertIsDisplayed()
        assertNull(blurToggled)
    }

    @Test
    fun `AppearanceThemeSubScreen invokes blur toggle when Performance Mode is OFF`() {
        var blurToggled: Boolean? = null

        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.COBALT, appearanceMode = AppearanceMode.LIGHT) {
                Box(modifier = Modifier.width(360.dp).height(800.dp)) {
                    AppearanceThemeSubScreen(
                        themePrefs = ThemePreferences(
                            artworkColorsEnabled = false,
                            blurEffectsEnabled = false,
                            performanceModeEnabled = false
                        ),
                        effectiveDark = false,
                        systemPreviewScheme = ExpressivePalette.DYNAMIC.colorScheme(false),
                        currentTrack = null,
                        isPlaying = false,
                        onClose = {},
                        onSelectPalette = {},
                        onSelectAppearance = {},
                        onSelectArtworkShape = {},
                        onToggleBlurEffects = { blurToggled = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("appearance_subscreen_list")
            .performScrollToNode(hasTestTag("toggle_blur_effects"))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("toggle_blur_effects").assertIsOff().performClick()
        assertEquals(true, blurToggled)
    }
}
