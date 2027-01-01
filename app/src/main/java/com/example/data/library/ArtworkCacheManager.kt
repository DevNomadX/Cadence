package com.example.data.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.intelligence.LocalMoodAndAffinityEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class CachedArtworkResult(
    val path: String?,
    val dominantColorArgb: Int
)

/**
 * Downscales and caches extracted album art to disk so Track models only hold a lightweight path,
 * preventing large ByteArray allocations in RAM and enabling fast Coil caching.
 * Also extracts a compact dominant color ARGB on Dispatchers.Default for offline mood classification.
 */
class ArtworkCacheManager(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) {

    private val appContext = context.applicationContext
    private val cacheDir: File by lazy {
        File(appContext.filesDir, "cadence_artwork")
    }

    suspend fun cacheArtworkBytes(bytes: ByteArray?): String? =
        cacheArtworkBytesWithColor(bytes).path

    suspend fun cacheArtworkBytesWithColor(bytes: ByteArray?): CachedArtworkResult = withContext(ioDispatcher) {
        if (bytes == null || bytes.isEmpty() || bytes.size > MAX_INPUT_ARTWORK_BYTES) {
            return@withContext CachedArtworkResult(null, 0)
        }

        val dir = cacheDir
        if (!dir.exists()) dir.mkdirs()

        val key = sha256Prefix(bytes)
        val outFile = File(dir, "$key.jpg")
        if (outFile.exists() && outFile.length() > 0L) {
            val cachedColor = extractDominantColorFromPath(outFile.absolutePath)
            return@withContext CachedArtworkResult(outFile.absolutePath, cachedColor)
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return@withContext CachedArtworkResult(null, 0)
        }

        val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_ARTWORK_PX)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            ?: return@withContext CachedArtworkResult(null, 0)

        val tmpFile = File(cacheDir, "$key-${System.nanoTime()}.tmp")
        try {
            val dominantColor = withContext(computeDispatcher) {
                LocalMoodAndAffinityEngine.extractDominantColorArgb(bitmap)
            }
            FileOutputStream(tmpFile).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 86, stream)
            }
            if (!outFile.exists()) {
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
            } else {
                tmpFile.delete()
            }
            CachedArtworkResult(outFile.absolutePath, dominantColor)
        } catch (_: Exception) {
            tmpFile.delete()
            CachedArtworkResult(null, 0)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Decodes a tiny (<= 64px) sample of a cached file or content:// album-art URI on IO/Default
     * to extract its dominant color ARGB with minimal memory overhead.
     */
    suspend fun extractDominantColorFromPath(artworkPath: String?): Int = withContext(ioDispatcher) {
        if (artworkPath.isNullOrBlank()) return@withContext 0
        try {
            val bitmap: Bitmap? = if (artworkPath.startsWith("content://")) {
                val uri = Uri.parse(artworkPath)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext 0
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, COLOR_SAMPLE_PX)
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            } else {
                val file = File(artworkPath)
                if (!file.exists() || file.length() <= 0L) return@withContext 0
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext 0
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, COLOR_SAMPLE_PX)
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeFile(file.absolutePath, opts)
            }
            if (bitmap == null) return@withContext 0
            try {
                withContext(computeDispatcher) {
                    LocalMoodAndAffinityEngine.extractDominantColorArgb(bitmap)
                }
            } finally {
                bitmap.recycle()
            }
        } catch (_: Exception) {
            0
        }
    }

    /**
     * Deletes orphaned artwork files (not present in [referencedPaths]), stale `.tmp` files,
     * and evicts oldest-modified entries if total disk usage exceeds [maxBytes].
     */
    suspend fun pruneCache(
        referencedPaths: Set<String>,
        maxBytes: Long = MAX_CACHE_BYTES,
        tempMaxAgeMs: Long = TEMP_FILE_MAX_AGE_MS
    ): Int = withContext(ioDispatcher) {
        val dir = cacheDir
        if (!dir.exists()) return@withContext 0
        val children = dir.listFiles() ?: return@withContext 0
        val nowMs = System.currentTimeMillis()
        val normalizedRefs = referencedPaths.mapTo(HashSet(referencedPaths.size * 2)) { path ->
            runCatching { File(path).canonicalPath }.getOrDefault(path)
        }
        var deletedCount = 0
        val retained = ArrayList<Pair<File, Long>>()
        var totalBytes = 0L

        for (file in children) {
            if (!file.isFile) continue
            val name = file.name
            if (name.endsWith(".tmp")) {
                if (nowMs - file.lastModified() >= tempMaxAgeMs && file.delete()) {
                    deletedCount++
                }
                continue
            }
            val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            if (canonical !in normalizedRefs) {
                if (file.delete()) deletedCount++
                continue
            }
            val len = file.length().coerceAtLeast(0L)
            totalBytes += len
            retained += file to len
        }

        if (totalBytes > maxBytes) {
            retained.sortBy { it.first.lastModified() }
            for ((file, len) in retained) {
                if (totalBytes <= maxBytes) break
                if (file.delete()) {
                    totalBytes -= len
                    deletedCount++
                }
            }
        }
        deletedCount
    }

    internal fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        if (width <= 0 || height <= 0 || maxDim <= 0) return 1
        var inSampleSize = 1
        val maxPixels = maxDim.toLong() * maxDim.toLong() * 4L
        val halfW = width / 2
        val halfH = height / 2
        while (
            ((halfW / inSampleSize) >= maxDim || (halfH / inSampleSize) >= maxDim) ||
            ((width.toLong() / inSampleSize) * (height.toLong() / inSampleSize) > maxPixels)
        ) {
            inSampleSize *= 2
            if (inSampleSize >= MAX_IN_SAMPLE_SIZE) break
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun sha256Prefix(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    companion object {
        internal const val MAX_INPUT_ARTWORK_BYTES = 8 * 1024 * 1024 // 8 MB safety cap
        private const val MAX_ARTWORK_PX = 512
        private const val COLOR_SAMPLE_PX = 64
        private const val MAX_IN_SAMPLE_SIZE = 1024
        private const val MAX_CACHE_BYTES = 64L * 1024L * 1024L // 64 MB disk cache cap
        private const val TEMP_FILE_MAX_AGE_MS = 10L * 60L * 1000L // 10 minutes
    }
}
