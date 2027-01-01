package com.example.data.recap

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.Track
import com.example.data.intelligence.ListeningInsights
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.RecommendationCore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

@Keep
enum class RecapPeriod(
    val id: String,
    val label: String,
    val eyebrow: String,
    val days: Long
) {
    WEEKLY(
        id = "weekly",
        label = "Last 7 Days",
        eyebrow = "CADENCE · WEEKLY RECAP",
        days = 7L
    ),
    MONTHLY(
        id = "monthly",
        label = "Last 30 Days",
        eyebrow = "CADENCE · MONTHLY RECAP",
        days = 30L
    )
}

@Keep
@Immutable
data class MonthlyListeningRecap(
    val monthLabel: String,
    val totalListeningFormatted: String,
    val completedPlays: Int,
    val topArtist: String,
    val topGenre: String,
    val topMood: String,
    val hiFiPercentage: Int,
    val topTracks: List<String>,
    val topArtworkPath: String? = null,
    val topTrackTitle: String = "",
    val topTrackArtist: String = "",
    val period: RecapPeriod = RecapPeriod.MONTHLY,
    val totalListeningMs: Long = 0L
)

object ListeningRecapRenderer {

    const val CARD_WIDTH_PX = 1080
    const val CARD_HEIGHT_PX = 1350
    internal const val ARTWORK_CENTERPIECE_PX = 400
    internal const val ARTWORK_CORNER_RADIUS_PX = 52f
    const val WEEKLY_WINDOW_MS: Long = 7L * RecommendationCore.ONE_DAY_MS
    const val MONTHLY_WINDOW_MS: Long = 30L * RecommendationCore.ONE_DAY_MS

    private val intelligenceEngine = MusicIntelligenceEngine()

    /**
     * Delegates time-windowed Weekly/Monthly recap aggregation to [MusicIntelligenceEngine]
     * so analytics stay unified in one engine and this object stays focused on rendering.
     */
    fun buildPeriodRecap(
        period: RecapPeriod,
        playEvents: List<PlayEventRecord>,
        tracks: List<Track>,
        nowMs: Long = System.currentTimeMillis()
    ): MonthlyListeningRecap = intelligenceEngine.buildPeriodRecap(
        period = period,
        playEvents = playEvents,
        tracks = tracks,
        nowMs = nowMs
    )

    @Deprecated(
        message = "Use MusicIntelligenceEngine.buildPeriodRecap for real time-windowed play_events recaps.",
        replaceWith = ReplaceWith("buildPeriodRecap(RecapPeriod.MONTHLY, playEvents, topTracks, nowMs)")
    )
    fun buildRecap(
        insights: ListeningInsights,
        topTracks: List<Track> = emptyList(),
        nowMs: Long = System.currentTimeMillis()
    ): MonthlyListeningRecap {
        val monthFormat = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        val formattedTime = MusicIntelligenceEngine.formatRecapDuration(insights.totalListeningMs)
        val ranked = topTracks.sortedByDescending { it.playCount }
        val rankedNames = ranked
            .take(3)
            .map { track ->
                val artist = track.artist.ifBlank { "Unknown Artist" }
                "${track.title} — $artist"
            }
        val topTrack = ranked.firstOrNull()
        val centerpieceArtwork = ranked
            .firstOrNull { !it.artworkPath.isNullOrBlank() }
            ?.artworkPath

        return MonthlyListeningRecap(
            monthLabel = monthFormat.format(Date(nowMs)),
            totalListeningFormatted = formattedTime,
            completedPlays = insights.completedPlaysTotal,
            topArtist = insights.topArtist.ifBlank { "Various" },
            topGenre = insights.topGenre.ifBlank { "Local library" },
            topMood = insights.topMood.ifBlank { "Balanced" },
            hiFiPercentage = insights.hiFiPercentage,
            topTracks = rankedNames,
            topArtworkPath = centerpieceArtwork,
            topTrackTitle = topTrack?.title?.trim().orEmpty(),
            topTrackArtist = topTrack?.artist?.trim().orEmpty(),
            period = RecapPeriod.MONTHLY,
            totalListeningMs = insights.totalListeningMs
        )
    }

