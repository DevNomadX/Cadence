package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.data.AudioQualityTier
import com.example.data.Track
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.SmartMoodTag
import com.example.ui.components.AudioQualityBadgeKind
import com.example.ui.components.AudioQualityBadgeStyle
import com.example.ui.components.ExpandableAudioQualityBadge
import com.example.ui.components.UnifiedAudioQualityBadge
import com.example.ui.components.resolveAudioBadgeGlowSpec
import com.example.ui.components.resolveAudioQualityBadgeKind
import com.example.ui.components.resolveHiResSpecDetail
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressivePalette
import com.example.ui.theme.LocalPerformanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase6AudioQualityBadgeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val hiResTrack = Track(
        id = "p6_hires",
        title = "Glass Cathedral",
        artist = "Nora Sol",
        album = "Masters",
        durationMs = 240_000L,
        mimeType = "audio/flac",
        codec = "FLAC",
        bitrateKbps = 2304,
        sampleRateHz = 96_000,
        bitDepth = 24
    )

    private val losslessTrack = Track(
        id = "p6_lossless",
        title = "Cedar Waltz",
        artist = "Miro",
        album = "Timber",
        durationMs = 198_000L,
        mimeType = "audio/flac",
        codec = "FLAC",
        bitrateKbps = 920,
        sampleRateHz = 44_100,
        bitDepth = 16
    )

    private val mp3320Track = Track(
        id = "p6_320",
        title = "Midnight Express",
        artist = "Sora Tan",
        album = "Nightline",
        durationMs = 210_000L,
        mimeType = "audio/mpeg",
        codec = "MP3",
        bitrateKbps = 320,
        sampleRateHz = 44_100,
        bitDepth = 0
    )

    private val standardMp3 = Track(
        id = "p6_128",
        title = "Pocket Radio",
        artist = "Echo",
        album = "Singles",
        durationMs = 175_000L,
        mimeType = "audio/mpeg",
        codec = "MP3",
        bitrateKbps = 128,
        sampleRateHz = 44_100,
        bitDepth = 0
    )

    @Test
    fun `track labels and badge kinds distinguish HI-RES LOSSLESS 320 and NONE`() {
        assertEquals(AudioQualityBadgeKind.HI_RES, resolveAudioQualityBadgeKind(hiResTrack))
        assertEquals("HI-RES", hiResTrack.hiFiLabel)
        assertEquals("24-bit / 96 kHz", resolveHiResSpecDetail(hiResTrack))
        assertEquals("HI-RES", hiResTrack.resolveAudioQualitySpec()?.headline)

        assertEquals(AudioQualityBadgeKind.LOSSLESS, resolveAudioQualityBadgeKind(losslessTrack))
        assertEquals("LOSSLESS", losslessTrack.hiFiLabel)
        assertEquals(AudioQualityTier.LOSSLESS, losslessTrack.resolveAudioQualitySpec()?.tier)

        assertEquals(AudioQualityBadgeKind.LOSSY_320, resolveAudioQualityBadgeKind(mp3320Track))
        assertEquals("320", mp3320Track.hiFiLabel)
        assertFalse(mp3320Track.isLosslessFormat)
        val mp3Spec = mp3320Track.resolveAudioQualitySpec()
        assertNotNull(mp3Spec)
        assertTrue(mp3Spec!!.headline.startsWith("320"))
        assertFalse(mp3Spec.headline.contains("LOSSLESS", ignoreCase = true))
        assertFalse(mp3Spec.headline.contains("HI-FI", ignoreCase = true))

        assertEquals(AudioQualityBadgeKind.NONE, resolveAudioQualityBadgeKind(standardMp3))
        assertEquals("", standardMp3.hiFiLabel)
    }

    @Test
    fun `Studio Lossless mood playlist excludes 320 kbps lossy MP3 tracks`() {
        val library = listOf(
            hiResTrack,
            losslessTrack,
            losslessTrack.copy(id = "p6_l2", title = "Harbor Mist"),
            losslessTrack.copy(id = "p6_l3", title = "Lantern Glow"),
            losslessTrack.copy(id = "p6_l4", title = "Still Water"),
            mp3320Track.copy(id = "p6_320_a", title = "Highway One"),
            mp3320Track.copy(id = "p6_320_b", title = "Highway Two"),
            standardMp3
        )
        val moodPlaylists = RecommendationCore.buildMoodPlaylists(
            tracks = library,
            nowMs = 1_760_000_000_000L,
            minTracksPerMood = 3
        )
        val studioLossless = moodPlaylists.firstOrNull { it.mood == SmartMoodTag.LOSSLESS_HIFI }
        assertNotNull("Expected Studio Lossless collection to be built from 5 lossless tracks", studioLossless)
        val ids = studioLossless!!.tracks.map { it.id }.toSet()
        assertTrue(ids.contains(hiResTrack.id))
        assertTrue(ids.contains(losslessTrack.id))
        assertFalse("320 kbps MP3 must never appear in Studio Lossless", ids.contains("p6_320_a"))
        assertFalse("320 kbps MP3 must never appear in Studio Lossless", ids.contains("p6_320_b"))
        assertFalse("128 kbps MP3 must never appear in Studio Lossless", ids.contains(standardMp3.id))
    }

    @Test
    fun `UnifiedAudioQualityBadge renders star for HI-RES waveform for LOSSLESS quiet 320 and hides standard`() {
        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.COBALT, appearanceMode = AppearanceMode.DARK) {
                Column {
                    UnifiedAudioQualityBadge(
                        track = hiResTrack,
                        style = AudioQualityBadgeStyle.HERO,
                        backgroundBehind = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.testTag("badge_hires")
                    )
                    UnifiedAudioQualityBadge(
                        track = losslessTrack,
                        style = AudioQualityBadgeStyle.COMPACT_LIST,
                        backgroundBehind = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.testTag("badge_lossless")
                    )
                    UnifiedAudioQualityBadge(
                        track = mp3320Track,
                        style = AudioQualityBadgeStyle.COMPACT_LIST,
                        backgroundBehind = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.testTag("badge_320")
                    )
                    UnifiedAudioQualityBadge(
                        track = standardMp3,
                        style = AudioQualityBadgeStyle.COMPACT_LIST,
                        backgroundBehind = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.testTag("badge_std")
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("badge_hires", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("audio_quality_star_icon", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("HI-RES", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("badge_lossless", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("audio_quality_waveform_icon", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("LOSSLESS", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("badge_320", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("320", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("HI-FI", useUnmergedTree = true).assertDoesNotExist()

        composeRule.onNodeWithTag("badge_std", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `ExpandableAudioQualityBadge renders star on HI-RES and waveform on LOSSLESS cleanly in both Perf Modes`() {
        val hiResSpec = hiResTrack.resolveAudioQualitySpec()!!
        val losslessSpec = losslessTrack.resolveAudioQualitySpec()!!
        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.MATCHA, appearanceMode = AppearanceMode.LIGHT) {
                Column {
                    CompositionLocalProvider(LocalPerformanceMode provides false) {
                        ExpandableAudioQualityBadge(
                            spec = hiResSpec,
                            expanded = false,
                            onToggleExpanded = {},
                            backgroundBehind = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.testTag("np_hires_normal")
                        )
                    }
                    CompositionLocalProvider(LocalPerformanceMode provides true) {
                        ExpandableAudioQualityBadge(
                            spec = hiResSpec,
                            expanded = false,
                            onToggleExpanded = {},
                            backgroundBehind = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.testTag("np_hires_perf")
                        )
                    }
                    ExpandableAudioQualityBadge(
                        spec = losslessSpec,
                        expanded = false,
                        onToggleExpanded = {},
                        backgroundBehind = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.testTag("np_lossless")
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("np_hires_normal", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("np_hires_perf", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("np_lossless", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("audio_badge_waveform_icon", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `radial glow gives HI-RES stronger glow than LOSSLESS zero for 320 and zero in Performance Mode`() {
        for (isDark in listOf(false, true)) {
            val npHiRes = resolveAudioBadgeGlowSpec(isHiRes = true, isLossless = false, isNowPlaying = true, isHero = false, isDark = isDark, performanceMode = false)
            val npLossless = resolveAudioBadgeGlowSpec(isHiRes = false, isLossless = true, isNowPlaying = true, isHero = false, isDark = isDark, performanceMode = false)
            val np320 = resolveAudioBadgeGlowSpec(isHiRes = false, isLossless = false, isNowPlaying = true, isHero = false, isDark = isDark, performanceMode = false)
            val npPerfHiRes = resolveAudioBadgeGlowSpec(isHiRes = true, isLossless = false, isNowPlaying = true, isHero = false, isDark = isDark, performanceMode = true)
            val listHiRes = resolveAudioBadgeGlowSpec(isHiRes = true, isLossless = false, isNowPlaying = false, isHero = false, isDark = isDark, performanceMode = false)
            val listLossless = resolveAudioBadgeGlowSpec(isHiRes = false, isLossless = true, isNowPlaying = false, isHero = false, isDark = isDark, performanceMode = false)
            val list320 = resolveAudioBadgeGlowSpec(isHiRes = false, isLossless = false, isNowPlaying = false, isHero = false, isDark = isDark, performanceMode = false)
            val listPerfHiRes = resolveAudioBadgeGlowSpec(isHiRes = true, isLossless = false, isNowPlaying = false, isHero = false, isDark = isDark, performanceMode = true)

            assertTrue("Now Playing HI-RES must glow stronger than LOSSLESS", npHiRes.peakAlpha > npLossless.peakAlpha)
            assertTrue("Now Playing LOSSLESS must have visible glow", npLossless.peakAlpha > 0f)
            assertEquals("Lossy 320 must have zero glow on Now Playing", 0f, np320.peakAlpha, 0f)
            assertEquals("Performance Mode must disable glow on Now Playing", 0f, npPerfHiRes.peakAlpha, 0f)

            assertTrue("List HI-RES must glow stronger than LOSSLESS", listHiRes.peakAlpha > listLossless.peakAlpha)
            assertTrue("List LOSSLESS must have faint static glow", listLossless.peakAlpha > 0f)
            assertTrue("Now Playing glow must be stronger than list glow", npHiRes.peakAlpha > listHiRes.peakAlpha)
            assertEquals("Lossy 320 must have zero glow in lists", 0f, list320.peakAlpha, 0f)
            assertEquals("Performance Mode must disable glow in lists", 0f, listPerfHiRes.peakAlpha, 0f)
        }
    }
}
