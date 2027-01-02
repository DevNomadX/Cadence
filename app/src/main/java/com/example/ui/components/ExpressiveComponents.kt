package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale as drawScopeScale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size as CoilSize
import com.example.R
import com.example.data.AudioQualitySpec
import com.example.data.AudioQualityTier
import com.example.data.Track
import com.example.data.formatSampleRateKHz
import com.example.ui.icons.CadenceIcons
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.CadenceTypeTokens
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.FourPointStarShape
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.ensureReadableContrast
import com.example.ui.theme.opaqueOver
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
private fun rememberIsLifecycleResumed(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return isResumed
}

internal const val SCRUBBER_UNPLAYED_TRACK_DP = 3f
internal const val SCRUBBER_THUMB_CORE_DP = 14f
internal const val SCRUBBER_THUMB_LOBE_COUNT = 8
internal const val SCRUBBER_THUMB_ROTATION_DURATION_MS = 6000
internal const val SCRUBBER_TOUCH_HEIGHT_DP = 48f

// Layer 1: Brighter, smooth-breathing 5-stop edgeless outer light bloom (playing only, fades completely off when paused)
internal const val SCRUBBER_BLOOM_BASE_RADIUS_DP = 32f
internal const val SCRUBBER_BLOOM_PLAYING_MIN_RADIUS_DP = 30f
internal const val SCRUBBER_BLOOM_PLAYING_MAX_RADIUS_DP = 34f
internal const val SCRUBBER_BLOOM_BREATH_DURATION_MS = 2000
internal const val SCRUBBER_BLOOM_FADE_DURATION_MS = 400
internal const val SCRUBBER_BLOOM_PEAK_MIN_ALPHA = 0.62f
internal const val SCRUBBER_BLOOM_PEAK_MAX_ALPHA = 0.78f
internal const val SCRUBBER_BLOOM_STOP_0_RATIO = 1.00f
internal const val SCRUBBER_BLOOM_STOP_1_RATIO = 0.62f
internal const val SCRUBBER_BLOOM_STOP_2_RATIO = 0.28f
internal const val SCRUBBER_BLOOM_STOP_3_RATIO = 0.08f

// Layer 2: Soft borderless translucent inner halo circle (always visible, expands gently while dragging)
internal const val SCRUBBER_HALO_CIRCLE_RADIUS_DP = 13f
internal const val SCRUBBER_HALO_CIRCLE_DRAG_RADIUS_DP = 15f
internal const val SCRUBBER_HALO_CIRCLE_ALPHA = 0.22f

/**
 * Builds an expressive multi-lobe scalloped/notched badge path centered at `(0f, 0f)` whose outer lobe
 * peaks fit cleanly inside [outerRadiusPx]. Pre-computed per radius so the Canvas draw loop performs
 * zero per-frame trigonometric allocations.
 */