    internal fun loadBricolageTypeface(context: Context): Typeface? = runCatching {
        ResourcesCompat.getFont(context, R.font.bricolage_grotesque)
    }.getOrNull()

    fun renderBitmap(
        recap: MonthlyListeningRecap,
        backgroundColor: Color = Color(0xFF19141C),
        cardColor: Color = Color(0xFF241D29),
        accentColor: Color = Color(0xFFE88DB1),
        secondaryAccent: Color = Color(0xFF8ECAE6),
        onSurfaceColor: Color = Color(0xFFF6F1F8),
        mutedTextColor: Color = Color(0xFFB9AEC1),
        topArtwork: Bitmap? = null,
        displayTypeface: Typeface? = null
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(CARD_WIDTH_PX, CARD_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val baseTypeface = displayTypeface ?: Typeface.DEFAULT
        val boldTypeface = Typeface.create(baseTypeface, Typeface.BOLD)
        val regularTypeface = Typeface.create(baseTypeface, Typeface.NORMAL)

        val bgArgb = backgroundColor.toArgb()
        val cardArgb = cardColor.toArgb()
        val accentArgb = accentColor.toArgb()
        val secondaryArgb = secondaryAccent.toArgb()
        val onSurfaceArgb = onSurfaceColor.toArgb()
        val mutedArgb = mutedTextColor.toArgb()

        // Atmospheric gradient backdrop
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f,
                CARD_WIDTH_PX.toFloat(), CARD_HEIGHT_PX.toFloat(),
                intArrayOf(
                    bgArgb,
                    blendColor(bgArgb, accentArgb, 0.22f),
                    blendColor(bgArgb, secondaryArgb, 0.16f)
                ),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, CARD_WIDTH_PX.toFloat(), CARD_HEIGHT_PX.toFloat(), bgPaint)

        // Centered ambient halo behind the top album art centerpiece (no expensive blur pass)
        val centerX = CARD_WIDTH_PX * 0.5f
        val artSize = ARTWORK_CENTERPIECE_PX.toFloat()
        val artLeft = centerX - artSize * 0.5f
        val artTop = 248f
        val artCenterY = artTop + artSize * 0.5f
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                centerX,
                artCenterY,
                390f,
                intArrayOf(
                    accentColor.copy(alpha = 0.34f).toArgb(),
                    accentColor.copy(alpha = 0.10f).toArgb(),
                    Color.Transparent.toArgb()
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(centerX, artCenterY, 390f, haloPaint)

        // Header (centered Bricolage Grotesque editorial lockup)
        val eyebrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentArgb
            textSize = 26f
            letterSpacing = 0.14f
            textAlign = Paint.Align.CENTER
            typeface = boldTypeface
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceArgb
            textSize = 68f
            textAlign = Paint.Align.CENTER
            typeface = boldTypeface
        }
        canvas.drawText(recap.period.eyebrow, centerX, 108f, eyebrowPaint)
        canvas.drawText(
            fitTextToWidth(recap.monthLabel, titlePaint, 920f),
            centerX,
            188f,
            titlePaint
        )

        // Centerpiece rounded album art (or crafted missing-art fallback)
        val artRect = RectF(artLeft, artTop, artLeft + artSize, artTop + artSize)
        val shadowRect = RectF(artLeft + 4f, artTop + 18f, artLeft + artSize - 4f, artTop + artSize + 18f)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.Black.copy(alpha = 0.28f).toArgb()
        }
        canvas.drawRoundRect(shadowRect, ARTWORK_CORNER_RADIUS_PX, ARTWORK_CORNER_RADIUS_PX, shadowPaint)

