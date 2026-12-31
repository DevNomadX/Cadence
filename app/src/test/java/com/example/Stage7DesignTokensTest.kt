package com.example

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BodyFontFamily
import com.example.ui.theme.CadenceRadii
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.CadenceTypeTokens
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.MonoFontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage7DesignTokensTest {

    private val density = Density(density = 1f, fontScale = 1f)
    private val sampleSize = Size(width = 200f, height = 200f)

    @Test
    fun cadenceRadii_areStrictlyOrdered() {
        val scale = listOf(
            CadenceRadii.micro,
            CadenceRadii.extraSmall,
            CadenceRadii.thumbnail,
            CadenceRadii.small,
            CadenceRadii.row,
            CadenceRadii.medium,
            CadenceRadii.cardCompact,
            CadenceRadii.card,
            CadenceRadii.cardMedium,
            CadenceRadii.cardLarge,
            CadenceRadii.sheetTop,
            CadenceRadii.extraLarge
        )
        for (i in 0 until scale.lastIndex) {
            assertTrue(
                "Expected ${scale[i]} < ${scale[i + 1]} at index $i",
                scale[i] < scale[i + 1]
            )
        }
    }

    @Test
    fun cadenceShapes_matchCadenceRadiiExactly() {
        val pairs = listOf(
            CadenceShapes.micro to CadenceRadii.micro,
            CadenceShapes.badge to CadenceRadii.extraSmall,
            CadenceShapes.thumbnail to CadenceRadii.thumbnail,
            CadenceShapes.small to CadenceRadii.small,
            CadenceShapes.row to CadenceRadii.row,
            CadenceShapes.medium to CadenceRadii.medium,
            CadenceShapes.cardCompact to CadenceRadii.cardCompact,
            CadenceShapes.card to CadenceRadii.card,
            CadenceShapes.cardMedium to CadenceRadii.cardMedium,
            CadenceShapes.cardLarge to CadenceRadii.cardLarge
        )
        pairs.forEach { (shape, radius) ->
            val expectedPx = with(density) { radius.toPx() }
            assertEquals(expectedPx, shape.topStart.toPx(sampleSize, density), 0.01f)
            assertEquals(expectedPx, shape.topEnd.toPx(sampleSize, density), 0.01f)
            assertEquals(expectedPx, shape.bottomStart.toPx(sampleSize, density), 0.01f)
            assertEquals(expectedPx, shape.bottomEnd.toPx(sampleSize, density), 0.01f)
        }

        val zeroPx = CornerSize(0.dp).toPx(sampleSize, density)
        val sheetCompactPx = with(density) { CadenceRadii.cardLarge.toPx() }
        assertEquals(sheetCompactPx, CadenceShapes.sheetTopCompact.topStart.toPx(sampleSize, density), 0.01f)
        assertEquals(sheetCompactPx, CadenceShapes.sheetTopCompact.topEnd.toPx(sampleSize, density), 0.01f)
        assertEquals(zeroPx, CadenceShapes.sheetTopCompact.bottomStart.toPx(sampleSize, density), 0.01f)
        assertEquals(zeroPx, CadenceShapes.sheetTopCompact.bottomEnd.toPx(sampleSize, density), 0.01f)

        val sheetTopPx = with(density) { CadenceRadii.sheetTop.toPx() }
        assertEquals(sheetTopPx, CadenceShapes.sheetTop.topStart.toPx(sampleSize, density), 0.01f)
        assertEquals(sheetTopPx, CadenceShapes.sheetTop.topEnd.toPx(sampleSize, density), 0.01f)
        assertEquals(zeroPx, CadenceShapes.sheetTop.bottomStart.toPx(sampleSize, density), 0.01f)
        assertEquals(zeroPx, CadenceShapes.sheetTop.bottomEnd.toPx(sampleSize, density), 0.01f)
    }

    @Test
    fun cadenceTypeTokens_useBundledFontsAndOrderedScale() {
        assertEquals(MonoFontFamily, CadenceTypeTokens.badgeMicro.fontFamily)
        assertEquals(MonoFontFamily, CadenceTypeTokens.badgeCompact.fontFamily)
        assertEquals(DisplayFontFamily, CadenceTypeTokens.sectionTitle.fontFamily)
        assertEquals(BodyFontFamily, CadenceTypeTokens.lyricLine.fontFamily)
        assertEquals(DisplayFontFamily, CadenceTypeTokens.lyricLineActive.fontFamily)

        assertTrue(CadenceTypeTokens.badgeMicro.fontSize >= 11.sp)
        assertTrue(CadenceTypeTokens.badgeCompact.fontSize >= 11.sp)
        assertTrue(CadenceTypeTokens.badgeCompact.fontSize < CadenceTypeTokens.lyricLine.fontSize)
        assertTrue(CadenceTypeTokens.lyricLine.fontSize < CadenceTypeTokens.lyricLineActive.fontSize)
        assertTrue(CadenceTypeTokens.lyricLineActive.fontSize < CadenceTypeTokens.sectionTitle.fontSize)

        listOf(
            CadenceTypeTokens.badgeMicro,
            CadenceTypeTokens.badgeCompact,
            CadenceTypeTokens.lyricLine,
            CadenceTypeTokens.lyricLineActive,
            CadenceTypeTokens.sectionTitle
        ).forEach { style ->
            assertTrue("Expected fontSize >= 11.sp for $style", style.fontSize >= 11.sp)
            assertTrue("Expected lineHeight >= fontSize for $style", style.lineHeight >= style.fontSize)
        }
    }
}