internal fun buildScallopedThumbPath(
    outerRadiusPx: Float,
    lobes: Int = SCRUBBER_THUMB_LOBE_COUNT,
    amplitudeFraction: Float = 0.14f,
    samples: Int = 72
): Path {
    val path = Path()
    val safeRadius = outerRadiusPx.coerceAtLeast(1f)
    val safeLobes = lobes.coerceAtLeast(3)
    val clampedAmp = amplitudeFraction.coerceIn(0.04f, 0.25f)
    val baseRadius = safeRadius / (1f + clampedAmp)
    val stepRad = (2.0 * PI) / samples
    for (i in 0..samples) {
        val theta = i * stepRad
        val r = baseRadius * (1f + clampedAmp * cos(safeLobes * theta).toFloat())
        val x = r * cos(theta).toFloat()
        val y = r * sin(theta).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

/**
 * Material 3 Expressive organic wavy progress scrubber with a 3-layer Canvas thumb composition:
 * 1. Playing-only smooth-breathing 5-stop edgeless outer light bloom (30..34.dp, 0.62..0.78 alpha, fades completely off when paused)
 * 2. Always-visible soft borderless translucent circle (13.dp radius, 15.dp while dragging, 0.22 alpha)
 * 3. Crisp rotating 8-lobe scalloped seek thumb on top
 * Low-end optimized:
 * - Reads [progressProvider] and animation states strictly inside Canvas Draw phase (0 recompositions)
 * - Runs infinite rotation & bloom breathing strictly when `isPlaying && isResumed && !performanceMode`,
 *   freezing the thumb's exact rotation angle and fading the outer bloom completely off when paused
 * - Pre-builds the 8-lobe scalloped Path and 5-stop radial Brush once per radius/color (0 per-frame allocations)
 * - Preserves 48.dp touch hit-slop and crisp tap/drag-to-seek precision
 */
@Composable
fun WavyExpressiveSlider(
    progressProvider: () -> Float,
    isPlaying: Boolean,
    wavyEnabled: Boolean,
    onSeekFinished: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val unplayedTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val innerHaloColor = remember(primaryColor) { primaryColor.copy(alpha = SCRUBBER_HALO_CIRCLE_ALPHA) }
    val performanceMode = LocalPerformanceMode.current
    val isResumed = rememberIsLifecycleResumed()
    val density = LocalDensity.current
    val latestOnSeek by rememberUpdatedState(onSeekFinished)

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val effectiveWavy = wavyEnabled && !performanceMode
    val shouldAnimateWave = isPlaying && effectiveWavy && isResumed
    val shouldAnimateThumb = isPlaying && isResumed && !performanceMode

    val waveAmplitudeState: State<Float> = if (performanceMode) {
        remember { mutableFloatStateOf(0f) }
    } else {
        animateFloatAsState(
            targetValue = if (isPlaying && effectiveWavy) 1f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessLow
            ),
            label = "wave_amplitude"
        )
    }

    // Smooth 400ms play-state multiplier: 1f while playing, fades completely to 0f when paused
    val playingBloomMultiplierState: State<Float> = if (performanceMode) {
        remember(isPlaying) { mutableFloatStateOf(if (isPlaying) 1f else 0f) }
    } else {
        animateFloatAsState(
            targetValue = if (isPlaying) 1f else 0f,
            animationSpec = tween(durationMillis = SCRUBBER_BLOOM_FADE_DURATION_MS, easing = FastOutSlowInEasing),
            label = "scrubber_bloom_playing_multiplier"
        )
    }

    // Layer 2 inner translucent halo radius: 13.dp at rest, expanding gently to 15.dp while dragging
    val innerHaloRadiusDpState: State<Float> = if (performanceMode) {
        remember(isDragging) {
            mutableFloatStateOf(if (isDragging) SCRUBBER_HALO_CIRCLE_DRAG_RADIUS_DP else SCRUBBER_HALO_CIRCLE_RADIUS_DP)
        }
    } else {
        animateFloatAsState(
            targetValue = if (isDragging) SCRUBBER_HALO_CIRCLE_DRAG_RADIUS_DP else SCRUBBER_HALO_CIRCLE_RADIUS_DP,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "scrubber_inner_halo_radius_dp"
        )
    }

    val phaseState: State<Float> = if (shouldAnimateWave) {
        val infiniteTransition = rememberInfiniteTransition(label = "wavy_scrubber_phase")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2f * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "wave_phase"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    // Smooth 6s/rev thumb rotation + calm 2000ms breathing phase (30..34.dp, 0.62..0.78 peak alpha) — active ONLY while playing
    val frozenThumbAngleDeg = remember { mutableFloatStateOf(0f) }
    val frozenBreathFraction = remember { mutableFloatStateOf(0.5f) }
    val rotationBaseAngleDeg = remember(shouldAnimateThumb) { frozenThumbAngleDeg.floatValue }
    val thumbRotationDeltaState: State<Float>
    val bloomBreathFractionState: State<Float>
    if (shouldAnimateThumb) {
        val thumbTransition = rememberInfiniteTransition(label = "scrubber_thumb_motion")
        thumbRotationDeltaState = thumbTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = SCRUBBER_THUMB_ROTATION_DURATION_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "thumb_rotation_deg"
        )
        bloomBreathFractionState = thumbTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = SCRUBBER_BLOOM_BREATH_DURATION_MS, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "thumb_bloom_breath_fraction"
        )
    } else {
        thumbRotationDeltaState = remember { mutableFloatStateOf(0f) }
        bloomBreathFractionState = remember { mutableFloatStateOf(frozenBreathFraction.floatValue) }
    }

    val wavePath = remember { Path() }
    val activeStrokePx = with(density) { 3.8.dp.toPx() }
    val unplayedStrokePx = with(density) { SCRUBBER_UNPLAYED_TRACK_DP.dp.toPx() }
    val coreRadiusPx = with(density) { (SCRUBBER_THUMB_CORE_DP / 2f).dp.toPx() }
    val baseBloomRadiusPx = with(density) { SCRUBBER_BLOOM_BASE_RADIUS_DP.dp.toPx() }
    val scallopedThumbPath = remember(coreRadiusPx) {
        buildScallopedThumbPath(outerRadiusPx = coreRadiusPx, lobes = SCRUBBER_THUMB_LOBE_COUNT)
    }
    // Single cached 5-stop edgeless radial gradient; scaled at draw time by (peakAlpha * playMultiplier) with 0 allocations
    val cachedBloomBrush = remember(primaryColor, baseBloomRadiusPx) {
        Brush.radialGradient(
            0.00f to primaryColor.copy(alpha = SCRUBBER_BLOOM_STOP_0_RATIO),
            0.30f to primaryColor.copy(alpha = SCRUBBER_BLOOM_STOP_1_RATIO),
            0.58f to primaryColor.copy(alpha = SCRUBBER_BLOOM_STOP_2_RATIO),
            0.82f to primaryColor.copy(alpha = SCRUBBER_BLOOM_STOP_3_RATIO),
            1.00f to Color.Transparent,
            center = Offset.Zero,
            radius = baseBloomRadiusPx
        )
    }
    val waveStroke = remember(activeStrokePx) {
        Stroke(
            width = activeStrokePx,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    }

    val scrubberDesc = stringResource(R.string.scrubber_cd)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(SCRUBBER_TOUCH_HEIGHT_DP.dp)
            .semantics {
                contentDescription = scrubberDesc
                val currentVal = if (isDragging) dragFraction else progressProvider().coerceIn(0f, 1f)
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = currentVal,
                    range = 0f..1f
                )
                setProgress { target ->
                    latestOnSeek(target.coerceIn(0f, 1f))
                    true
                }
            }
            .testTag("playback_scrubber")
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val horizontalPad = 18.dp.toPx()
                    val usable = (size.width - horizontalPad * 2f).coerceAtLeast(1f)
                    val fraction = ((offset.x - horizontalPad) / usable).coerceIn(0f, 1f)
                    latestOnSeek(fraction)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val horizontalPad = 18.dp.toPx()
                        val usable = (size.width - horizontalPad * 2f).coerceAtLeast(1f)
                        dragFraction = ((offset.x - horizontalPad) / usable).coerceIn(0f, 1f)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val horizontalPad = 18.dp.toPx()
                        val usable = (size.width - horizontalPad * 2f).coerceAtLeast(1f)
                        dragFraction = ((change.position.x - horizontalPad) / usable).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        isDragging = false
                        latestOnSeek(dragFraction)
                    },
                    onDragCancel = {
                        isDragging = false
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(SCRUBBER_TOUCH_HEIGHT_DP.dp)
                .testTag("playback_scrubber_canvas")
        ) {
            val displayFraction = if (isDragging) dragFraction else progressProvider().coerceIn(0f, 1f)
            val horizontalPad = 18.dp.toPx()
            val startX = horizontalPad
            val endX = size.width - horizontalPad
            val trackWidth = (endX - startX).coerceAtLeast(1f)
            val centerY = size.height / 2f
            val activeEndX = startX + trackWidth * displayFraction
            val waveAmplitudeFactor = waveAmplitudeState.value
            val phase = phaseState.value

            // Unplayed straight 3dp track rail (right side of seek handle)
            if (activeEndX < endX) {
                drawLine(
                    color = unplayedTrackColor,
                    start = Offset(activeEndX, centerY),
                    end = Offset(endX, centerY),
                    strokeWidth = unplayedStrokePx,
                    cap = StrokeCap.Round
                )
            }

            // Played smooth sinusoidal wavy track (left side up to scalloped badge center)
            if (activeEndX > startX) {
                if (waveAmplitudeFactor <= 0.01f) {
                    drawLine(
                        color = primaryColor,
                        start = Offset(startX, centerY),
                        end = Offset(activeEndX, centerY),
                        strokeWidth = activeStrokePx,
                        cap = StrokeCap.Round
                    )
                } else {
                    val maxAmp = 4.0.dp.toPx() * waveAmplitudeFactor
                    val wavelengthPx = 28.dp.toPx()
                    val stepPx = 3.dp.toPx().coerceAtLeast(3f)
                    val edgeTaperPx = 14.dp.toPx()
                    val startTaperPx = 10.dp.toPx()
                    val twoPiOverWave = (2f * PI.toFloat()) / wavelengthPx

                    wavePath.rewind()
                    var x = startX
                    var isFirst = true
                    while (x <= activeEndX) {
                        val rawEdge = ((activeEndX - x) / edgeTaperPx).coerceIn(0f, 1f)
                        val distFromEdge = rawEdge * rawEdge * (3f - 2f * rawEdge)
                        val rawStart = ((x - startX) / startTaperPx).coerceIn(0f, 1f)
                        val startTaper = rawStart * rawStart * (3f - 2f * rawStart)
                        val angle = (x - startX) * twoPiOverWave - phase
                        val y = centerY + sin(angle) * maxAmp * (distFromEdge * startTaper)
                        if (isFirst) {
                            wavePath.moveTo(x, y)
                            isFirst = false
                        } else {
                            wavePath.lineTo(x, y)
                        }
                        x += stepPx
                    }
                    wavePath.lineTo(activeEndX, centerY)

                    drawPath(
                        path = wavePath,
                        color = primaryColor,
                        style = waveStroke
                    )
                }
            }

            val thumbCenter = Offset(activeEndX, centerY)

            // Layer 1: Brighter, smooth-breathing 5-stop edgeless outer glow (playing only, fades completely off when paused)
            val playMultiplier = playingBloomMultiplierState.value
            val breathFraction = if (shouldAnimateThumb) {
                val nextBreath = bloomBreathFractionState.value
                frozenBreathFraction.floatValue = nextBreath
                nextBreath
            } else {
                frozenBreathFraction.floatValue
            }
            val peakAlpha = SCRUBBER_BLOOM_PEAK_MIN_ALPHA +
                (SCRUBBER_BLOOM_PEAK_MAX_ALPHA - SCRUBBER_BLOOM_PEAK_MIN_ALPHA) * breathFraction
            val effectiveBloomAlpha = (peakAlpha * playMultiplier).coerceIn(0f, 1f)
            if (effectiveBloomAlpha > 0.004f) {
                val bloomRadiusDp = SCRUBBER_BLOOM_PLAYING_MIN_RADIUS_DP +
                    (SCRUBBER_BLOOM_PLAYING_MAX_RADIUS_DP - SCRUBBER_BLOOM_PLAYING_MIN_RADIUS_DP) * breathFraction
                val bloomScale = bloomRadiusDp / SCRUBBER_BLOOM_BASE_RADIUS_DP
                translate(left = thumbCenter.x, top = thumbCenter.y) {
                    drawScopeScale(scale = bloomScale, pivot = Offset.Zero) {
                        drawCircle(
                            brush = cachedBloomBrush,
                            radius = baseBloomRadiusPx,
                            center = Offset.Zero,
                            alpha = effectiveBloomAlpha
                        )
                    }
                }
            }

            // Layer 2: Soft borderless translucent inner circle (always visible; 13.dp rest, 15.dp dragging, 0.22 alpha)
            drawCircle(
                color = innerHaloColor,
                radius = innerHaloRadiusDpState.value.dp.toPx(),
                center = thumbCenter
            )

            // Layer 3: Crisp, unblurred rotating 8-lobe scalloped thumb on top (6s/rev playing, frozen paused)
            val currentAngleDeg = if (shouldAnimateThumb) {
                val nextAngle = (rotationBaseAngleDeg + thumbRotationDeltaState.value) % 360f
                frozenThumbAngleDeg.floatValue = nextAngle
                nextAngle
            } else {
                frozenThumbAngleDeg.floatValue
            }
            translate(left = thumbCenter.x, top = thumbCenter.y) {
                rotate(degrees = currentAngleDeg, pivot = Offset.Zero) {
                    drawPath(
                        path = scallopedThumbPath,
                        color = primaryColor
                    )
                }
            }
        }
    }
}