        val validArt = topArtwork?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (validArt != null) {
            drawCenterCroppedRoundedBitmap(
                canvas = canvas,
                source = validArt,
                dest = artRect,
                radius = ARTWORK_CORNER_RADIUS_PX
            )
        } else {
            drawMissingArtworkPlaceholder(
                canvas = canvas,
                rect = artRect,
                radius = ARTWORK_CORNER_RADIUS_PX,
                cardColor = cardArgb,
                accentColor = accentArgb,
                secondaryAccent = secondaryArgb
            )
        }

        // Crisp hairline border around centerpiece cover
        val artBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = onSurfaceColor.copy(alpha = 0.16f).toArgb()
        }
        canvas.drawRoundRect(artRect, ARTWORK_CORNER_RADIUS_PX, ARTWORK_CORNER_RADIUS_PX, artBorderPaint)

        // Featured track caption directly beneath centerpiece (pixel-width fitted for long/non-Latin titles)
        val trackHeadline = recap.topTrackTitle.ifBlank { recap.topArtist }
        val trackSubline = when {
            recap.topTrackTitle.isNotBlank() && recap.topTrackArtist.isNotBlank() -> recap.topTrackArtist
            recap.topTrackTitle.isNotBlank() -> recap.topArtist
            else -> "Your offline listening story"
        }
        val heroTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceArgb
            textSize = 44f
            textAlign = Paint.Align.CENTER
            typeface = boldTypeface
        }
        val heroArtistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedArgb
            textSize = 30f
            textAlign = Paint.Align.CENTER
            typeface = regularTypeface
        }
        canvas.drawText(
            fitTextToWidth(trackHeadline, heroTitlePaint, 900f),
            centerX,
            708f,
            heroTitlePaint
        )
        canvas.drawText(
            fitTextToWidth(trackSubline, heroArtistPaint, 860f),
            centerX,
            754f,
            heroArtistPaint
        )

        // 2x2 compact metric bento grid
        val metricFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardArgb }
        val metricBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = onSurfaceColor.copy(alpha = 0.08f).toArgb()
        }
        val metricLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedArgb
            textSize = 23f
            letterSpacing = 0.06f
            typeface = regularTypeface
        }
        val metricValuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceArgb
            textSize = 40f
            typeface = boldTypeface
        }

        val metrics = listOf(
            "LISTENING TIME" to recap.totalListeningFormatted,
            "COMPLETED PLAYS" to recap.completedPlays.toString(),
            "TOP ARTIST" to recap.topArtist,
            "HI-FI LIBRARY" to "${recap.hiFiPercentage}%"
        )

        val leftX = 80f
        val topY = 800f
        val cardW = 446f
        val cardH = 122f
        val gapX = 28f
        val gapY = 22f

        metrics.forEachIndexed { idx, (label, value) ->
            val col = idx % 2
            val row = idx / 2
            val x = leftX + col * (cardW + gapX)
            val y = topY + row * (cardH + gapY)
            val rect = RectF(x, y, x + cardW, y + cardH)
            canvas.drawRoundRect(rect, 30f, 30f, metricFill)
            canvas.drawRoundRect(rect, 30f, 30f, metricBorder)
            canvas.drawText(label, x + 30f, y + 44f, metricLabelPaint)
            canvas.drawText(
                fitTextToWidth(value, metricValuePaint, cardW - 60f),
                x + 30f,
                y + 94f,
                metricValuePaint
            )
        }

        // Mood & Genre highlight pill
        val moodRect = RectF(80f, 1090f, 1000f, 1164f)
        canvas.drawRoundRect(moodRect, 37f, 37f, metricFill)
        canvas.drawRoundRect(moodRect, 37f, 37f, metricBorder)
        val pillTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceArgb
            textSize = 29f
            textAlign = Paint.Align.CENTER
            typeface = boldTypeface
        }
        val vibeLine = "Top Vibe: ${recap.topMood}   ·   Genre: ${recap.topGenre}"
        canvas.drawText(
            fitTextToWidth(vibeLine, pillTextPaint, 856f),
            centerX,
            1137f,
            pillTextPaint
        )

        // Compact Top Tracks line (safe for long & non-Latin titles)
        if (recap.topTracks.isNotEmpty()) {
            val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentArgb
                textSize = 22f
                letterSpacing = 0.12f
                textAlign = Paint.Align.CENTER
                typeface = boldTypeface
            }
            val trackLinePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = mutedArgb
                textSize = 26f
                textAlign = Paint.Align.CENTER
                typeface = regularTypeface
            }
            canvas.drawText("ON REPEAT", centerX, 1210f, sectionPaint)
            val compactTracks = recap.topTracks.take(3).mapIndexed { index, raw ->
                "${index + 1}. $raw"
            }.joinToString("   ·   ")
            canvas.drawText(
                fitTextToWidth(compactTracks, trackLinePaint, 920f),
                centerX,
                1252f,
                trackLinePaint
            )
        }

        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedColorAlpha(mutedArgb, 0.78f)
            textSize = 24f
            textAlign = Paint.Align.CENTER
            typeface = regularTypeface
        }
        canvas.drawText("100% offline · Generated on device by Cadence", centerX, 1308f, footerPaint)
        return bitmap
    }

    /**
     * Saves the rendered recap PNG with zero broad storage permissions:
     * - API 29+: Scoped MediaStore insert into `Pictures/Cadence`
     * - API 24–28: App-specific external Pictures directory (`getExternalFilesDir`)
     *
     * Decodes artwork and loads bundled Bricolage Grotesque strictly on [Dispatchers.IO].
     * Explicitly rethrows [CancellationException].
     */
    suspend fun saveRecapPng(
        context: Context,
        recap: MonthlyListeningRecap,
        backgroundColor: Color = Color(0xFF19141C),
        cardColor: Color = Color(0xFF241D29),
        accentColor: Color = Color(0xFFE88DB1),
        secondaryAccent: Color = Color(0xFF8ECAE6),
        onSurfaceColor: Color = Color(0xFFF6F1F8),
        mutedTextColor: Color = Color(0xFFB9AEC1)
    ): Result<Uri> = withContext(Dispatchers.IO) {
        var decodedArtwork: Bitmap? = null
        var renderedBitmap: Bitmap? = null
        try {
            val typeface = loadBricolageTypeface(context)
            decodedArtwork = decodeRecapArtwork(context, recap.topArtworkPath, ARTWORK_CENTERPIECE_PX)
            val bitmap = renderBitmap(
                recap = recap,
                backgroundColor = backgroundColor,
                cardColor = cardColor,
                accentColor = accentColor,
                secondaryAccent = secondaryAccent,
                onSurfaceColor = onSurfaceColor,
                mutedTextColor = mutedTextColor,
                topArtwork = decodedArtwork,
                displayTypeface = typeface
            )
            renderedBitmap = bitmap

            val fileName = "cadence_recap_${System.currentTimeMillis()}.png"
            val savedUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Cadence")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Unable to create MediaStore entry")
                try {
                    val compressed = resolver.openOutputStream(uri)?.use { stream ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 95, stream)
                    } ?: error("Unable to open MediaStore output stream")
                    if (!compressed) error("Failed to encode recap PNG")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
                uri
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
                    "Cadence"
                )
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                try {
                    val compressed = FileOutputStream(file).use { stream ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 95, stream)
                    }
                    if (!compressed) error("Failed to encode recap PNG")
                } catch (t: Throwable) {
                    runCatching { file.delete() }
                    throw t
                }
                Uri.fromFile(file)
            }
            Result.success(savedUri)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            decodedArtwork?.recycle()
            renderedBitmap?.recycle()
        }
    }

    /**
     * Pixel-accurate single-line truncation safe for wide CJK, Indic/Bengali conjuncts,
     * Arabic RTL scripts, and multi-byte emoji (never splits UTF-16 surrogate pairs).
     */
    internal fun fitTextToWidth(text: String, paint: Paint, maxWidthPx: Float): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty() || maxWidthPx <= 0f) return ""
        val textPaint = if (paint is TextPaint) paint else TextPaint(paint)
        return TextUtils.ellipsize(clean, textPaint, maxWidthPx, TextUtils.TruncateAt.END).toString()
    }

    private fun decodeRecapArtwork(context: Context, artworkPath: String?, maxDimPx: Int): Bitmap? {
        if (artworkPath.isNullOrBlank()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (artworkPath.startsWith("content://") || artworkPath.startsWith("file://")) {
                val uri = Uri.parse(artworkPath)
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            } else {
                val file = File(artworkPath)
                if (!file.exists()) return null
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(file.absolutePath, opts)
            }
        }.getOrNull()
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        if (width <= 0 || height <= 0 || maxDim <= 0) return 1
        var sample = 1
        val largest = max(width, height)
        while (largest / (sample * 2) >= maxDim) {
            sample *= 2
        }
        return sample
    }

    private fun drawCenterCroppedRoundedBitmap(
        canvas: Canvas,
        source: Bitmap,
        dest: RectF,
        radius: Float
    ) {
        val safeSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            source.config == Bitmap.Config.HARDWARE
        ) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: return
        } else {
            source
        }
        try {
            val shader = BitmapShader(safeSource, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = max(dest.width() / safeSource.width, dest.height() / safeSource.height)
            val dx = dest.left + (dest.width() - safeSource.width * scale) * 0.5f
            val dy = dest.top + (dest.height() - safeSource.height * scale) * 0.5f
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate(dx, dy)
            }
            shader.setLocalMatrix(matrix)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.shader = shader
            }
            canvas.drawRoundRect(dest, radius, radius, paint)
        } finally {
            if (safeSource !== source) {
                safeSource.recycle()
            }
        }
    }

    private fun drawMissingArtworkPlaceholder(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        cardColor: Int,
        accentColor: Int,
        secondaryAccent: Int
    ) {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                rect.left, rect.top,
                rect.right, rect.bottom,
                intArrayOf(
                    blendColor(cardColor, accentColor, 0.34f),
                    blendColor(cardColor, secondaryAccent, 0.24f)
                ),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        // Subtle vinyl groove rings
        val cx = rect.centerX()
        val cy = rect.centerY()
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = (0x26 shl 24) or (accentColor and 0x00FFFFFF)
        }
        canvas.drawCircle(cx, cy, rect.width() * 0.34f, ringPaint)
        canvas.drawCircle(cx, cy, rect.width() * 0.24f, ringPaint)

        // Crisp stylized music note emblem centered in placeholder
        val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }
        val notePath = Path().apply {
            // Simple crisp eighth-note glyph centered around (cx, cy)
            val stemX = cx + 22f
            addCircle(cx - 18f, cy + 36f, 24f, Path.Direction.CW)
            addRect(stemX - 18f, cy - 64f, stemX, cy + 36f, Path.Direction.CW)
            addRect(stemX - 18f, cy - 64f, stemX + 42f, cy - 42f, Path.Direction.CW)
        }
        canvas.drawPath(notePath, notePaint)
    }

    private fun blendColor(base: Int, tint: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (((base ushr 16) and 0xFF) * inv + ((tint ushr 16) and 0xFF) * ratio).toInt().coerceIn(0, 255)
        val g = (((base ushr 8) and 0xFF) * inv + ((tint ushr 8) and 0xFF) * ratio).toInt().coerceIn(0, 255)
        val b = ((base and 0xFF) * inv + (tint and 0xFF) * ratio).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun mutedColorAlpha(argb: Int, alpha: Float): Int {
        val a = (alpha * 255f).toInt().coerceIn(0, 255)
        return (a shl 24) or (argb and 0x00FFFFFF)
    }
}
