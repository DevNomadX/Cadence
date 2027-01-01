package com.example

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.PreferencesRepository
import com.example.data.library.LibraryRepository
import com.example.ui.theme.toAppCompatNightMode
import java.io.File

/**
 * Configures a bounded, low-RAM-friendly Coil ImageLoader singleton across the app:
 * - RGB_565 decoding (halves bitmap RAM for opaque album covers)
 * - Adaptive memory cache cap (12% on low-RAM devices, 20% on standard devices)
 * - 32 MB disk cache cap to prevent unbounded cache growth
 */
class CadenceApplication : Application(), ImageLoaderFactory {

    val preferencesRepository: PreferencesRepository by lazy {
        PreferencesRepository(applicationContext)
    }

    val libraryRepository: LibraryRepository by lazy {
        LibraryRepository(applicationContext, preferencesRepository)
    }

    override fun onCreate() {
        super.onCreate()
        val startupTheme = PreferencesRepository.readStartupThemeSnapshot(this)
        AppCompatDelegate.setDefaultNightMode(startupTheme.appearanceMode.toAppCompatNightMode())
    }

    override fun newImageLoader(): ImageLoader {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice == true

        return ImageLoader.Builder(this)
            .allowHardware(true)
            .allowRgb565(true)
            .crossfade(false)
            .respectCacheHeaders(false)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(if (isLowRam) 0.12 else 0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "cadence_image_cache"))
                    .maxSizeBytes(32L * 1024L * 1024L)
                    .build()
            }
            .build()
    }
}
