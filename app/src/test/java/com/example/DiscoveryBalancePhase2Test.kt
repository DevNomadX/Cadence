package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.example.data.AudioSettings
import com.example.data.StableList
import com.example.data.ThemePreferences
import com.example.data.Track
import com.example.data.intelligence.DiscoverTuneConfig
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.RecommendationSnapshotRepository
import com.example.data.intelligence.SmartMoodTag
import com.example.data.intelligence.TimeOfDayCategory
import com.example.data.intelligence.TrackFeatureMatrix
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.CadenceTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h900dp-xhdpi")
class DiscoveryBalancePhase2Test {

    @get:Rule
    val composeRule = createComposeRule()

    private val nowMs = 1_767_200_000_000L // Fixed deterministic timestamp
    private val dayMs = RecommendationCore.ONE_DAY_MS

    private fun buildMixedLibrary(): List<Track> {
        val tracks = mutableListOf<Track>()
        // 10 recent high-affinity favorites
        for (i in 1..10) {
            tracks += Track(
                id = "fav_$i",
                title = "Favorite Track $i",
                artist = "Fav Artist $i",
                album = "Fav Album $i",
                genre = "Indie",
                durationMs = 210_000L,
                localUriString = "content://media/external/audio/fav_$i",
                folderPath = "/Music/Fav",
                playCount = 12 + i,
                completedPlayCount = 10 + i,
                skipCount = 0,
                lastPlayedAt = nowMs - (i % 5 + 1) * dayMs,
                isFavorite = true,
                bpm = 96 + i,
                moodTags = StableList(listOf(SmartMoodTag.LATE_NIGHT, SmartMoodTag.ACOUSTIC))
            )
        }
        // 6 forgotten gems (played heavily > 30 days ago)
        for (i in 1..6) {
            tracks += Track(
                id = "gem_$i",
                title = "Forgotten Gem $i",
                artist = "Gem Artist $i",
                album = "Gem Album $i",
                genre = "Folk",
                durationMs = 220_000L,
                localUriString = "content://media/external/audio/gem_$i",
                folderPath = "/Music/Gems",
                playCount = 7,
                completedPlayCount = 6,
                skipCount = 0,
                lastPlayedAt = nowMs - (32 + i) * dayMs,
                isFavorite = false,
                bpm = 92 + i,
                moodTags = StableList(listOf(SmartMoodTag.LATE_NIGHT, SmartMoodTag.ACOUSTIC))
            )
        }
        // 10 completely unplayed fresh tracks
        for (i in 1..10) {
            tracks += Track(
                id = "fresh_$i",
                title = "Fresh Cut $i",
                artist = "Fresh Artist $i",
                album = "Fresh Album $i",
                genre = "Indie",
                durationMs = 205_000L,
                localUriString = "content://media/external/audio/fresh_$i",
                folderPath = "/Music/Fresh",
                playCount = 0,
                completedPlayCount = 0,
                skipCount = 0,
                lastPlayedAt = 0L,
                isFavorite = false,
                bpm = 95 + i,
                moodTags = StableList(listOf(SmartMoodTag.LATE_NIGHT, SmartMoodTag.ACOUSTIC))
            )
        }
        return tracks
    }