/**
 * Signature Material 3 Expressive morphing Play/Pause hero button.
 * Morphs cleanly with bouncy spring physics between a circle/pill (paused)
 * and a sculptural rounded square (playing). Snaps directly in Performance Mode.
 */
@Composable
fun MorphingPlayPauseButton(
    isPlaying: Boolean,
    isPreparing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 76.dp
) {
    val performanceMode = LocalPerformanceMode.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale = if (performanceMode) {
        if (isPressed) 0.94f else 1f
    } else {
        animateFloatAsState(
            targetValue = if (isPressed) 0.91f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "play_button_scale"
        ).value
    }

    val playingCorner = size * (24f / 76f)
    val pausedCorner = size * 0.5f
    val cornerRadius = if (performanceMode) {
        if (isPlaying) playingCorner else pausedCorner
    } else {
        animateDpAsState(
            targetValue = if (isPlaying) playingCorner else pausedCorner,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            ),
            label = "play_button_corner"
        ).value
    }

    val indicatorSize = size * (28f / 76f)
    val iconSize = size * (36f / 76f)
    val labelText = stringResource(
        if (isPlaying) R.string.action_pause else R.string.action_play
    )
    val buttonShape = RoundedCornerShape(cornerRadius)

    Surface(
        shape = buttonShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        tonalElevation = if (performanceMode) 0.dp else 6.dp,
        shadowElevation = if (performanceMode) 0.dp else 6.dp,
        modifier = modifier
            .size(size)
            .let { if (scale != 1f) it.scale(scale) else it }
            .clip(buttonShape)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
            .semantics {
                role = Role.Button
                contentDescription = labelText
            }
            .testTag("play_pause_button")
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (isPreparing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(indicatorSize),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 3.dp
                )
            } else if (performanceMode) {
                Icon(
                    imageVector = if (isPlaying) CadenceIcons.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(iconSize)
                )
            } else {
                AnimatedContent(
                    targetState = isPlaying,
                    transitionSpec = {
                        (scaleIn(
                            initialScale = 0.72f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium
                            )
                        ) + fadeIn(tween(150))) togetherWith
                            (scaleOut(targetScale = 0.72f, animationSpec = tween(120)) + fadeOut(tween(120)))
                    },
                    label = "play_pause_icon"
                ) { playing ->
                    Icon(
                        imageVector = if (playing) CadenceIcons.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(iconSize)
                    )
                }
            }
        }
    }
}

/**
 * Hardware-accelerated convex shape for compact scrolling list thumbnails (Library, Queue,
 * Playlists, Mini-Player) so low-end GPUs never allocate per-row stencil-buffer clip paths.
 */
val FastListThumbnailShape: Shape = CadenceShapes.small

/**
 * Shared target pixel decode size for all list rows, shortcut cards, LazyRow shelves,
 * and mini-player thumbnails so Coil reuses one memory-cache entry across every tab.
 */
const val FAST_THUMBNAIL_DECODE_PX: Int = 160

/**
 * Builds a low-overhead Coil [ImageRequest] with explicit pixel [CoilSize], hardware bitmaps,
 * deterministic cache keys, and zero crossfade on fast-scrolling list thumbnails.
 */
internal fun buildArtworkImageRequest(
    context: android.content.Context,
    artworkPath: String,
    decodeSizePx: Int,
    enableCrossfade: Boolean
): ImageRequest {
    val data: Any = if (artworkPath.startsWith("content://") || artworkPath.startsWith("file://")) {
        artworkPath
    } else {
        File(artworkPath)
    }
    val cacheKey = "art_${artworkPath}_$decodeSizePx"
    return ImageRequest.Builder(context)
        .data(data)
        .size(CoilSize(decodeSizePx, decodeSizePx))
        .precision(Precision.INEXACT)
        .allowHardware(true)
        .allowRgb565(true)
        .memoryCacheKey(cacheKey)
        .diskCacheKey(cacheKey)
        .apply {
            if (enableCrossfade) crossfade(140) else crossfade(false)
        }
        .build()
}

