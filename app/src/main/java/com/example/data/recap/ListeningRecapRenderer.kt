package com.example.data.recap

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.data.Track
import com.example.data.intelligence.ListeningInsights
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    val topTracks: List<String>
)

object ListeningRecapRenderer {

    const val CARD_WIDTH_PX = 1080
    const val CARD_HEIGHT_PX = 1350

    fun buildRecap(
        insights: ListeningInsights,
        topTracks: List<Track> = emptyList(),
        nowMs: Long = System.currentTimeMillis()
    ): MonthlyListeningRecap {
        val monthFormat = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        val totalMinutes = (insights.totalListeningMs / 60_000L).coerceAtLeast(0L)
        val formattedTime = when {
            totalMinutes >= 60L -> "${totalMinutes / 60L}h ${totalMinutes % 60L}m"
            totalMinutes > 0L -> "${totalMinutes}m"
            else -> "< 1m"
        }
        val rankedNames = topTracks
            .sortedByDescending { it.playCount }
            .take(3)
            .map { track ->
                val artist = track.artist.ifBlank { "Unknown Artist" }
                "${track.title} — $artist"
            }

        return MonthlyListeningRecap(
            monthLabel = monthFormat.format(Date(nowMs)),
            totalListeningFormatted = formattedTime,
            completedPlays = insights.completedPlaysTotal,
            topArtist = insights.topArtist.ifBlank { "Various" },
            topGenre = insights.topGenre.ifBlank { "Local library" },
            topMood = insights.topMood.ifBlank { "Balanced" },
            hiFiPercentage = insights.hiFiPercentage,
            topTracks = rankedNames
        )
    }

    fun renderBitmap(
        recap: MonthlyListeningRecap,
        backgroundColor: Color = Color(0xFF19141C),
        cardColor: Color = Color(0xFF241D29),
        accentColor: Color = Color(0xFFE88DB1),
        secondaryAccent: Color = Color(0xFF8ECAE6),
        onSurfaceColor: Color = Color(0xFFF6F1F8),
        mutedTextColor: Color = Color(0xFFB9AEC1)
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(CARD_WIDTH_PX, CARD_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Atmospheric gradient backdrop
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f,
                CARD_WIDTH_PX.toFloat(), CARD_HEIGHT_PX.toFloat(),
                intArrayOf(
                    backgroundColor.toArgb(),
                    blendColor(backgroundColor.toArgb(), accentColor.toArgb(), 0.20f),
                    blendColor(backgroundColor.toArgb(), secondaryAccent.toArgb(), 0.16f)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, CARD_WIDTH_PX.toFloat(), CARD_HEIGHT_PX.toFloat(), bgPaint)

        // Accent halo orb
        val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor.copy(alpha = 0.22f).toArgb()
        }
        canvas.drawCircle(860f, 220f, 260f, orbPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceColor.toArgb()
            textSize = 72f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor.toArgb()
            textSize = 30f
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedTextColor.toArgb()
            textSize = 36f
            typeface = Typeface.DEFAULT
        }

        canvas.drawText("CADENCE · MONTHLY RECAP", 80f, 140f, eyebrowPaint)
        canvas.drawText(recap.monthLabel, 80f, 232f, titlePaint)
        canvas.drawText("Your offline listening story", 80f, 288f, subtitlePaint)

        // 2x2 metric bento cards
        val metricFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardColor.toArgb() }
        val metricLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedTextColor.toArgb()
            textSize = 28f
        }
        val metricValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceColor.toArgb()
            textSize = 46f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        val metrics = listOf(
            "LISTENING TIME" to recap.totalListeningFormatted,
            "COMPLETED PLAYS" to recap.completedPlays.toString(),
            "TOP ARTIST" to ellipsize(recap.topArtist, 15),
            "HI-FI LIBRARY" to "${recap.hiFiPercentage}%"
        )

        val leftX = 80f
        val topY = 360f
        val cardW = 440f
        val cardH = 200f
        val gap = 40f

        metrics.forEachIndexed { idx, (label, value) ->
            val col = idx % 2
            val row = idx / 2
            val x = leftX + col * (cardW + gap)
            val y = topY + row * (cardH + gap)
            val rect = RectF(x, y, x + cardW, y + cardH)
            canvas.drawRoundRect(rect, 36f, 36f, metricFill)
            canvas.drawText(label, x + 34f, y + 66f, metricLabelPaint)
            canvas.drawText(value, x + 34f, y + 142f, metricValuePaint)
        }

        // Mood & Genre highlight pill row
        val moodRect = RectF(80f, 845f, 1000f, 955f)
        canvas.drawRoundRect(moodRect, 36f, 36f, metricFill)
        val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceColor.toArgb()
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(
            "Top Vibe: ${ellipsize(recap.topMood, 18)}   ·   Genre: ${ellipsize(recap.topGenre, 18)}",
            116f, 912f, pillTextPaint
        )

        // Top Tracks section
        if (recap.topTracks.isNotEmpty()) {
            canvas.drawText("ON REPEAT", 80f, 1030f, eyebrowPaint)
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = onSurfaceColor.toArgb()
                textSize = 34f
            }
            recap.topTracks.take(3).forEachIndexed { idx, line ->
                canvas.drawText("${idx + 1}. ${ellipsize(line, 40)}", 80f, 1094f + idx * 58f, trackPaint)
            }
        }

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedTextColor.toArgb()
            textSize = 26f
        }
        canvas.drawText("100% offline · Generated on device by Cadence", 80f, 1280f, footerPaint)
        return bitmap
    }

    /**
     * Saves the rendered recap PNG with zero broad storage permissions:
     * - API 29+: Scoped MediaStore insert into `Pictures/Cadence`
     * - API 24–28: App-specific external Pictures directory (`getExternalFilesDir`)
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
        runCatching {
            val bitmap = renderBitmap(
                recap = recap,
                backgroundColor = backgroundColor,
                cardColor = cardColor,
                accentColor = accentColor,
                secondaryAccent = secondaryAccent,
                onSurfaceColor = onSurfaceColor,
                mutedTextColor = mutedTextColor
            )
            val fileName = "cadence_recap_${System.currentTimeMillis()}.png"
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Cadence")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: error("Unable to create MediaStore entry")
                    resolver.openOutputStream(uri)?.use { stream ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 95, stream)
                    } ?: error("Unable to open MediaStore output stream")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    uri
                } else {
                    val dir = File(
                        context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
                        "Cadence"
                    )
                    if (!dir.exists()) dir.mkdirs()
                    val file = File(dir, fileName)
                    FileOutputStream(file).use { stream ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 95, stream)
                    }
                    Uri.fromFile(file)
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun ellipsize(text: String, maxChars: Int): String {
        val clean = text.trim()
        return if (clean.length <= maxChars) clean else clean.take(maxChars - 1).trimEnd() + "…"
    }

    private fun blendColor(base: Int, tint: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (((base ushr 16) and 0xFF) * inv + ((tint ushr 16) and 0xFF) * ratio).toInt().coerceIn(0, 255)
        val g = (((base ushr 8) and 0xFF) * inv + ((tint ushr 8) and 0xFF) * ratio).toInt().coerceIn(0, 255)
        val b = ((base and 0xFF) * inv + (tint and 0xFF) * ratio).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
