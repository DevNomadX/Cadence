package com.example.ui.components

import android.provider.Settings
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import com.example.data.Track
import com.example.ui.theme.LocalPerformanceMode

private val CadenceListFadeInSpec = tween<Float>(durationMillis = 180)
private val CadenceListFadeOutSpec = tween<Float>(durationMillis = 140)
private val CadenceListPlacementSpec = spring(
    stiffness = Spring.StiffnessMediumLow,
    visibilityThreshold = IntOffset.VisibilityThreshold
)

/**
 * Returns whether Lazy list/grid item animations should run:
 * disabled whenever Performance Mode is active or system animator duration scale is 0.
 */
@Composable
fun rememberListItemAnimationsEnabled(): Boolean {
    val performanceMode = LocalPerformanceMode.current
    if (performanceMode) return false
    val context = LocalContext.current
    return remember(context) {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        scale != 0f
    }
}

/**
 * Attaches Compose `animateItem()` only when [enabled] is true so Performance Mode
 * incurs zero animation node overhead on low-RAM devices.
 */
fun Modifier.cadenceAnimateItem(
    scope: LazyItemScope,
    enabled: Boolean
): Modifier = if (!enabled) {
    this
} else {
    with(scope) {
        this@cadenceAnimateItem.animateItem(
            fadeInSpec = CadenceListFadeInSpec,
            placementSpec = CadenceListPlacementSpec,
            fadeOutSpec = CadenceListFadeOutSpec
        )
    }
}

/**
 * Produces stable, unique Lazy list keys for queue rows even when the same track
 * appears multiple times (e.g., `[A, B, A]` -> `["A#0", "B#0", "A#1"]`).
 * Reordering or removing other items keeps remaining keys unchanged so
 * `animateItem()` slides rows smoothly instead of flashing fade-out/in.
 */
internal fun buildStableQueueItemKeys(tracks: List<Track>): List<String> {
    if (tracks.isEmpty()) return emptyList()
    val counts = HashMap<String, Int>(tracks.size)
    return ArrayList<String>(tracks.size).apply {
        for (track in tracks) {
            val occurrence = counts[track.id] ?: 0
            counts[track.id] = occurrence + 1
            add("${track.id}#$occurrence")
        }
    }
}
