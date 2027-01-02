package com.example.data.intelligence

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import com.example.data.Track
import com.example.data.recap.MonthlyListeningRecap
import com.example.data.recap.RecapPeriod
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Keep
@Immutable
data class MusicIntelligenceRequest(
    val seedTrackId: String? = null,
    val targetMood: String? = null,
    val energyFilter: String? = null,
    val discoveryBalance: Float = 0.5f,
    val maxTracks: Int = 12,
    val timeOfDay: String? = currentTimeOfDayBucket(),
    val nowMs: Long = System.currentTimeMillis()
)

@Keep
@Immutable
data class ListeningHistoryInput(
    val recentTrackIds: List<String> = emptyList(),
    val skippedTrackIds: List<String> = emptyList(),
    val favoriteTrackIds: List<String> = emptyList(),
    val topGenres: List<String> = emptyList()
)

@Keep
@Immutable
data class PlaylistProfile(
    val suggestedTitle: String,
    val suggestedPalette: String,
    val cohesionScore: Double
)

@Keep
@Immutable
data class MoodClassification(
    val mood: String,
    val confidence: Double,
    val energyLevel: String,
    val valence: String
)

@Keep
@Immutable
data class BpmRange(
    val min: Int,
    val max: Int
)

@Keep
@Immutable
data class TempoDescriptors(
    val dominantBpmRange: BpmRange,
    val descriptor: String,
    val pacingCurve: String,
    val tempoInferred: Boolean
)

@Keep
@Immutable
data class RecommendedTrack(
    val rank: Int,
    val trackId: String,
    val score: Double,
    val moodTag: String,
    val tempoDescriptor: String,
    val reason: String
)

@Keep
@Immutable
data class MusicIntelligenceOutput(
    val schemaVersion: String,
    val playlistProfile: PlaylistProfile,
    val moodClassifications: List<MoodClassification>,
    val tempoDescriptors: TempoDescriptors,
    val recommendedTracks: List<RecommendedTrack>,
    val rawJson: String
)

