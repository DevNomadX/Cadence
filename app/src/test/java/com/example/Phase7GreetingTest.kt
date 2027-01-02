package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.AudioSettings
import com.example.data.StableList
import com.example.data.ThemePreferences
import com.example.data.Track
import com.example.data.toStableList
import com.example.ui.player.HomeUiState
import com.example.ui.screens.GreetingDateContext
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.formatHomeGreeting
import com.example.ui.screens.resolveHomeGreetingRes
import com.example.ui.screens.resolveHomeSubtitleRes
import com.example.ui.screens.sanitizeGreetingName
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase7GreetingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun resolveString(resId: Int, args: List<Any>): String {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return if (args.isEmpty()) ctx.getString(resId) else ctx.getString(resId, *args.toTypedArray())
    }

    @Test
    fun `night block 21 to 23 replaces Good night with Winding down family and is deterministic`() {
        for (hour in 21..23) {
            assertEquals("Winding down?", formatHomeGreeting(hour))
            assertFalse(formatHomeGreeting(hour).contains("Good night", ignoreCase = true))
        }

        val wedNight = GreetingDateContext(
            epochDay = 20_400L,
            hourOfDay = 22,
            month = 5,
            dayOfMonth = 14,
            dayOfWeek = Calendar.WEDNESDAY
        )
        val first = resolveHomeGreetingRes(wedNight)
        val second = resolveHomeGreetingRes(wedNight)
        assertEquals(first, second)
        val text = resolveString(first.resId, first.formatArgs)
        assertFalse("Night greeting must never say Good night!", text.contains("Good night", ignoreCase = true))
        assertTrue(
            "Night greeting '$text' should be from the night pool",
            text in setOf("Winding down?", "Quiet hours", "Late evening")
        )
    }

    @Test
    fun `New Years Day and 7 plus days away take priority over Friday and weekend`() {
        val newYearsFriday = GreetingDateContext(
            epochDay = 20_819L,
            hourOfDay = 19,
            month = 1,
            dayOfMonth = 1,
            dayOfWeek = Calendar.FRIDAY
        )
        val nyRes = resolveHomeGreetingRes(newYearsFriday, displayName = "", daysSinceLastVisit = 10)
        assertEquals(R.string.home_greeting_new_year, nyRes.resId)
        val nySub = resolveHomeSubtitleRes(newYearsFriday, trackCount = 20, losslessCount = 5, daysSinceLastVisit = 10)
        assertEquals(R.string.home_subtitle_new_year, nySub.resId)

        val wedAway7 = GreetingDateContext(
            epochDay = 20_400L,
            hourOfDay = 15,
            month = 5,
            dayOfMonth = 14,
            dayOfWeek = Calendar.WEDNESDAY
        )
        val wbRes = resolveHomeGreetingRes(wedAway7, displayName = "Maya", daysSinceLastVisit = 7)
        assertEquals("Back again, Maya", resolveString(wbRes.resId, wbRes.formatArgs))
        val wbSub = resolveHomeSubtitleRes(wedAway7, trackCount = 20, daysSinceLastVisit = 7)
        assertEquals("7 days away — pick a track", resolveString(wbSub.resId, wbSub.formatArgs))

        val wb6 = resolveHomeGreetingRes(wedAway7, displayName = "", daysSinceLastVisit = 6)
        assertFalse(wb6.resId == R.string.home_greeting_welcome_back)
    }

    @Test
    fun `Friday and weekend variations resolve deterministically and name sanitizer strips noise`() {
        assertEquals("Alex Rivera", sanitizeGreetingName("  Alex\n  Rivera  "))
        assertEquals(20, sanitizeGreetingName("A".repeat(40)).length)

        val wedMorning = GreetingDateContext(
            epochDay = 20_400L,
            hourOfDay = 9,
            month = 5,
            dayOfMonth = 14,
            dayOfWeek = Calendar.WEDNESDAY
        )
        val namedMorning = resolveHomeGreetingRes(wedMorning, displayName = "Sam")
        assertEquals("Good morning, Sam", resolveString(namedMorning.resId, namedMorning.formatArgs))
        val longNamedMorning = resolveHomeGreetingRes(wedMorning, displayName = "A".repeat(25))
        assertEquals("Good morning, " + "A".repeat(20), resolveString(longNamedMorning.resId, longNamedMorning.formatArgs))

        val fridayEvening = GreetingDateContext(
            epochDay = 20_402L,
            hourOfDay = 19,
            month = 5,
            dayOfMonth = 16,
            dayOfWeek = Calendar.FRIDAY
        )
        val friGreeting = resolveString(
            resolveHomeGreetingRes(fridayEvening).resId,
            resolveHomeGreetingRes(fridayEvening).formatArgs
        )
        assertTrue(friGreeting in setOf("Happy Friday!", "Friday mode"))

        val sundayMorning = GreetingDateContext(
            epochDay = 20_404L,
            hourOfDay = 10,
            month = 5,
            dayOfMonth = 18,
            dayOfWeek = Calendar.SUNDAY
        )
        val sunGreeting = resolveString(
            resolveHomeGreetingRes(sundayMorning).resId,
            resolveHomeGreetingRes(sundayMorning).formatArgs
        )
        assertTrue(sunGreeting in setOf("Weekend vibes", "Slow weekend"))
    }

    @Test
    fun `HomeScreen keeps greeting on a single line at 360dp with 1_3x large font and long local name`() {
        val sampleTrack = Track(
            id = "p7_1",
            title = "Quiet Harbor",
            artist = "Nora Sol",
            album = "Mist",
            durationMs = 205_000L,
            mimeType = "audio/flac",
            bitDepth = 16,
            sampleRateHz = 44_100,
            isFavorite = true
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f)
            ) {
                CadenceTheme(palette = ExpressivePalette.MATCHA, appearanceMode = AppearanceMode.DARK) {
                    Box(modifier = Modifier.width(360.dp).height(800.dp)) {
                        HomeScreen(
                            uiState = HomeUiState(
                                allTracks = listOf(sampleTrack).toStableList(),
                                likedTracks = listOf(sampleTrack).toStableList(),
                                isInitialLibraryLoaded = true
                            ),
                            currentTrack = sampleTrack,
                            isPlaying = false,
                            artworkShape = ExpressiveArtworkShape.SCALLOP,
                            onExpandNowPlaying = {},
                            onTogglePlayPause = {},
                            onSelectTrack = { _, _ -> },
                            onPlayTracks = { _, _ -> },
                            onOpenSettings = {},
                            onAddFolder = {},
                            onScanDevice = {},
                            displayName = "Alexandria-Catherine",
                            daysSinceLastVisit = 0
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithTag("home_header_title").assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        titleNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            .action?.invoke(layouts)
        assertTrue("Greeting must compute text layout", layouts.isNotEmpty())
        assertEquals("Greeting must remain single line at 360dp large font", 1, layouts.first().lineCount)
    }

    @Test
    fun `SettingsScreen edits and clears optional local greeting name`() {
        var savedName by mutableStateOf("Sam")
        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.COBALT, appearanceMode = AppearanceMode.DARK) {
                SettingsScreen(
                    themePrefs = ThemePreferences(),
                    audioSettings = AudioSettings(),
                    savedFolders = StableList(),
                    minTrackDurationSec = 60,
                    currentTrack = null,
                    isPlaying = false,
                    onBack = {},
                    onSelectPalette = {},
                    onSelectAppearance = {},
                    onSelectArtworkShape = {},
                    onToggleWavyScrubber = {},
                    onToggleAmbientAura = {},
                    onTogglePerformanceMode = {},
                    onAddFolder = {},
                    onRemoveFolder = {},
                    onRescanFolders = {},
                    onSelectMinTrackDurationSec = {},
                    onToggleGaplessPlayback = {},
                    onChangeCrossfadeSec = {},
                    onTogglePauseOnHeadphoneDisconnect = {},
                    onSelectAudioFocusBehavior = {},
                    displayName = savedName,
                    onChangeDisplayName = { savedName = it }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_greeting_name_row").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_greeting_name_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_greeting_name_input").performTextClearance()
        composeRule.onNodeWithTag("settings_greeting_name_input").performTextInput("  Nora  ")
        composeRule.onNodeWithTag("settings_greeting_name_save_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Nora", savedName)

        composeRule.onNodeWithTag("settings_greeting_name_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_greeting_name_clear_button").performClick()
        composeRule.waitForIdle()
        assertEquals("", savedName)

        // Verify Settings search surfaces "Your name"
        composeRule.onNodeWithTag("settings_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_search_input").performTextInput("your name")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_greeting_name_row").assertIsDisplayed()
    }
}
