package com.example

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.ui.player.DiscoverUiState
import com.example.ui.player.HomeUiState
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import com.example.widget.CadencePlayerWidgetProvider
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class Stage4And5Test {

    @get:Rule
    val composeRule = createComposeRule()

    // --- STAGE 4: Static Loading Placeholders ---

    @Test
    fun `HomeScreen renders static card-shaped loading placeholder before initial load`() {
        composeRule.setContent {
            CadenceTheme(
                palette = ExpressivePalette.BERRY,
                appearanceMode = AppearanceMode.LIGHT,
                performanceMode = false
            ) {
                HomeScreen(
                    uiState = HomeUiState(isInitialLibraryLoaded = false),
                    currentTrack = null,
                    isPlaying = false,
                    artworkShape = ExpressiveArtworkShape.SCALLOP,
                    onSelectTrack = { _, _ -> },
                    onPlayTracks = { _, _ -> },
                    onExpandNowPlaying = {},
                    onTogglePlayPause = {},
                    onToggleFavorite = {},
                    onOpenLibraryShortcut = {},
                    onOpenSearch = {},
                    onOpenSettings = {},
                    onAddFolder = {},
                    onScanDevice = {}
                )
            }
        }

        // waitForIdle succeeds cleanly only when no infinite shimmer animation is running
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_loading_placeholder").assertIsDisplayed()
    }

    @Test
    fun `DiscoverScreen renders static card-shaped loading placeholder in dark mode`() {
        composeRule.setContent {
            CadenceTheme(
                palette = ExpressivePalette.COBALT,
                appearanceMode = AppearanceMode.DARK,
                performanceMode = false
            ) {
                DiscoverScreen(
                    uiState = DiscoverUiState(isInitialLibraryLoaded = false),
                    currentTrackId = null,
                    isPlaying = false,
                    artworkShape = ExpressiveArtworkShape.SCALLOP,
                    onSelectTrackFromSection = { _, _ -> },
                    onPlaySection = {},
                    onRefreshDiscover = {},
                    onSaveMixAsPlaylist = { _, _ -> },
                    onOpenSearch = {},
                    onOpenSettings = {},
                    onAddFolder = {},
                    onImportFiles = {},
                    onUpdateTuneConfig = {},
                    onResetTuneConfig = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("discover_loading_placeholder").assertIsDisplayed()
    }

    // --- STAGE 5: Widget Palette, Rounded Artwork, Picker Preview & RemoteViews Compatibility ---

    @Test
    fun `widget follows selected palette and light or dark mode with readable contrast`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(PreferencesRepository.SYNC_THEME_PREFS_NAME, Context.MODE_PRIVATE)

        // Light + Matcha
        prefs.edit()
            .putString(PreferencesRepository.SYNC_KEY_PALETTE, ExpressivePalette.MATCHA.id)
            .putString(PreferencesRepository.SYNC_KEY_APPEARANCE, AppearanceMode.LIGHT.id)
            .commit()
        val matchaLight = CadencePlayerWidgetProvider.resolveWidgetPaletteColors(context)

        // Dark + Cobalt
        prefs.edit()
            .putString(PreferencesRepository.SYNC_KEY_PALETTE, ExpressivePalette.COBALT.id)
            .putString(PreferencesRepository.SYNC_KEY_APPEARANCE, AppearanceMode.DARK.id)
            .commit()
        val cobaltDark = CadencePlayerWidgetProvider.resolveWidgetPaletteColors(context)

        assertNotEquals(matchaLight.playContainer, cobaltDark.playContainer)
        assertTrue(
            "Expected bright widget container in light mode",
            ColorUtils.calculateLuminance(matchaLight.container) > 0.7
        )
        assertTrue(
            "Expected dark widget container in dark mode",
            ColorUtils.calculateLuminance(cobaltDark.container) < 0.2
        )

        listOf(matchaLight, cobaltDark).forEach { colors ->
            assertTrue(
                "Expected readable title contrast on widget container",
                ColorUtils.calculateContrast(colors.title, colors.container) >= 4.5
            )
            assertTrue(
                "Expected readable play icon contrast on play circle",
                ColorUtils.calculateContrast(colors.playContent, colors.playContainer) >= 4.5
            )
            assertEquals("Expected opaque border color for API 24+ setColorFilter", 255, Color.alpha(colors.border))
        }
    }

    @Test
    fun `createRoundedSquareBitmap rounds corners and handles rectangular or recycled bitmaps`() {
        val wide = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.MAGENTA)
        }
        val rounded = CadencePlayerWidgetProvider.createRoundedSquareBitmap(
            source = wide,
            sizePx = 160,
            cornerRadiusPx = 32f
        )
        assertNotNull(rounded)
        try {
            assertEquals(160, rounded!!.width)
            assertEquals(160, rounded.height)
            assertEquals("Corner pixel should be transparent", 0, Color.alpha(rounded.getPixel(0, 0)))
            assertEquals("Center pixel should be opaque", 255, Color.alpha(rounded.getPixel(80, 80)))
            assertEquals(Color.MAGENTA, rounded.getPixel(80, 80))
        } finally {
            rounded?.recycle()
        }

        wide.recycle()
        assertNull(
            "Recycled bitmap must safely return null",
            CadencePlayerWidgetProvider.createRoundedSquareBitmap(wide, 160, 32f)
        )
    }

    @Test
    @Config(sdk = [24], qualifiers = "notnight")
    fun `widget RemoteViews applies cleanly on minSdk 24 with missing and valid artwork`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parent = FrameLayout(context)

        // Missing artwork -> placeholder visible, artwork ImageView gone
        val missingSnapshot = CadencePlayerWidgetProvider.WidgetSnapshot(
            title = "Quiet Harbour",
            artist = "North Pier",
            artworkPath = "/does/not/exist/cover.jpg",
            isPlaying = false
        )
        val missingViews = CadencePlayerWidgetProvider.buildRemoteViews(context, missingSnapshot)
        val missingApplied = missingViews.apply(context, parent)
        assertEquals(
            View.VISIBLE,
            missingApplied.findViewById<ImageView>(R.id.widget_artwork_placeholder).visibility
        )
        assertEquals(
            View.GONE,
            missingApplied.findViewById<ImageView>(R.id.widget_artwork).visibility
        )

        // Real temporary artwork file -> artwork visible, placeholder gone
        val tempFile = File.createTempFile("cadence_widget_art_", ".png", context.cacheDir)
        try {
            val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.CYAN)
            }
            FileOutputStream(tempFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()

            val artSnapshot = missingSnapshot.copy(artworkPath = tempFile.absolutePath, isPlaying = true)
            val artViews = CadencePlayerWidgetProvider.buildRemoteViews(context, artSnapshot)
            val artApplied = artViews.apply(context, parent)
            assertEquals(
                View.GONE,
                artApplied.findViewById<ImageView>(R.id.widget_artwork_placeholder).visibility
            )
            assertEquals(
                View.VISIBLE,
                artApplied.findViewById<ImageView>(R.id.widget_artwork).visibility
            )
            assertNotNull(artApplied.findViewById<ImageView>(R.id.widget_artwork).drawable)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "night")
    fun `widget picker preview inflates and provider exposes previewLayout on API 36`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preview = LayoutInflater.from(context).inflate(
            R.layout.widget_cadence_player_preview,
            FrameLayout(context),
            false
        )
        assertNotNull(preview)

        val remoteViews = CadencePlayerWidgetProvider.buildRemoteViews(
            context,
            CadencePlayerWidgetProvider.WidgetSnapshot(
                title = "Nightcall",
                artist = "Kavinsky",
                artworkPath = null,
                isPlaying = true
            )
        )
        val applied = remoteViews.apply(context, FrameLayout(context))
        assertNotNull(applied.findViewById(R.id.widget_play_pause_button))

        val parser = context.resources.getXml(R.xml.cadence_widget_info)
        var previewLayoutRes = 0
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (event == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "appwidget-provider") {
                previewLayoutRes = parser.getAttributeResourceValue(
                    "http://schemas.android.com/apk/res/android",
                    "previewLayout",
                    0
                )
            }
            event = parser.next()
        }
        parser.close()
        assertEquals(R.layout.widget_cadence_player_preview, previewLayoutRes)
    }
}
