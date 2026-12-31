package com.example.ui.theme

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared spacing scale for Cadence's Material 3 Expressive layouts.
 * Replaces scattered inline dp literals with a single consistent rhythm.
 */
@Immutable
object CadenceSpacing {
    val xxs: Dp = 4.dp
    val xs: Dp = 8.dp
    val sm: Dp = 12.dp
    val md: Dp = 16.dp
    val lg: Dp = 20.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp

    /** Default horizontal inset for top-level scrolling screens. */
    val screenHorizontal: Dp = 20.dp

    /** Standard vertical gap between major editorial shelves/sections. */
    val sectionGap: Dp = 22.dp

    /** Minimum accessible interactive hit target size (Material & Android Accessibility). */
    val minTouchTarget: Dp = 48.dp

    /** Bottom scroll clearance keeping content above the floating mini player + nav dock. */
    val bottomContentClearance: Dp = 180.dp

    /** Standard bottom inset inside modal bottom sheets. */
    val sheetBottomPadding: Dp = 28.dp
}

/**
 * Unified corner radius tokens replacing ad-hoc 12/14/16/18/20/22/24/26/28/32 dp values.
 */
@Immutable
object CadenceRadii {
    val micro: Dp = 6.dp
    val extraSmall: Dp = 10.dp
    val thumbnail: Dp = 12.dp
    val small: Dp = 14.dp
    val row: Dp = 16.dp
    val medium: Dp = 18.dp
    val cardCompact: Dp = 20.dp
    val card: Dp = 22.dp
    val cardMedium: Dp = 24.dp
    val cardLarge: Dp = 28.dp
    val sheetTop: Dp = 32.dp
    val extraLarge: Dp = 36.dp
}

/**
 * Pre-allocated reusable [Shape] instances backed by [CadenceRadii] to avoid
 * repeated shape allocations during recomposition and scrolling.
 */
@Immutable
object CadenceShapes {
    val pill: Shape = CircleShape
    val micro: RoundedCornerShape = RoundedCornerShape(CadenceRadii.micro)
    val badge: RoundedCornerShape = RoundedCornerShape(CadenceRadii.extraSmall)
    val thumbnail: RoundedCornerShape = RoundedCornerShape(CadenceRadii.thumbnail)
    val small: RoundedCornerShape = RoundedCornerShape(CadenceRadii.small)
    val row: RoundedCornerShape = RoundedCornerShape(CadenceRadii.row)
    val medium: RoundedCornerShape = RoundedCornerShape(CadenceRadii.medium)
    val cardCompact: RoundedCornerShape = RoundedCornerShape(CadenceRadii.cardCompact)
    val card: RoundedCornerShape = RoundedCornerShape(CadenceRadii.card)
    val cardMedium: RoundedCornerShape = RoundedCornerShape(CadenceRadii.cardMedium)
    val cardLarge: RoundedCornerShape = RoundedCornerShape(CadenceRadii.cardLarge)
    val sheetTopCompact: RoundedCornerShape = RoundedCornerShape(
        topStart = CadenceRadii.cardLarge,
        topEnd = CadenceRadii.cardLarge
    )
    val sheetTop: RoundedCornerShape = RoundedCornerShape(
        topStart = CadenceRadii.sheetTop,
        topEnd = CadenceRadii.sheetTop
    )
}

/**
 * Shared border stroke dimensions & alpha defaults for M3 Expressive tonal cards.
 */
@Immutable
object CadenceBorders {
    val width: Dp = 1.dp
    val hairline: Dp = 0.5.dp
    val accentWidth: Dp = 2.dp
    const val SUBTLE_ALPHA: Float = 0.24f
    const val CARD_ALPHA: Float = 0.34f
    const val STRONG_ALPHA: Float = 0.44f
}

/**
 * Shared motion timings and spring physics tuned for expressive yet responsive feel.
 * All helper builders automatically collapse to [snap] when [LocalPerformanceMode] is active.
 */
@Immutable
object CadenceMotion {
    const val DURATION_FAST_MS: Int = 150
    const val DURATION_MEDIUM_MS: Int = 260
    const val DURATION_SLOW_MS: Int = 360
    const val PRESSED_SCALE: Float = 0.96f
    const val PRESSED_SCALE_SUBTLE: Float = 0.98f

    val emphasizedEasing: Easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    val standardEasing: Easing = FastOutSlowInEasing

    fun pressScaleSpec(performanceMode: Boolean): FiniteAnimationSpec<Float> =
        if (performanceMode) {
            snap()
        } else {
            spring(
                dampingRatio = 0.72f,
                stiffness = Spring.StiffnessMedium
            )
        }

    fun spatialSpringFloat(performanceMode: Boolean): FiniteAnimationSpec<Float> =
        if (performanceMode) {
            snap()
        } else {
            spring(
                dampingRatio = 0.8f,
                stiffness = Spring.StiffnessMediumLow
            )
        }

    fun fadeTween(performanceMode: Boolean, durationMs: Int = DURATION_MEDIUM_MS): AnimationSpec<Float> =
        if (performanceMode) {
            snap()
        } else {
            tween(durationMillis = durationMs, easing = standardEasing)
        }
}
