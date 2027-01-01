package com.example.playback

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.example.data.Track
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream

/**
 * Maps domain Track objects into Media3 MediaItems with full metadata and artwork
 * for lock-screen, Bluetooth, and system notification controls.
 * Low-end optimized: caps inline artwork payloads to 128 KB (downscaling to 320px RGB_565 if larger)
 * to keep Binder IPC transactions comfortably below the 1 MB system transaction buffer.
 */
class MediaItemMapper(
    private val context: Context
) {
    suspend fun toMediaItem(track: Track): MediaItem? {
        val uri = resolvePlayableUri(track) ?: return null

        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setGenre(track.genre.ifBlank { track.genreTag })

        applyArtwork(metadataBuilder, track)

        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(uri)
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun resolvePlayableUri(track: Track): Uri? =
        track.localUriString?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { Uri.parse(raw) }.getOrNull()
        }

    private fun applyArtwork(builder: MediaMetadata.Builder, track: Track) {
        track.artworkResId?.let { resId ->
            val resUri = Uri.Builder()
                .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
                .authority(context.packageName)
                .appendPath(resId.toString())
                .build()
            builder.setArtworkUri(resUri)
            return
        }

        val path = track.artworkPath ?: return
        if (path.startsWith("content://")) {
            val contentUri = runCatching { Uri.parse(path) }.getOrNull() ?: return
            builder.setArtworkUri(contentUri)
            return
        }

        val file = if (path.startsWith("file://")) {
            runCatching { Uri.parse(path).path }.getOrNull()?.let { File(it) }
        } else {
            File(path)
        }

        if (file == null || !file.exists() || file.length() <= 0L) return

        val bytes = if (file.length() <= MAX_INLINE_ARTWORK_BYTES) {
            readBoundedArtworkBytes(file, MAX_INLINE_ARTWORK_BYTES.toInt())
        } else {
            downscaleToBinderSafeJpeg(file)
        }

        if (bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_INLINE_ARTWORK_BYTES) {
            builder.setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        }
    }

    private fun readBoundedArtworkBytes(file: File, maxBytes: Int): ByteArray? = runCatching {
        FileInputStream(file).use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var remaining = maxBytes + 1
            while (remaining > 0) {
                val read = stream.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
            val result = out.toByteArray()
            if (result.size > maxBytes) null else result
        }
    }.getOrNull()

    private fun downscaleToBinderSafeJpeg(file: File): ByteArray? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while ((bounds.outWidth / sampleSize) > NOTIFICATION_ART_MAX_PX &&
            (bounds.outHeight / sampleSize) > NOTIFICATION_ART_MAX_PX
        ) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        try {
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                out.toByteArray()
            }
        } finally {
            bmp.recycle()
        }
    }.getOrNull()

    companion object {
        private const val MAX_INLINE_ARTWORK_BYTES = 128_000L
        private const val NOTIFICATION_ART_MAX_PX = 320
    }
}