/**
 * Displays track artwork clipped into the selected Material 3 Expressive organic shape
 * (or [shapeOverride] such as [FastListThumbnailShape] for scrolling LazyColumn rows).
 */
@Composable
fun ExpressiveArtworkFrame(
    track: Track?,
    artworkShape: ExpressiveArtworkShape,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    animateScale: Boolean = true,
    decodeSizePx: Int = 512,
    shapeOverride: Shape? = null,
    showHairlineBorder: Boolean = false
) {
    val performanceMode = LocalPerformanceMode.current
    val shouldAnimateHero = animateScale && !performanceMode
    val shouldMorphShape = shouldAnimateHero && shapeOverride == null
    val scale = if (shouldAnimateHero) {
        animateFloatAsState(
            targetValue = if (isPlaying) 1f else 0.94f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            ),
            label = "artwork_breathing_scale"
        ).value
    } else {
        1f
    }
    val shape = if (shouldMorphShape) {
        val rawMorph = animateFloatAsState(
            targetValue = ExpressiveArtworkShape.targetMorphProgress(isPlaying, performanceMode),
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessLow
            ),
            label = "artwork_shape_morph"
        ).value
        val quantized = ExpressiveArtworkShape.quantizeMorphProgress(rawMorph)
        remember(artworkShape, quantized) {
            artworkShape.toMorphedShape(quantized)
        }
    } else {
        shapeOverride ?: artworkShape.toComposeShape()
    }

    val cd = stringResource(R.string.album_art_cd, track?.title ?: stringResource(R.string.app_name))
    val surfaceBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val fallbackSeed = remember(track?.id, track?.album, track?.title) {
        when {
            track == null -> "cadence_empty"
            track.album.isNotBlank() && !track.album.equals("Unknown Album", ignoreCase = true) -> track.album
            track.id.isNotBlank() -> track.id
            else -> track.title.ifBlank { "cadence_track" }
        }
    }

    Surface(
        shape = shape,
        color = surfaceBg,
        tonalElevation = if (shouldAnimateHero) 4.dp else 0.dp,
        shadowElevation = if (shouldAnimateHero && isPlaying) 12.dp else if (shouldAnimateHero) 4.dp else 0.dp,
        modifier = if (shouldAnimateHero) modifier.scale(scale) else modifier
    ) {
        TrackArtwork(
            artworkUri = track?.artworkPath,
            seed = fallbackSeed,
            contentDescription = cd,
            shape = shape,
            artworkResId = track?.artworkResId,
            decodeSizePx = decodeSizePx,
            showHairlineBorder = showHairlineBorder,
            trackId = track?.id,
            applyClip = false,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Generative minimalist Bauhaus cover art that adapts directly to the active M3 Expressive theme.
 * Uses drawWithCache so gradient shaders and stroke objects are created once per size/theme change.
 */
@Composable
fun ThemeReactiveBauhausArtwork(
    seed: Int,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val tertiary = MaterialTheme.colorScheme.tertiary
    val tertiaryContainer = MaterialTheme.colorScheme.tertiaryContainer
    val secondary = MaterialTheme.colorScheme.secondary

    val gradientColors = remember(primaryContainer, tertiaryContainer) {
        listOf(primaryContainer, tertiaryContainer)
    }
    val cachedDrawModifier = remember(seed, gradientColors, primary, tertiary, secondary) {
        val tertiaryTint = tertiary.copy(alpha = 0.88f)
        val secondaryTint = secondary.copy(alpha = 0.72f)
        val ringTint = Color.White.copy(alpha = 0.35f)
        val variant = (seed and 0x7FFFFFFF) % 3
        Modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val bgBrush = Brush.linearGradient(
                colors = gradientColors,
                start = Offset.Zero,
                end = Offset(w, h)
            )
            val sunCenter = when (variant) {
                0 -> Offset(w * 0.62f, h * 0.36f)
                1 -> Offset(w * 0.38f, h * 0.34f)
                else -> Offset(w * 0.50f, h * 0.42f)
            }
            val ringStroke = Stroke(width = w * 0.018f)
            val lowLeftCenter = Offset(w * 0.28f, h * 0.92f)
            val lowRightCenter = Offset(w * 0.76f, h * 0.74f)

            onDrawBehind {
                drawRect(brush = bgBrush)
                drawCircle(color = primary, radius = w * 0.34f, center = sunCenter)
                drawCircle(color = tertiaryTint, radius = w * 0.46f, center = lowLeftCenter)
                drawCircle(color = secondaryTint, radius = w * 0.16f, center = lowRightCenter)
                drawCircle(color = ringTint, radius = w * 0.24f, center = sunCenter, style = ringStroke)
            }
        }
    }

    Box(
        modifier = modifier
            .background(primaryContainer)
            .semantics { this.contentDescription = contentDescription }
            .then(cachedDrawModifier)
    )
}

/**
 * Minimalist rhythmic equalizer indicator (3 or 4 bars).
 * Low-end optimized: draws all bars in a single Canvas and reads State<Float> handles strictly
 * during Draw phase (0 recompositions, 0 relayouts, 0 per-frame List allocations).
 * Static in Performance Mode to save GPU/CPU cycles on low-end devices.
 */
@Composable
fun AudioPulseBars(
    isPlaying: Boolean,
    tint: Color = MaterialTheme.colorScheme.primary,
    barHeight: Dp = 16.dp,
    barCount: Int = 4,
    modifier: Modifier = Modifier
) {
    val clampedBars = barCount.coerceIn(3, 4)
    val performanceMode = LocalPerformanceMode.current
    val isResumed = rememberIsLifecycleResumed()
    val animate = isPlaying && isResumed && !performanceMode

    val bar1State: State<Float>
    val bar2State: State<Float>
    val bar3State: State<Float>
    val bar4State: State<Float>

    if (animate) {
        val transition = rememberInfiniteTransition(label = "eq_bars")
        bar1State = transition.animateFloat(
            initialValue = 0.28f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                tween(420, easing = FastOutSlowInEasing),
                RepeatMode.Reverse
            ),
            label = "eq_1"
        )
        bar2State = transition.animateFloat(
            initialValue = 0.92f,
            targetValue = 0.32f,
            animationSpec = infiniteRepeatable(
                tween(540, easing = FastOutSlowInEasing),
                RepeatMode.Reverse
            ),
            label = "eq_2"
        )
        bar3State = transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.88f,
            animationSpec = infiniteRepeatable(
                tween(370, easing = FastOutSlowInEasing),
                RepeatMode.Reverse
            ),
            label = "eq_3"
        )
        bar4State = if (clampedBars == 4) {
            transition.animateFloat(
                initialValue = 0.76f,
                targetValue = 0.24f,
                animationSpec = infiniteRepeatable(
                    tween(490, easing = FastOutSlowInEasing),
                    RepeatMode.Reverse
                ),
                label = "eq_4"
            )
        } else {
            remember { mutableFloatStateOf(0f) }
        }
    } else {
        val activeStatic = isPlaying
        bar1State = remember(activeStatic) { mutableFloatStateOf(if (activeStatic) 0.55f else 0.38f) }
        bar2State = remember(activeStatic) { mutableFloatStateOf(if (activeStatic) 0.92f else 0.72f) }
        bar3State = remember(activeStatic) { mutableFloatStateOf(if (activeStatic) 0.68f else 0.48f) }
        bar4State = remember(activeStatic) { mutableFloatStateOf(if (activeStatic) 0.44f else 0.28f) }
    }

    // Width: 3 bars -> 3*3.dp + 2*2.5.dp = 14.dp; 4 bars -> 4*3.dp + 3*2.5.dp = 19.5.dp
    val totalWidth = if (clampedBars == 3) 14.dp else 19.5.dp
    Canvas(
        modifier = modifier
            .width(totalWidth)
            .height(barHeight)
    ) {
        val barWidthPx = 3.dp.toPx()
        val gapPx = 2.5.dp.toPx()
        val minBarPx = 3.dp.toPx()
        val radius = CornerRadius(barWidthPx * 0.5f, barWidthPx * 0.5f)
        val totalH = size.height

        val h1 = (totalH * bar1State.value).coerceAtLeast(minBarPx)
        val h2 = (totalH * bar2State.value).coerceAtLeast(minBarPx)
        val h3 = (totalH * bar3State.value).coerceAtLeast(minBarPx)

        var x = 0f
        drawRoundRect(tint, Offset(x, totalH - h1), Size(barWidthPx, h1), radius)
        x += barWidthPx + gapPx
        drawRoundRect(tint, Offset(x, totalH - h2), Size(barWidthPx, h2), radius)
        x += barWidthPx + gapPx
        drawRoundRect(tint, Offset(x, totalH - h3), Size(barWidthPx, h3), radius)
        if (clampedBars == 4) {
            val h4 = (totalH * bar4State.value).coerceAtLeast(minBarPx)
            x += barWidthPx + gapPx
            drawRoundRect(tint, Offset(x, totalH - h4), Size(barWidthPx, h4), radius)
        }
    }
}

