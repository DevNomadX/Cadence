package com.example

import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.data.lyrics.LyricLine
import com.example.data.lyrics.LyricWord
import com.example.data.toStableList
import com.example.ui.components.ArtworkSwipeDirection
import com.example.ui.components.computeLyricLineProgress
import com.example.ui.components.resolveArtworkSwipeDirection
import com.example.ui.screens.resolveAlbumGridColumns
import com.example.ui.screens.toggleTrackSelection
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ScallopedCircleShape
import com.example.ui.theme.SoftCloverShape
import com.example.ui.theme.SuperellipseSquircleShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage2OverhaulTest {

    @Test
    fun `artwork shape morph returns cached shape at playing state and distinct morphed shapes when paused`() {
        ExpressiveArtworkShape.entries.forEach { shape ->
            val playing = shape.toMorphedShape(1f)
            val paused = shape.toMorphedShape(0f)
            assertSame(shape.toComposeShape(), playing)
            assertNotEquals("Paused shape for $shape should gently morph", playing, paused)
        }
        assertTrue(ExpressiveArtworkShape.SCALLOP.toMorphedShape(0f) is ScallopedCircleShape)
        assertTrue(ExpressiveArtworkShape.SQUIRCLE.toMorphedShape(0f) is SuperellipseSquircleShape)
        assertTrue(ExpressiveArtworkShape.CLOVER.toMorphedShape(0f) is SoftCloverShape)
        assertTrue(ExpressiveArtworkShape.ARCH.toMorphedShape(0f) is RoundedCornerShape)
    }

    @Test
    fun `artwork morph target respects Performance Mode and quantization bounds`() {
        assertEquals(1f, ExpressiveArtworkShape.targetMorphProgress(isPlaying = true, performanceMode = false))
        assertEquals(0f, ExpressiveArtworkShape.targetMorphProgress(isPlaying = false, performanceMode = false))
        assertEquals(1f, ExpressiveArtworkShape.targetMorphProgress(isPlaying = false, performanceMode = true))

        assertEquals(0f, ExpressiveArtworkShape.quantizeMorphProgress(-0.5f))
        assertEquals(1f, ExpressiveArtworkShape.quantizeMorphProgress(1.5f))
        val mid = ExpressiveArtworkShape.quantizeMorphProgress(0.502f)
        assertEquals(0.5f, mid, 0.001f)
    }

    @Test
    fun `resolveArtworkSwipeDirection maps left to NEXT and right to PREVIOUS with threshold guard`() {
        assertEquals(ArtworkSwipeDirection.NEXT, resolveArtworkSwipeDirection(totalDragPx = -120f, thresholdPx = 100f))
        assertEquals(ArtworkSwipeDirection.PREVIOUS, resolveArtworkSwipeDirection(totalDragPx = 120f, thresholdPx = 100f))
        assertEquals(ArtworkSwipeDirection.NONE, resolveArtworkSwipeDirection(totalDragPx = -60f, thresholdPx = 100f))
        assertEquals(ArtworkSwipeDirection.NONE, resolveArtworkSwipeDirection(totalDragPx = 60f, thresholdPx = 100f))
        assertEquals(ArtworkSwipeDirection.NONE, resolveArtworkSwipeDirection(totalDragPx = -100f, thresholdPx = 0f))
    }

    @Test
    fun `computeLyricLineProgress interpolates word-synced and line-synced spans accurately`() {
        val lineSynced = LyricLine(timestampMs = 10_000L, text = "Hello world")
        assertEquals(0f, computeLyricLineProgress(lineSynced, 14_000L, 9_500L), 0.001f)
        assertEquals(0.5f, computeLyricLineProgress(lineSynced, 14_000L, 12_000L), 0.001f)
        assertEquals(1f, computeLyricLineProgress(lineSynced, 14_000L, 15_000L), 0.001f)

        val wordSynced = LyricLine(
            timestampMs = 5_000L,
            text = "Fade away",
            words = listOf(
                LyricWord(text = "Fade ", startTimeMs = 5_000L, endTimeMs = 6_000L),
                LyricWord(text = "away", startTimeMs = 6_000L, endTimeMs = 7_000L)
            ).toStableList()
        )
        assertEquals(0.5f, computeLyricLineProgress(wordSynced, 10_000L, 6_000L), 0.001f)

        val unsynced = LyricLine(timestampMs = null, text = "Plain line")
        assertEquals(0f, computeLyricLineProgress(unsynced, 5_000L, 2_000L), 0.001f)
    }

    @Test
    fun `resolveAlbumGridColumns scales cleanly across compact medium and expanded widths`() {
        assertEquals(2, resolveAlbumGridColumns(360f))
        assertEquals(2, resolveAlbumGridColumns(411f))
        assertEquals(3, resolveAlbumGridColumns(600f))
        assertEquals(3, resolveAlbumGridColumns(768f))
        assertEquals(4, resolveAlbumGridColumns(840f))
        assertEquals(4, resolveAlbumGridColumns(1200f))
    }

    @Test
    fun `toggleTrackSelection adds and removes IDs idempotently`() {
        val step1 = toggleTrackSelection(emptySet(), "t1")
        assertEquals(setOf("t1"), step1)
        val step2 = toggleTrackSelection(step1, "t2")
        assertEquals(setOf("t1", "t2"), step2)
        val step3 = toggleTrackSelection(step2, "t1")
        assertEquals(setOf("t2"), step3)
    }
}
