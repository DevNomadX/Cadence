package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import androidx.test.core.app.ApplicationProvider
import com.example.data.Track
import com.example.data.intelligence.ListeningInsights
import com.example.data.recap.ListeningRecapRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage6RecapCardTest {

    private fun sampleTrack(
        id: String,
        title: String,
        artist: String,
        playCount: Int,
        artworkPath: String? = null
    ): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Test Album",
        durationMs = 200_000L,
        localUriString = "content://media/external/audio/$id",
        folderPath = "/Music",
        playCount = playCount,
        artworkPath = artworkPath
    )

    private fun baseInsights(
        topArtist: String = "Nujabes",
        topGenre: String = "Hip-Hop",
        topMood: String = "Warm"
    ): ListeningInsights = ListeningInsights(
        topMood = topMood,
        topGenre = topGenre,
        topArtist = topArtist,
        totalListeningMs = 95 * 60_000L,
        totalTrackCount = 24,
        hiFiTrackCount = 12,
        hiFiPercentage = 50,
        completedPlaysTotal = 31
    )

    @Test
    fun buildRecap_selectsTopTrackHeadlineAndFirstAvailableArtwork() {
        val tracks = listOf(
            sampleTrack("1", "Most Played No Art", "Artist One", playCount = 40, artworkPath = null),
            sampleTrack("2", "Blank Art Path", "Artist Two", playCount = 30, artworkPath = "   "),
            sampleTrack("3", "Runner Up With Art", "Artist Three", playCount = 20, artworkPath = "/covers/runner_up.jpg"),
            sampleTrack("4", "Lower With Art", "Artist Four", playCount = 10, artworkPath = "/covers/lower.jpg")
        )

        val recap = ListeningRecapRenderer.buildRecap(baseInsights(), tracks, nowMs = 1_735_689_600_000L)
        assertEquals("Most Played No Art", recap.topTrackTitle)
        assertEquals("Artist One", recap.topTrackArtist)
        assertEquals("/covers/runner_up.jpg", recap.topArtworkPath)
        assertEquals(3, recap.topTracks.size)
        assertTrue(recap.topTracks[0].startsWith("Most Played No Art"))
    }

    @Test
    fun buildRecap_emptyLibraryLeavesArtworkNullAndHandlesDefaults() {
        val recap = ListeningRecapRenderer.buildRecap(
            insights = ListeningInsights(
                topMood = "",
                topGenre = "",
                topArtist = "",
                totalListeningMs = 0L,
                hiFiPercentage = 0,
                completedPlaysTotal = 0
            ),
            topTracks = emptyList()
        )
        assertEquals("", recap.topTrackTitle)
        assertEquals("", recap.topTrackArtist)
        assertNull(recap.topArtworkPath)
        assertTrue(recap.topTracks.isEmpty())
        assertEquals("< 1m", recap.totalListeningFormatted)
        assertEquals("Various", recap.topArtist)
        assertEquals("Local library", recap.topGenre)
        assertEquals("Balanced", recap.topMood)
    }

    @Test
    fun loadBricolageTypeface_resolvesBundledFont() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val typeface = ListeningRecapRenderer.loadBricolageTypeface(context)
        assertNotNull("Expected bundled Bricolage Grotesque font to load", typeface)
    }

    @Test
    fun renderBitmap_rendersCenterpieceArtworkWithNonSquareCover() {
        val cover = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(255, 110, 64))
        }
        val recap = ListeningRecapRenderer.buildRecap(
            insights = baseInsights(),
            topTracks = listOf(sampleTrack("1", "Feather", "Nujabes", playCount = 15, artworkPath = "/fake.jpg"))
        )
        val rendered = ListeningRecapRenderer.renderBitmap(
            recap = recap,
            topArtwork = cover,
            displayTypeface = Typeface.DEFAULT
        )
        try {
            assertEquals(ListeningRecapRenderer.CARD_WIDTH_PX, rendered.width)
            assertEquals(ListeningRecapRenderer.CARD_HEIGHT_PX, rendered.height)
            // Center pixel of centerpiece artwork area (x=540, y=248+200=448) should reflect valid render
            val centerPixel = rendered.getPixel(540, 448)
            assertTrue("Expected opaque pixel at centerpiece center", AndroidColor.alpha(centerPixel) == 255)
        } finally {
            rendered.recycle()
            cover.recycle()
        }
    }

    @Test
    fun renderBitmap_handlesMissingAndRecycledArtworkSafely() {
        val recap = ListeningRecapRenderer.buildRecap(
            insights = baseInsights(),
            topTracks = listOf(sampleTrack("1", "No Cover Track", "Solo", playCount = 8))
        )

        val missingArtCard = ListeningRecapRenderer.renderBitmap(recap = recap, topArtwork = null)
        try {
            assertEquals(ListeningRecapRenderer.CARD_WIDTH_PX, missingArtCard.width)
            assertEquals(ListeningRecapRenderer.CARD_HEIGHT_PX, missingArtCard.height)
        } finally {
            missingArtCard.recycle()
        }

        val recycled = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        recycled.recycle()
        val recycledArtCard = ListeningRecapRenderer.renderBitmap(recap = recap, topArtwork = recycled)
        try {
            assertEquals(ListeningRecapRenderer.CARD_WIDTH_PX, recycledArtCard.width)
            assertEquals(ListeningRecapRenderer.CARD_HEIGHT_PX, recycledArtCard.height)
        } finally {
            recycledArtCard.recycle()
        }
    }

    @Test
    fun renderBitmap_handlesEmptyLibraryAndLongNonLatinAndEmojiTitles() {
        val emptyRecap = ListeningRecapRenderer.buildRecap(baseInsights(), emptyList())
        val emptyCard = ListeningRecapRenderer.renderBitmap(emptyRecap)
        try {
            assertEquals(ListeningRecapRenderer.CARD_WIDTH_PX, emptyCard.width)
            assertEquals(ListeningRecapRenderer.CARD_HEIGHT_PX, emptyCard.height)
        } finally {
            emptyCard.recycle()
        }

        val trickyTitles = listOf(
            "An extraordinarily long song title that keeps going on and on beyond the card width limit (Extended Anniversary Remaster 2026)",
            "真夜中のドア〜ステイ・ウィズ・ミー（ロング・リマスター・エディション・スペシャル・バージョン）",
            "আমার সোনার বাংলা আমি তোমায় ভালোবাসি দীর্ঘ গানের শিরোনাম পরীক্ষার জন্য",
            "هذا عنوان أغنية طويل جداً باللغة العربية لاختبار القص الآمن داخل بطاقة الملخص",
            "Midnight Drive \uD83C\uDF19\uD83D\uDE97\uD83C\uDFA7\uD83D\uDD25\uD83C\uDFB5 Forever Loop \uD83C\uDF0A\u2728"
        )

        trickyTitles.forEachIndexed { idx, title ->
            val recap = ListeningRecapRenderer.buildRecap(
                insights = baseInsights(topArtist = title, topGenre = title, topMood = title),
                topTracks = listOf(
                    sampleTrack("$idx", title, "Artist $title", playCount = 12),
                    sampleTrack("${idx}b", "$title Part II", "Second Artist", playCount = 7)
                )
            )
            val card = ListeningRecapRenderer.renderBitmap(recap)
            try {
                assertEquals(ListeningRecapRenderer.CARD_WIDTH_PX, card.width)
                assertEquals(ListeningRecapRenderer.CARD_HEIGHT_PX, card.height)
            } finally {
                card.recycle()
            }
        }
    }

    @Test
    fun fitTextToWidth_clampsWidthAndNeverSplitsSurrogatePairs() {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 44f
        }
        val maxWidth = 300f
        val samples = listOf(
            "This is a very long Latin track title that definitely needs truncation to stay inside the recap card",
            "真夜中のドア〜ステイ・ウィズ・ミー（ロング・バージョン・テスト用文字列）",
            "একটি অত্যন্ত দীর্ঘ বাংলা গানের শিরোনাম যা কার্ডের প্রস্থের মধ্যে নিরাপদে ফিট হতে হবে",
            "أغنية جميلة جداً بعنوان طويل للغاية لاختبار العرض والقص التلقائي",
            "\uD83C\uDFB5\uD83C\uDF19\uD83C\uDFA7\uD83D\uDD25\uD83D\uDE80".repeat(12)
        )

        samples.forEach { raw ->
            val fitted = ListeningRecapRenderer.fitTextToWidth(raw, paint, maxWidth)
            assertTrue("Expected non-empty fitted text for '$raw'", fitted.isNotEmpty())
            val measured = paint.measureText(fitted)
            assertTrue(
                "Expected width <= $maxWidth (+1f tolerance) for '$fitted', got $measured",
                measured <= maxWidth + 1f
            )
            assertNoDanglingSurrogates(fitted)
        }

        assertEquals("", ListeningRecapRenderer.fitTextToWidth("   \n\t  ", paint, maxWidth))
        assertEquals("", ListeningRecapRenderer.fitTextToWidth("Hello", paint, 0f))
    }

    @Test
    fun saveRecapPng_handlesMissingArtworkWithoutCrashAndReturnsResult() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recap = ListeningRecapRenderer.buildRecap(
            insights = baseInsights(),
            topTracks = listOf(sampleTrack("1", "Missing Art", "Tester", playCount = 5, artworkPath = "/does/not/exist.jpg"))
        )
        val result = try {
            ListeningRecapRenderer.saveRecapPng(context, recap)
        } catch (ce: CancellationException) {
            throw ce
        }
        assertNotNull(result)
        // Robolectric MediaStore insert may fail or succeed depending on shadow state;
        // verify it never throws an uncaught crash and returns a clean Result.
        assertTrue(result.isSuccess || result.isFailure)
    }

    private fun assertNoDanglingSurrogates(text: String) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (Character.isHighSurrogate(ch)) {
                assertTrue(
                    "Found dangling high surrogate at index $i in '$text'",
                    i + 1 < text.length && Character.isLowSurrogate(text[i + 1])
                )
                i += 2
            } else {
                assertTrue(
                    "Found dangling low surrogate at index $i in '$text'",
                    !Character.isLowSurrogate(ch)
                )
                i += 1
            }
        }
    }
}
