package com.example.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.util.LruCache
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Size as CoilSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private const val ARTWORK_SAMPLE_SIZE_PX = 32
private const val ARTWORK_COLOR_CACHE_CAPACITY = 32
private const val HUE_BUCKET_COUNT = 24
private const val MIN_TEXT_CONTRAST_RATIO = 4.5f
private const val MIN_SUBTLE_CONTRAST_RATIO = 3.0f

private val dominantColorCache = object : LruCache<String, Color>(ARTWORK_COLOR_CACHE_CAPACITY) {}

/**
 * Pure-Kotlin HSV dominant color extractor (zero external Palette dependency).
 * Scores opaque pixels by saturation and mid-range luminance so extreme blacks,
 * whites, and washed-out borders do not drown out the artwork's signature hue.
 */
internal fun extractDominantColor(argbPixels: IntArray): Color? {
    if (argbPixels.isEmpty()) return null

    val bucketWeights = FloatArray(HUE_BUCKET_COUNT)
    val bucketR = FloatArray(HUE_BUCKET_COUNT)
    val bucketG = FloatArray(HUE_BUCKET_COUNT)
    val bucketB = FloatArray(HUE_BUCKET_COUNT)

    var validPixels = 0
    var fallbackWeight = 0f
    var fallbackR = 0f
    var fallbackG = 0f
    var fallbackB = 0f

    val hsv = FloatArray(3)
    for (pixel in argbPixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 128) continue
        validPixels++

        val r = (pixel ushr 16) and 0xFF
        val g = (pixel ushr 8) and 0xFF
        val b = pixel and 0xFF
        rgbToHsv(r, g, b, hsv)
        val hue = hsv[0]
        val sat = hsv[1]
        val value = hsv[2]

        // Track weighted fallback for monochrome / minimalist covers
        val lumWeight = (1f - abs(value - 0.5f) * 1.4f).coerceAtLeast(0.15f)
        fallbackWeight += lumWeight
        fallbackR += r * lumWeight
        fallbackG += g * lumWeight
        fallbackB += b * lumWeight

        // Ignore near-gray, near-black, and near-white pixels for chromatic scoring
        if (sat < 0.16f || value < 0.14f || value > 0.96f) continue

        val bucket = ((hue / 360f) * HUE_BUCKET_COUNT).toInt().coerceIn(0, HUE_BUCKET_COUNT - 1)
        val chromaScore = (sat * 1.6f) + (1f - abs(value - 0.58f) * 1.3f).coerceAtLeast(0.1f)
        bucketWeights[bucket] += chromaScore
        bucketR[bucket] += r * chromaScore
        bucketG[bucket] += g * chromaScore
        bucketB[bucket] += b * chromaScore
    }

    if (validPixels == 0) return null

    var bestBucket = -1
    var bestWeight = 0f
    for (i in 0 until HUE_BUCKET_COUNT) {
        if (bucketWeights[i] > bestWeight) {
            bestWeight = bucketWeights[i]
            bestBucket = i
        }
    }

    if (bestBucket >= 0 && bestWeight > 0f) {
        val avgR = (bucketR[bestBucket] / bestWeight).toInt().coerceIn(0, 255)
        val avgG = (bucketG[bestBucket] / bestWeight).toInt().coerceIn(0, 255)
        val avgB = (bucketB[bestBucket] / bestWeight).toInt().coerceIn(0, 255)
        return Color(red = avgR / 255f, green = avgG / 255f, blue = avgB / 255f, alpha = 1f)
    }

    if (fallbackWeight <= 0f) return null
    val avgR = (fallbackR / fallbackWeight).toInt().coerceIn(0, 255)
    val avgG = (fallbackG / fallbackWeight).toInt().coerceIn(0, 255)
    val avgB = (fallbackB / fallbackWeight).toInt().coerceIn(0, 255)
    return Color(red = avgR / 255f, green = avgG / 255f, blue = avgB / 255f, alpha = 1f)
}

/**
 * WCAG 2.1 contrast ratio between two opaque colors (range `1f..21f`).
 */