/**
 * Soft atmospheric radial aura backdrop that adapts to the active M3 Expressive theme.
 * Low-end optimized:
 * - Renders solid surface background in Performance Mode (0 radial gradient overdraw)
 * - Caches both RadialGradient shaders in drawWithCache (0 Shader/List allocations per frame)
 * - Reads driftState strictly in onDrawBehind via Canvas translate (0 root recompositions/sec)
 */
@Composable
fun Modifier.ambientAuraBackdrop(
    enabled: Boolean,
    isPlaying: Boolean
): Modifier {
    val performanceMode = LocalPerformanceMode.current
    val effectiveEnabled = enabled && !performanceMode
    val primary = MaterialTheme.colorScheme.primaryContainer
    val tertiary = MaterialTheme.colorScheme.tertiaryContainer
    val surface = MaterialTheme.colorScheme.background

    if (!effectiveEnabled) {
        return this.background(surface)
    }

    val isResumed = rememberIsLifecycleResumed()
    val driftState: State<Float> = if (isPlaying && isResumed) {
        val transition = rememberInfiniteTransition(label = "aura_drift")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 7000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "aura_pos"
        )
    } else {
        remember { mutableFloatStateOf(0.35f) }
    }

    val topColors = remember(primary) { listOf(primary.copy(alpha = 0.55f), Color.Transparent) }
    val bottomColors = remember(tertiary) { listOf(tertiary.copy(alpha = 0.42f), Color.Transparent) }
    val cachedAuraModifier = remember(surface, topColors, bottomColors, driftState) {
        Modifier.drawWithCache {
            val topRadius = size.maxDimension * 0.58f
            val bottomRadius = size.maxDimension * 0.52f
            val topBrush = if (topRadius > 0f) {
                Brush.radialGradient(
                    colors = topColors,
                    center = Offset.Zero,
                    radius = topRadius
                )
            } else null
            val bottomBrush = if (bottomRadius > 0f) {
                Brush.radialGradient(
                    colors = bottomColors,
                    center = Offset.Zero,
                    radius = bottomRadius
                )
            } else null

            onDrawBehind {
                drawRect(surface)
                if (topBrush == null || bottomBrush == null) return@onDrawBehind

                val drift = driftState.value
                val topX = size.width * (0.22f + 0.16f * drift)
                val topY = size.height * (0.14f + 0.05f * drift)
                translate(left = topX, top = topY) {
                    drawCircle(brush = topBrush, radius = topRadius, center = Offset.Zero)
                }

                val bottomX = size.width * (0.82f - 0.14f * drift)
                val bottomY = size.height * (0.76f - 0.06f * drift)
                translate(left = bottomX, top = bottomY) {
                    drawCircle(brush = bottomBrush, radius = bottomRadius, center = Offset.Zero)
                }
            }
        }
    }

    return this.then(cachedAuraModifier)
}

private val HiFiBadgeShape: Shape = CadenceShapes.micro
private val HiResStarShape: Shape = FourPointStarShape(indentationFraction = 0.20f)
internal const val HI_RES_SHIMMER_DURATION_MS = 850

enum class AudioQualityBadgeKind {
    HI_RES,
    LOSSLESS,
    LOSSY_320,
    NONE
}

enum class AudioQualityBadgeStyle {
    COMPACT_LIST,
    HERO
}

fun resolveAudioQualityBadgeKind(track: Track): AudioQualityBadgeKind = when {
    track.isHiRes -> AudioQualityBadgeKind.HI_RES
    track.isLosslessFormat -> AudioQualityBadgeKind.LOSSLESS
    track.bitrateKbps >= 320 -> AudioQualityBadgeKind.LOSSY_320
    else -> AudioQualityBadgeKind.NONE
}

internal fun resolveHiResSpecDetail(track: Track): String {
    val rate = formatSampleRateKHz(track.sampleRateHz)
    return when {
        track.bitDepth >= 24 && rate.isNotEmpty() -> "${track.bitDepth}-bit / $rate"
        track.bitDepth >= 24 -> "${track.bitDepth}-bit"
        rate.isNotEmpty() -> rate
        else -> ""
    }
}

/**
 * Unified static, opaque audio quality badge shared across Home, Library, and Discover.
 * - HI-RES: tertiary gradient + [FourPointStarShape] + bit depth/sample rate where room ([AudioQualityBadgeStyle.HERO]).
 * - LOSSLESS: primary outline + 3-bar mini waveform icon.
 * - LOSSY_320: quiet muted "320" pill, never labeled lossless.
 */
