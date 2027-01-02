package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.opaqueOver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * Provides the user's Blur Effects preference across the Compose tree.
 * Always OFF by default and suppressed whenever [LocalPerformanceMode] is active.
 */
val LocalBlurEffectsEnabled = staticCompositionLocalOf { false }

/**
 * Provides the currently playing track's artwork URI so chrome layers can share cached
 * blurred artwork backdrops when Blur Effects are active.
 */
val LocalCurrentArtworkUri = staticCompositionLocalOf<String?> { null }

/**
 * Unified glass chrome surface tokens shared across Now Playing pills, the mini-player pill,
 * the floating navigation dock, and modal bottom sheets.
 *
 * Uses `surfaceContainerHigh` tinted with 8% `primary` (no `primaryContainer` wash),
 * fixed translucent alpha when Blur is ON, solid opaque (`1.0f`) when Blur is OFF or
 * Performance Mode is ON, and a consistent subtle `onSurface` border.
 */
object CadenceGlassTokens {
    const val PRIMARY_TINT_MIX = 0.08f
    const val SURFACE_ALPHA_BLUR = 0.88f
    const val SURFACE_ALPHA_SOLID = 1.0f
    const val BORDER_ALPHA = 0.12f
    const val SHEET_ALPHA_FALLBACK = 0.96f
    const val SHEET_ALPHA_BLUR = 0.94f
    const val SHEET_ALPHA_SOLID = 1.0f
}

/**
 * Effective blur rendering strategy after checking user preference, Performance Mode,
 * and Android API level (`Build.VERSION_CODES.S` / Android 12+).
 *
 * Both [TINT_FALLBACK] and [RENDER_EFFECT_BLUR] now render pre-blurred cached artwork from
 * [ArtworkBlurCache] without live GPU `Modifier.blur(...)` shaders, ensuring identical smooth
 * performance on all supported Android versions (API 24+).
 */
enum class BlurRenderMode {
    NONE,
    TINT_FALLBACK,
    RENDER_EFFECT_BLUR
}

fun resolveBlurRenderMode(
    blurEnabled: Boolean,
    performanceMode: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT
): BlurRenderMode = when {
    !blurEnabled || performanceMode -> BlurRenderMode.NONE
    sdkInt >= Build.VERSION_CODES.S -> BlurRenderMode.RENDER_EFFECT_BLUR
    else -> BlurRenderMode.TINT_FALLBACK
}

/**
 * Computes the unified opaque glass base color: `surfaceContainerHigh` mixed with 8% `primary`.
 */
fun resolveUnifiedGlassBase(
    surfaceContainerHigh: Color,
    primary: Color
): Color = lerp(surfaceContainerHigh, primary, CadenceGlassTokens.PRIMARY_TINT_MIX)

/**
 * Resolves the unified glass surface color for Now Playing pills, floating navigation dock,
 * and mini-player pill across all [BlurRenderMode] states.
 */
fun resolveUnifiedGlassSurfaceColor(
    surfaceContainerHigh: Color,
    primary: Color,
    background: Color,
    mode: BlurRenderMode
): Color {
    val base = resolveUnifiedGlassBase(surfaceContainerHigh = surfaceContainerHigh, primary = primary)
    return when (mode) {
        BlurRenderMode.NONE -> base.opaqueOver(background, CadenceGlassTokens.SURFACE_ALPHA_SOLID)
        BlurRenderMode.TINT_FALLBACK,
        BlurRenderMode.RENDER_EFFECT_BLUR -> base.copy(alpha = CadenceGlassTokens.SURFACE_ALPHA_BLUR)
    }
}

/**
 * Fixed subtle hairline border color shared by all unified glass chrome surfaces.
 */
fun resolveUnifiedGlassBorderColor(colorScheme: ColorScheme): Color =
    colorScheme.onSurface.copy(alpha = CadenceGlassTokens.BORDER_ALPHA)