internal fun contrastRatio(foreground: Color, background: Color): Float {
    val l1 = relativeLuminance(foreground)
    val l2 = relativeLuminance(background)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/**
 * Guarantees [preferred] meets [minRatio] against [background] by adjusting lightness
 * or falling back to crisp light/dark ink while preserving hue.
 */
internal fun ensureReadableContrast(
    preferred: Color,
    background: Color,
    minRatio: Float = MIN_TEXT_CONTRAST_RATIO,
    lightFallback: Color = Color(0xFFF7F4F8),
    darkFallback: Color = Color(0xFF151218)
): Color {
    if (contrastRatio(preferred, background) >= minRatio) return preferred

    val targetLight = relativeLuminance(background) < 0.42f
    val hsl = FloatArray(3)
    colorToHsl(preferred, hsl)

    val startL = hsl[2]
    val endL = if (targetLight) 0.98f else 0.06f
    for (step in 1..14) {
        val fraction = step / 14f
        val candidateL = (startL + (endL - startL) * fraction).coerceIn(0.02f, 0.99f)
        val candidate = hslToColor(hsl[0], (hsl[1] * (1f - fraction * 0.35f)).coerceIn(0f, 1f), candidateL)
        if (contrastRatio(candidate, background) >= minRatio) {
            return candidate
        }
    }

    val lightRatio = contrastRatio(lightFallback, background)
    val darkRatio = contrastRatio(darkFallback, background)
    return if (lightRatio >= darkRatio) lightFallback else darkFallback
}

/**
 * Derives a complete Material 3 Expressive [ColorScheme] from an artwork [seedColor]
 * with guaranteed readable contrast in both light and dark modes.
 */
fun buildArtworkColorScheme(
    seedColor: Color,
    darkTheme: Boolean,
    fallbackScheme: ColorScheme
): ColorScheme {
    val hsl = FloatArray(3)
    colorToHsl(seedColor, hsl)
    val baseHue = hsl[0]
    val baseSat = hsl[1].coerceIn(0.18f, 0.72f)
    val secondaryHue = (baseHue + 28f) % 360f
    val tertiaryHue = (baseHue + 300f) % 360f

    return if (darkTheme) {
        val background = hslToColor(baseHue, (baseSat * 0.24f).coerceAtMost(0.18f), 0.07f)
        val surface = background
        val surfaceLowest = hslToColor(baseHue, (baseSat * 0.20f).coerceAtMost(0.15f), 0.05f)
        val surfaceLow = hslToColor(baseHue, (baseSat * 0.22f).coerceAtMost(0.16f), 0.10f)
        val surfaceContainer = hslToColor(baseHue, (baseSat * 0.23f).coerceAtMost(0.18f), 0.13f)
        val surfaceHigh = hslToColor(baseHue, (baseSat * 0.24f).coerceAtMost(0.20f), 0.17f)
        val surfaceHighest = hslToColor(baseHue, (baseSat * 0.24f).coerceAtMost(0.21f), 0.22f)
        val surfaceVariant = hslToColor(baseHue, (baseSat * 0.22f).coerceAtMost(0.18f), 0.24f)

        val primary = ensureReadableContrast(
            preferred = hslToColor(baseHue, (baseSat * 0.92f).coerceIn(0.45f, 0.85f), 0.76f),
            background = background,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onPrimary = ensureReadableContrast(
            preferred = hslToColor(baseHue, (baseSat * 0.70f).coerceAtMost(0.65f), 0.12f),
            background = primary,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val primaryContainer = hslToColor(baseHue, (baseSat * 0.58f).coerceIn(0.28f, 0.58f), 0.27f)
        val onPrimaryContainer = ensureReadableContrast(
            preferred = hslToColor(baseHue, (baseSat * 0.70f).coerceAtMost(0.75f), 0.91f),
            background = primaryContainer,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )

        val secondary = ensureReadableContrast(
            preferred = hslToColor(secondaryHue, (baseSat * 0.45f).coerceIn(0.18f, 0.46f), 0.78f),
            background = background,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onSecondary = ensureReadableContrast(
            preferred = hslToColor(secondaryHue, 0.35f, 0.16f),
            background = secondary,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val secondaryContainer = hslToColor(secondaryHue, (baseSat * 0.36f).coerceIn(0.16f, 0.36f), 0.25f)
        val onSecondaryContainer = ensureReadableContrast(
            preferred = hslToColor(secondaryHue, 0.42f, 0.90f),
            background = secondaryContainer,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )

        val tertiary = ensureReadableContrast(
            preferred = hslToColor(tertiaryHue, (baseSat * 0.58f).coerceIn(0.24f, 0.56f), 0.78f),
            background = background,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onTertiary = ensureReadableContrast(
            preferred = hslToColor(tertiaryHue, 0.45f, 0.15f),
            background = tertiary,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val tertiaryContainer = hslToColor(tertiaryHue, (baseSat * 0.44f).coerceIn(0.20f, 0.45f), 0.27f)
        val onTertiaryContainer = ensureReadableContrast(
            preferred = hslToColor(tertiaryHue, 0.55f, 0.91f),
            background = tertiaryContainer,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )

        val onBackground = ensureReadableContrast(
            preferred = hslToColor(baseHue, 0.12f, 0.92f),
            background = background,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onSurface = ensureReadableContrast(
            preferred = hslToColor(baseHue, 0.12f, 0.92f),
            background = surfaceLow,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onSurfaceVariant = ensureReadableContrast(
            preferred = hslToColor(baseHue, 0.14f, 0.78f),
            background = surfaceContainer,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val outline = ensureReadableContrast(
            preferred = hslToColor(baseHue, 0.16f, 0.56f),
            background = surfaceContainer,
            minRatio = MIN_SUBTLE_CONTRAST_RATIO
        )
        val outlineVariant = hslToColor(baseHue, 0.16f, 0.28f)

        fallbackScheme.copy(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = background,
            onBackground = onBackground,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            outline = outline,
            outlineVariant = outlineVariant,
            surfaceContainerLowest = surfaceLowest,
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest
        )
    } else {
        val background = hslToColor(baseHue, (baseSat * 0.22f).coerceAtMost(0.18f), 0.97f)
        val surface = background
        val surfaceLowest = Color.White
        val surfaceLow = hslToColor(baseHue, (baseSat * 0.20f).coerceAtMost(0.16f), 0.95f)
        val surfaceContainer = hslToColor(baseHue, (baseSat * 0.22f).coerceAtMost(0.18f), 0.92f)
        val surfaceHigh = hslToColor(baseHue, (baseSat * 0.24f).coerceAtMost(0.20f), 0.89f)
        val surfaceHighest = hslToColor(baseHue, (baseSat * 0.24f).coerceAtMost(0.22f), 0.86f)
        val surfaceVariant = hslToColor(baseHue, (baseSat * 0.22f).coerceAtMost(0.18f), 0.88f)

        val primary = ensureReadableContrast(
            preferred = hslToColor(baseHue, (baseSat * 0.95f).coerceIn(0.45f, 0.85f), 0.36f),
            background = background,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onPrimary = ensureReadableContrast(
            preferred = Color.White,
            background = primary,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val primaryContainer = hslToColor(baseHue, (baseSat * 0.65f).coerceIn(0.32f, 0.72f), 0.88f)
        val onPrimaryContainer = ensureReadableContrast(
            preferred = hslToColor(baseHue, (baseSat * 0.82f).coerceAtMost(0.80f), 0.16f),
            background = primaryContainer,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )

        val secondary = ensureReadableContrast(
            preferred = hslToColor(secondaryHue, (baseSat * 0.48f).coerceIn(0.20f, 0.50f), 0.38f),
            background = background,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onSecondary = ensureReadableContrast(
            preferred = Color.White,
            background = secondary,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val secondaryContainer = hslToColor(secondaryHue, (baseSat * 0.42f).coerceIn(0.18f, 0.45f), 0.89f)
        val onSecondaryContainer = ensureReadableContrast(
            preferred = hslToColor(secondaryHue, 0.50f, 0.18f),
            background = secondaryContainer,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )

        val tertiary = ensureReadableContrast(
            preferred = hslToColor(tertiaryHue, (baseSat * 0.58f).coerceIn(0.24f, 0.58f), 0.38f),
            background = background,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onTertiary = ensureReadableContrast(
            preferred = Color.White,
            background = tertiary,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val tertiaryContainer = hslToColor(tertiaryHue, (baseSat * 0.50f).coerceIn(0.22f, 0.50f), 0.89f)
        val onTertiaryContainer = ensureReadableContrast(
            preferred = hslToColor(tertiaryHue, 0.55f, 0.18f),
            background = tertiaryContainer,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )

        val onBackground = ensureReadableContrast(
            preferred = hslToColor(baseHue, 0.18f, 0.12f),
            background = background,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onSurface = ensureReadableContrast(
            preferred = hslToColor(baseHue, 0.18f, 0.12f),
            background = surfaceLow,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val onSurfaceVariant = ensureReadableContrast(
            preferred = hslToColor(baseHue, 0.16f, 0.30f),
            background = surfaceContainer,
            minRatio = MIN_TEXT_CONTRAST_RATIO
        )
        val outline = ensureReadableContrast(
            preferred = hslToColor(baseHue, 0.16f, 0.44f),
            background = surfaceContainer,
            minRatio = MIN_SUBTLE_CONTRAST_RATIO
        )
        val outlineVariant = hslToColor(baseHue, 0.16f, 0.78f)

        fallbackScheme.copy(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = background,
            onBackground = onBackground,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            outline = outline,
            outlineVariant = outlineVariant,
            surfaceContainerLowest = surfaceLowest,
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest
        )
    }
}

/**
 * Remembers an artwork-derived [ColorScheme] for [artworkUri].
 * Returns [baseScheme] immediately when [enabled] is false, [artworkUri] is blank,
 * or bitmap extraction fails.
 */
@Composable
fun rememberArtworkColorScheme(
    artworkUri: String?,
    darkTheme: Boolean,
    enabled: Boolean,
    baseScheme: ColorScheme = MaterialTheme.colorScheme
): ColorScheme {
    val context = LocalContext.current
    var extractedSeed by remember(artworkUri, enabled) {
        mutableStateOf(
            if (enabled && !artworkUri.isNullOrBlank()) dominantColorCache.get(artworkUri) else null
        )
    }

    LaunchedEffect(artworkUri, enabled, context) {
        if (!enabled || artworkUri.isNullOrBlank()) {
            extractedSeed = null
            return@LaunchedEffect
        }
        val cached = dominantColorCache.get(artworkUri)
        if (cached != null) {
            extractedSeed = cached
            return@LaunchedEffect
        }
        val color = withContext(Dispatchers.IO) {
            extractDominantColorFromUri(context, artworkUri)
        }
        if (color != null) {
            dominantColorCache.put(artworkUri, color)
        }
        extractedSeed = color
    }

    val seed = extractedSeed
    return remember(enabled, seed, darkTheme, baseScheme) {
        if (enabled && seed != null) {
            buildArtworkColorScheme(
                seedColor = seed,
                darkTheme = darkTheme,
                fallbackScheme = baseScheme
            )
        } else {
            baseScheme
        }
    }
}

@Immutable
data class MiniPlayerArtworkColors(
    val containerTint: Color,
    val borderColor: Color,
    val progressColor: Color,
    val progressTrackColor: Color,
    val titleColor: Color,
    val subtitleColor: Color,
    val playButtonContainer: Color,
    val playButtonContent: Color,
    val accentWash: Color,
    val isTinted: Boolean
)

/**
 * Pure helper deriving subtle, high-contrast mini-player colors from an artwork [seedColor]
 * by reusing [buildArtworkColorScheme]. When [seedColor] is null, returns exact theme defaults.
 */
fun buildMiniPlayerArtworkColors(
    seedColor: Color?,
    darkTheme: Boolean,
    baseScheme: ColorScheme
): MiniPlayerArtworkColors {
    if (seedColor == null) {
        return MiniPlayerArtworkColors(
            containerTint = baseScheme.surfaceContainerHigh,
            borderColor = baseScheme.outlineVariant,
            progressColor = baseScheme.primary,
            progressTrackColor = baseScheme.onSurface.copy(alpha = 0.12f),
            titleColor = baseScheme.onSurface,
            subtitleColor = baseScheme.onSurfaceVariant,
            playButtonContainer = baseScheme.primary,
            playButtonContent = baseScheme.onPrimary,
            accentWash = baseScheme.primaryContainer,
            isTinted = false
        )
    }

    val derived = buildArtworkColorScheme(
        seedColor = seedColor,
        darkTheme = darkTheme,
        fallbackScheme = baseScheme
    )
    val tintFraction = if (darkTheme) 0.24f else 0.20f
    val containerTint = lerp(baseScheme.surfaceContainerHigh, derived.primaryContainer, tintFraction)
    val borderColor = lerp(baseScheme.outlineVariant, derived.outline, if (darkTheme) 0.34f else 0.28f)
    val titleColor = ensureReadableContrast(
        preferred = derived.onSurface,
        background = containerTint,
        minRatio = MIN_TEXT_CONTRAST_RATIO
    )
    val subtitleColor = ensureReadableContrast(
        preferred = derived.onSurfaceVariant,
        background = containerTint,
        minRatio = MIN_TEXT_CONTRAST_RATIO
    )
    val progressColor = ensureReadableContrast(
        preferred = derived.primary,
        background = containerTint,
        minRatio = MIN_SUBTLE_CONTRAST_RATIO
    )
    val playButtonContainer = derived.primary
    val playButtonContent = ensureReadableContrast(
        preferred = derived.onPrimary,
        background = playButtonContainer,
        minRatio = MIN_TEXT_CONTRAST_RATIO
    )
    return MiniPlayerArtworkColors(
        containerTint = containerTint,
        borderColor = borderColor,
        progressColor = progressColor,
        progressTrackColor = titleColor.copy(alpha = 0.14f),
        titleColor = titleColor,
        subtitleColor = subtitleColor,
        playButtonContainer = playButtonContainer,
        playButtonContent = playButtonContent,
        accentWash = derived.primaryContainer,
        isTinted = true
    )
}

/**
 * Remembers subtle artwork-derived mini-player colors without main-thread decoding.
 * Shares [dominantColorCache] with Now Playing and cancels stale requests on fast track skips.
 */
@Composable
fun rememberMiniPlayerArtworkColors(
    artworkUri: String?,
    darkTheme: Boolean,
    enabled: Boolean,
    baseScheme: ColorScheme = MaterialTheme.colorScheme
): MiniPlayerArtworkColors {
    val context = LocalContext.current
    var extractedSeed by remember(artworkUri, enabled) {
        mutableStateOf(
            if (enabled && !artworkUri.isNullOrBlank()) dominantColorCache.get(artworkUri) else null
        )
    }

    LaunchedEffect(artworkUri, enabled, context) {
        if (!enabled || artworkUri.isNullOrBlank()) {
            extractedSeed = null
            return@LaunchedEffect
        }
        val cached = dominantColorCache.get(artworkUri)
        if (cached != null) {
            extractedSeed = cached
            return@LaunchedEffect
        }
        val color = withContext(Dispatchers.IO) {
            extractDominantColorFromUri(context, artworkUri)
        }
        if (color != null) {
            dominantColorCache.put(artworkUri, color)
        }
        extractedSeed = color
    }

    val seed = if (enabled) extractedSeed else null
    return remember(seed, darkTheme, baseScheme) {
        buildMiniPlayerArtworkColors(
            seedColor = seed,
            darkTheme = darkTheme,
            baseScheme = baseScheme
        )
    }
}

private suspend fun extractDominantColorFromUri(
    context: Context,
    artworkPath: String
): Color? = try {
    val data: Any = if (artworkPath.startsWith("content://") || artworkPath.startsWith("file://")) {
        artworkPath
    } else {
        File(artworkPath)
    }
    val request = ImageRequest.Builder(context)
        .data(data)
        .size(CoilSize(ARTWORK_SAMPLE_SIZE_PX, ARTWORK_SAMPLE_SIZE_PX))
        .precision(Precision.INEXACT)
        .allowHardware(false)
        .allowRgb565(false)
        .memoryCacheKey("art_seed_${artworkPath}_$ARTWORK_SAMPLE_SIZE_PX")
        .build()

    val result = context.imageLoader.execute(request)
    if (result !is SuccessResult) return null
    val drawable = result.drawable as? BitmapDrawable ?: return null
    val bitmap = drawable.bitmap ?: return null
    val safeBitmap = if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        bitmap.config == Bitmap.Config.HARDWARE
    ) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false)
    } else {
        bitmap
    }
    val pixels = IntArray(safeBitmap.width * safeBitmap.height)
    safeBitmap.getPixels(pixels, 0, safeBitmap.width, 0, 0, safeBitmap.width, safeBitmap.height)
    if (safeBitmap !== bitmap) {
        safeBitmap.recycle()
    }
    extractDominantColor(pixels)
} catch (ce: CancellationException) {
    throw ce
} catch (_: Throwable) {
    null
}

private fun relativeLuminance(color: Color): Float {
    val r = linearizeChannel(color.red)
    val g = linearizeChannel(color.green)
    val b = linearizeChannel(color.blue)
    return 0.2126f * r + 0.7152f * g + 0.0722f * b
}

private fun linearizeChannel(channel: Float): Float =
    if (channel <= 0.03928f) channel / 12.92f else ((channel + 0.055f) / 1.055f).pow(2.4f)

private fun colorToHsl(color: Color, outHsl: FloatArray) {
    val r = color.red
    val g = color.green
    val b = color.blue
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val l = (maxC + minC) / 2f
    val s: Float
    val h: Float

    if (delta == 0f) {
        h = 0f
        s = 0f
    } else {
        s = if (l < 0.5f) delta / (maxC + minC) else delta / (2f - maxC - minC)
        h = when (maxC) {
            r -> ((g - b) / delta + (if (g < b) 6f else 0f)) * 60f
            g -> ((b - r) / delta + 2f) * 60f
            else -> ((r - g) / delta + 4f) * 60f
        }
    }
    outHsl[0] = (h + 360f) % 360f
    outHsl[1] = s.coerceIn(0f, 1f)
    outHsl[2] = l.coerceIn(0f, 1f)
}

private fun hslToColor(h: Float, s: Float, l: Float): Color {
    val c = (1f - abs(2f * l - 1f)) * s
    val hPrime = ((h % 360f) + 360f) % 360f / 60f
    val x = c * (1f - abs(hPrime % 2f - 1f))
    val m = l - c / 2f
    val (r1, g1, b1) = when {
        hPrime < 1f -> Triple(c, x, 0f)
        hPrime < 2f -> Triple(x, c, 0f)
        hPrime < 3f -> Triple(0f, c, x)
        hPrime < 4f -> Triple(0f, x, c)
        hPrime < 5f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f
    )
}

private fun rgbToHsv(r: Int, g: Int, b: Int, outHsv: FloatArray) {
    val rf = r / 255f
    val gf = g / 255f
    val bf = b / 255f
    val maxC = max(rf, max(gf, bf))
    val minC = min(rf, min(gf, bf))
    val delta = maxC - minC

    val h = if (delta == 0f) {
        0f
    } else when (maxC) {
        rf -> ((gf - bf) / delta + (if (gf < bf) 6f else 0f)) * 60f
        gf -> ((bf - rf) / delta + 2f) * 60f
        else -> ((rf - gf) / delta + 4f) * 60f
    }
    val s = if (maxC == 0f) 0f else delta / maxC
    outHsv[0] = (h + 360f) % 360f
    outHsv[1] = s.coerceIn(0f, 1f)
    outHsv[2] = maxC.coerceIn(0f, 1f)
}