internal data class AudioBadgeGlowSpec(
    val peakAlpha: Float,
    val spreadHorizontalDp: Float,
    val spreadVerticalDp: Float
)

internal fun resolveAudioBadgeGlowSpec(
    isHiRes: Boolean,
    isLossless: Boolean,
    isNowPlaying: Boolean,
    isHero: Boolean,
    isDark: Boolean,
    performanceMode: Boolean
): AudioBadgeGlowSpec {
    if (performanceMode || (!isHiRes && !isLossless)) {
        return AudioBadgeGlowSpec(peakAlpha = 0f, spreadHorizontalDp = 0f, spreadVerticalDp = 0f)
    }
    return when {
        isNowPlaying && isHiRes -> AudioBadgeGlowSpec(
            peakAlpha = if (isDark) 0.50f else 0.44f,
            spreadHorizontalDp = 16f,
            spreadVerticalDp = 12f
        )
        isNowPlaying && isLossless -> AudioBadgeGlowSpec(
            peakAlpha = if (isDark) 0.40f else 0.36f,
            spreadHorizontalDp = 14f,
            spreadVerticalDp = 10f
        )
        isHero && isHiRes -> AudioBadgeGlowSpec(
            peakAlpha = if (isDark) 0.26f else 0.22f,
            spreadHorizontalDp = 11f,
            spreadVerticalDp = 8f
        )
        isHero && isLossless -> AudioBadgeGlowSpec(
            peakAlpha = if (isDark) 0.21f else 0.18f,
            spreadHorizontalDp = 10f,
            spreadVerticalDp = 7f
        )
        isHiRes -> AudioBadgeGlowSpec(
            peakAlpha = if (isDark) 0.20f else 0.18f,
            spreadHorizontalDp = 9f,
            spreadVerticalDp = 6f
        )
        else -> AudioBadgeGlowSpec(
            peakAlpha = if (isDark) 0.15f else 0.14f,
            spreadHorizontalDp = 8f,
            spreadVerticalDp = 6f
        )
    }
}

private fun Modifier.audioBadgeRadialGlow(
    glowColor: Color,
    spec: AudioBadgeGlowSpec,
    alphaMultiplier: () -> Float = { 1f }
): Modifier = if (spec.peakAlpha <= 0f) {
    this
} else {
    drawBehind {
        val alpha = (spec.peakAlpha * alphaMultiplier()).coerceIn(0f, 1f)
        if (alpha <= 0.001f) return@drawBehind
        val radiusX = (size.width / 2f) + spec.spreadHorizontalDp.dp.toPx()
        val radiusY = (size.height / 2f) + spec.spreadVerticalDp.dp.toPx()
        if (radiusX > 0f && radiusY > 0f) {
            withTransform({
                scale(scaleX = radiusX / radiusY, scaleY = 1f, pivot = center)
            }) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to glowColor.copy(alpha = alpha),
                        0.45f to glowColor.copy(alpha = alpha * 0.52f),
                        0.78f to glowColor.copy(alpha = alpha * 0.16f),
                        1.0f to Color.Transparent,
                        center = center,
                        radius = radiusY
                    ),
                    radius = radiusY,
                    center = center
                )
            }
        }
    }
}