    @Test
    fun `generateTunedPlaylist produces clearly different mixes for discoveryBalance 0 vs 1`() {
        val library = buildMixedLibrary()
        val matrix = TrackFeatureMatrix.fromTracks(library)

        val familiar = RecommendationCore.generateTunedPlaylist(
            matrix = matrix,
            targetSize = 10,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.EVENING,
            tuneConfig = DiscoverTuneConfig(discoveryBalance = 0.0f),
            maxPerArtist = 2
        )
        val balanced = RecommendationCore.generateTunedPlaylist(
            matrix = matrix,
            targetSize = 10,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.EVENING,
            tuneConfig = DiscoverTuneConfig(discoveryBalance = 0.5f),
            maxPerArtist = 2
        )
        val fresh = RecommendationCore.generateTunedPlaylist(
            matrix = matrix,
            targetSize = 10,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.EVENING,
            tuneConfig = DiscoverTuneConfig(discoveryBalance = 1.0f),
            maxPerArtist = 2
        )

        val familiarFavCount = familiar.trackIds.count { it.startsWith("fav_") }
        val familiarFreshCount = familiar.trackIds.count { it.startsWith("fresh_") }
        val freshFavCount = fresh.trackIds.count { it.startsWith("fav_") }
        val freshUnderCount = fresh.trackIds.count { it.startsWith("fresh_") }

        assertTrue("Familiar mix should be dominated by favorites, got $familiarFavCount/10", familiarFavCount >= 8)
        assertTrue("Familiar mix should have very few unplayed tracks, got $familiarFreshCount/10", familiarFreshCount <= 1)
        assertTrue("Fresh mix should be dominated by unplayed tracks, got $freshUnderCount/10", freshUnderCount >= 6)
        assertTrue("Fresh mix should include few favorites, got $freshFavCount/10", freshFavCount <= 2)
        assertNotEquals("Familiar and Fresh mixes must differ substantially", familiar.trackIds, fresh.trackIds)

        // Balanced default stays on the exact existing 60/25/15 split (10 tracks -> 6 fav, 3 forgotten, 1 fresh)
        assertEquals(6, balanced.favoritesCount)
        assertEquals(3, balanced.forgottenGemsCount)
        assertEquals(1, balanced.underPlayedCount)

        val overlap = familiar.trackIds.toSet().intersect(fresh.trackIds.toSet())
        assertTrue("Overlap between Familiar (0) and Fresh (1) must be small, got $overlap", overlap.size <= 3)
    }

    @Test
    fun `DailyPicks MoodPlaylists and RoutineMixes honor discoveryBalance clearly`() {
        val library = buildMixedLibrary()
        val engine = MusicIntelligenceEngine()

        val dailyFamiliar = engine.buildDailyPicks(
            tracks = library,
            nowMs = nowMs,
            epochDay = 20_450L,
            discoveryBalance = 0.0f
        )
        val dailyFresh = engine.buildDailyPicks(
            tracks = library,
            nowMs = nowMs,
            epochDay = 20_450L,
            discoveryBalance = 1.0f
        )
        assertTrue(
            "Daily Picks at 0.0 should pick more favorites than at 1.0",
            dailyFamiliar.trackIds.count { it.startsWith("fav_") } > dailyFresh.trackIds.count { it.startsWith("fav_") }
        )
        assertTrue(
            "Daily Picks at 1.0 should pick more fresh tracks than at 0.0",
            dailyFresh.trackIds.count { it.startsWith("fresh_") } > dailyFamiliar.trackIds.count { it.startsWith("fresh_") }
        )

        val moodFamiliar = engine.buildMoodPlaylists(
            tracks = library,
            nowMs = nowMs,
            discoveryBalance = 0.0f
        ).first { it.mood == SmartMoodTag.LATE_NIGHT }
        val moodFresh = engine.buildMoodPlaylists(
            tracks = library,
            nowMs = nowMs,
            discoveryBalance = 1.0f
        ).first { it.mood == SmartMoodTag.LATE_NIGHT }
        assertTrue(
            "Mood playlist at 0.0 should contain more favorites than 1.0",
            moodFamiliar.tracks.count { it.id.startsWith("fav_") } > moodFresh.tracks.count { it.id.startsWith("fav_") }
        )
        assertTrue(
            "Mood playlist at 1.0 should contain more fresh tracks than 0.0",
            moodFresh.tracks.count { it.id.startsWith("fresh_") } > moodFamiliar.tracks.count { it.id.startsWith("fresh_") }
        )

        // Routine blending formula preserves profile default at 0.5 and blends 65% user otherwise
        assertEquals(0.65f, RecommendationCore.blendRoutineDiscoveryBalance(0.65f, 0.5f), 0.001f)
        assertTrue(RecommendationCore.blendRoutineDiscoveryBalance(0.65f, 0.0f) < 0.30f)
        assertTrue(RecommendationCore.blendRoutineDiscoveryBalance(0.35f, 1.0f) > 0.70f)

        val routineFamiliar = RecommendationCore.buildRoutineMixes(
            tracks = library,
            nowMs = nowMs,
            userDiscoveryBalance = 0.0f
        ).first()
        val routineFresh = RecommendationCore.buildRoutineMixes(
            tracks = library,
            nowMs = nowMs,
            userDiscoveryBalance = 1.0f
        ).first()
        assertTrue(
            "Routine mix at 0.0 should contain more favorites than 1.0",
            routineFamiliar.tracks.count { it.id.startsWith("fav_") } > routineFresh.tracks.count { it.id.startsWith("fav_") }
        )
    }