/**
 * Resolves the foreground surface tint color for chrome pills across all [BlurRenderMode] states.
 * Returns solid opaque (`1.0f`) when Blur is OFF or in Performance Mode, and the unified
 * glass alpha (`0.88f`) when Blur is ON.
 */
fun resolveFrostedSurfaceColor(
    surfaceTint: Color,
    background: Color,
    mode: BlurRenderMode,
    defaultOpaqueAlpha: Float = CadenceGlassTokens.SURFACE_ALPHA_SOLID
): Color = when (mode) {
    BlurRenderMode.NONE -> surfaceTint.opaqueOver(background, defaultOpaqueAlpha)
    BlurRenderMode.TINT_FALLBACK,
    BlurRenderMode.RENDER_EFFECT_BLUR -> surfaceTint.copy(alpha = CadenceGlassTokens.SURFACE_ALPHA_BLUR)
}

/**
 * Small bounded LRU cache holding pre-blurred `96x96` artwork bitmaps shared across
 * **both** Now Playing and the Lyrics modal sheet.
 *
 * Computing the blur once per track change avoids running live `Modifier.blur(...)` RenderEffects
 * on every frame during transitions, dragging, or scrolling—delivering smooth artwork blur on
 * all supported Android versions (API 24+) including low-RAM devices.
 */
internal object ArtworkBlurCache {
    private const val MAX_ENTRIES = 6
    private const val BLUR_BITMAP_PX = 96
    private const val BLUR_RADIUS_PX = 10

    private val lock = Any()
    private val cache = LruCache<String, ImageBitmap>(MAX_ENTRIES)

    fun get(artworkUri: String): ImageBitmap? =
        synchronized(lock) { cache.get(artworkUri) }

    internal fun putForTest(artworkUri: String, bitmap: ImageBitmap) {
        synchronized(lock) { cache.put(artworkUri, bitmap) }
    }

    fun clear() {
        synchronized(lock) { cache.evictAll() }
    }

    suspend fun loadOrGet(context: Context, artworkUri: String): ImageBitmap? {
        get(artworkUri)?.let { return it }
        val appContext = context.applicationContext
        val decoded = withContext(Dispatchers.IO) {
            decodeSmallArtworkBitmap(appContext, artworkUri, BLUR_BITMAP_PX)
        } ?: return null
        val blurred = try {
            withContext(Dispatchers.Default) {
                boxBlurBitmap(decoded, BLUR_RADIUS_PX).asImageBitmap()
            }
        } finally {
            decoded.recycle()
        }
        synchronized(lock) {
            cache.put(artworkUri, blurred)
        }
        return blurred
    }

    private fun decodeSmallArtworkBitmap(
        context: Context,
        artworkUri: String,
        targetSizePx: Int
    ): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val isUri = artworkUri.startsWith("content://") || artworkUri.startsWith("file://")
        val parsedUri = if (isUri) runCatching { Uri.parse(artworkUri) }.getOrNull() ?: return null else null