@Composable
fun UnifiedAudioQualityBadge(
    track: Track,
    style: AudioQualityBadgeStyle = AudioQualityBadgeStyle.COMPACT_LIST,
    backgroundBehind: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier: Modifier = Modifier
) {
    val kind = remember(
        track.bitDepth,
        track.sampleRateHz,
        track.codec,
        track.mimeType,
        track.localUriString,
        track.bitrateKbps
    ) {
        resolveAudioQualityBadgeKind(track)
    }
    if (kind == AudioQualityBadgeKind.NONE) return

    val performanceMode = LocalPerformanceMode.current
    val scheme = MaterialTheme.colorScheme
    val isDark = backgroundBehind.luminance() < 0.5f
    val isHero = style == AudioQualityBadgeStyle.HERO
    val shape = if (isHero) CircleShape else HiFiBadgeShape
    val horizontalPad = if (isHero) 8.dp else 5.dp
    val verticalPad = if (isHero) 3.dp else 1.dp
    val iconSize = if (isHero) 12.dp else 9.dp
    val fontSize = if (isHero) 10.sp else 9.sp

    val hiResLabel = stringResource(R.string.badge_hires_short)
    val losslessLabel = stringResource(R.string.badge_lossless_short)
    val lossy320Label = stringResource(R.string.badge_320_short)
    val hiResDetail = remember(track.bitDepth, track.sampleRateHz, isHero) {
        if (isHero) resolveHiResSpecDetail(track) else ""
    }

    val displayText = when (kind) {
        AudioQualityBadgeKind.HI_RES -> hiResLabel
        AudioQualityBadgeKind.LOSSLESS -> losslessLabel
        AudioQualityBadgeKind.LOSSY_320 -> lossy320Label
        AudioQualityBadgeKind.NONE -> ""
    }
    val accessibilityDesc = when (kind) {
        AudioQualityBadgeKind.HI_RES -> stringResource(R.string.badge_hires_cd, hiResDetail.ifEmpty { hiResLabel })
        AudioQualityBadgeKind.LOSSLESS -> stringResource(R.string.badge_lossless_cd, track.resolvedCodec.ifEmpty { losslessLabel })
        AudioQualityBadgeKind.LOSSY_320 -> stringResource(R.string.badge_320_cd)
        AudioQualityBadgeKind.NONE -> ""
    }

    when (kind) {
        AudioQualityBadgeKind.HI_RES -> {
            val startColor = remember(scheme.tertiaryContainer, backgroundBehind) {
                scheme.tertiaryContainer.opaqueOver(backgroundBehind, 1f)
            }
            val endColor = remember(scheme.tertiaryContainer, scheme.tertiary, backgroundBehind) {
                lerp(scheme.tertiaryContainer, scheme.tertiary, 0.24f).opaqueOver(backgroundBehind, 1f)
            }
            val brush = remember(startColor, endColor) {
                Brush.horizontalGradient(listOf(startColor, endColor))
            }
            val contentColor = remember(scheme.onTertiaryContainer, startColor, endColor) {
                val midBg = lerp(startColor, endColor, 0.5f)
                ensureReadableContrast(scheme.onTertiaryContainer, midBg, minRatio = 4.5f)
            }
            val hiResGlowSpec = remember(isHero, isDark, performanceMode) {
                resolveAudioBadgeGlowSpec(
                    isHiRes = true,
                    isLossless = false,
                    isNowPlaying = false,
                    isHero = isHero,
                    isDark = isDark,
                    performanceMode = performanceMode
                )
            }
            val heroHeightModifier = if (isHero) Modifier.heightIn(min = 22.dp) else Modifier
            Row(
                modifier = modifier
                    .then(heroHeightModifier)
                    .semantics(mergeDescendants = true) { contentDescription = accessibilityDesc }
                    .audioBadgeRadialGlow(glowColor = scheme.tertiary, spec = hiResGlowSpec)
                    .background(brush = brush, shape = shape)
                    .padding(horizontal = horizontalPad, vertical = verticalPad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isHero) 4.dp else 3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(iconSize)
                        .background(color = contentColor, shape = HiResStarShape)
                        .testTag("audio_quality_star_icon")
                )
                Text(
                    text = displayText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = fontSize,
                        lineHeight = if (isHero) 12.sp else 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp
                    ),
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        AudioQualityBadgeKind.LOSSLESS -> {
            val startColor = remember(scheme.primaryContainer, backgroundBehind) {
                scheme.primaryContainer.opaqueOver(backgroundBehind, 1f)
            }
            val endColor = remember(scheme.primaryContainer, scheme.primary, backgroundBehind) {
                lerp(scheme.primaryContainer, scheme.primary, 0.24f).opaqueOver(backgroundBehind, 1f)
            }
            val brush = remember(startColor, endColor) {
                Brush.horizontalGradient(listOf(startColor, endColor))
            }
            val contentColor = remember(scheme.onPrimaryContainer, startColor, endColor) {
                val midBg = lerp(startColor, endColor, 0.5f)
                ensureReadableContrast(scheme.onPrimaryContainer, midBg, minRatio = 4.5f)
            }
            val losslessGlowSpec = remember(isHero, isDark, performanceMode) {
                resolveAudioBadgeGlowSpec(
                    isHiRes = false,
                    isLossless = true,
                    isNowPlaying = false,
                    isHero = isHero,
                    isDark = isDark,
                    performanceMode = performanceMode
                )
            }
            val heroHeightModifier = if (isHero) Modifier.heightIn(min = 22.dp) else Modifier
            Row(
                modifier = modifier
                    .then(heroHeightModifier)
                    .semantics(mergeDescendants = true) { contentDescription = accessibilityDesc }
                    .audioBadgeRadialGlow(glowColor = scheme.primary, spec = losslessGlowSpec)
                    .background(brush = brush, shape = shape)
                    .padding(horizontal = horizontalPad, vertical = verticalPad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isHero) 4.dp else 3.dp)
            ) {
                AudioWaveformMiniIcon(
                    tint = contentColor,
                    modifier = Modifier
                        .size(iconSize)
                        .testTag("audio_quality_waveform_icon")
                )
                Text(
                    text = displayText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = fontSize,
                        lineHeight = if (isHero) 12.sp else 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp
                    ),
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        AudioQualityBadgeKind.LOSSY_320 -> {
            val fillColor = remember(scheme.surfaceContainerHigh, backgroundBehind) {
                scheme.surfaceContainerHigh.opaqueOver(backgroundBehind, 1f)
            }
            val textColor = remember(scheme.onSurfaceVariant, fillColor) {
                ensureReadableContrast(scheme.onSurfaceVariant, fillColor, minRatio = 4.5f)
            }
            val heroHeightModifier = if (isHero) Modifier.heightIn(min = 22.dp) else Modifier
            Box(
                modifier = modifier
                    .then(heroHeightModifier)
                    .semantics(mergeDescendants = true) { contentDescription = accessibilityDesc }
                    .background(color = fillColor, shape = shape)
                    .padding(horizontal = horizontalPad, vertical = verticalPad),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = displayText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = MonoFontFamily,
                        fontSize = fontSize,
                        lineHeight = if (isHero) 12.sp else 11.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.2.sp
                    ),
                    color = textColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        AudioQualityBadgeKind.NONE -> Unit
    }
}

/**
 * Lightweight, opaque Material 3 Expressive Hi-Fi audio quality badge.
 * Low-end GPU safe: zero animations, shadows, or translucent alpha-blending during flings.
 */
@Composable
fun HiFiQualityBadge(
    label: String,
    modifier: Modifier = Modifier,
    specDetail: String = "",
    backgroundBehind: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    containerColor: Color = MaterialTheme.colorScheme.tertiaryContainer.opaqueOver(backgroundBehind, 0.94f),
    contentColor: Color = MaterialTheme.colorScheme.onTertiaryContainer
) {
    val displayText = if (specDetail.isNotBlank()) "$label · $specDetail" else label
    val accessibilityDesc = stringResource(R.string.badge_hifi_cd, displayText)

    Box(
        modifier = modifier
            .background(color = containerColor, shape = HiFiBadgeShape)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = accessibilityDesc
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = displayText,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            ),
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private val AudioSpecPanelShape: Shape = CadenceShapes.small

/**
 * Crisp 3-bar vertical rounded audio waveform icon drawn cleanly inside 9–14dp square bounds.
 */
@Composable
private fun AudioWaveformMiniIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barWidthPx = (size.width * 0.19f).coerceAtLeast(2f)
        val gapPx = (size.width - barWidthPx * 3f) / 2f
        val radius = CornerRadius(barWidthPx / 2f, barWidthPx / 2f)
        val h1 = size.height * 0.54f
        val h2 = size.height * 0.94f
        val h3 = size.height * 0.68f
        val cy = size.height / 2f

        var x = 0f
        drawRoundRect(tint, Offset(x, cy - h1 / 2f), Size(barWidthPx, h1), radius)
        x += barWidthPx + gapPx
        drawRoundRect(tint, Offset(x, cy - h2 / 2f), Size(barWidthPx, h2), radius)
        x += barWidthPx + gapPx
        drawRoundRect(tint, Offset(x, cy - h3 / 2f), Size(barWidthPx, h3), radius)
    }
}

/**
 * Tactile, unified expandable Audio Quality pill for Now Playing:
 * - HI-RES: tertiary horizontal gradient + [FourPointStarShape] + bit depth/sample rate +
 *   one short non-looping shimmer pass (850ms, strictly disabled in Performance Mode).
 * - LOSSLESS: primary outline + 3-bar mini waveform icon.
 * - LOSSY 320 / STANDARD: quiet muted pill, never labeled lossless.
 */
@Composable
fun ExpandableAudioQualityBadge(
    spec: AudioQualitySpec,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundBehind: Color = MaterialTheme.colorScheme.background
) {
    val performanceMode = LocalPerformanceMode.current
    val scheme = MaterialTheme.colorScheme
    val isDark = backgroundBehind.luminance() < 0.5f

    val isHiRes = spec.tier == AudioQualityTier.HI_RES
    val isLossless = spec.tier == AudioQualityTier.LOSSLESS
    val hasGlowAndShimmer = (isHiRes || isLossless) && !performanceMode

    val glowSpec = remember(isHiRes, isLossless, isDark, performanceMode) {
        resolveAudioBadgeGlowSpec(
            isHiRes = isHiRes,
            isLossless = isLossless,
            isNowPlaying = true,
            isHero = false,
            isDark = isDark,
            performanceMode = performanceMode
        )
    }
    val glowColor = if (isHiRes) scheme.tertiary else scheme.primary

    // One-shot glow fade-in + one short non-looping shimmer pass on Now Playing (disabled in Performance Mode)
    val glowAlpha = remember { Animatable(0f) }
    val shimmerProgress = remember { Animatable(0f) }
    LaunchedEffect(spec.tier, spec.headline, performanceMode) {
        if (hasGlowAndShimmer) {
            glowAlpha.snapTo(0f)
            glowAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing)
            )
        } else {
            glowAlpha.snapTo(0f)
        }
    }
    LaunchedEffect(spec.tier, spec.headline, performanceMode) {
        if (hasGlowAndShimmer) {
            shimmerProgress.snapTo(0f)
            shimmerProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = HI_RES_SHIMMER_DURATION_MS,
                    easing = FastOutSlowInEasing
                )
            )
        } else {
            shimmerProgress.snapTo(0f)
        }
    }

    val hiResStart = remember(scheme.tertiaryContainer, backgroundBehind) {
        scheme.tertiaryContainer.opaqueOver(backgroundBehind, 0.96f)
    }
    val hiResEnd = remember(scheme.tertiaryContainer, scheme.tertiary, backgroundBehind) {
        lerp(scheme.tertiaryContainer, scheme.tertiary, 0.24f).opaqueOver(backgroundBehind, 0.96f)
    }
    val hiResBrush = remember(hiResStart, hiResEnd) {
        Brush.horizontalGradient(listOf(hiResStart, hiResEnd))
    }
    val hiResContent = remember(scheme.onTertiaryContainer, hiResStart, hiResEnd) {
        ensureReadableContrast(scheme.onTertiaryContainer, lerp(hiResStart, hiResEnd, 0.5f), minRatio = 4.5f)
    }

    val losslessStart = remember(scheme.primaryContainer, backgroundBehind) {
        scheme.primaryContainer.opaqueOver(backgroundBehind, 0.96f)
    }
    val losslessEnd = remember(scheme.primaryContainer, scheme.primary, backgroundBehind) {
        lerp(scheme.primaryContainer, scheme.primary, 0.24f).opaqueOver(backgroundBehind, 0.96f)
    }
    val losslessBrush = remember(losslessStart, losslessEnd) {
        Brush.horizontalGradient(listOf(losslessStart, losslessEnd))
    }
    val losslessContent = remember(scheme.onPrimaryContainer, losslessStart, losslessEnd) {
        ensureReadableContrast(scheme.onPrimaryContainer, lerp(losslessStart, losslessEnd, 0.5f), minRatio = 4.5f)
    }
    val quietFill = remember(scheme.surfaceContainerHigh, backgroundBehind) {
        scheme.surfaceContainerHigh.opaqueOver(backgroundBehind, 0.92f)
    }
    val quietBorder = scheme.onSurface.copy(alpha = 0.08f)
    val pillContent = when {
        isHiRes -> hiResContent
        isLossless -> losslessContent
        else -> scheme.onSurfaceVariant
    }
    val chevronTint = when {
        isHiRes -> hiResContent.copy(alpha = 0.85f)
        isLossless -> losslessContent.copy(alpha = 0.85f)
        else -> scheme.onSurfaceVariant
    }
    val panelContainer = scheme.surfaceContainerHigh.opaqueOver(backgroundBehind, 0.94f)

    val chevronRotation = if (performanceMode) {
        if (expanded) 180f else 0f
    } else {
        animateFloatAsState(
            targetValue = if (expanded) 180f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "audio_badge_chevron_rotation"
        ).value
    }

    val containerAnimModifier = if (performanceMode) {
        Modifier
    } else {
        Modifier.animateContentSize(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            )
        )
    }

    val dividerColor = scheme.outlineVariant.opaqueOver(panelContainer, 0.65f)
    val toggleLabel = stringResource(
        if (expanded) R.string.badge_audio_specs_collapse else R.string.badge_audio_specs_expand
    )

    val shimmerOverlayModifier = if (hasGlowAndShimmer) {
        Modifier.drawWithContent {
            drawContent()
            val p = shimmerProgress.value
            if (p > 0f && p < 1f) {
                val bandW = (size.width * 0.34f).coerceAtLeast(18f)
                val startX = -bandW + (size.width + bandW * 2f) * p
                val shimmerColor = if (isHiRes) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.24f)
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, shimmerColor, Color.Transparent),
                        startX = startX,
                        endX = startX + bandW
                    )
                )
            }
        }
    } else {
        Modifier
    }

    val pillVisualModifier = when {
        isHiRes -> Modifier
            .clip(CircleShape)
            .background(brush = hiResBrush, shape = CircleShape)
            .then(shimmerOverlayModifier)
        isLossless -> Modifier
            .clip(CircleShape)
            .background(brush = losslessBrush, shape = CircleShape)
            .then(shimmerOverlayModifier)
        else -> Modifier
            .background(color = quietFill, shape = CircleShape)
            .border(BorderStroke(1.dp, quietBorder), CircleShape)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = toggleLabel,
                    onClick = onToggleExpanded
                )
                .testTag("now_playing_hifi_badge"),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .audioBadgeRadialGlow(
                        glowColor = glowColor,
                        spec = glowSpec,
                        alphaMultiplier = { glowAlpha.value }
                    )
                    .then(pillVisualModifier)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isHiRes) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .background(color = pillContent, shape = HiResStarShape)
                            .testTag("audio_badge_star_icon")
                    )
                } else if (isLossless) {
                    AudioWaveformMiniIcon(
                        tint = pillContent,
                        modifier = Modifier
                            .size(14.dp)
                            .testTag("audio_badge_waveform_icon")
                    )
                }
                Text(
                    text = spec.headline,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp
                    ),
                    color = pillContent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = chevronTint,
                    modifier = Modifier
                        .size(14.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                        .testTag("audio_badge_chevron")
                )
            }
        }

        Box(modifier = Modifier.fillMaxWidth().then(containerAnimModifier)) {
            if (expanded && spec.detailItems.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .clip(AudioSpecPanelShape)
                        .background(panelContainer, AudioSpecPanelShape)
                        .border(BorderStroke(1.dp, quietBorder), AudioSpecPanelShape)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                        .testTag("now_playing_audio_specs_panel"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                spec.detailItems.forEachIndexed { index, item ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(20.dp)
                                .background(dividerColor)
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .semantics(mergeDescendants = true) {}
                            .testTag("audio_spec_${item.testTagKey}"),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(
                            text = item.label.uppercase(Locale.US),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.6.sp
                            ),
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.value,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = MonoFontFamily
                            ),
                            color = scheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
}
