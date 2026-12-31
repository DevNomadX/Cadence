package com.example

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.Track
import com.example.data.toStableList
import com.example.ui.components.QueueSheetContent
import com.example.ui.components.buildStableQueueItemKeys
import com.example.ui.components.rememberListItemAnimationsEnabled
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import com.example.ui.theme.LocalPerformanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class Stage3ListAnimationsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun track(id: String, title: String = "Track $id") = Track(
        id = id,
        title = title,
        artist = "Artist",
        album = "Album",
        durationMs = 180_000L
    )

    @Test
    fun `buildStableQueueItemKeys returns empty for empty queue`() {
        assertTrue(buildStableQueueItemKeys(emptyList()).isEmpty())
    }

    @Test
    fun `buildStableQueueItemKeys assigns unique per-occurrence keys for duplicates`() {
        val queue = listOf(track("a"), track("b"), track("a"), track("c"), track("a"))
        val keys = buildStableQueueItemKeys(queue)

        assertEquals(listOf("a#0", "b#0", "a#1", "c#0", "a#2"), keys)
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun `buildStableQueueItemKeys preserves remaining keys on remove and reorder`() {
        val initial = listOf(track("a"), track("b"), track("a"), track("c"))
        val initialKeys = buildStableQueueItemKeys(initial)
        assertEquals(listOf("a#0", "b#0", "a#1", "c#0"), initialKeys)

        val afterRemoveB = listOf(track("a"), track("a"), track("c"))
        val afterRemoveKeys = buildStableQueueItemKeys(afterRemoveB)
        assertEquals(listOf("a#0", "a#1", "c#0"), afterRemoveKeys)

        val afterMoveCUp = listOf(track("a"), track("c"), track("b"), track("a"))
        val afterMoveKeys = buildStableQueueItemKeys(afterMoveCUp)
        assertEquals(listOf("a#0", "c#0", "b#0", "a#1"), afterMoveKeys)
    }

    @Test
    fun `rememberListItemAnimationsEnabled respects Performance Mode and system animator scale`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previousScale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)

        try {
            Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            var enabledNormal = false
            var enabledPerf = true
            composeRule.setContent {
                CompositionLocalProvider(LocalPerformanceMode provides false) {
                    enabledNormal = rememberListItemAnimationsEnabled()
                }
                CompositionLocalProvider(LocalPerformanceMode provides true) {
                    enabledPerf = rememberListItemAnimationsEnabled()
                }
            }
            composeRule.waitForIdle()
            assertTrue("Expected animations enabled in normal mode", enabledNormal)
            assertFalse("Expected animations disabled in Performance Mode", enabledPerf)
        } finally {
            Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, previousScale)
        }
    }

    @Test
    fun `rememberListItemAnimationsEnabled returns false when system animations are disabled`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previousScale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)

        try {
            Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            var enabledWithZeroScale = true
            composeRule.setContent {
                CompositionLocalProvider(LocalPerformanceMode provides false) {
                    enabledWithZeroScale = rememberListItemAnimationsEnabled()
                }
            }
            composeRule.waitForIdle()
            assertFalse(
                "Expected animations disabled when ANIMATOR_DURATION_SCALE is 0",
                enabledWithZeroScale
            )
        } finally {
            Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, previousScale)
        }
    }

    @Test
    fun `QueueSheetContent renders duplicate tracks and handles reorder and removal without crash`() {
        val tA = track("dup_a", "Echo One")
        val tB = track("dup_b", "Echo Two")
        val tC = track("dup_c", "Echo Three")
        val queueState = mutableStateOf(listOf(tA, tB, tA, tC).toStableList())
        val perfModeState = mutableStateOf(false)

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                CadenceTheme(
                    palette = ExpressivePalette.BERRY,
                    appearanceMode = AppearanceMode.LIGHT,
                    performanceMode = perfModeState.value
                ) {
                    QueueSheetContent(
                        queueTracks = queueState.value,
                        currentQueueIndex = 0,
                        isPlaying = true,
                        artworkShape = ExpressiveArtworkShape.SCALLOP,
                        onSelectQueueIndex = {},
                        onMoveItem = { _, _ -> },
                        onRemoveItem = { idx ->
                            queueState.value = queueState.value.toMutableList().apply { removeAt(idx) }.toStableList()
                        },
                        onClearQueue = {},
                        onSaveAsPlaylist = {}
                    )
                }
            }

            composeRule.mainClock.advanceTimeByFrame()
            composeRule.onNodeWithTag("queue_item_0").assertIsDisplayed()
            composeRule.onNodeWithTag("queue_item_1").assertIsDisplayed()
            composeRule.onNodeWithTag("queue_item_2").assertIsDisplayed()
            composeRule.onNodeWithTag("queue_item_3").assertIsDisplayed()

            // Reorder with duplicate tracks present
            composeRule.runOnIdle {
                queueState.value = listOf(tA, tC, tB, tA).toStableList()
            }
            composeRule.mainClock.advanceTimeBy(320L)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("queue_item_1").assertIsDisplayed()

            // Remove item while in Performance Mode (no animateItem node attached)
            composeRule.runOnIdle {
                perfModeState.value = true
                queueState.value = listOf(tA, tB, tA).toStableList()
            }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("queue_item_2").assertIsDisplayed()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }
}