    @Test
    fun `snapshot session keys keep default unchanged and separate Familiar vs Fresh`() {
        assertEquals("", RecommendationSnapshotRepository.discoveryBalanceKey(0.5f))
        assertEquals("", RecommendationSnapshotRepository.discoveryBalanceKey(0.52f))
        assertEquals("b0", RecommendationSnapshotRepository.discoveryBalanceKey(0.0f))
        assertEquals("b100", RecommendationSnapshotRepository.discoveryBalanceKey(1.0f))

        assertEquals(
            "2026-12-30_morning_focus",
            RecommendationSnapshotRepository.routineSessionId("2026-12-30", "morning_focus")
        )
        assertEquals(
            "2026-12-30_morning_focus_b0",
            RecommendationSnapshotRepository.routineSessionId("2026-12-30", "morning_focus", discoveryBalance = 0.0f)
        )
        assertEquals(
            "2026-12-30_morning_focus_r2_b100",
            RecommendationSnapshotRepository.routineSessionId("2026-12-30", "morning_focus", refreshNonce = 2, discoveryBalance = 1.0f)
        )
    }

    @Test
    fun `SettingsScreen Discovery Balance slider shows live preview and commits on release`() {
        var committedBalance: Float? = null

        composeRule.setContent {
            CadenceTheme {
                SettingsScreen(
                    themePrefs = ThemePreferences(),
                    audioSettings = AudioSettings(),
                    savedFolders = StableList(),
                    minTrackDurationSec = 0,
                    currentTrack = null,
                    isPlaying = false,
                    onBack = {},
                    onSelectPalette = {},
                    onSelectAppearance = {},
                    onSelectArtworkShape = {},
                    onToggleWavyScrubber = {},
                    onToggleAmbientAura = {},
                    onTogglePerformanceMode = {},
                    onSelectMinTrackDurationSec = {},
                    onAddFolder = {},
                    onRemoveFolder = {},
                    onRescanFolders = {},
                    onToggleGaplessPlayback = {},
                    onChangeCrossfadeSec = {},
                    onTogglePauseOnHeadphoneDisconnect = {},
                    onSelectAudioFocusBehavior = {},
                    discoveryBalance = 0.5f,
                    onChangeDiscoveryBalance = { committedBalance = it }
                )
            }
        }

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("settings_discovery_balance_row"))
        composeRule.onNodeWithTag("settings_discovery_balance_preview")
            .assertIsDisplayed()
            .assertTextContains("60% favorites", substring = true)

        // Drag right toward Fresh: preview updates during drag, callback does NOT fire until release
        composeRule.onNodeWithTag("settings_discovery_balance_slider").performTouchInput {
            down(center)
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.96f, centerY))
        }
        composeRule.waitForIdle()
        assertEquals("Must not commit balance before slider release", null, committedBalance)
        composeRule.onNodeWithTag("settings_discovery_balance_slider").performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue("Expected committed balance > 0.6 after release, was $committedBalance", (committedBalance ?: 0f) > 0.6f)
        composeRule.onNodeWithTag("settings_discovery_balance_preview")
            .assertTextContains("fresh", substring = true)

        // Drag left toward Familiar and release -> commits value < 0.4
        composeRule.onNodeWithTag("settings_discovery_balance_slider").performTouchInput {
            down(androidx.compose.ui.geometry.Offset(width * 0.96f, centerY))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.04f, centerY))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Expected committed balance < 0.4 after release, was $committedBalance", (committedBalance ?: 1f) < 0.4f)
    }
}