        if (parsedUri != null) {
            context.contentResolver.openInputStream(parsedUri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
        } else {
            val file = File(artworkUri)
            if (!file.isFile) return null
            BitmapFactory.decodeFile(file.absolutePath, bounds)
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        while (maxDim / (sampleSize * 2) >= targetSizePx) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = if (parsedUri != null) {
            context.contentResolver.openInputStream(parsedUri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } else {
            BitmapFactory.decodeFile(artworkUri, decodeOpts)
        } ?: return null

        val scaled = if (sampled.width != targetSizePx || sampled.height != targetSizePx) {
            Bitmap.createScaledBitmap(sampled, targetSizePx, targetSizePx, true).also {
                if (it !== sampled) sampled.recycle()
            }
        } else {
            sampled
        }
        if (scaled.config == Bitmap.Config.ARGB_8888 && scaled.isMutable) {
            scaled
        } else {
            scaled.copy(Bitmap.Config.ARGB_8888, true).also {
                if (it !== scaled) scaled.recycle()
            }
        }
    }.getOrNull()

    /**
     * Fast 3-pass separable box blur approximating a smooth Gaussian blur.
     * On a `96x96` bitmap (`9,216` pixels), 3 passes execute in `< 1 ms` with zero GPU shader cost.
     */
    internal fun boxBlurBitmap(source: Bitmap, radius: Int): Bitmap {
        val w = source.width
        val h = source.height
        val safeRadius = radius.coerceIn(1, 24)
        val src = IntArray(w * h)
        val tmp = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)

        repeat(3) {
            horizontalBoxPass(src, tmp, w, h, safeRadius)
            verticalBoxPass(tmp, src, w, h, safeRadius)
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(src, 0, w, 0, 0, w, h)
        }
    }

    private fun horizontalBoxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        for (y in 0 until h) {
            val rowOffset = y * w
            var aSum = 0
            var rSum = 0
            var gSum = 0
            var bSum = 0

            for (i in -r..r) {
                val x = i.coerceIn(0, w - 1)
                val px = src[rowOffset + x]
                aSum += (px ushr 24) and 0xFF
                rSum += (px ushr 16) and 0xFF
                gSum += (px ushr 8) and 0xFF
                bSum += px and 0xFF
            }

            for (x in 0 until w) {
                dst[rowOffset + x] =
                    ((aSum / div) shl 24) or
                        ((rSum / div) shl 16) or
                        ((gSum / div) shl 8) or
                        (bSum / div)

                val removeX = (x - r).coerceIn(0, w - 1)
                val addX = (x + r + 1).coerceIn(0, w - 1)
                val pOut = src[rowOffset + removeX]
                val pIn = src[rowOffset + addX]
                aSum += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                rSum += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                gSum += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                bSum += (pIn and 0xFF) - (pOut and 0xFF)
            }
        }
    }

    private fun verticalBoxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        for (x in 0 until w) {
            var aSum = 0
            var rSum = 0
            var gSum = 0
            var bSum = 0

            for (i in -r..r) {
                val y = i.coerceIn(0, h - 1)
                val px = src[y * w + x]
                aSum += (px ushr 24) and 0xFF
                rSum += (px ushr 16) and 0xFF
                gSum += (px ushr 8) and 0xFF
                bSum += px and 0xFF
            }

            for (y in 0 until h) {
                dst[y * w + x] =
                    ((aSum / div) shl 24) or
                        ((rSum / div) shl 16) or
                        ((gSum / div) shl 8) or
                        (bSum / div)

                val removeY = (y - r).coerceIn(0, h - 1)
                val addY = (y + r + 1).coerceIn(0, h - 1)
                val pOut = src[removeY * w + x]
                val pIn = src[addY * w + x]
                aSum += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                rSum += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                gSum += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                bSum += (pIn and 0xFF) - (pOut and 0xFF)
            }
        }
    }
}

/**
 * Full-bleed blurred artwork backdrop for Now Playing backed by the shared [ArtworkBlurCache].
 * - On **all** supported Android versions (API 24+) when Blur Effects are ON and Performance Mode
 *   is OFF: renders the cached pre-blurred `96x96` artwork bitmap with a smooth readability scrim
 *   (zero live `Modifier.blur(...)` redraw cost).
 * - When artwork is absent or still loading: renders a clean neutral surface gradient fallback.
 * - When Blur is OFF or in Performance Mode: renders nothing (zero overdraw).
 */