fun currentTimeOfDayBucket(hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String =
    when (hourOfDay) {
        in 5..11 -> "morning"
        in 12..16 -> "afternoon"
        in 17..21 -> "evening"
        else -> "late_night"
    }

/**
 * Offline, zero-server Music Intelligence Engine for Cadence.
 *
 * Exposes the exact System Prompt and RFC 8259 JSON Input/Output schema for seamless
 * local playlist generation directly against Cadence's Room Track library and listening history.
 * Runs deterministically on-device with zero network or server dependencies, and produces/parses
 * strict JSON compatible with on-device LLM runtimes.
 */
@Keep
class MusicIntelligenceEngine {

    /**
     * Serializes request parameters, listening history, and Room Track metadata into the exact
     * RFC 8259 JSON input payload expected by the Music Intelligence Engine contract.
     */
    fun buildInputJson(
        request: MusicIntelligenceRequest,
        history: ListeningHistoryInput,
        libraryTracks: List<Track>
    ): String {
        val root = JSONObject()

        val reqObj = JSONObject().apply {
            put("seedTrackId", request.seedTrackId ?: JSONObject.NULL)
            put("targetMood", request.targetMood ?: JSONObject.NULL)
            put("energyFilter", request.energyFilter ?: JSONObject.NULL)
            put("discoveryBalance", request.discoveryBalance.coerceIn(0f, 1f).toDouble())
            put("maxTracks", request.maxTracks.coerceIn(1, 50))
            put("timeOfDay", request.timeOfDay ?: JSONObject.NULL)
            put("nowMs", request.nowMs)
        }
        root.put("request", reqObj)

        val historyObj = JSONObject().apply {
            put("recentTrackIds", JSONArray(history.recentTrackIds))
            put("skippedTrackIds", JSONArray(history.skippedTrackIds))
            put("favoriteTrackIds", JSONArray(history.favoriteTrackIds))
            put("topGenres", JSONArray(history.topGenres))
        }
        root.put("listeningHistory", historyObj)

        val tracksArr = JSONArray()
        for (t in libraryTracks) {
            tracksArr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("artist", t.artist)
                    put("album", t.album)
                    put("genre", t.genre.ifBlank { t.genreTag })
                    put("bpm", t.resolvedBpm)
                    put("durationMs", t.durationMs)
                    put("playCount", t.playCount)
                    put("completedPlayCount", t.completedPlayCount)
                    put("skipCount", t.skipCount)
                    put("lastPlayedAt", t.lastPlayedAt)
                    put("dateAdded", t.dateAdded)
                    put("isFavorite", t.isFavorite)
                    put("isHiFi", t.isHiFi)
                }
            )
        }
        root.put("libraryTracks", tracksArr)

        return root.toString()
    }

    /**
     * Derives a ListeningHistoryInput directly from Room Track records plus session skip history.
     */
    fun deriveListeningHistory(
        libraryTracks: List<Track>,
        skippedTrackIds: List<String> = emptyList()
    ): ListeningHistoryInput {
        val recent = libraryTracks
            .filter { it.lastPlayedAt > 0L }
            .sortedByDescending { it.lastPlayedAt }
            .take(15)
            .map { it.id }

        val favorites = libraryTracks
            .filter { it.isFavorite }
            .map { it.id }

        val topGenres = libraryTracks
            .filter { RecommendationCore.isEligibleInsightGenre(it.genre) }
            .groupBy { it.genre.trim() }
            .entries
            .sortedByDescending { (_, list) ->
                list.sumOf { it.playCount + it.completedPlayCount * 2 + if (it.isFavorite) 3 else 0 }
            }
            .take(5)
            .map { it.key }

        return ListeningHistoryInput(
            recentTrackIds = recent,
            skippedTrackIds = skippedTrackIds.distinct(),
            favoriteTrackIds = favorites,
            topGenres = topGenres
        )
    }

    /**
     * Executes full offline local music intelligence analysis directly from Cadence's Track list
     * and returns a parsed, verified MusicIntelligenceOutput along with its strict RFC 8259 rawJson.
     */
    fun analyzeAndRecommend(
        request: MusicIntelligenceRequest,
        history: ListeningHistoryInput,
        libraryTracks: List<Track>
    ): MusicIntelligenceOutput {
        val cleanTracks = libraryTracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        if (cleanTracks.isEmpty()) {
            return parseOutputJson(buildEmptyOutputJson().toString(), emptySet())
        }
        // Warm/reuse versioned memoization snapshot so repeated Tune Mix & Match Mood calls stay fast
        TrackIntelligenceCache.getOrBuildSnapshot(cleanTracks, this)
        val inputJson = buildInputJson(request, history, cleanTracks)
        val outputJson = generateOfflineRecommendationJson(inputJson)
        val validIds = cleanTracks.mapTo(HashSet(cleanTracks.size)) { it.id }
        return parseOutputJson(outputJson, validIds)
    }

    /**
     * Builds the 6-section local Discover feed (Made for you, Smart Mix, Rediscover,
     * Forgotten favorites, Continue the vibe, Explore your library) using only local
     * metadata and listening history, deduplicating tracks across sections where possible.
     */
    fun generateDiscoverFeed(
        libraryTracks: List<Track>,
        currentTrackId: String? = null,
        skippedTrackIds: List<String> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        shuffleNonce: Int = 0,
        maxTracksPerSection: Int = 10,
        tuneConfig: DiscoverTuneConfig = DiscoverTuneConfig(),
        localHourOfDay: Int = LocalMoodAndAffinityEngine.currentLocalHour(nowMs),
        totalListeningMs: Long = 0L,
        historyProfile: ListeningHistoryProfile? = null,
        feedback: List<TrackFeedbackRecord> = emptyList(),
        playEvents: List<PlayEventRecord> = emptyList(),
        routineRefreshNonces: Map<String, Int> = emptyMap()
    ): DiscoverFeed = DiscoverFeedGenerator(this).generate(
        libraryTracks = libraryTracks,
        currentTrackId = currentTrackId,
        skippedTrackIds = skippedTrackIds,
        nowMs = nowMs,
        shuffleNonce = shuffleNonce,
        maxTracksPerSection = maxTracksPerSection,
        tuneConfig = tuneConfig,
        localHourOfDay = localHourOfDay,
        totalListeningMs = totalListeningMs,
        historyProfile = historyProfile,
        feedback = feedback,
        playEvents = playEvents,
        routineRefreshNonces = routineRefreshNonces
    )

    /**
     * Generates a tuned Smart Mix session via [RecommendationCore], filtering actively suppressed
     * tracks and applying fading artist/genre penalties and `play_events` history before selection.
     */
    fun buildSmartMixSession(
        eligibleTracks: List<Track>,
        tuneConfig: DiscoverTuneConfig,
        seedTrackId: String? = null,
        excludedTrackIds: Set<String> = emptySet(),
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.fromHour(
            LocalMoodAndAffinityEngine.currentLocalHour(nowMs)
        ),
        targetSize: Int = RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE,
        historyProfile: ListeningHistoryProfile? = null,
        feedback: List<TrackFeedbackRecord> = emptyList()
    ): Pair<RecommendationResult, MusicIntelligenceOutput> {
        val rawClean = eligibleTracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        val directPenalties = TrackFeedbackDecay.buildDirectPenaltyMap(feedback, nowMs)
        val softPenalties = TrackFeedbackDecay.buildSoftPenaltyMap(rawClean, directPenalties)
        val clean = TrackFeedbackDecay.filterUnsuppressed(rawClean, directPenalties)
        if (clean.isEmpty()) {
            val emptyResult = RecommendationResult(
                trackIds = com.example.data.StableList(),
                scoresByTrackId = com.example.data.StableMap(),
                favoritesCount = 0,
                forgottenGemsCount = 0,
                underPlayedCount = 0,
                waterfallFallbackCount = 0
            )
            val emptyOutput = RecommendationCore.buildTunedSmartMixOutput(
                orderedTracks = emptyList(),
                scoresByTrackId = emptyMap(),
                tuneConfig = tuneConfig,
                seedTrack = null,
                timeOfDay = timeOfDay
            )
            return emptyResult to emptyOutput
        }
        val effectiveSeedId = seedTrackId?.takeIf { id -> clean.any { it.id == id } }
        val generated = RecommendationCore.generateSessionMix(
            tracks = clean,
            signals = signals,
            nowMs = nowMs,
            timeOfDay = timeOfDay,
            tuneConfig = tuneConfig,
            seedTrackId = effectiveSeedId,
            excludedTrackIds = excludedTrackIds,
            targetSize = targetSize,
            historyProfile = historyProfile,
            feedbackPenalties = softPenalties
        )
        val byId = clean.associateBy { it.id }
        val orderedTracks = generated.trackIds.mapNotNull { byId[it] }
        val seedTrack = effectiveSeedId?.let { byId[it] }
        val output = RecommendationCore.buildTunedSmartMixOutput(
            orderedTracks = orderedTracks,
            scoresByTrackId = generated.scoresByTrackId,
            tuneConfig = tuneConfig,
            seedTrack = seedTrack,
            timeOfDay = timeOfDay
        )
        return generated to output
    }

    /** Builds an offline Song Radio queue routed through [MusicIntelligenceEngine]. */
    fun buildSongRadio(
        seedTrack: Track,
        libraryTracks: List<Track>,
        playEvents: List<PlayEventRecord> = emptyList(),
        feedback: List<TrackFeedbackRecord> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        maxTracks: Int = SongRadioBuilder.DEFAULT_MAX_RADIO_TRACKS
    ): SongRadioResult = SongRadioBuilder.buildRadio(
        seedTrack = seedTrack,
        libraryTracks = libraryTracks,
        playEvents = playEvents,
        feedback = feedback,
        nowMs = nowMs,
        maxTracks = maxTracks
    )

    /** Computes Home Daily Picks routed through [MusicIntelligenceEngine] with feedback, history, and discovery balance. */
    fun buildDailyPicks(
        tracks: List<Track>,
        signals: List<PlaybackSignal> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        timeOfDay: TimeOfDayCategory = TimeOfDayCategory.AFTERNOON,
        epochDay: Long? = null,
        targetSize: Int = RecommendationCore.DAILY_PICKS_MAX_SIZE,
        historyProfile: ListeningHistoryProfile? = null,
        feedback: List<TrackFeedbackRecord> = emptyList(),
        discoveryBalance: Float = 0.5f
    ): RecommendationResult = RecommendationCore.generateDailyPicks(
        tracks = tracks,
        signals = signals,
        nowMs = nowMs,
        timeOfDay = timeOfDay,
        epochDay = epochDay,
        targetSize = targetSize,
        historyProfile = historyProfile,
        feedback = feedback,
        discoveryBalance = discoveryBalance
    )

    /**
     * Computes Mood Collections routed through [MusicIntelligenceEngine] with pre-lock
     * `track_feedback` suppression, soft artist/genre penalties, `historyProfile`, and discovery balance.
     */
    fun buildMoodPlaylists(
        tracks: List<Track>,
        nowMs: Long = System.currentTimeMillis(),
        localHourOfDay: Int = LocalMoodAndAffinityEngine.currentLocalHour(nowMs),
        maxTracksPerMood: Int = RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE,
        historyProfile: ListeningHistoryProfile? = null,
        feedback: List<TrackFeedbackRecord> = emptyList(),
        discoveryBalance: Float = 0.5f
    ): List<MoodSmartPlaylist> {
        val directPenalties = TrackFeedbackDecay.buildDirectPenaltyMap(feedback, nowMs)
        val unsuppressedTracks = TrackFeedbackDecay.filterUnsuppressed(tracks, directPenalties)
        val softPenalties = TrackFeedbackDecay.buildSoftPenaltyMap(tracks, directPenalties)
        return LocalMoodAndAffinityEngine.buildMoodSmartPlaylists(
            tracks = unsuppressedTracks,
            nowMs = nowMs,
            localHourOfDay = localHourOfDay,
            maxTracksPerMood = maxTracksPerMood,
            historyProfile = historyProfile,
            feedbackPenalties = softPenalties,
            discoveryBalance = discoveryBalance
        )
    }

    /** Computes library-wide [ListeningInsights] via the single [RecommendationCore] source of truth. */
    fun buildListeningInsights(
        tracks: List<Track>,
        totalListeningMs: Long = 0L
    ): ListeningInsights = RecommendationCore.computeListeningInsights(
        tracks = tracks,
        totalListeningMs = totalListeningMs
    )

    /**
     * Computes a time-windowed Weekly (last 7 days) or Monthly (last 30 days) recap directly from
     * `play_events`, aligned with [buildListeningInsights] on Hi-Fi (`Track.isHiFi`), excluded
     * genres/artists, and duration formatting. Hi-Fi % is strictly scoped to unique tracks played
     * within the selected window.
     */
    fun buildPeriodRecap(
        period: RecapPeriod,
        playEvents: List<PlayEventRecord>,
        tracks: List<Track>,
        nowMs: Long = System.currentTimeMillis()
    ): MonthlyListeningRecap {
        val windowMs = period.days * RecommendationCore.ONE_DAY_MS
        val cutoffMs = nowMs - windowMs
        val windowEvents = playEvents.filter { event ->
            event.trackId.isNotBlank() &&
                event.startedAt in cutoffMs..nowMs &&
                event.outcome != PlayEventRecord.OUTCOME_ERROR
        }

        val tracksById = tracks.associateBy { it.id }
        val totalHeardMs = windowEvents.sumOf { it.heardMs.coerceAtLeast(0L) }
        val completedPlays = windowEvents.count { it.outcome == PlayEventRecord.OUTCOME_COMPLETED }
        val formattedTime = formatRecapDuration(totalHeardMs)

        val eventCountByTrack = HashMap<String, Int>()
        val heardMsByTrack = HashMap<String, Long>()
        for (event in windowEvents) {
            val heard = event.heardMs.coerceAtLeast(0L)
            heardMsByTrack[event.trackId] = (heardMsByTrack[event.trackId] ?: 0L) + heard
            if (event.outcome != PlayEventRecord.OUTCOME_EARLY_SKIP) {
                eventCountByTrack[event.trackId] = (eventCountByTrack[event.trackId] ?: 0) + 1
            }
        }

        val windowPlayedTracks = eventCountByTrack.keys.mapNotNull { tracksById[it] }
        val rankedTracks = eventCountByTrack.keys
            .mapNotNull { id -> tracksById[id]?.let { track -> track to (eventCountByTrack[id] ?: 0) } }
            .sortedWith(
                compareByDescending<Pair<Track, Int>> { it.second }
                    .thenByDescending { heardMsByTrack[it.first.id] ?: 0L }
                    .thenByDescending { it.first.completedPlayCount }
            )
            .map { it.first }

        val topTrack = rankedTracks.firstOrNull()
        val rankedNames = rankedTracks
            .take(3)
            .map { track ->
                val artist = track.artist.ifBlank { "Unknown Artist" }
                "${track.title} — $artist"
            }
        val centerpieceArtwork = rankedTracks
            .firstOrNull { !it.artworkPath.isNullOrBlank() }
            ?.artworkPath

        val artistWeight = HashMap<String, Long>()
        val genreWeight = HashMap<String, Long>()
        val moodWeight = HashMap<String, Long>()
        for (event in windowEvents) {
            if (event.outcome == PlayEventRecord.OUTCOME_EARLY_SKIP) continue
            val weight = event.heardMs.coerceAtLeast(0L)
            if (weight <= 0L) continue
            val track = tracksById[event.trackId] ?: continue
            val artist = track.artist.trim()
            if (RecommendationCore.isEligibleInsightArtist(artist)) {
                artistWeight[artist] = (artistWeight[artist] ?: 0L) + weight
            }
            val genre = track.genre.trim()
            if (RecommendationCore.isEligibleInsightGenre(genre)) {
                genreWeight[genre] = (genreWeight[genre] ?: 0L) + weight
            }
            val mood = RecommendationCore.resolvePrimaryInsightMood(track).trim()
            if (mood.isNotEmpty()) {
                moodWeight[mood] = (moodWeight[mood] ?: 0L) + weight
            }
        }

        val hiFiPercent = if (windowPlayedTracks.isEmpty()) {
            0
        } else {
            val hiFiCount = windowPlayedTracks.count { RecommendationCore.isHiFiTrack(it) }
            ((hiFiCount.toDouble() / windowPlayedTracks.size.toDouble()) * 100.0)
                .roundToInt()
                .coerceIn(0, 100)
        }

        val rangeLabel = formatPeriodLabel(period, cutoffMs, nowMs)

        return MonthlyListeningRecap(
            monthLabel = rangeLabel,
            totalListeningFormatted = formattedTime,
            completedPlays = completedPlays,
            topArtist = artistWeight.maxByOrNull { it.value }?.key ?: "Various",
            topGenre = genreWeight.maxByOrNull { it.value }?.key ?: "Local library",
            topMood = moodWeight.maxByOrNull { it.value }?.key
                ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
                ?: "Balanced",
            hiFiPercentage = hiFiPercent,
            topTracks = rankedNames,
            topArtworkPath = centerpieceArtwork,
            topTrackTitle = topTrack?.title?.trim().orEmpty(),
            topTrackArtist = topTrack?.artist?.trim().orEmpty(),
            period = period,
            totalListeningMs = totalHeardMs
        )
    }

    private fun formatPeriodLabel(period: RecapPeriod, startMs: Long, endMs: Long): String {
        val dayFmt = SimpleDateFormat("MMM d", Locale.getDefault())
        return when (period) {
            RecapPeriod.WEEKLY -> "${dayFmt.format(Date(startMs))} – ${dayFmt.format(Date(endMs))}"
            RecapPeriod.MONTHLY -> SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date(endMs))
        }
    }

    fun buildTrackCuesForLockedSection(
        category: DiscoverCategory,
        lockedTracks: List<Track>,
        libraryTracks: List<Track>,
        anchorTrackId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        tuneConfig: DiscoverTuneConfig = DiscoverTuneConfig(),
        shuffleNonce: Int = 0,
        playEvents: List<PlayEventRecord> = emptyList()
    ): Map<String, String> = DiscoverFeedGenerator(this).buildTrackCuesForLockedTracks(
        category = category,
        lockedTracks = lockedTracks,
        libraryTracks = libraryTracks,
        anchorTrackId = anchorTrackId,
        nowMs = nowMs,
        tuneConfig = tuneConfig,
        shuffleNonce = shuffleNonce,
        playEvents = playEvents
    )

    internal fun effectiveBpmFor(track: Track): Int =
        if (track.resolvedBpm > 0) track.resolvedBpm.coerceIn(45, 200) else 0

    internal fun energyLevelFor(bpm: Int): String = when {
        bpm <= 0 -> "unknown"
        bpm < 90 -> "low"
        bpm <= 116 -> "medium"
        else -> "high"
    }

    internal fun moodVectorFor(track: Track): Map<String, Double> =
        computeTrackMoodVector(track.genre, track.title, track.album, effectiveBpmFor(track), track.artist)

    internal fun moodSimilarity(a: Map<String, Double>, b: Map<String, Double>): Double =
        cosineMoodSimilarity(a, b)

    /**
     * Accepts a raw JSON input string matching the engine Input Schema and outputs a strictly
     * valid RFC 8259 JSON string matching the Required Output JSON Schema with zero server calls.
     */
    fun generateOfflineRecommendationJson(inputJson: String): String {
        val root = JSONObject(inputJson)
        val reqObj = root.optJSONObject("request") ?: JSONObject()
        val historyObj = root.optJSONObject("listeningHistory") ?: JSONObject()
        val tracksArr = root.optJSONArray("libraryTracks") ?: JSONArray()

        val seedTrackId = reqObj.optString("seedTrackId", "").takeIf { it.isNotBlank() && !reqObj.isNull("seedTrackId") }
        val rawTargetMood = reqObj.optString("targetMood", "").takeIf { it.isNotBlank() && !reqObj.isNull("targetMood") }
        val energyFilter = reqObj.optString("energyFilter", "").trim().lowercase(Locale.ROOT)
            .takeIf { it in setOf("low", "medium", "high") && !reqObj.isNull("energyFilter") }
        val discoveryBalance = reqObj.optDouble("discoveryBalance", 0.5)
            .takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.5
        val maxTracks = reqObj.optInt("maxTracks", 12).coerceIn(1, 50)
        val timeOfDay = reqObj.optString("timeOfDay", "").takeIf { it.isNotBlank() && !reqObj.isNull("timeOfDay") }
        val nowMs = reqObj.optLong("nowMs", System.currentTimeMillis()).takeIf { it > 0L } ?: System.currentTimeMillis()

        val recentIds = historyObj.optJSONArray("recentTrackIds").toStringList()
        val skippedIds = historyObj.optJSONArray("skippedTrackIds").toStringList().toSet()
        val favoriteIds = historyObj.optJSONArray("favoriteTrackIds").toStringList().toSet()
        val topGenres = historyObj.optJSONArray("topGenres").toStringList()
            .map { it.lowercase(Locale.ROOT) }
            .toSet()

        val candidates = ArrayList<CandidateTrack>(tracksArr.length())
        val seenCandidateIds = HashSet<String>(tracksArr.length())
        for (i in 0 until tracksArr.length()) {
            val obj = tracksArr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            if (id.isEmpty() || !seenCandidateIds.add(id)) continue
            val title = obj.optString("title", "Untitled")
            val artist = obj.optString("artist", "Unknown Artist")
            val album = obj.optString("album", "")
            val genre = obj.optString("genre", "")
            val rawBpm = obj.optInt("bpm", 0)
            val durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L)
            val playCount = obj.optInt("playCount", 0).coerceAtLeast(0)
            val completedPlayCount = obj.optInt("completedPlayCount", 0).coerceAtLeast(0)
            val skipCount = obj.optInt("skipCount", 0).coerceAtLeast(0)
            val lastPlayedAt = obj.optLong("lastPlayedAt", 0L)
            val dateAdded = obj.optLong("dateAdded", 0L)
            val isFavorite = obj.optBoolean("isFavorite", false) || id in favoriteIds
            val isHiFi = obj.optBoolean("isHiFi", false)

            val inferred = rawBpm <= 0
            val effectiveBpm = if (inferred) 0 else rawBpm.coerceIn(45, 200)
            val tempoDesc = classifyTempoDescriptor(effectiveBpm)
            val moodScores = computeTrackMoodVector(genre, title, album, effectiveBpm, artist)
            val primaryMood = moodScores.maxByOrNull { it.value }?.key ?: "calm"

            candidates += CandidateTrack(
                id = id,
                title = title,
                artist = artist,
                album = album,
                genre = genre,
                bpm = effectiveBpm,
                bpmInferred = inferred,
                tempoDescriptor = tempoDesc,
                playCount = playCount,
                completedPlayCount = completedPlayCount,
                skipCount = skipCount,
                lastPlayedAt = lastPlayedAt,
                dateAdded = dateAdded,
                isFavorite = isFavorite,
                isHiFi = isHiFi,
                moodScores = moodScores,
                primaryMood = primaryMood
            )
        }

        if (candidates.isEmpty()) {
            return buildEmptyOutputJson().toString()
        }

        val seedTrack = seedTrackId?.let { id -> candidates.firstOrNull { it.id == id } }
        val normalizedTargetMood = normalizeRequestedMood(rawTargetMood, timeOfDay, seedTrack)
        val anchorBpm = seedTrack?.bpm?.takeIf { it > 0 } ?: when (energyFilter) {
            "low" -> 76
            "medium" -> 102
            "high" -> 128
            else -> targetBpmForContext(normalizedTargetMood, timeOfDay)
        }
        val maxPlayCount = candidates.maxOf { it.playCount }.coerceAtLeast(1)
        val recentTopThree = recentIds.take(3).toSet()

        val scored = candidates.map { c ->
            val isSeed = seedTrack != null && c.id == seedTrack.id

            // 1. Mood, Energy & Context Alignment (35%)
            val targetAffinity = c.moodScores[normalizedTargetMood] ?: 0.45
            val seedMoodSimilarity = if (seedTrack != null) {
                cosineMoodSimilarity(c.moodScores, seedTrack.moodScores)
            } else {
                targetAffinity
            }
            val timeAffinity = timeOfDayAlignment(c.bpm, c.primaryMood, timeOfDay)
            val energyBonus = if (energyFilter != null) {
                val trackEnergy = energyLevelFor(c.bpm)
                when {
                    trackEnergy == "unknown" -> 0.0
                    trackEnergy == energyFilter -> 0.16
                    (energyFilter == "low" && trackEnergy == "high") ||
                        (energyFilter == "high" && trackEnergy == "low") -> -0.22
                    else -> -0.04
                }
            } else {
                0.0
            }
            val moodAlignment = (targetAffinity * 0.50 + seedMoodSimilarity * 0.30 + timeAffinity * 0.20 + energyBonus)
                .coerceIn(0.0, 1.0)

            // 2. Tempo & Flow Continuity (22%) — neutral when either BPM is unknown
            val hasBothBpms = c.bpm > 0 && anchorBpm > 0
            val bpmDelta = if (hasBothBpms) abs(c.bpm - anchorBpm) else -1
            val tempoContinuity = if (!hasBothBpms) {
                0.5
            } else {
                when {
                    bpmDelta <= 8 -> 1.0
                    bpmDelta <= 15 -> 0.88 - ((bpmDelta - 8) * 0.015)
                    bpmDelta <= 30 -> 0.72 - ((bpmDelta - 15) * 0.02)
                    else -> (0.42 - ((bpmDelta - 30) * 0.008)).coerceAtLeast(0.15)
                }
            }

            // 3. Unified RecommendationCore affinity scoring blended with Familiar vs Fresh balance (26%)
            val coreTimeOfDay = when (timeOfDay) {
                "morning" -> TimeOfDayCategory.MORNING
                "afternoon" -> TimeOfDayCategory.AFTERNOON
                "evening" -> TimeOfDayCategory.EVENING
                "late_night" -> TimeOfDayCategory.LATE_NIGHT
                else -> TimeOfDayCategory.fromHour(LocalMoodAndAffinityEngine.currentLocalHour(nowMs))
            }
            val syntheticTrack = Track(
                id = c.id,
                title = c.title,
                artist = c.artist,
                album = c.album,
                genre = c.genre,
                durationMs = 180_000L,
                bpm = c.bpm,
                playCount = c.playCount,
                completedPlayCount = c.completedPlayCount,
                skipCount = c.skipCount,
                lastPlayedAt = c.lastPlayedAt,
                dateAdded = c.dateAdded,
                isFavorite = c.isFavorite,
                codec = if (c.isHiFi) "FLAC" else "MP3"
            )
            val coreBreakdown = RecommendationCore.computeAffinityBreakdown(
                track = syntheticTrack,
                nowMs = nowMs,
                timeOfDay = coreTimeOfDay,
                maxLibraryPlays = maxPlayCount,
                sessionSkipped = c.id in skippedIds && !isSeed
            )
            val genreMatch = if (c.genre.lowercase(Locale.ROOT) in topGenres) 0.12 else 0.0
            val hiFiMicroBoost = if (c.isHiFi) 0.03 else 0.0
            val familiarityScore = (coreBreakdown.score.toDouble() + genreMatch + hiFiMicroBoost)
                .coerceIn(0.0, 1.0)

            val ageMs = if (c.lastPlayedAt > 0L) (nowMs - c.lastPlayedAt).coerceAtLeast(0L) else Long.MAX_VALUE
            val unplayedOrStaleBonus = when {
                c.playCount == 0 -> 0.42
                ageMs >= SEVEN_DAYS_MS -> 0.34
                ageMs >= ONE_DAY_MS -> 0.16
                else -> 0.0
            }
            val freshDiscoveryScore = (
                0.36 + unplayedOrStaleBonus +
                    coreBreakdown.completionSignal.toDouble() * 0.40 +
                    hiFiMicroBoost -
                    coreBreakdown.skipPenalty.toDouble() * 0.90
                ).coerceIn(0.0, 1.0)

            val affinity = ((1.0 - discoveryBalance) * familiarityScore + discoveryBalance * freshDiscoveryScore)
                .coerceIn(0.0, 1.0)

            // 4. Recency & Skip Adjustment derived from RecommendationCore (17%)
            val playedWithinSixHours = c.lastPlayedAt > 0L && ageMs in 0L..SIX_HOURS_MS
            val freshness = (
                0.78 +
                    coreBreakdown.recencyAdjustment.toDouble() * 0.90 -
                    (if (c.id in recentTopThree && !isSeed) 0.14 else 0.0) -
                    (if (isSeed) 0.0 else coreBreakdown.skipPenalty.toDouble() * 0.75)
                ).coerceIn(0.08, 1.0)

            var composite = (
                moodAlignment * 0.35 +
                    tempoContinuity * 0.22 +
                    affinity * 0.26 +
                    freshness * 0.17
                ).coerceIn(0.0, 1.0)

            if (isSeed) {
                composite = (composite * 0.30 + 0.69).coerceIn(0.95, 0.99)
            }

            val reason = buildConciseReason(
                candidate = c,
                isSeed = isSeed,
                bpmDelta = bpmDelta,
                targetMood = normalizedTargetMood,
                wasDampenedForRecency = (c.id in recentTopThree || playedWithinSixHours) && !isSeed,
                wasSkipped = (c.id in skippedIds || c.skipCount >= 2) && !isSeed
            )

            ScoredCandidate(
                candidate = c,
                score = round2(composite),
                reason = reason
            )
        }.sortedWith(compareByDescending<ScoredCandidate> { it.score }.thenBy { it.candidate.id })

        // Select top maxTracks with artist-spacing diversity so consecutive tracks avoid repeating artist
        val selected = selectWithArtistSpacing(scored, maxTracks)

        // Compute pacing curve & optionally order non-seed tracks for smooth energy flow
        val pacingCurve = determinePacingCurve(normalizedTargetMood, timeOfDay)
        val ordered = applyPacingFlow(selected, seedTrackId, pacingCurve)
        if (ordered.isEmpty()) {
            return buildEmptyOutputJson().toString()
        }

        val anyInferred = ordered.any { it.candidate.bpmInferred }
        val knownBpms = ordered.map { it.candidate.bpm }.filter { it > 0 }
        val minBpm = knownBpms.minOrNull() ?: 0
        val maxBpm = knownBpms.maxOrNull() ?: 0
        val avgBpmRaw = if (knownBpms.isNotEmpty()) knownBpms.average() else 0.0
        val avgBpm = if (avgBpmRaw.isFinite()) avgBpmRaw.roundToInt() else 0
        val dominantDescriptor = classifyTempoDescriptor(avgBpm)

        val moodClassifications = aggregateMoodClassifications(ordered, normalizedTargetMood)
        val primaryMood = moodClassifications.firstOrNull()?.mood ?: normalizedTargetMood
        val paletteId = paletteForMood(primaryMood)
        val cohesionScore = computeCohesionScore(ordered, minBpm, maxBpm, knownBpms.size)
        val suggestedTitle = generatePlaylistTitle(primaryMood, timeOfDay, seedTrack)

        val outRoot = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put(
                "playlistProfile",
                JSONObject().apply {
                    put("suggestedTitle", suggestedTitle)
                    put("suggestedPalette", paletteId)
                    put("cohesionScore", round2(cohesionScore))
                }
            )
            put(
                "moodClassifications",
                JSONArray().apply {
                    moodClassifications.forEach { m ->
                        put(
                            JSONObject().apply {
                                put("mood", m.mood)
                                put("confidence", round2(m.confidence))
                                put("energyLevel", m.energyLevel)
                                put("valence", m.valence)
                            }
                        )
                    }
                }
            )
            put(
                "tempoDescriptors",
                JSONObject().apply {
                    put(
                        "dominantBpmRange",
                        JSONObject().apply {
                            put("min", minBpm)
                            put("max", maxBpm)
                        }
                    )
                    put("descriptor", dominantDescriptor)
                    put("pacingCurve", pacingCurve)
                    put("tempoInferred", anyInferred)
                }
            )
            put(
                "recommendedTracks",
                JSONArray().apply {
                    ordered.forEachIndexed { idx, item ->
                        put(
                            JSONObject().apply {
                                put("rank", idx + 1)
                                put("trackId", item.candidate.id)
                                put("score", item.score)
                                put("moodTag", item.candidate.primaryMood)
                                put("tempoDescriptor", item.candidate.tempoDescriptor)
                                put("reason", item.reason)
                            }
                        )
                    }
                }
            )
        }

        return outRoot.toString(2)
    }

    /**
     * Parses and validates a JSON string conforming to the Music Intelligence Output Schema.
     * Drops any trackId not present in validTrackIds when provided, guaranteeing zero hallucinated IDs.
     */
    fun parseOutputJson(
        rawJson: String,
        validTrackIds: Set<String>? = null
    ): MusicIntelligenceOutput {
        val cleaned = rawJson
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val root = JSONObject(cleaned)
        val schemaVersion = root.optString("schemaVersion", SCHEMA_VERSION)

        val profileObj = root.optJSONObject("playlistProfile") ?: JSONObject()
        val profile = PlaylistProfile(
            suggestedTitle = profileObj.optString("suggestedTitle", "Cadence Smart Mix")
                .ifBlank { "Cadence Smart Mix" },
            suggestedPalette = profileObj.optString("suggestedPalette", "matcha")
                .takeIf { it in VALID_PALETTES } ?: "matcha",
            cohesionScore = profileObj.optDouble("cohesionScore", 0.0)
                .takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
        )

        val moodsArr = root.optJSONArray("moodClassifications") ?: JSONArray()
        val moods = buildList {
            for (i in 0 until moodsArr.length()) {
                val obj = moodsArr.optJSONObject(i) ?: continue
                add(
                    MoodClassification(
                        mood = obj.optString("mood", "calm"),
                        confidence = obj.optDouble("confidence", 0.75)
                            .takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.75,
                        energyLevel = obj.optString("energyLevel", "medium"),
                        valence = obj.optString("valence", "neutral")
                    )
                )
            }
        }

        val tempoObj = root.optJSONObject("tempoDescriptors") ?: JSONObject()
        val rangeObj = tempoObj.optJSONObject("dominantBpmRange") ?: JSONObject()
        val tempoDescriptors = TempoDescriptors(
            dominantBpmRange = BpmRange(
                min = rangeObj.optInt("min", 0),
                max = rangeObj.optInt("max", 0)
            ),
            descriptor = tempoObj.optString("descriptor", "downtempo_chill"),
            pacingCurve = tempoObj.optString("pacingCurve", "steady"),
            tempoInferred = tempoObj.optBoolean("tempoInferred", false)
        )

        val recArr = root.optJSONArray("recommendedTracks") ?: JSONArray()
        val seen = HashSet<String>()
        val recommendations = buildList {
            for (i in 0 until recArr.length()) {
                val obj = recArr.optJSONObject(i) ?: continue
                val trackId = obj.optString("trackId", "").trim()
                if (trackId.isEmpty()) continue
                if (validTrackIds != null && trackId !in validTrackIds) continue
                if (!seen.add(trackId)) continue
                add(
                    RecommendedTrack(
                        rank = size + 1,
                        trackId = trackId,
                        score = obj.optDouble("score", 0.5)
                            .takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.5,
                        moodTag = obj.optString("moodTag", "calm"),
                        tempoDescriptor = obj.optString("tempoDescriptor", "downtempo_chill"),
                        reason = obj.optString("reason", "Matched mood and flow")
                    )
                )
            }
        }

        return MusicIntelligenceOutput(
            schemaVersion = schemaVersion,
            playlistProfile = profile,
            moodClassifications = moods,
            tempoDescriptors = tempoDescriptors,
            recommendedTracks = recommendations,
            rawJson = cleaned
        )
    }

    // --- Internal Deterministic Music Intelligence Helpers ---

    private data class CandidateTrack(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val genre: String,
        val bpm: Int,
        val bpmInferred: Boolean,
        val tempoDescriptor: String,
        val playCount: Int,
        val completedPlayCount: Int,
        val skipCount: Int,
        val lastPlayedAt: Long,
        val dateAdded: Long,
        val isFavorite: Boolean,
        val isHiFi: Boolean,
        val moodScores: Map<String, Double>,
        val primaryMood: String
    )

    private data class ScoredCandidate(
        val candidate: CandidateTrack,
        val score: Double,
        val reason: String
    )

    private fun buildEmptyOutputJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put(
            "playlistProfile",
            JSONObject().apply {
                put("suggestedTitle", "Empty Local Mix")
                put("suggestedPalette", "matcha")
                put("cohesionScore", 0.0)
            }
        )
        put("moodClassifications", JSONArray())
        put(
            "tempoDescriptors",
            JSONObject().apply {
                put("dominantBpmRange", JSONObject().apply { put("min", 0); put("max", 0) })
                put("descriptor", "unknown")
                put("pacingCurve", "steady")
                put("tempoInferred", false)
            }
        )
        put("recommendedTracks", JSONArray())
    }

    private fun classifyTempoDescriptor(bpm: Int): String = when {
        bpm <= 0 -> "unknown"
        bpm < 70 -> "largo_ambient"
        bpm <= 94 -> "downtempo_chill"
        bpm <= 114 -> "midtempo_groove"
        bpm <= 132 -> "upbeat_driving"
        else -> "fast_intense"
    }

    /**
     * Unified single-source mood vector backed by [LocalMoodAndAffinityEngine.computeMoodAffinityScores]
     * so Cadence uses one mood/BPM system instead of two divergent keyword/tempo tables.
     */
    private fun computeTrackMoodVector(
        genre: String,
        title: String,
        album: String,
        bpm: Int,
        artist: String = ""
    ): Map<String, Double> {
        val raw = LocalMoodAndAffinityEngine.computeMoodAffinityScores(
            title = title,
            album = album,
            artist = artist,
            genre = genre,
            bpm = bpm
        )
        val lateNight = ((raw[SmartMoodTag.LATE_NIGHT] ?: 0f) / 1.5f).toDouble().coerceIn(0.0, 1.0)
        val acoustic = ((raw[SmartMoodTag.ACOUSTIC] ?: 0f) / 1.5f).toDouble().coerceIn(0.0, 1.0)
        val soulful = ((raw[SmartMoodTag.SOULFUL] ?: 0f) / 1.5f).toDouble().coerceIn(0.0, 1.0)
        val upbeat = ((raw[SmartMoodTag.UPBEAT] ?: 0f) / 1.5f).toDouble().coerceIn(0.0, 1.0)

        val base = 0.25
        val scores = LinkedHashMap<String, Double>(CANONICAL_MOODS.size)
        scores["calm"] = (base + lateNight * 0.55 + acoustic * 0.25 - upbeat * 0.15).coerceIn(0.05, 0.99)
        scores["nocturnal"] = (base + lateNight * 0.70 - upbeat * 0.20).coerceIn(0.05, 0.99)
        scores["melancholic"] = (base + lateNight * 0.45 + soulful * 0.25 - upbeat * 0.15).coerceIn(0.05, 0.99)
        scores["organic"] = (base + acoustic * 0.70).coerceIn(0.05, 0.99)
        scores["focused"] = (base + acoustic * 0.45 + lateNight * 0.20).coerceIn(0.05, 0.99)
        scores["minimal"] = (base + acoustic * 0.35 + lateNight * 0.30).coerceIn(0.05, 0.99)
        scores["warm"] = (base + soulful * 0.70 + acoustic * 0.15).coerceIn(0.05, 0.99)
        scores["cinematic"] = (base + acoustic * 0.30 + soulful * 0.25 + upbeat * 0.20).coerceIn(0.05, 0.99)
        scores["uplifting"] = (base + upbeat * 0.55 + soulful * 0.20).coerceIn(0.05, 0.99)
        scores["energetic"] = (base + upbeat * 0.74 - lateNight * 0.15).coerceIn(0.05, 0.99)
        return scores
    }

    private fun normalizeRequestedMood(
        rawTargetMood: String?,
        timeOfDay: String?,
        seedTrack: CandidateTrack?
    ): String {
        val cleaned = rawTargetMood?.trim()?.lowercase(Locale.ROOT)
        when (cleaned) {
            "focus", "focused", "study", "deep_focus" -> return "focused"
            "late_night", "nocturnal", "midnight", "night" -> return "nocturnal"
            "calm", "chill", "relax", "ambient" -> return "calm"
            "warm", "cozy", "sunset" -> return "warm"
            "energetic", "energy", "workout", "upbeat" -> return "energetic"
            "uplifting", "bright", "morning", "happy" -> return "uplifting"
            "melancholic", "moody", "reflective" -> return "melancholic"
            "organic", "botanical", "acoustic" -> return "organic"
            "minimal", "clean" -> return "minimal"
            "cinematic", "epic" -> return "cinematic"
        }
        if (seedTrack != null) return seedTrack.primaryMood
        return when (timeOfDay) {
            "morning" -> "uplifting"
            "afternoon" -> "focused"
            "evening" -> "warm"
            "late_night" -> "nocturnal"
            else -> "calm"
        }
    }

    private fun targetBpmForContext(mood: String, timeOfDay: String?): Int = when (mood) {
        "nocturnal", "melancholic" -> 74
        "calm", "organic" -> 80
        "warm" -> 88
        "focused", "minimal" -> 98
        "cinematic" -> 100
        "uplifting" -> 112
        "energetic" -> 124
        else -> when (timeOfDay) {
            "late_night" -> 74
            "morning" -> 108
            else -> 92
        }
    }

    private fun timeOfDayAlignment(bpm: Int, primaryMood: String, timeOfDay: String?): Double =
        when (timeOfDay) {
            "morning" -> if ((bpm in 85..130) || primaryMood in setOf("uplifting", "warm", "organic")) 0.90 else 0.55
            "afternoon" -> if ((bpm in 85..125) || primaryMood in setOf("focused", "minimal", "energetic")) 0.90 else 0.60
            "evening" -> if ((bpm in 72..105) || primaryMood in setOf("warm", "calm", "organic")) 0.92 else 0.58
            "late_night" -> if ((bpm in 1..92) || primaryMood in setOf("nocturnal", "calm", "melancholic", "minimal")) 0.95 else 0.42
            else -> 0.75
        }

    private fun cosineMoodSimilarity(a: Map<String, Double>, b: Map<String, Double>): Double {
        var dot = 0.0
        var magA = 0.0
        var magB = 0.0
        for (mood in CANONICAL_MOODS) {
            val va = a[mood] ?: 0.0
            val vb = b[mood] ?: 0.0
            dot += va * vb
            magA += va * va
            magB += vb * vb
        }
        val denom = kotlin.math.sqrt(magA) * kotlin.math.sqrt(magB)
        return if (denom > 0.0) (dot / denom).coerceIn(0.0, 1.0) else 0.5
    }

    private fun selectWithArtistSpacing(
        sorted: List<ScoredCandidate>,
        maxTracks: Int,
        maxPerArtist: Int = LocalMoodAndAffinityEngine.MAX_SONGS_PER_ARTIST
    ): List<ScoredCandidate> {
        val remaining = sorted.toMutableList()
        val chosen = ArrayList<ScoredCandidate>(minOf(maxTracks, sorted.size))
        val artistCounts = HashMap<String, Int>()
        val safeCap = maxPerArtist.coerceAtLeast(1)

        while (chosen.size < maxTracks && remaining.isNotEmpty()) {
            val prevArtist = chosen.lastOrNull()?.candidate?.artist?.trim()?.lowercase(Locale.ROOT)
            val eligibleIdx = remaining.indexOfFirst { item ->
                val key = LocalMoodAndAffinityEngine.normalizedArtistKey(item.candidate.artist)
                (artistCounts[key] ?: 0) < safeCap
            }
            if (eligibleIdx < 0) break

            val pickIndex = if (prevArtist != null) {
                val differentArtistIdx = remaining.indexOfFirst { item ->
                    val key = LocalMoodAndAffinityEngine.normalizedArtistKey(item.candidate.artist)
                    key != prevArtist && (artistCounts[key] ?: 0) < safeCap
                }
                if (differentArtistIdx in 0..4) differentArtistIdx else eligibleIdx
            } else {
                eligibleIdx
            }
            val selectedItem = remaining.removeAt(pickIndex)
            val key = LocalMoodAndAffinityEngine.normalizedArtistKey(selectedItem.candidate.artist)
            artistCounts[key] = (artistCounts[key] ?: 0) + 1
            chosen += selectedItem
        }
        return chosen
    }

    private fun determinePacingCurve(mood: String, timeOfDay: String?): String = when {
        mood in setOf("nocturnal", "calm", "melancholic") || timeOfDay == "late_night" -> "wind_down"
        mood in setOf("energetic", "uplifting") || timeOfDay == "morning" -> "gradual_build"
        mood in setOf("focused", "minimal") -> "steady"
        else -> "wave"
    }

    private fun applyPacingFlow(
        selected: List<ScoredCandidate>,
        seedTrackId: String?,
        pacingCurve: String
    ): List<ScoredCandidate> {
        if (selected.size <= 2) return selected
        val anchor = seedTrackId?.let { id -> selected.firstOrNull { it.candidate.id == id } }
        val rest = if (anchor != null) selected.filterNot { it.candidate.id == anchor.candidate.id } else selected

        val flowed = when (pacingCurve) {
            "wind_down" -> rest.sortedWith(
                compareBy<ScoredCandidate> { if (it.candidate.bpm > 0) 0 else 1 }
                    .thenByDescending { it.candidate.bpm }
                    .thenByDescending { it.score }
            )
            "gradual_build" -> rest.sortedWith(
                compareBy<ScoredCandidate> { if (it.candidate.bpm > 0) 0 else 1 }
                    .thenBy { it.candidate.bpm }
                    .thenByDescending { it.score }
            )
            else -> rest // Keep top score + artist spacing for steady/wave
        }
        return if (anchor != null) listOf(anchor) + flowed else flowed
    }

    private fun aggregateMoodClassifications(
        ordered: List<ScoredCandidate>,
        fallbackMood: String
    ): List<MoodClassification> {
        if (ordered.isEmpty()) {
            val safeMood = fallbackMood.takeIf { it in CANONICAL_MOODS } ?: "calm"
            return listOf(
                MoodClassification(
                    mood = safeMood,
                    confidence = 0.50,
                    energyLevel = energyForMood(safeMood),
                    valence = valenceForMood(safeMood)
                )
            )
        }
        val avgByMood = CANONICAL_MOODS.associateWith { mood ->
            val avg = ordered.map { it.candidate.moodScores[mood] ?: 0.2 }.average()
            if (avg.isFinite()) avg else 0.2
        }
        val fallbackEntry = avgByMood.entries.firstOrNull { it.key == fallbackMood }
            ?: avgByMood.entries.first()
        val topMoods = avgByMood.entries
            .sortedByDescending { it.value }
            .take(3)
            .filter { it.value >= 0.42 }
            .ifEmpty { listOf(fallbackEntry) }

        return topMoods.map { (mood, confidence) ->
            MoodClassification(
                mood = mood,
                confidence = confidence.coerceIn(0.45, 0.98),
                energyLevel = energyForMood(mood),
                valence = valenceForMood(mood)
            )
        }
    }

    private fun energyForMood(mood: String): String = when (mood) {
        "calm", "nocturnal", "melancholic", "organic" -> "low"
        "energetic" -> "high"
        else -> "medium"
    }

    private fun valenceForMood(mood: String): String = when (mood) {
        "nocturnal", "melancholic" -> "dark"
        "warm", "uplifting", "energetic", "organic" -> "bright"
        else -> "neutral"
    }

    private fun paletteForMood(mood: String): String = when (mood) {
        "warm" -> "desert_copper"
        "organic", "calm" -> "matcha"
        "nocturnal", "melancholic", "cinematic" -> "cobalt"
        "minimal", "focused" -> "obsidian_mono"
        "uplifting", "energetic" -> "citrus"
        else -> "berry"
    }

    private fun computeCohesionScore(
        ordered: List<ScoredCandidate>,
        minBpm: Int,
        maxBpm: Int,
        knownBpmCount: Int = 0
    ): Double {
        if (ordered.isEmpty()) return 0.0
        val avgScore = ordered.map { it.score }.average()
        val bpmSpreadPenalty = if (knownBpmCount >= 2) {
            ((maxBpm - minBpm) / 140.0).coerceIn(0.0, 0.25)
        } else {
            0.0
        }
        return (avgScore - bpmSpreadPenalty * 0.4 + 0.08).coerceIn(0.35, 0.98)
    }

    private fun generatePlaylistTitle(
        primaryMood: String,
        timeOfDay: String?,
        seedTrack: CandidateTrack?
    ): String {
        if (seedTrack != null) {
            return when (primaryMood) {
                "nocturnal" -> "${seedTrack.title} · After Hours"
                "focused" -> "${seedTrack.title} · Deep Focus"
                "energetic" -> "${seedTrack.title} · Kinetic Flow"
                "organic" -> "${seedTrack.title} · Botanical Drift"
                else -> "${seedTrack.title} · Smart Mix"
            }
        }
        return when (primaryMood) {
            "nocturnal" -> "Indigo After Hours"
            "calm" -> if (timeOfDay == "evening") "Evening Unwind" else "Quiet Horizon"
            "warm" -> "Golden Amber Glow"
            "focused" -> "Minimal Deep Focus"
            "organic" -> "Botanical Acoustics"
            "energetic" -> "Citrus Kinetic Pulse"
            "uplifting" -> if (timeOfDay == "morning") "Sunlit Morning Lift" else "Bright Momentum"
            "melancholic" -> "Rain & Echoes"
            "cinematic" -> "Widescreen Drift"
            else -> "Cadence Smart Mix"
        }
    }

    private fun buildConciseReason(
        candidate: CandidateTrack,
        isSeed: Boolean,
        bpmDelta: Int,
        targetMood: String,
        wasDampenedForRecency: Boolean,
        wasSkipped: Boolean
    ): String {
        val hasBpm = candidate.bpm > 0
        val hasDelta = bpmDelta >= 0 && hasBpm
        return when {
            isSeed -> if (hasBpm) {
                "Seed anchor, ${candidate.bpm} BPM ${candidate.primaryMood} match"
            } else {
                "Seed anchor, ${candidate.primaryMood} match"
            }
            candidate.isFavorite && hasDelta && bpmDelta <= 12 ->
                "Favorite track with smooth ${candidate.bpm} BPM transition"
            candidate.isFavorite -> "Favorite track aligned with $targetMood tone"
            wasSkipped -> "Mood match; lowered due to recent skip"
            wasDampenedForRecency -> "Strong $targetMood fit; dampened for recency"
            hasDelta && bpmDelta <= 10 -> "Cohesive ${candidate.bpm} BPM flow and $targetMood tone"
            candidate.playCount >= 5 -> "Frequent listen aligned with $targetMood profile"
            hasBpm -> "Aligned $targetMood mood at ${candidate.bpm} BPM"
            else -> "Aligned $targetMood mood"
        }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList(length()) {
            for (i in 0 until length()) {
                val s = optString(i, "")
                if (s.isNotBlank()) add(s)
            }
        }
    }

    private fun round2(v: Double): Double {
        if (!v.isFinite()) return 0.0
        return (v * 100.0).roundToInt() / 100.0
    }

    companion object {
        const val SCHEMA_VERSION = "1.0"
        private const val ONE_HOUR_MS = 60L * 60L * 1000L
        private const val SIX_HOURS_MS = 6L * ONE_HOUR_MS
        private const val ONE_DAY_MS = 24L * ONE_HOUR_MS
        private const val SEVEN_DAYS_MS = 7L * ONE_DAY_MS

        /** Shared duration formatting helper used by both period recaps and legacy recap wrappers. */
        fun formatRecapDuration(durationMs: Long): String {
            val totalMinutes = (durationMs / 60_000L).coerceAtLeast(0L)
            return when {
                totalMinutes >= 60L -> "${totalMinutes / 60L}h ${totalMinutes % 60L}m"
                totalMinutes > 0L -> "${totalMinutes}m"
                else -> "< 1m"
            }
        }

        val CANONICAL_MOODS = listOf(
            "calm", "warm", "focused", "melancholic", "nocturnal",
            "uplifting", "energetic", "organic", "minimal", "cinematic"
        )

        val VALID_PALETTES = setOf(
            "berry", "matcha", "cobalt", "citrus",
            "abyssal_teal", "crimson_ember", "cyber_violet", "desert_copper", "obsidian_mono"
        )

        val SYSTEM_PROMPT: String = """
SYSTEM PROMPT — CADENCE LOCAL MUSIC INTELLIGENCE ENGINE

ROLE & OPERATING MODE
You are an offline, deterministic music intelligence and local playlist curation engine embedded inside a mobile music player ("Cadence"). You operate with zero network or server dependency. Your sole function is to analyze a JSON payload containing local track metadata and user listening history, infer mood and tempo profiles, and return a strictly valid JSON object containing mood classifications, tempo descriptors, and a ranked list of recommended local track IDs.

STRICT OUTPUT CONTRACT
1. Output ONLY a single, valid RFC 8259 JSON object.
2. Do NOT wrap the output in Markdown code fences (no ```json or ```).
3. Do NOT include any preamble, explanation, comments, trailing commas, or extra keys outside the schema.
4. NEVER fabricate, alter, or invent track IDs. Every trackId in `recommendedTracks` MUST exist verbatim in `input.libraryTracks[].id`.
5. If a numeric metadata field (such as `bpm`) is 0, null, or missing, leave tempo unknown (`0` / `"unknown"`) and set `"tempoInferred": true`. Do NOT guess BPM from titles or filenames.

INPUT SCHEMA
You will receive a JSON object with:
- `request`: { `seedTrackId`: string | null, `targetMood`: string | null, `maxTracks`: integer (1..50), `timeOfDay`: "morning" | "afternoon" | "evening" | "late_night" | null }
- `listeningHistory`: { `recentTrackIds`: string[], `skippedTrackIds`: string[], `favoriteTrackIds`: string[], `topGenres`: string[] }
- `libraryTracks`: [ { `id`: string, `title`: string, `artist`: string, `album`: string, `genre`: string, `bpm`: integer, `durationMs`: integer, `playCount`: integer, `lastPlayedAt`: integer, `isFavorite`: boolean } ]

ANALYSIS & RANKING HEURISTICS
Compute a normalized composite score `0.00..1.00` for each candidate track using:
1. Mood & Context Alignment (35%): Match against `seedTrackId` mood/genre, `targetMood`, and `timeOfDay` energy curve.
2. Tempo & Flow Continuity (25%): Favor smooth BPM proximity (±15 BPM of seed or adjacent track) and coherent groove transitions.
3. User Affinity (25%): Boost `isFavorite` (+0.20), moderate-to-high `playCount`, and alignment with `topGenres`.
4. Anti-Fatigue & Diversity (15%): Penalize tracks in `skippedTrackIds` (-0.35), slightly dampen the 3 most recently played tracks unless explicitly seeded, and avoid placing two tracks by the same `artist` consecutively when other candidates exist.

TEMPO DESCRIPTOR VOCABULARY
- `< 70 BPM`: "largo_ambient"
- `70-94 BPM`: "downtempo_chill"
- `95-114 BPM`: "midtempo_groove"
- `115-132 BPM`: "upbeat_driving"
- `> 132 BPM`: "fast_intense"

MOOD CLASSIFICATION VOCABULARY
"calm", "warm", "focused", "melancholic", "nocturnal", "uplifting", "energetic", "organic", "minimal", "cinematic".

REQUIRED OUTPUT JSON SCHEMA
{
  "schemaVersion": "1.0",
  "playlistProfile": { "suggestedTitle": string, "suggestedPalette": "berry" | "matcha" | "cobalt" | "citrus" | "abyssal_teal" | "crimson_ember" | "cyber_violet" | "desert_copper" | "obsidian_mono", "cohesionScore": number },
  "moodClassifications": [ { "mood": string, "confidence": number, "energyLevel": "low" | "medium" | "high", "valence": "dark" | "neutral" | "bright" } ],
  "tempoDescriptors": { "dominantBpmRange": { "min": integer, "max": integer }, "descriptor": "largo_ambient" | "downtempo_chill" | "midtempo_groove" | "upbeat_driving" | "fast_intense", "pacingCurve": "steady" | "gradual_build" | "wind_down" | "wave", "tempoInferred": boolean },
  "recommendedTracks": [ { "rank": integer, "trackId": string, "score": number, "moodTag": string, "tempoDescriptor": string, "reason": string } ]
}
        """.trimIndent()
    }
}
