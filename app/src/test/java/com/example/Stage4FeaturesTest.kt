package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.AudioSettings
import com.example.data.Track
import com.example.data.intelligence.ListeningInsights
import com.example.data.playlist.M3uPlaylistCodec
import com.example.data.recap.ListeningRecapRenderer
import com.example.playback.CadencePlaybackService
import com.example.widget.CadencePlayerWidgetProvider
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage4FeaturesTest {

    private fun sampleTrack(
        id: String,
        title: String,
        artist: String,
        durationMs: Long = 180_000L,
        uri: String? = "content://media/external/audio/$id",
        folderPath: String = "/Music",
        playCount: Int = 0
    ): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Test Album",
        durationMs = durationMs,
        localUriString = uri,
        folderPath = folderPath,
        playCount = playCount
    )

    // --- M3U / M3U8 Playlist Codec ---

    @Test
    fun parseM3u_handlesBomCrlfExtInfAndComments() {
        val raw = "\uFEFF#EXTM3U\r\n" +
            "# custom comment ignored\r\n" +
            "#EXTINF:215,Daft Punk - Voyager\r\n" +
            "content://media/external/audio/1\r\n" +
            "#EXTINF:-1,Midnight City\r\n" +
            "/storage/emulated/0/Music/midnight_city.flac\r\n"

        val entries = M3uPlaylistCodec.parseM3u(raw)
        assertEquals(2, entries.size)
        assertEquals("content://media/external/audio/1", entries[0].pathOrUri)
        assertEquals("Daft Punk - Voyager", entries[0].displayTitle)
        assertEquals(215, entries[0].durationSec)

        assertEquals("/storage/emulated/0/Music/midnight_city.flac", entries[1].pathOrUri)
        assertEquals("Midnight City", entries[1].displayTitle)
        assertEquals(null, entries[1].durationSec)
    }

    @Test
    fun serializeM3u_roundTripsIntoParseM3u() {
        val tracks = listOf(
            sampleTrack("10", "Daydream", "Tycho", durationMs = 240_000L, uri = "content://audio/10"),
            sampleTrack("20", "Awake", "Tycho", durationMs = 283_000L, uri = "content://audio/20")
        )

        val serialized = M3uPlaylistCodec.serializeM3u(tracks)
        assertTrue(serialized.startsWith("#EXTM3U"))

        val parsed = M3uPlaylistCodec.parseM3u(serialized)
        val matched = M3uPlaylistCodec.matchEntriesToLibrary(parsed, tracks)
        assertEquals(listOf("10", "20"), matched.map { it.id })
    }

    @Test
    fun matchEntriesToLibrary_matchesByUriFileStemAndArtistTitleWithoutDuplicates() {
        val library = listOf(
            sampleTrack("1", "Starlight", "Muse", uri = "content://media/audio/starlight.mp3"),
            sampleTrack("2", "Sunset Lover", "Petit Biscuit", uri = "content://media/audio/sunset_lover.flac"),
            sampleTrack("3", "Breathe", "Pink Floyd", uri = "content://media/audio/track03.wav")
        )

        val raw = """
            #EXTM3U
            #EXTINF:240,Muse - Starlight
            content://media/audio/starlight.mp3
            #EXTINF:240,Muse - Starlight
            /other/folder/starlight.mp3
            #EXTINF:238,Unknown - Sunset Lover
            /music/sunset_lover.flac
            #EXTINF:163,Pink Floyd - Breathe
            /completely/different/name.wav
        """.trimIndent()

        val matched = M3uPlaylistCodec.matchEntriesToLibrary(M3uPlaylistCodec.parseM3u(raw), library)
        assertEquals(listOf("1", "2", "3"), matched.map { it.id })
    }

    // --- Monthly Listening Recap ---

    @Test
    fun buildRecap_formatsTimeAndRanksTopTracks() {
        val insights = ListeningInsights(
            topMood = "Chill",
            topGenre = "Electronic",
            topArtist = "Tycho",
            totalListeningMs = 155 * 60_000L,
            totalTrackCount = 42,
            hiFiTrackCount = 30,
            hiFiPercentage = 71,
            completedPlaysTotal = 58
        )
        val tracks = listOf(
            sampleTrack("a", "Low Plays", "Artist A", playCount = 3),
            sampleTrack("b", "Top Song", "Tycho", playCount = 24),
            sampleTrack("c", "Runner Up", "M83", playCount = 12),
            sampleTrack("d", "Third Place", "Bonobo", playCount = 9)
        )

        val recap = ListeningRecapRenderer.buildRecap(insights, tracks, nowMs = 1_735_689_600_000L)
        assertEquals("2h 35m", recap.totalListeningFormatted)
        assertEquals(58, recap.completedPlays)
        assertEquals("Tycho", recap.topArtist)
        assertEquals("Chill", recap.topMood)
        assertEquals("Electronic", recap.topGenre)
        assertEquals(71, recap.hiFiPercentage)
        assertEquals(3, recap.topTracks.size)
        assertTrue(recap.topTracks[0].startsWith("Top Song"))
        assertTrue(recap.topTracks[1].startsWith("Runner Up"))
        assertTrue(recap.topTracks[2].startsWith("Third Place"))
    }

    @Test
    fun renderBitmap_createsExpectedDimensions() {
        val recap = ListeningRecapRenderer.buildRecap(
            insights = ListeningInsights(
                topMood = "Focus",
                topGenre = "Ambient",
                topArtist = "Nils Frahm",
                totalListeningMs = 45 * 60_000L,
                hiFiPercentage = 88,
                completedPlaysTotal = 14
            ),
            topTracks = listOf(sampleTrack("1", "Says", "Nils Frahm", playCount = 7))
        )

        val bitmap = ListeningRecapRenderer.renderBitmap(recap)
        try {
            assertEquals(ListeningRecapRenderer.CARD_WIDTH_PX, bitmap.width)
            assertEquals(ListeningRecapRenderer.CARD_HEIGHT_PX, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    // --- Home Screen Widget ---

    @Test
    fun widget_sampleSizeAndSnapshotAndRemoteViewsWork() {
        assertEquals(1, CadencePlayerWidgetProvider.calculateInSampleSize(128, 128, 192))
        assertEquals(4, CadencePlayerWidgetProvider.calculateInSampleSize(768, 768, 192))
        assertEquals(8, CadencePlayerWidgetProvider.calculateInSampleSize(1600, 1200, 192))
        assertEquals(1, CadencePlayerWidgetProvider.calculateInSampleSize(0, 0, 192))

        val context = ApplicationProvider.getApplicationContext<Context>()
        CadencePlayerWidgetProvider.updateSnapshotAndRefresh(
            context = context,
            title = "Nightcall",
            artist = "Kavinsky",
            artworkPath = null,
            isPlaying = true
        )

        val snapshot = CadencePlayerWidgetProvider.readSnapshot(context)
        assertEquals("Nightcall", snapshot.title)
        assertEquals("Kavinsky", snapshot.artist)
        assertTrue(snapshot.isPlaying)

        val views = CadencePlayerWidgetProvider.buildRemoteViews(context, snapshot)
        assertNotNull(views)
        assertEquals(R.layout.widget_cadence_player, views.layoutId)
    }

    @Test
    fun widget_emptySnapshotFallsBackToAppNameAndIdleSubtitle() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        CadencePlayerWidgetProvider.updateSnapshotAndRefresh(
            context = context,
            title = "",
            artist = "",
            artworkPath = null,
            isPlaying = false
        )

        val snapshot = CadencePlayerWidgetProvider.readSnapshot(context)
        assertEquals(context.getString(R.string.app_name), snapshot.title)
        assertEquals(context.getString(R.string.widget_idle_subtitle), snapshot.artist)
        assertFalse(snapshot.isPlaying)
    }

    // --- Equal-Power Two-Player Crossfade ---

    @Test
    fun equalPowerCrossfadeGains_preservesConstantPowerAcrossCurve() {
        val (outStart, inStart) = CadencePlaybackService.computeEqualPowerCrossfadeGains(0f)
        assertEquals(1f, outStart, 0.001f)
        assertEquals(0f, inStart, 0.001f)

        val (outEnd, inEnd) = CadencePlaybackService.computeEqualPowerCrossfadeGains(1f)
        assertEquals(0f, outEnd, 0.001f)
        assertEquals(1f, inEnd, 0.001f)

        val expectedMid = (sqrt(2.0) / 2.0).toFloat()
        val (outMid, inMid) = CadencePlaybackService.computeEqualPowerCrossfadeGains(0.5f)
        assertEquals(expectedMid, outMid, 0.005f)
        assertEquals(expectedMid, inMid, 0.005f)

        for (step in 0..10) {
            val p = step / 10f
            val (o, i) = CadencePlaybackService.computeEqualPowerCrossfadeGains(p)
            val power = o * o + i * i
            assertTrue("Expected power ≈ 1.0 at p=$p, got $power", abs(power - 1f) < 0.005f)
        }
    }

    @Test
    fun playbackService_handlesWidgetIntentsAndCrossfadeToggleCleanly() {
        val controller = Robolectric.buildService(CadencePlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.applyAudioSettingsForTesting(AudioSettings(crossfadeDurationSec = 6))
            val toggleIntent = Intent(service, CadencePlaybackService::class.java).apply {
                action = CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE
            }
            val nextIntent = Intent(service, CadencePlaybackService::class.java).apply {
                action = CadencePlayerWidgetProvider.ACTION_NEXT
            }
            val prevIntent = Intent(service, CadencePlaybackService::class.java).apply {
                action = CadencePlayerWidgetProvider.ACTION_PREVIOUS
            }

            service.onStartCommand(toggleIntent, 0, 1)
            service.onStartCommand(nextIntent, 0, 2)
            service.onStartCommand(prevIntent, 0, 3)

            // Disabling crossfade cleanly resets/releases standby player
            service.applyAudioSettingsForTesting(AudioSettings(crossfadeDurationSec = 0))
            assertNotNull(service.playerForTesting)
        } finally {
            controller.destroy()
        }
    }
}