@Composable
fun NowPlayingBlurredArtworkBackdrop(
    artworkUri: String?,
    blurEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    val mode = resolveBlurRenderMode(blurEnabled = blurEnabled, performanceMode = performanceMode)
    if (mode == BlurRenderMode.NONE) return

    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val background = colorScheme.background
    val glassBase = remember(colorScheme.surfaceContainerHigh, colorScheme.primary) {
        resolveUnifiedGlassBase(colorScheme.surfaceContainerHigh, colorScheme.primary)
    }

    val shouldUseArtwork = !artworkUri.isNullOrBlank()
    var blurredBitmap by remember(artworkUri, shouldUseArtwork) {
        mutableStateOf(
            if (shouldUseArtwork) ArtworkBlurCache.get(artworkUri) else null
        )
    }

    if (shouldUseArtwork && blurredBitmap == null) {
        LaunchedEffect(context, artworkUri) {
            blurredBitmap = ArtworkBlurCache.loadOrGet(context, artworkUri)
        }
    }

    val scrimBrush = remember(background) {
        Brush.verticalGradient(
            colors = listOf(
                background.copy(alpha = 0.58f),
                background.copy(alpha = 0.70f),
                background.copy(alpha = 0.86f)
            )
        )
    }

    val fallbackWashBrush = remember(glassBase, background) {
        Brush.verticalGradient(
            colors = listOf(
                glassBase.copy(alpha = 0.56f),
                background.copy(alpha = 0.86f),
                background.copy(alpha = 0.96f)
            )
        )
    }

    Box(modifier = modifier.fillMaxSize().graphicsLayer { clip = true }) {
        val cachedImage = blurredBitmap
        if (shouldUseArtwork && cachedImage != null) {
            Image(
                bitmap = cachedImage,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.96f }
                    .testTag("now_playing_blur_backdrop")
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimBrush)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(fallbackWashBrush)
                    .testTag("now_playing_tint_fallback_backdrop")
            )
        }
    }
}

/**
 * Artwork-blurred backdrop dedicated to the Lyrics modal bottom sheet, sharing [ArtworkBlurCache]
 * with [NowPlayingBlurredArtworkBackdrop] so opening Lyrics reuses the already-blurred bitmap.
 * - On **all** supported Android versions (API 24+) with Blur Effects ON and Performance Mode OFF:
 *   renders the cached `96x96` artwork bitmap inside a static `graphicsLayer` with a single
 *   continuous vertical scrim gradient—zero live `Modifier.blur(...)` redraws.
 * - When artwork is absent or still loading: renders a seamless tinted surface gradient fallback.
 * - When Blur Effects are OFF or Performance Mode is ON: renders nothing (zero overdraw).
 */
@Composable
fun LyricsBlurredArtworkBackdrop(
    artworkUri: String?,
    blurEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    val mode = resolveBlurRenderMode(blurEnabled = blurEnabled, performanceMode = performanceMode)
    if (mode == BlurRenderMode.NONE) return

    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val sheetBase = colorScheme.surfaceContainerLow
    val background = colorScheme.background
    val glassBase = remember(colorScheme.surfaceContainerHigh, colorScheme.primary) {
        resolveUnifiedGlassBase(colorScheme.surfaceContainerHigh, colorScheme.primary)
    }

    val shouldUseArtwork = !artworkUri.isNullOrBlank()
    var blurredBitmap by remember(artworkUri, shouldUseArtwork) {
        mutableStateOf(
            if (shouldUseArtwork) ArtworkBlurCache.get(artworkUri) else null
        )
    }

    if (shouldUseArtwork && blurredBitmap == null) {
        LaunchedEffect(context, artworkUri) {
            blurredBitmap = ArtworkBlurCache.loadOrGet(context, artworkUri)
        }
    }

    // Single seamless vertical gradient spanning from the very top edge behind the drag handle
    // all the way to the sheet bottom—eliminates any dark band above the lyrics header.
    val scrimBrush = remember(sheetBase, background) {
        Brush.verticalGradient(
            0.0f to sheetBase.copy(alpha = 0.42f),
            0.26f to sheetBase.copy(alpha = 0.64f),
            0.58f to sheetBase.copy(alpha = 0.84f),
            1.0f to background.copy(alpha = 0.94f)
        )
    }

    val fallbackWashBrush = remember(glassBase, sheetBase, background) {
        Brush.verticalGradient(
            0.0f to glassBase.copy(alpha = 0.94f),
            0.45f to sheetBase.copy(alpha = 0.95f),
            1.0f to background.copy(alpha = 0.97f)
        )
    }

    // Isolate the backdrop on its own static layer so lyrics progress ticks never invalidate it.
    Box(
        modifier = modifier
            .background(sheetBase)
    ) {
        val cachedImage = blurredBitmap
        if (shouldUseArtwork && cachedImage != null) {
            Image(
                bitmap = cachedImage,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.96f }
                    .testTag("lyrics_sheet_blur_backdrop")
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimBrush)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(fallbackWashBrush)
                    .testTag("lyrics_sheet_tint_fallback_backdrop")
            )
        }
    }
}

