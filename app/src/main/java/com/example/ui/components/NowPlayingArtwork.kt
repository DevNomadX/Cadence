package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Track
import com.example.ui.icons.CadenceIcons
import com.example.ui.theme.CadenceBorders
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.LocalPerformanceMode
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Pure threshold direction helper for hero artwork horizontal swipe-to-skip gestures.
 */
internal enum class ArtworkSwipeDirection {
    NONE,
    NEXT,
    PREVIOUS
}

internal fun resolveArtworkSwipeDirection(
    totalDragPx: Float,
    thresholdPx: Float
): ArtworkSwipeDirection = when {
    thresholdPx <= 0f -> ArtworkSwipeDirection.NONE
    totalDragPx <= -thresholdPx -> ArtworkSwipeDirection.NEXT
    totalDragPx >= thresholdPx -> ArtworkSwipeDirection.PREVIOUS
    else -> ArtworkSwipeDirection.NONE
}

/**
 * Expressive hero artwork wrapper supporting axis-locked horizontal swipe-to-skip gestures
 * with subtle elastic drag tilt, haptic threshold tick, and directional skip badges.
 * Vertical drags pass cleanly through so Now Playing's swipe-down dismiss gesture keeps working.
 */
@Composable
fun SwipeableHeroArtwork(
    track: Track?,
    artworkShape: ExpressiveArtworkShape,
    isPlaying: Boolean,
    decodeSizePx: Int,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    modifier: Modifier = Modifier,
    sharedElementModifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val dragX = remember { Animatable(0f) }

    val density = LocalDensity.current
    val skipThresholdPx = with(density) { 64.dp.toPx() }
    val maxVisualOffsetPx = with(density) { 88.dp.toPx() }

    val latestOnNext by rememberUpdatedState(onNext)
    val latestOnPrevious by rememberUpdatedState(onPrevious)
    val latestPerfMode by rememberUpdatedState(performanceMode)

    Box(
        modifier = modifier
            .pointerInput(skipThresholdPx, maxVisualOffsetPx) {
                var totalDragX = 0f
                var hapticFired = false

                detectHorizontalDragGestures(
                    onDragStart = {
                        totalDragX = 0f
                        hapticFired = false
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        totalDragX += dragAmount
                        change.consume()
                        val clamped = (totalDragX * 0.72f).coerceIn(-maxVisualOffsetPx, maxVisualOffsetPx)
                        scope.launch {
                            dragX.snapTo(clamped)
                        }
                        if (!hapticFired && abs(totalDragX) >= skipThresholdPx) {
                            hapticFired = true
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    onDragEnd = {
                        when (resolveArtworkSwipeDirection(totalDragX, skipThresholdPx)) {
                            ArtworkSwipeDirection.NEXT -> latestOnNext()
                            ArtworkSwipeDirection.PREVIOUS -> latestOnPrevious()
                            ArtworkSwipeDirection.NONE -> Unit
                        }
                        scope.launch {
                            if (latestPerfMode) {
                                dragX.snapTo(0f)
                            } else {
                                dragX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    )
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            if (latestPerfMode) {
                                dragX.snapTo(0f)
                            } else {
                                dragX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    )
                                )
                            }
                        }
                    }
                )
            }
            .testTag("hero_album_artwork"),
        contentAlignment = Alignment.Center
    ) {
        if (!performanceMode) {
            val prevHintAlpha = (dragX.value / (skipThresholdPx * 0.85f)).coerceIn(0f, 1f)
            val nextHintAlpha = (-dragX.value / (skipThresholdPx * 0.85f)).coerceIn(0f, 1f)

            if (prevHintAlpha > 0.04f) {
                SwipeSkipHintBadge(
                    icon = CadenceIcons.SkipPrevious,
                    contentDescription = stringResource(R.string.action_previous),
                    alpha = prevHintAlpha,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 10.dp)
                )
            }
            if (nextHintAlpha > 0.04f) {
                SwipeSkipHintBadge(
                    icon = CadenceIcons.SkipNext,
                    contentDescription = stringResource(R.string.action_next),
                    alpha = nextHintAlpha,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 10.dp)
                )
            }
        }

        ExpressiveArtworkFrame(
            track = track,
            artworkShape = artworkShape,
            isPlaying = isPlaying,
            decodeSizePx = decodeSizePx,
            modifier = Modifier
                .fillMaxSize()
                .aspectRatio(1f)
                .then(sharedElementModifier)
                .graphicsLayer {
                    val x = dragX.value
                    translationX = x
                    if (!performanceMode && maxVisualOffsetPx > 0f) {
                        val frac = (x / maxVisualOffsetPx).coerceIn(-1f, 1f)
                        rotationZ = frac * 3.5f
                        val scale = 1f - (abs(frac) * 0.04f)
                        scaleX = scale
                        scaleY = scale
                        alpha = 1f - (abs(frac) * 0.14f)
                    }
                }
        )
    }
}

@Composable
private fun SwipeSkipHintBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    alpha: Float,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
        border = androidx.compose.foundation.BorderStroke(
            width = CadenceBorders.width,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = CadenceBorders.CARD_ALPHA)
        ),
        modifier = modifier
            .size(40.dp)
            .graphicsLayer {
                this.alpha = alpha
                val s = 0.8f + (0.2f * alpha)
                scaleX = s
                scaleY = s
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
