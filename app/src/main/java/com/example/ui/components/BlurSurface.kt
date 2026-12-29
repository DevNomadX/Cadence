package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.opaqueOver

/**
 * Provides the user's Blur Effects preference across the Compose tree.
 * Always OFF by default and suppressed whenever [LocalPerformanceMode] is active.
 */
val LocalBlurEffectsEnabled = staticCompositionLocalOf { false }

/**
 * Provides the currently playing track's artwork URI so chrome layers can tint their
 * frosted backdrop wash subtly when Blur Effects are active.
 */
val LocalCurrentArtworkUri = staticCompositionLocalOf<String?> { null }

/**
 * Effective blur rendering strategy after checking user preference, Performance Mode,
 * and Android API level (`Build.VERSION_CODES.S` / Android 12+).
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
 * Resolves the foreground surface tint color for mini-player pills, floating nav dock,
 * and modal bottom sheets across all three [BlurRenderMode] states.
 */
fun resolveFrostedSurfaceColor(
    surfaceTint: Color,
    background: Color,
    mode: BlurRenderMode,
    defaultOpaqueAlpha: Float = 0.96f
): Color = when (mode) {
    BlurRenderMode.NONE -> surfaceTint.opaqueOver(background, defaultOpaqueAlpha)
    BlurRenderMode.TINT_FALLBACK -> surfaceTint.copy(alpha = 0.90f)
    BlurRenderMode.RENDER_EFFECT_BLUR -> surfaceTint.copy(alpha = 0.72f)
}

/**
 * Full-bleed blurred artwork backdrop for Now Playing.
 * - On Android 12+ with Blur Effects ON and Performance Mode OFF: renders the track's artwork
 *   with hardware `RenderEffect` blur (`Modifier.blur`) + readability scrim.
 * - On Android 7–11 with Blur Effects ON: renders a smooth tinted gradient wash fallback.
 * - When OFF or in Performance Mode: renders nothing (zero overdraw).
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

    val colorScheme = MaterialTheme.colorScheme
    val background = colorScheme.background
    val primaryWash = colorScheme.primaryContainer
    val tertiaryWash = colorScheme.tertiaryContainer

    val scrimBrush = remember(background) {
        Brush.verticalGradient(
            colors = listOf(
                background.copy(alpha = 0.56f),
                background.copy(alpha = 0.68f),
                background.copy(alpha = 0.88f)
            )
        )
    }

    val fallbackWashBrush = remember(primaryWash, tertiaryWash, background) {
        Brush.verticalGradient(
            colors = listOf(
                primaryWash.copy(alpha = 0.42f),
                background.copy(alpha = 0.82f),
                tertiaryWash.copy(alpha = 0.36f)
            )
        )
    }

    Box(modifier = modifier.fillMaxSize().graphicsLayer { clip = true }) {
        if (mode == BlurRenderMode.RENDER_EFFECT_BLUR && !artworkUri.isNullOrBlank()) {
            val context = LocalContext.current
            val request = remember(context, artworkUri) {
                buildArtworkImageRequest(
                    context = context,
                    artworkPath = artworkUri,
                    decodeSizePx = 128,
                    enableCrossfade = false
                )
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(radius = 32.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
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
 * Lightweight frosted backing layer placed *behind* crisp unblurred foreground content
 * on the mini-player pill, floating navigation dock, and modal bottom sheets.
 * Never blurs text, icons, or interactive controls.
 */
@Composable
fun FrostedBlurBackingLayer(
    shape: Shape,
    mode: BlurRenderMode,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 22.dp,
    tintColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    accentColor: Color = MaterialTheme.colorScheme.primaryContainer
) {
    if (mode == BlurRenderMode.NONE) return

    val frostedBrush = remember(tintColor, accentColor, mode) {
        val accentAlpha = if (mode == BlurRenderMode.RENDER_EFFECT_BLUR) 0.30f else 0.16f
        val tintAlpha = if (mode == BlurRenderMode.RENDER_EFFECT_BLUR) 0.68f else 0.88f
        Brush.linearGradient(
            colors = listOf(
                accentColor.copy(alpha = accentAlpha),
                tintColor.copy(alpha = tintAlpha)
            )
        )
    }

    val blurModifier = if (mode == BlurRenderMode.RENDER_EFFECT_BLUR) {
        Modifier.blur(radius = blurRadius, edgeTreatment = BlurredEdgeTreatment.Rectangle)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .clip(shape)
            .then(blurModifier)
            .background(frostedBrush)
    )
}

/**
 * Resolves modal bottom sheet container color based on the active [BlurRenderMode].
 * Preserves readable contrast while softening sheet chrome when Blur Effects are ON.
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
        when (mode) {
            BlurRenderMode.NONE -> baseColor
            BlurRenderMode.TINT_FALLBACK -> baseColor.copy(alpha = 0.94f)
            BlurRenderMode.RENDER_EFFECT_BLUR -> baseColor.copy(alpha = 0.86f)
        }
    }
}

/**
 * Wraps sheet content with an optional frosted blurred accent backing strictly behind
 * unblurred text and controls. Zero overhead when blur is OFF or in Performance Mode.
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
            tintColor = MaterialTheme.colorScheme.surfaceContainerLow,
            accentColor = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.matchParentSize()
        )
        content()
    }
}

