package com.example

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.ui.theme.AppearanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage2LaunchScreenTest {

    @Test
    fun `manifest uses branded launch theme for MainActivity and keeps app theme`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager
        val appInfo = pm.getApplicationInfo(context.packageName, 0)
        val activityInfo = pm.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            PackageManager.GET_META_DATA
        )

        assertEquals(R.style.Theme_MyApplication, appInfo.theme)
        assertEquals(R.style.Theme_Cadence_Launch, activityInfo.theme)
    }

    @Test
    @Config(sdk = [24], qualifiers = "notnight")
    fun `light launch resources resolve cleanly with bright background on minSdk 24`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bgColor = ContextCompat.getColor(context, R.color.cadence_splash_bg)
        val iconColor = ContextCompat.getColor(context, R.color.cadence_splash_icon)

        assertEquals(0xFFFFF7FA.toInt(), bgColor)
        assertEquals(0xFFA0245D.toInt(), iconColor)
        assertTrue(
            "Expected bright light-mode splash background to prevent dark flash",
            ColorUtils.calculateLuminance(bgColor) > 0.8
        )
        assertTrue(
            "Expected readable contrast between splash logo and light background",
            ColorUtils.calculateContrast(iconColor, bgColor) >= 4.5
        )

        val splash = ContextCompat.getDrawable(context, R.drawable.splash_screen)
        assertTrue("Expected LayerDrawable splash on API 24", splash is LayerDrawable)
        assertEquals(2, (splash as LayerDrawable).numberOfLayers)

        val logo = ContextCompat.getDrawable(context, R.drawable.ic_cadence_splash_logo)
        assertNotNull("Expected brand mark drawable on API 24", logo)
    }

    @Test
    @Config(sdk = [24], qualifiers = "night")
    fun `dark launch resources resolve cleanly with dark background on minSdk 24`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bgColor = ContextCompat.getColor(context, R.color.cadence_splash_bg)
        val iconColor = ContextCompat.getColor(context, R.color.cadence_splash_icon)

        assertEquals(0xFF191016.toInt(), bgColor)
        assertEquals(0xFFFFB0CE.toInt(), iconColor)
        assertTrue(
            "Expected dark splash background in night mode",
            ColorUtils.calculateLuminance(bgColor) < 0.2
        )
        assertTrue(
            "Expected readable contrast between splash logo and dark background",
            ColorUtils.calculateContrast(iconColor, bgColor) >= 4.5
        )

        val splash = ContextCompat.getDrawable(context, R.drawable.splash_screen)
        assertTrue("Expected LayerDrawable splash on API 24", splash is LayerDrawable)
    }

    @Test
    @Config(sdk = [36], qualifiers = "notnight")
    fun `api 36 light launch theme sets light splash background and icon`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val theme = context.resources.newTheme().apply {
            applyStyle(R.style.Theme_Cadence_Launch, true)
        }
        val bgTv = TypedValue()
        val iconTv = TypedValue()
        val lightBarsTv = TypedValue()
        val lightNavTv = TypedValue()

        assertTrue(theme.resolveAttribute(android.R.attr.windowSplashScreenBackground, bgTv, true))
        assertTrue(theme.resolveAttribute(android.R.attr.windowSplashScreenAnimatedIcon, iconTv, true))
        assertTrue(theme.resolveAttribute(android.R.attr.windowLightStatusBar, lightBarsTv, true))
        assertTrue(theme.resolveAttribute(android.R.attr.windowLightNavigationBar, lightNavTv, true))

        assertEquals(0xFFFFF7FA.toInt(), bgTv.data)
        assertTrue("Expected light status bar icons in light mode", lightBarsTv.data != 0)
        assertTrue("Expected light nav bar icons in light mode", lightNavTv.data != 0)
        assertNotNull(ContextCompat.getDrawable(context, iconTv.resourceId))
    }

    @Test
    @Config(sdk = [36], qualifiers = "night")
    fun `api 36 dark launch theme sets dark splash background and icon`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val theme = context.resources.newTheme().apply {
            applyStyle(R.style.Theme_Cadence_Launch, true)
        }
        val bgTv = TypedValue()
        val iconTv = TypedValue()
        val lightBarsTv = TypedValue()
        val lightNavTv = TypedValue()

        assertTrue(theme.resolveAttribute(android.R.attr.windowSplashScreenBackground, bgTv, true))
        assertTrue(theme.resolveAttribute(android.R.attr.windowSplashScreenAnimatedIcon, iconTv, true))
        assertTrue(theme.resolveAttribute(android.R.attr.windowLightStatusBar, lightBarsTv, true))
        assertTrue(theme.resolveAttribute(android.R.attr.windowLightNavigationBar, lightNavTv, true))

        assertEquals(0xFF191016.toInt(), bgTv.data)
        assertEquals(0, lightBarsTv.data)
        assertEquals(0, lightNavTv.data)
        assertNotNull(ContextCompat.getDrawable(context, iconTv.resourceId))
    }

    @Test
    @Config(sdk = [36], qualifiers = "night")
    fun `MainActivity hands off immediately to saved light surface even in dark system config`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val syncPrefs = context.getSharedPreferences(
            PreferencesRepository.SYNC_THEME_PREFS_NAME,
            Context.MODE_PRIVATE
        )
        syncPrefs.edit()
            .putString(PreferencesRepository.SYNC_KEY_APPEARANCE, AppearanceMode.LIGHT.id)
            .commit()

        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = controller.get()
            val windowBg = activity.window.decorView.background as? ColorDrawable
            assertNotNull("Expected solid ColorDrawable window background after handoff", windowBg)
            assertTrue(
                "Expected light window background when user chose AppearanceMode.LIGHT",
                ColorUtils.calculateLuminance(windowBg!!.color) > 0.8
            )
            assertEquals(
                Configuration.UI_MODE_NIGHT_YES,
                context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            )
            // Verify PreferencesRepository snapshot still matches
            assertEquals(
                AppearanceMode.LIGHT,
                PreferencesRepository.readStartupThemeSnapshot(context).appearanceMode
            )
        } finally {
            controller.destroy()
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }
    }
}
