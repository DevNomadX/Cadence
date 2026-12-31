package com.example

import com.example.data.Track
import com.example.data.intelligence.ListeningHistoryInput
import com.example.data.intelligence.LocalMoodAndAffinityEngine
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.MusicIntelligenceRequest
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.SmartMoodTag
import com.example.data.intelligence.TimeOfDayCategory
import com.example.data.intelligence.TrackIntelligenceCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3AlgorithmTest {

    private val nowMs = 1_760_000_000_000L
    private val oneDayMs = RecommendationCore.ONE_DAY_MS

    @Test
    fun smoothedCompletionRate_followsLaplaceFormulaAndClamps() {
        assertEquals(0.5, RecommendationCore.smoothedCompletionRate(0.0, 0.0), 1e-6)
        assertEquals(2.0 / 3.0, RecommendationCore.smoothedCompletionRate(1.0, 1.0), 1e-6)
        assertEquals(1.0 / 3.0, RecommendationCore.smoothedCompletionRate(0.0, 1.0), 1e-6)
        assertEquals(11.0 / 12.0, RecommendationCore.smoothedCompletionRate(10.0, 10.0), 1e-6)
        assertEquals(1.0 / 12.0, RecommendationCore.smoothedCompletionRate(0.0, 10.0), 1e-6)
        assertEquals(2.0 / 3.0, RecommendationCore.smoothedCompletionRate(5.0, 1.0), 1e-6)
        assertEquals(0.5, RecommendationCore.smoothedCompletionRate(-2.0, -5.0), 1e-6)
    }

    @Test
    fun decayFactor30d_hasExactThirtyDayHalfLife() {
        assertEquals(1.0, RecommendationCore.decayFactor30d(0L, nowMs), 1e-6)
        assertEquals(1.0, RecommendationCore.decayFactor30d(nowMs, nowMs), 1e-6)
        assertEquals(1.0, RecommendationCore.decayFactor30d(nowMs + oneDayMs, nowMs), 1e-6)
        assertEquals(0.5, RecommendationCore.decayFactor30d(nowMs - 30L * oneDayMs, nowMs), 1e-6)
        assertEquals(0.25, RecommendationCore.decayFactor30d(nowMs - 60L * oneDayMs, nowMs), 1e-6)
        assertEquals(0.125, RecommendationCore.decayFactor30d(nowMs - 90L * oneDayMs, nowMs), 1e-6)
    }

    @Test
    fun oldSkipsPenalizeLessThanRecentSkips_andOldCompletionsBoostLessThanRecentCompletions() {
        val recentSkipped = Track(
            id = "skip_recent",
            title = "Recent Skip",
            artist = "Artist A",
            album = "Test",
            durationMs = 180_000L,
            playCount = 6,
            completedPlayCount = 0,
            skipCount = 6,
            lastPlayedAt = nowMs - 2L * oneDayMs
        )
        val oldSkipped = recentSkipped.copy(
            id = "skip_old",
            title = "Old Skip",
            lastPlayedAt = nowMs - 60L * oneDayMs
        )

        val recentSkipBreakdown = RecommendationCore.computeAffinityBreakdown(
            track = recentSkipped,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            maxLibraryPlays = 10
        )
        val oldSkipBreakdown = RecommendationCore.computeAffinityBreakdown(
            track = oldSkipped,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            maxLibraryPlays = 10
        )
        assertTrue(
            "Old skips (${oldSkipBreakdown.skipPenalty}) must penalize less than recent skips (${recentSkipBreakdown.skipPenalty})",
            oldSkipBreakdown.skipPenalty < recentSkipBreakdown.skipPenalty
        )

        val recentCompleted = Track(
            id = "comp_recent",
            title = "Recent Complete",
            artist = "Artist B",
            album = "Test",
            durationMs = 180_000L,
            playCount = 8,
            completedPlayCount = 8,
            skipCount = 0,
            lastPlayedAt = nowMs - 2L * oneDayMs
        )
        val oldCompleted = recentCompleted.copy(
            id = "comp_old",
            title = "Old Complete",
            lastPlayedAt = nowMs - 90L * oneDayMs
        )

        val recentCompBreakdown = RecommendationCore.computeAffinityBreakdown(
            track = recentCompleted,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            maxLibraryPlays = 10
        )
        val oldCompBreakdown = RecommendationCore.computeAffinityBreakdown(
            track = oldCompleted,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            maxLibraryPlays = 10
        )
        assertTrue(
            "Old completions (${oldCompBreakdown.completionSignal}) must boost less than recent completions (${recentCompBreakdown.completionSignal})",
            oldCompBreakdown.completionSignal < recentCompBreakdown.completionSignal
        )
    }

    @Test
    fun dailyPicks_ranksFirstRotatesByDateWithinTop30AndPreservesThreeBuckets() {
        val tracks = buildList {
            // 12 high-affinity favorites (different artists so spacing never blocks)
            repeat(12) { i ->
                add(
                    Track(
                        id = "fav_$i",
                        title = "Favorite $i",
                        artist = "Fav Artist $i",
                        album = "Favs",
                        durationMs = 180_000L,
                        playCount = 12 - (i / 3),
                        completedPlayCount = 12 - (i / 3),
                        skipCount = 0,
                        isFavorite = true,
                        lastPlayedAt = nowMs - (3L + i) * oneDayMs
                    )
                )
            }
            // 10 forgotten gems (old high-affinity tracks, 25-34 days ago)
            repeat(10) { i ->
                add(
                    Track(
                        id = "gem_$i",
                        title = "Gem $i",
                        artist = "Gem Artist $i",
                        album = "Gems",
                        durationMs = 180_000L,
                        playCount = 5,
                        completedPlayCount = 5,
                        skipCount = 0,
                        isFavorite = false,
                        lastPlayedAt = nowMs - (25L + i) * oneDayMs
                    )
                )
            }
            // 10 under-played tracks (0-1 plays)
            repeat(10) { i ->
                add(
                    Track(
                        id = "new_$i",
                        title = "New $i",
                        artist = "New Artist $i",
                        album = "New",
                        durationMs = 180_000L,
                        playCount = i % 2,
                        completedPlayCount = 0,
                        skipCount = 0,
                        isFavorite = false,
                        lastPlayedAt = if (i % 2 == 0) 0L else nowMs - 5L * oneDayMs
                    )
                )
            }
            // 10 heavily skipped low-ranked tracks (must stay outside top 30)
            repeat(10) { i ->
                add(
                    Track(
                        id = "bad_$i",
                        title = "Bad $i",
                        artist = "Bad Artist $i",
                        album = "Bad",
                        durationMs = 180_000L,
                        playCount = 10,
                        completedPlayCount = 0,
                        skipCount = 10,
                        isFavorite = false,
                        lastPlayedAt = nowMs - 1L * oneDayMs
                    )
                )
            }
        }

        val dayA = 20_300L
        val dayB = 20_301L
        val dayC = 20_302L

        val picksA1 = RecommendationCore.generateDailyPicks(
            tracks = tracks,
            targetSize = 6,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            epochDay = dayA
        )
        val picksA2 = RecommendationCore.generateDailyPicks(
            tracks = tracks,
            targetSize = 6,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            epochDay = dayA
        )
        val picksB = RecommendationCore.generateDailyPicks(
            tracks = tracks,
            targetSize = 6,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            epochDay = dayB
        )
        val picksC = RecommendationCore.generateDailyPicks(
            tracks = tracks,
            targetSize = 6,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            epochDay = dayC
        )

        // Same day = exact same picks
        assertEquals(picksA1.trackIds.items, picksA2.trackIds.items)
        // Consecutive days rotate
        assertNotEquals(picksA1.trackIds.items, picksB.trackIds.items)
        assertNotEquals(picksB.trackIds.items, picksC.trackIds.items)

        // 3 buckets preserved with 60/25/15 largest-remainder rounding (4 / 1 / 1)
        assertEquals(6, picksA1.trackIds.size)
        assertEquals(4, picksA1.favoritesCount)
        assertEquals(1, picksA1.forgottenGemsCount)
        assertEquals(1, picksA1.underPlayedCount)
        assertEquals(4, picksB.favoritesCount)
        assertEquals(1, picksB.forgottenGemsCount)
        assertEquals(1, picksB.underPlayedCount)

        // Low-ranked tracks outside top 30 never appear across any day
        val combined = (picksA1.trackIds.items + picksB.trackIds.items + picksC.trackIds.items).toSet()
        assertTrue(
            "Heavily skipped low-ranked tracks outside top 30 must never appear in Daily Picks: $combined",
            combined.none { it.startsWith("bad_") }
        )
    }

    @Test
    fun musicIntelligenceEngine_neverGuessesBpmFromTitles_andUnifiesMoodSystem() {
        val engine = MusicIntelligenceEngine()
        val unknownBpmTrack = Track(
            id = "no_bpm_techno",
            title = "Fast Techno Workout Run",
            artist = "Runner",
            album = "Cardio Mix",
            genre = "Techno",
            bpm = 0,
            durationMs = 195_000L
        )

        // Direct engine helpers keep BPM unknown
        assertEquals(0, engine.effectiveBpmFor(unknownBpmTrack))
        assertEquals("unknown", engine.energyLevelFor(0))

        // TrackIntelligenceCache preserves unknown BPM (0) instead of coercing to 45
        TrackIntelligenceCache.clearForTesting()
        val cachedSnapshot = TrackIntelligenceCache.getOrBuildSnapshot(listOf(unknownBpmTrack), engine)
        val cached = cachedSnapshot.vectorsById[unknownBpmTrack.id]!!
        assertEquals(0, cached.effectiveBpm)
        assertEquals("unknown", cached.energyLevel)

        // Full offline recommendation JSON keeps BPM unknown and never fabricates BPM values in reasons
        val output = engine.analyzeAndRecommend(
            request = MusicIntelligenceRequest(targetMood = "energetic", maxTracks = 5, nowMs = nowMs),
            history = ListeningHistoryInput(),
            libraryTracks = listOf(unknownBpmTrack)
        )
        assertEquals(0, output.tempoDescriptors.dominantBpmRange.min)
        assertEquals(0, output.tempoDescriptors.dominantBpmRange.max)
        assertEquals("unknown", output.tempoDescriptors.descriptor)
        assertTrue(output.tempoDescriptors.tempoInferred)
        assertEquals("unknown", output.recommendedTracks.first().tempoDescriptor)
        assertFalse(output.recommendedTracks.first().reason.contains("BPM"))

        // Mood vector delegates to LocalMoodAndAffinityEngine (single mood system)
        val directMoodScores = LocalMoodAndAffinityEngine.computeMoodAffinityScores(
            title = unknownBpmTrack.title,
            album = unknownBpmTrack.album,
            artist = unknownBpmTrack.artist,
            genre = unknownBpmTrack.genre,
            bpm = 0
        )
        val vector = engine.moodVectorFor(unknownBpmTrack)
        assertTrue((directMoodScores[SmartMoodTag.UPBEAT] ?: 0f) > (directMoodScores[SmartMoodTag.LATE_NIGHT] ?: 0f))
        assertTrue((vector["energetic"] ?: 0.0) > (vector["nocturnal"] ?: 0.0))

        // Word-boundary safety propagates from LocalMoodAndAffinityEngine ("meditation" must NOT match "edit")
        val meditationTrack = Track(
            id = "meditate",
            title = "Morning Meditation",
            artist = "Calm Artist",
            album = "Quiet",
            genre = "",
            bpm = 0,
            durationMs = 180_000L
        )
        val meditationVec = engine.moodVectorFor(meditationTrack)
        assertEquals(meditationVec["energetic"] ?: 0.0, meditationVec["nocturnal"] ?: 0.0, 1e-6)
    }
}
