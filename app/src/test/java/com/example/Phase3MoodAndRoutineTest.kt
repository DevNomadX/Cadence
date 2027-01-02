package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.data.Track
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.RoutineMix
import com.example.data.intelligence.SmartMoodTag
import com.example.data.toStableList
import com.example.ui.screens.DiscoverForThisMomentShelf
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-normal-notround-any-420dpi")
class Phase3MoodAndRoutineTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val nowMs = 1_760_000_000_000L

    private fun track(
        id: String,
        artist: String = "Artist $id",
        genre: String = "Indie",
        bpm: Int = 96,
        format: String = "MP3",
        bitDepth: Int = 16,
        sampleRate: Int = 44100,
        playCount: Int = 0,
        isFavorite: Boolean = false,
        dateAdded: Long = nowMs - 86_400_000L,
        moodTags: List<SmartMoodTag> = emptyList(),
        album: String = "Album $id"
    ): Track = Track(
        id = id,
        title = "Song $id",
        artist = artist,
        album = album,
        genre = genre,
        durationMs = 210_000L,
        artworkPath = "/art/$album.jpg",
        codec = format,
        bitDepth = bitDepth,
        sampleRateHz = sampleRate,
        bitrateKbps = if (format == "FLAC") 1411 else 320,
        playCount = playCount,
        isFavorite = isFavorite,
        dateAdded = dateAdded,
        bpm = bpm,
        moodTags = moodTags.toStableList()
    )

    private fun richLibrary(): List<Track> = buildList {
        for (i in 1..6) {
            add(track("ln_$i", artist = "Nocturne $i", genre = "Ambient", bpm = 68 + i * 2, moodTags = listOf(SmartMoodTag.LATE_NIGHT), isFavorite = i <= 2))
            add(track("ac_$i", artist = "Folk $i", genre = "Folk", bpm = 86 + i * 3, moodTags = listOf(SmartMoodTag.ACOUSTIC)))
            add(track("sl_$i", artist = "Soul $i", genre = "Soul", bpm = 92 + i * 3, moodTags = listOf(SmartMoodTag.SOULFUL), playCount = 3))
            add(track("up_$i", artist = "Pulse $i", genre = "Electronic", bpm = 122 + i * 3, moodTags = listOf(SmartMoodTag.UPBEAT), format = "FLAC", bitDepth = 24, sampleRate = 96000))
        }
    }

    @Test
    fun `mood playlists cap at 6 per day deterministic per epochDay and rotate across days`() {
        val library = richLibrary()

        val day1A = RecommendationCore.buildMoodPlaylists(library, nowMs = nowMs, epochDay = 20_100L)
        val day1B = RecommendationCore.buildMoodPlaylists(library, nowMs = nowMs, epochDay = 20_100L)

        assertEquals(6, day1A.size)
        assertEquals(day1A.map { it.collectionId }, day1B.map { it.collectionId })
        assertTrue(day1A.all { it.tracks.size >= RecommendationCore.MIN_MOOD_COLLECTION_TRACKS })

        // Confirm rotation across subsequent days surfaces different sets/orders from the 10-collection pool
        val daySignatures = (20_100L..20_110L).map { day ->
            RecommendationCore.buildMoodPlaylists(library, nowMs = nowMs, epochDay = day)
                .map { it.collectionId }
        }.toSet()
        assertTrue("Expected daily rotation across 10-collection pool", daySignatures.size > 1)
    }

    @Test
    fun `mood playlists hide collections with fewer than 5 tracks`() {
        val smallMixed = listOf(
            track("u1", genre = "Dance", bpm = 128, moodTags = listOf(SmartMoodTag.UPBEAT)),
            track("u2", genre = "Dance", bpm = 130, moodTags = listOf(SmartMoodTag.UPBEAT)),
            track("u3", genre = "Dance", bpm = 132, moodTags = listOf(SmartMoodTag.UPBEAT)),
            track("u4", genre = "Dance", bpm = 134, moodTags = listOf(SmartMoodTag.UPBEAT))
        )
        val result = RecommendationCore.buildMoodPlaylists(smallMixed, nowMs = nowMs, epochDay = 20_100L)
        assertTrue("Expected all collections <5 tracks to be hidden", result.isEmpty())
    }

    @Test
    fun `small single-artist library relaxes 2-per-artist cap instead of hiding qualifying mood collection`() {
        val singleArtistTracks = (1..6).map { i ->
            track(
                id = "sa_$i",
                artist = "Solo Artist",
                genre = "Acoustic",
                bpm = 90 + i,
                moodTags = listOf(SmartMoodTag.ACOUSTIC),
                album = "Solo Album $i"
            )
        }
        val result = RecommendationCore.buildMoodPlaylists(singleArtistTracks, nowMs = nowMs, epochDay = 20_100L)
        val acoustic = result.firstOrNull { it.collectionId == SmartMoodTag.ACOUSTIC.id }
        assertTrue("Single-artist 6-track mood must still appear", acoustic != null)
        assertEquals(6, acoustic!!.tracks.size)
    }

    @Test
    fun `routine mixes populate real-data reasonLine and per-card refresh rotates only targeted routine`() {
        val library = richLibrary()
        val baseline = RecommendationCore.buildRoutineMixes(
            tracks = library,
            nowMs = nowMs,
            localHourOfDay = 10,
            dayOfWeek = Calendar.TUESDAY
        )
        assertTrue(baseline.isNotEmpty())
        assertTrue(baseline.all { it.reasonLine.isNotBlank() })
        assertTrue(baseline.first().reasonLine.contains("BPM"))

        val target = baseline.last()
        val targetId = target.type.id
        val refreshed = RecommendationCore.buildRoutineMixes(
            tracks = library,
            nowMs = nowMs,
            localHourOfDay = 10,
            dayOfWeek = Calendar.TUESDAY,
            routineRefreshNonces = mapOf(targetId to 3)
        )
        // Sibling cards before the refreshed card stay identical
        for (i in 0 until baseline.lastIndex) {
            assertEquals(
                "Sibling routine ${baseline[i].type.id} should not shift when refreshing $targetId",
                baseline[i].tracks.map { it.id },
                refreshed[i].tracks.map { it.id }
            )
        }
        assertNotEquals(
            "Targeted routine $targetId should rotate on per-card refresh",
            target.tracks.map { it.id },
            refreshed.last().tracks.map { it.id }
        )
    }

    @Test
    fun `For This Moment active card is wider renders reason line and 48dp refresh button calls back`() {
        val mixes = RecommendationCore.buildRoutineMixes(
            tracks = richLibrary(),
            nowMs = nowMs,
            localHourOfDay = 10,
            dayOfWeek = Calendar.TUESDAY
        )
        val activeMix = mixes[0]
        val inactiveMix = mixes[1]
        var refreshedMix: RoutineMix? = null

        composeRule.setContent {
            CadenceTheme(
                palette = ExpressivePalette.MATCHA,
                appearanceMode = AppearanceMode.DARK
            ) {
                DiscoverForThisMomentShelf(
                    routineMixes = listOf(activeMix, inactiveMix),
                    artworkShape = ExpressiveArtworkShape.SQUIRCLE,
                    onPlayRoutineMix = {},
                    onInspectInTuneMix = {},
                    onRefreshRoutineMix = { refreshedMix = it }
                )
            }
        }

        val activeBounds = composeRule.onNodeWithTag("discover_routine_card_${activeMix.type.id}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inactiveBounds = composeRule.onNodeWithTag("discover_routine_card_${inactiveMix.type.id}")
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Active routine card (${activeBounds.width}) should be wider than inactive (${inactiveBounds.width})",
            activeBounds.width > inactiveBounds.width
        )
        composeRule.onNodeWithTag("discover_routine_reason_${activeMix.type.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("discover_routine_art_${activeMix.type.id}").assertIsDisplayed()

        val refreshNode = composeRule.onNodeWithTag("discover_routine_refresh_${activeMix.type.id}")
            .assertIsDisplayed()
        val refreshBounds = refreshNode.getUnclippedBoundsInRoot()
        assertTrue("Refresh touch target width >= 48.dp", refreshBounds.width >= 48.dp)
        assertTrue("Refresh touch target height >= 48.dp", refreshBounds.height >= 48.dp)

        refreshNode.performClick()
        composeRule.waitForIdle()
        assertEquals(activeMix.type.id, refreshedMix?.type?.id)
        assertFalse(activeMix.reasonLine.isBlank())
    }
}