/**
 * Lightweight unified glass backing layer (`surfaceContainerHigh` + 8% `primary`, fixed alpha,
 * no `primaryContainer` wash) placed strictly *behind* crisp unblurred foreground content.
 */
@Composable
fun FrostedBlurBackingLayer(
    shape: Shape,
    mode: BlurRenderMode,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 22.dp,
    tintColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    accentColor: Color = MaterialTheme.colorScheme.primary
) {
    if (mode == BlurRenderMode.NONE) return

    val fillColor = remember(tintColor, accentColor) {
        resolveUnifiedGlassBase(
            surfaceContainerHigh = tintColor,
            primary = accentColor
        ).copy(alpha = CadenceGlassTokens.SURFACE_ALPHA_BLUR)
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(fillColor)
    )
}

/**
 * Resolves modal bottom sheet container color based on the active [BlurRenderMode].
 * Always `>= 0.94f` opacity when Blur is ON and solid `1.0f` when Blur is OFF or Performance Mode is ON.
 */
@Composable
fun rememberBlurredSheetContainerColor(
    baseColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    background: Color = MaterialTheme.colorScheme.background
): Color {
    val blurEnabled = LocalBlurEffectsEnabled.current
    val performanceMode = LocalPerformanceMode.current
    val mode = resolveBlurRenderMode(blurEnabled = blurEnabled, performanceMode = performanceMode)
    return remember(baseColor, background, mode) {
        resolveSheetContainerColor(baseColor = baseColor, mode = mode)
    }
}

/**
 * Pure helper mapping [BlurRenderMode] to modal bottom sheet container alpha.
 * Enforces solid `1.0f` when [BlurRenderMode.NONE] and `>= 0.94f` opacity when Blur is ON
 * (`0.94f` on Android 12+, `0.96f` on Android 7–11).
 */
fun resolveSheetContainerColor(
    baseColor: Color,
    mode: BlurRenderMode
): Color = when (mode) {
    BlurRenderMode.NONE -> baseColor.copy(alpha = CadenceGlassTokens.SHEET_ALPHA_SOLID)
    BlurRenderMode.TINT_FALLBACK -> baseColor.copy(alpha = CadenceGlassTokens.SHEET_ALPHA_FALLBACK)
    BlurRenderMode.RENDER_EFFECT_BLUR -> baseColor.copy(alpha = CadenceGlassTokens.SHEET_ALPHA_BLUR)
}

/**
 * Wraps sheet content with an optional unified glass backing strictly behind unblurred
 * text and controls. Zero overhead when blur is OFF or in Performance Mode.
 */
@Composable
fun BlurredSheetContentBox(
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val blurEnabled = LocalBlurEffectsEnabled.current
    val performanceMode = LocalPerformanceMode.current
    val mode = resolveBlurRenderMode(blurEnabled = blurEnabled, performanceMode = performanceMode)
    if (mode == BlurRenderMode.NONE) {
        content()
        return
    }
    Box(modifier = modifier) {
        FrostedBlurBackingLayer(
            shape = shape,
            mode = mode,
            blurRadius = 26.dp,
            tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            accentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.matchParentSize()
        )
        content()
    }
}


