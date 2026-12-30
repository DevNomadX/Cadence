package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.example.MainActivity
import com.example.R
import com.example.data.PreferencesRepository
import com.example.playback.CadencePlaybackService
import com.example.ui.theme.resolveCadenceColorScheme
import com.example.ui.theme.resolveIsDark
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Lightweight, zero-dependency Home Screen Widget following Cadence's selected palette
 * and light/dark mode with pre-rounded artwork and 48dp playback controls.
 *
 * Compatibility: uses only RemoteViews view classes (FrameLayout, LinearLayout,
 * ImageView, ImageButton, TextView) and methods supported from minSdk 24 through API 36.
 * All artwork decoding, bitmap rounding, and widget updates run off the main thread.
 */
class CadencePlayerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val appContext = context.applicationContext
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val generation = latestRefreshGeneration.incrementAndGet()
        widgetExecutor.execute {
            try {
                if (generation != latestRefreshGeneration.get()) return@execute
                val snapshot = readSnapshot(appContext)
                val views = buildRemoteViews(appContext, snapshot)
                if (generation != latestRefreshGeneration.get()) return@execute
                appWidgetIds.forEach { widgetId ->
                    runCatching { appWidgetManager.updateAppWidget(widgetId, views) }
                }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val appContext = context.applicationContext
        val pendingResult = runCatching { goAsync() }.getOrNull()
        widgetExecutor.execute {
            try {
                val snapshot = readSnapshot(appContext)
                val views = buildRemoteViews(appContext, snapshot)
                runCatching { appWidgetManager.updateAppWidget(appWidgetId, views) }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE_PLAY_PAUSE,
            ACTION_NEXT,
            ACTION_PREVIOUS -> forwardActionToService(context, intent.action!!)
        }
    }

    internal data class WidgetSnapshot(
        val title: String,
        val artist: String,
        val artworkPath: String?,
        val isPlaying: Boolean
    )

    internal data class WidgetPaletteColors(
        val container: Int,
        val border: Int,
        val title: Int,
        val subtitle: Int,
        val artworkBg: Int,
        val artworkNote: Int,
        val playContainer: Int,
        val playContent: Int,
        val secondaryIcon: Int
    )

    companion object {
        const val ACTION_TOGGLE_PLAY_PAUSE = "com.example.widget.ACTION_TOGGLE_PLAY_PAUSE"
        const val ACTION_NEXT = "com.example.widget.ACTION_NEXT"
        const val ACTION_PREVIOUS = "com.example.widget.ACTION_PREVIOUS"

        private const val PREFS_NAME = "cadence_widget_prefs"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_ARTWORK = "artwork_path"
        private const val KEY_IS_PLAYING = "is_playing"
        internal const val WIDGET_ARTWORK_MAX_PX = 160
        internal const val WIDGET_ARTWORK_CORNER_PX = 32f

        private val latestRefreshGeneration = AtomicLong(0L)
        private val widgetExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "cadence-widget-refresh").apply { isDaemon = true }
        }

        fun updateSnapshotAndRefresh(
            context: Context,
            title: String?,
            artist: String?,
            artworkPath: String?,
            isPlaying: Boolean
        ) {
            val appContext = context.applicationContext
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_TITLE, title.orEmpty())
                .putString(KEY_ARTIST, artist.orEmpty())
                .putString(KEY_ARTWORK, artworkPath.orEmpty())
                .putBoolean(KEY_IS_PLAYING, isPlaying)
                .apply()

            refreshAllWidgetsAsync(appContext)
        }

        fun refreshAllWidgetsAsync(context: Context) {
            val appContext = context.applicationContext
            val generation = latestRefreshGeneration.incrementAndGet()
            widgetExecutor.execute {
                if (generation != latestRefreshGeneration.get()) return@execute
                runCatching { refreshAllWidgets(appContext, generation) }
            }
        }

        fun refreshAllWidgets(context: Context, expectedGeneration: Long? = null) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext) ?: return
            val component = ComponentName(appContext, CadencePlayerWidgetProvider::class.java)
            val ids = runCatching { manager.getAppWidgetIds(component) }.getOrDefault(IntArray(0))
            if (ids.isEmpty()) return
            val snapshot = readSnapshot(appContext)
            val views = buildRemoteViews(appContext, snapshot)
            if (expectedGeneration != null && expectedGeneration != latestRefreshGeneration.get()) return
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        internal fun readSnapshot(context: Context): WidgetSnapshot {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val title = prefs.getString(KEY_TITLE, "").orEmpty().ifBlank {
                context.getString(R.string.app_name)
            }
            val artist = prefs.getString(KEY_ARTIST, "").orEmpty().ifBlank {
                context.getString(R.string.widget_idle_subtitle)
            }
            val artwork = prefs.getString(KEY_ARTWORK, null)?.takeIf { it.isNotBlank() }
            val isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false)
            return WidgetSnapshot(title = title, artist = artist, artworkPath = artwork, isPlaying = isPlaying)
        }

        internal fun resolveWidgetPaletteColors(context: Context): WidgetPaletteColors {
            val theme = PreferencesRepository.readStartupThemeSnapshot(context)
            val darkTheme = theme.appearanceMode.resolveIsDark(context.resources.configuration)
            val scheme = resolveCadenceColorScheme(
                palette = theme.palette,
                darkTheme = darkTheme,
                context = context
            )
            val container = scheme.surfaceContainerHigh.toArgb()
            val rawBorder = scheme.outlineVariant.copy(alpha = if (darkTheme) 0.45f else 0.72f).toArgb()
            // Pre-blend opaquely so setColorFilter renders identically across API 24-36 launchers
            val border = ColorUtils.compositeColors(rawBorder, container)
            return WidgetPaletteColors(
                container = container,
                border = border,
                title = scheme.onSurface.toArgb(),
                subtitle = scheme.onSurfaceVariant.toArgb(),
                artworkBg = scheme.surfaceContainer.toArgb(),
                artworkNote = scheme.primary.toArgb(),
                playContainer = scheme.primary.toArgb(),
                playContent = scheme.onPrimary.toArgb(),
                secondaryIcon = scheme.onSurfaceVariant.toArgb()
            )
        }

        internal fun buildRemoteViews(
            context: Context,
            snapshot: WidgetSnapshot,
            colors: WidgetPaletteColors = resolveWidgetPaletteColors(context)
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_cadence_player)

            // Palette & light/dark tinting using API 1+ RemoteViews methods only
            views.setInt(R.id.widget_bg_fill, "setColorFilter", colors.container)
            views.setInt(R.id.widget_bg_stroke, "setColorFilter", colors.border)
            views.setInt(R.id.widget_artwork_bg, "setColorFilter", colors.artworkBg)
            views.setInt(R.id.widget_artwork_placeholder, "setColorFilter", colors.artworkNote)
            views.setInt(R.id.widget_play_circle_bg, "setColorFilter", colors.playContainer)
            views.setInt(R.id.widget_play_pause_button, "setColorFilter", colors.playContent)
            views.setInt(R.id.widget_prev_button, "setColorFilter", colors.secondaryIcon)
            views.setInt(R.id.widget_next_button, "setColorFilter", colors.secondaryIcon)

            views.setTextViewText(R.id.widget_title, snapshot.title)
            views.setTextViewText(R.id.widget_artist, snapshot.artist)
            views.setTextColor(R.id.widget_title, colors.title)
            views.setTextColor(R.id.widget_artist, colors.subtitle)

            views.setImageViewResource(
                R.id.widget_play_pause_button,
                if (snapshot.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            )
            views.setContentDescription(
                R.id.widget_play_pause_button,
                context.getString(if (snapshot.isPlaying) R.string.action_pause else R.string.action_play)
            )

            val rawArtwork = decodeWidgetArtwork(context, snapshot.artworkPath)
            val roundedArtwork = rawArtwork?.let { decoded ->
                try {
                    createRoundedSquareBitmap(
                        source = decoded,
                        sizePx = WIDGET_ARTWORK_MAX_PX,
                        cornerRadiusPx = WIDGET_ARTWORK_CORNER_PX
                    )
                } finally {
                    decoded.recycle()
                }
            }
            if (roundedArtwork != null) {
                views.setViewVisibility(R.id.widget_artwork_placeholder, View.GONE)
                views.setViewVisibility(R.id.widget_artwork, View.VISIBLE)
                views.setImageViewBitmap(R.id.widget_artwork, roundedArtwork)
            } else {
                views.setViewVisibility(R.id.widget_artwork, View.GONE)
                views.setViewVisibility(R.id.widget_artwork_placeholder, View.VISIBLE)
            }

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                100,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_artwork_container, openAppPi)
            views.setOnClickPendingIntent(R.id.widget_text_container, openAppPi)

            views.setOnClickPendingIntent(
                R.id.widget_prev_button,
                buildActionPendingIntent(context, ACTION_PREVIOUS, 101)
            )
            views.setOnClickPendingIntent(
                R.id.widget_play_pause_button,
                buildActionPendingIntent(context, ACTION_TOGGLE_PLAY_PAUSE, 102)
            )
            views.setOnClickPendingIntent(
                R.id.widget_next_button,
                buildActionPendingIntent(context, ACTION_NEXT, 103)
            )
            return views
        }

        /**
         * Center-crops [source] into a rounded-square ARGB_8888 bitmap using BitmapShader.
         * Safe on minSdk 24+ with zero RemoteViews outline/clip API requirements.
         */
        internal fun createRoundedSquareBitmap(
            source: Bitmap,
            sizePx: Int,
            cornerRadiusPx: Float
        ): Bitmap? {
            if (source.isRecycled || source.width <= 0 || source.height <= 0 || sizePx <= 0) {
                return null
            }
            return runCatching {
                val safeSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    source.config == Bitmap.Config.HARDWARE
                ) {
                    source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                } else {
                    source
                }
                val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(output)
                val shader = BitmapShader(safeSource, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val scale = max(
                    sizePx.toFloat() / safeSource.width.toFloat(),
                    sizePx.toFloat() / safeSource.height.toFloat()
                )
                val dx = (sizePx - safeSource.width * scale) * 0.5f
                val dy = (sizePx - safeSource.height * scale) * 0.5f
                val matrix = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(dx, dy)
                }
                shader.setLocalMatrix(matrix)

                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.shader = shader
                }
                val radius = cornerRadiusPx.coerceIn(0f, sizePx * 0.5f)
                val rect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
                canvas.drawRoundRect(rect, radius, radius, paint)

                if (safeSource !== source) {
                    safeSource.recycle()
                }
                output
            }.getOrNull()
        }

        private fun buildActionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, CadencePlayerWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun forwardActionToService(context: Context, action: String) {
            val serviceIntent = Intent(context, CadencePlaybackService::class.java).apply {
                this.action = action
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }.onFailure {
                runCatching { context.startService(serviceIntent) }
            }
        }

        private fun decodeWidgetArtwork(context: Context, artworkPath: String?): Bitmap? {
            if (artworkPath.isNullOrBlank()) return null
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (artworkPath.startsWith("content://") || artworkPath.startsWith("file://")) {
                    val uri = Uri.parse(artworkPath)
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, WIDGET_ARTWORK_MAX_PX)
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                } else {
                    val file = File(artworkPath)
                    if (!file.exists()) return null
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, WIDGET_ARTWORK_MAX_PX)
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                }
            }.getOrNull()
        }

        internal fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
            if (width <= 0 || height <= 0 || maxDim <= 0) return 1
            var sample = 1
            val largest = max(width, height)
            while (largest / (sample * 2) >= maxDim) {
                sample *= 2
            }
            return sample
        }
    }
}
