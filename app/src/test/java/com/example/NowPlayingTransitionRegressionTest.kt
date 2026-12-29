package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.Track
import com.example.data.db.CadenceDatabase
import com.example.data.db.TrackEntity
import com.example.data.library.LibraryRepository
import com.example.ui.CadenceApp
import com.example.ui.ExpandableNowPlayingOverlay
import com.example.ui.FloatingMiniPlayerPill
import com.example.ui.player.PlayerViewModel
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h780dp-xhdpi")
class NowPlayingTransitionRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var db: CadenceDatabase
    private lateinit var prefs: PreferencesRepository
    private val activeViewModels = mutableListOf<PlayerViewModel>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, CadenceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefs = PreferencesRepository(app)
        app.getSharedPreferences(PreferencesRepository.SYNC_THEME_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        runBlocking {
            prefs.setOnboardingCompleted(true)
            prefs.setPerformanceModeEnabled(false)
            prefs.setPalette(ExpressivePalette.BERRY)
            prefs.setAppearanceMode(AppearanceMode.DARK)
            db.trackDao().upsertTracks(
                listOf(
                    TrackEntity(
                        id = "track_repro_1",
                        title = "Echoes of Rain",
                        artist = "Lunar Tide",
                        album = "Nightfall",
                        genre = "Ambient",
                        durationMs = 215_000L,
                        bpm = 92,
                        artworkResId = null,
                        artworkPath = null,
                        localUriString = "content://media/external/audio/media/101",
                        folderName = "Music",
                        folderPath = "/storage/emulated/0/Music",
                        mimeType = "audio/flac",
                        bitrateKbps = 920,
                        sampleRateHz = 44_100,
                        fileSizeBytes = 21_000_000L,
                        dateAdded = System.currentTimeMillis(),
                        playCount = 5,
                        lastPlayedAt = System.currentTimeMillis(),
                        isFavorite = false,
                        suggestedPaletteId = ExpressivePalette.BERRY.id,
                        isUserImported = true,
                        dedupeKey = "echoes|lunar|215000"
                    )
                )
            )
        }
    }

    @After
    fun tearDown() {
        composeRule.mainClock.autoAdvance = true
        runBlocking {
            for (vm in activeViewModels) {
                withTimeoutOrNull(3_000L) {
                    vm.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
                    val method = PlayerViewModel::class.java.getDeclaredMethod("onCleared")
                    method.isAccessible = true
                    method.invoke(vm)
                }
            }
            activeViewModels.clear()
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    @Test
    fun `repeatedly opening closing and reopening Now Playing via mini player never crashes or freezes`() {
        val libraryRepo = LibraryRepository(app, prefs, db)
        val viewModel = PlayerViewModel.createForTesting(app, prefs, libraryRepo).also {
            activeViewModels += it
        }

        composeRule.setContent {
            Box(
                modifier = Modifier
                    .width(360.dp)
                    .height(780.dp)
            ) {
                CadenceApp(viewModel = viewModel)
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithTag("mini_player_pill").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        // Full cycle repeated 5 times: tap mini player -> assert Now Playing open -> collapse -> wait -> repeat
        repeat(5) { cycle ->
            composeRule.onNodeWithTag("mini_player_pill").assertIsDisplayed().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                composeRule.onAllNodesWithTag("collapse_now_playing_button").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("now_playing_sheet_overlay").assertIsDisplayed()

            composeRule.onNodeWithTag("collapse_now_playing_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                composeRule.onAllNodesWithTag("now_playing_sheet_overlay").fetchSemanticsNodes().isEmpty()
            }
            composeRule.waitForIdle()
            assertEquals("Cycle $cycle should return cleanly to mini player", 0, composeRule.onAllNodesWithTag("now_playing_sheet_overlay").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `interrupting close animation by immediately reopening overlay stays mounted smoothly without crash`() {
        var isExpanded by mutableStateOf(false)
        val sampleTrack = Track(
            id = "interrupt_1",
            title = "Glass Harbor",
            artist = "Static Bloom",
            album = "Drift",
            durationMs = 190_000L
        )

        composeRule.setContent {
            CadenceTheme(palette = ExpressivePalette.BERRY, appearanceMode = AppearanceMode.DARK, performanceMode = false) {
                Box(
                    modifier = Modifier
                        .width(360.dp)
                        .height(780.dp)
                ) {
                    FloatingMiniPlayerPill(
                        track = sampleTrack,
                        isPlaying = true,
                        artworkShape = ExpressiveArtworkShape.SCALLOP,
                        onExpand = { isExpanded = true },
                        onTogglePlayPause = {},
                        onNext = {}
                    )
                    ExpandableNowPlayingOverlay(
                        isExpanded = isExpanded,
                        onCollapse = { isExpanded = false },
                        ambientAuraEnabled = true,
                        isPlaying = true,
                        artworkUri = null,
                        artworkColorsEnabled = true,
                        blurEffectsEnabled = true,
                        darkTheme = true
                    ) {
                        Box(modifier = Modifier)
                    }
                }
            }
        }

        composeRule.mainClock.autoAdvance = false
        // Open
        composeRule.onNodeWithTag("mini_player_pill").performClick()
        repeat(6) { composeRule.mainClock.advanceTimeBy(16L) }
        assertTrue(composeRule.onAllNodesWithTag("now_playing_sheet_overlay").fetchSemanticsNodes().isNotEmpty())

        // Start closing, interrupt mid-animation (~64ms into 220ms exit), immediately reopen
        composeRule.runOnIdle { isExpanded = false }
        repeat(4) { composeRule.mainClock.advanceTimeBy(16L) }
        assertTrue(composeRule.onAllNodesWithTag("now_playing_sheet_overlay").fetchSemanticsNodes().isNotEmpty())

        composeRule.runOnIdle { isExpanded = true }
        repeat(10) { composeRule.mainClock.advanceTimeBy(16L) }
        assertTrue(composeRule.onAllNodesWithTag("now_playing_sheet_overlay").fetchSemanticsNodes().isNotEmpty())

        // Finish closing cleanly
        composeRule.runOnIdle { isExpanded = false }
        composeRule.mainClock.advanceTimeBy(600L)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("now_playing_sheet_overlay").fetchSemanticsNodes().size)
    }

    @Test
    fun `morphed artwork shapes are cached per quantized bucket to avoid repeated Path allocations`() {
        ExpressiveArtworkShape.entries.forEach { shape ->
            val firstPaused = shape.toMorphedShape(0f)
            val secondPaused = shape.toMorphedShape(0.01f) // Same 0/12 bucket
            assertSame("Expected cached shape instance for $shape at bucket 0", firstPaused, secondPaused)

            val firstMid = shape.toMorphedShape(0.5f)
            val secondMid = shape.toMorphedShape(0.5f)
            assertSame("Expected cached shape instance for $shape at bucket 6", firstMid, secondMid)
        }
    }
}
