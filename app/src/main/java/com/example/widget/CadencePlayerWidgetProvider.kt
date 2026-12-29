package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.playback.CadencePlaybackService
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Lightweight, zero-dependency Home Screen Widget with artwork and 48dp playback controls.
 * Reads its last-known snapshot from SharedPreferences so widget updates remain instantaneous
 * and survive process restarts without querying Room on the main thread.
 */
class CadencePlayerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val snapshot = readSnapshot(context)
        appWidgetIds.forEach { widgetId ->
            appWidgetManager.updateAppWidget(widgetId, buildRemoteViews(context, snapshot))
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

    companion object {
        const val ACTION_TOGGLE_PLAY_PAUSE = "com.example.widget.ACTION_TOGGLE_PLAY_PAUSE"
        const val ACTION_NEXT = "com.example.widget.ACTION_NEXT"
        const val ACTION_PREVIOUS = "com.example.widget.ACTION_PREVIOUS"

        private const val PREFS_NAME = "cadence_widget_prefs"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_ARTWORK = "artwork_path"
        private const val KEY_IS_PLAYING = "is_playing"
        private const val WIDGET_ARTWORK_MAX_PX = 192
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

            widgetExecutor.execute {
                runCatching { refreshAllWidgets(appContext) }
            }
        }

        fun refreshAllWidgets(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext) ?: return
            val component = ComponentName(appContext, CadencePlayerWidgetProvider::class.java)
            val ids = runCatching { manager.getAppWidgetIds(component) }.getOrDefault(IntArray(0))
            if (ids.isEmpty()) return
            val snapshot = readSnapshot(appContext)
            val views = buildRemoteViews(appContext, snapshot)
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

        internal fun buildRemoteViews(context: Context, snapshot: WidgetSnapshot): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_cadence_player)
            views.setTextViewText(R.id.widget_title, snapshot.title)
            views.setTextViewText(R.id.widget_artist, snapshot.artist)
            views.setImageViewResource(
                R.id.widget_play_pause_button,
                if (snapshot.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            )
            views.setContentDescription(
                R.id.widget_play_pause_button,
                context.getString(if (snapshot.isPlaying) R.string.action_pause else R.string.action_play)
            )

            val bitmap = decodeWidgetArtwork(context, snapshot.artworkPath)
            if (bitmap != null) {
                views.setImageViewBitmap(R.id.widget_artwork, bitmap)
            } else {
                views.setImageViewResource(R.id.widget_artwork, R.drawable.ic_widget_note)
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
            views.setOnClickPendingIntent(R.id.widget_artwork, openAppPi)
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
