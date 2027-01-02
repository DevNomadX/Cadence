package com.example.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.CommentFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.BuildConfig
import com.example.MainActivity
import com.example.data.AudioFocusBehavior
import com.example.data.AudioSettings
import com.example.data.PreferencesRepository
import com.example.data.RepeatMode
import com.example.data.library.LibraryRepository
import com.example.data.lyrics.EmbeddedLyricsExtractor
import com.example.data.lyrics.OfflineLyricsLoader
import com.example.widget.CadencePlayerWidgetProvider
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground-capable Media3 MediaSessionService hosting ExoPlayer.
 * Observes persisted AudioSettings to live-configure:
 * - 32-bit float PCM output via FloatOutputRenderersFactory
 * - Canonical USAGE_MEDIA + AUDIO_CONTENT_TYPE_MUSIC AudioAttributes & global AudioEffect session broadcasts
 * - Optional lightweight Acoustic Enhance mastering engine with headroom protection
 * - Gapless playback vs brief inter-track separation (with safe cancellation on pause/seek/error/focus loss)
 * - Smooth crossfade volume transitions (0–10s) coordinated with ducking gain
 * - Automatic pause on headphone disconnect (AUDIO_BECOMING_NOISY)
 * - Explicit AudioManager focus handling obeying DUCK, PAUSE, and IGNORE policies
 * - Android 13–16+ notification & foreground service SecurityException protection
 */
class CadencePlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var crossfadePlayer: ExoPlayer? = null
    private lateinit var sessionBroadcaster: AudioEffectSessionBroadcaster
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private val acousticEnhancer = AcousticEnhanceEngine()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val telemetryIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class EpochedTelemetryAction(
        val epoch: Long,
        val action: TelemetryAction
    )

    private val telemetryChannel = Channel<EpochedTelemetryAction>(capacity = Channel.UNLIMITED)
    private lateinit var preferencesRepository: PreferencesRepository
    private lateinit var libraryRepository: LibraryRepository
    private var telemetryTracker = PlaybackTelemetryTracker(
        elapsedRealtimeMs = { SystemClock.elapsedRealtime() },
        wallTimeMs = { System.currentTimeMillis() }
    )
    private var telemetryTickJob: Job? = null
    private var telemetryConsumerJob: Job? = null
    private var telemetrySinkOverride: PlaybackTelemetrySink? = null
    private var pendingCrossfadeHandoffMediaId: String? = null
    private var failedCrossfadeMediaId: String? = null
    private var pendingStartSource: String? = null

    @Volatile
    private var currentSettings: AudioSettings = AudioSettings()
    private var fadeMonitorJob: Job? = null
    private var gapDelayJob: Job? = null
    private var widgetRestoreJob: Job? = null
    private var isInInterTrackGapPause: Boolean = false
    private var isPausingForAudioFocus: Boolean = false
    private var hasAudioFocus: Boolean = false
    private var resumeOnAudioFocusGain: Boolean = false
    private var isCrossfading: Boolean = false
    private var isPerformingHandoff: Boolean = false
    private var crossfadeNextMediaId: String? = null
    private var crossfadeTotalMs: Long = 0L
    private var crossfadeVolumeScale: Float = 1.0f
    private var crossfadeIncomingScale: Float = 0.0f
    private var audioFocusVolumeScale: Float = 1.0f

    internal val playerForTesting: ExoPlayer?
        get() = exoPlayer

    internal val listenerForTesting: Player.Listener
        get() = transitionListener

    internal fun setTelemetryForTesting(
        tracker: PlaybackTelemetryTracker,
        sink: PlaybackTelemetrySink
    ) {
        telemetryTracker = tracker
        telemetrySinkOverride = sink
    }

    internal fun setRepositoriesForTesting(
        prefsRepo: PreferencesRepository,
        libRepo: LibraryRepository
    ) {
        preferencesRepository = prefsRepo
        libraryRepository = libRepo
    }

    internal fun notifyAudioSessionIdForTesting(audioSessionId: Int) {
        transitionListener.onAudioSessionIdChanged(audioSessionId)
    }

    internal fun applyAudioSettingsForTesting(settings: AudioSettings) {
        applyAudioSettings(settings)
    }

    internal fun simulateAudioFocusChangeForTesting(focusChange: Int) {
        audioFocusChangeListener.onAudioFocusChange(focusChange)
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val player = exoPlayer ?: return@OnAudioFocusChangeListener
        val behavior = currentSettings.audioFocusBehavior
        if (behavior == AudioFocusBehavior.IGNORE) {
            return@OnAudioFocusChangeListener
        }

        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (behavior == AudioFocusBehavior.DUCK) {
                    audioFocusVolumeScale = DUCK_VOLUME_SCALE
                    applyEffectiveVolume()
                } else {
                    // AudioFocusBehavior.PAUSE ("Always pause")
                    cancelGapDelay()
                    resumeOnAudioFocusGain = player.playWhenReady || player.isPlaying
                    audioFocusVolumeScale = 1.0f
                    applyEffectiveVolume()
                    pauseForAudioFocus(player)
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                cancelGapDelay()
                resumeOnAudioFocusGain = player.playWhenReady || player.isPlaying
                audioFocusVolumeScale = 1.0f
                applyEffectiveVolume()
                pauseForAudioFocus(player)
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                cancelGapDelay()
                hasAudioFocus = false
                resumeOnAudioFocusGain = false
                audioFocusVolumeScale = 1.0f
                applyEffectiveVolume()
                pauseForAudioFocus(player)
                abandonAudioFocus()
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                audioFocusVolumeScale = 1.0f
                applyEffectiveVolume()
                if (resumeOnAudioFocusGain) {
                    resumeOnAudioFocusGain = false
                    player.play()
                }
            }
        }
    }

    private fun pauseForAudioFocus(player: ExoPlayer) {
        isPausingForAudioFocus = true
        try {
            player.pause()
            crossfadePlayer?.pause()
        } finally {
            isPausingForAudioFocus = false
        }
    }

    private val transitionListener = object : Player.Listener {
        @OptIn(UnstableApi::class)
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (::sessionBroadcaster.isInitialized) {
                sessionBroadcaster.onAudioSessionIdChanged(audioSessionId)
            }
            acousticEnhancer.update(currentSettings.acousticEnhanceEnabled, audioSessionId)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val player = exoPlayer ?: return
            if (playWhenReady) {
                isInInterTrackGapPause = false
                if (currentSettings.audioFocusBehavior != AudioFocusBehavior.IGNORE && !hasAudioFocus) {
                    if (!requestAudioFocus()) {
                        pauseForAudioFocus(player)
                        return
                    }
                }
            } else {
                if (!isInInterTrackGapPause && !isPausingForAudioFocus) {
                    cancelGapDelay()
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                    ) {
                        resumeOnAudioFocusGain = false
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val player = exoPlayer
            if (player != null) {
                val trackId = player.currentMediaItem?.mediaId
                val durationMs = player.duration.takeIf { it > 0L } ?: 0L
                val positionMs = player.currentPosition.coerceAtLeast(0L)
                val source = if (isPlaying) pendingStartSource.also { pendingStartSource = null } else null
                dispatchTelemetry(
                    telemetryTracker.onIsPlayingChanged(
                        isPlaying = isPlaying,
                        trackId = trackId,
                        durationMs = durationMs,
                        positionMs = positionMs,
                        source = source
                    )
                )
            }
            if (isPlaying) {
                startTelemetryTickLoop()
                if (isCrossfading) {
                    crossfadePlayer?.play()
                }
                maybeStartFadeMonitor()
            } else {
                stopTelemetryTickLoop()
                if (!isPerformingHandoff) {
                    stopFadeMonitor()
                    cancelAndReleaseCrossfadePlayer()
                    crossfadeVolumeScale = 1.0f
                    applyEffectiveVolume()
                }
            }
            if (player != null) {
                updateWidgetFromPlayer(player)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer ?: return
            if (playbackState == Player.STATE_ENDED) {
                stopTelemetryTickLoop()
                val trackId = player.currentMediaItem?.mediaId
                val durationMs = player.duration.takeIf { it > 0L } ?: 0L
                dispatchTelemetry(
                    telemetryTracker.onPlaybackEnded(
                        trackId = trackId,
                        durationMs = durationMs
                    )
                )
            }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            val player = exoPlayer ?: return
            val targetId = crossfadeNextMediaId
            if (isCrossfading && targetId != null) {
                val nextIdx = player.nextMediaItemIndex
                val stillNext = nextIdx != C.INDEX_UNSET &&
                    nextIdx < player.mediaItemCount &&
                    player.getMediaItemAt(nextIdx).mediaId == targetId
                if (!stillNext) {
                    cancelAndReleaseCrossfadePlayer()
                    crossfadeVolumeScale = 1.0f
                    applyEffectiveVolume()
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = exoPlayer ?: return
            val isCrossfadeHandoff = isPerformingHandoff ||
                (pendingCrossfadeHandoffMediaId != null &&
                    mediaItem?.mediaId == pendingCrossfadeHandoffMediaId)
            if (isCrossfadeHandoff) {
                pendingCrossfadeHandoffMediaId = null
            }
            failedCrossfadeMediaId = null
            val mappedReason = when {
                isCrossfadeHandoff -> TransitionReason.CROSSFADE_HANDOFF
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> TransitionReason.AUTO
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> TransitionReason.REPEAT
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> TransitionReason.SEEK
                else -> TransitionReason.PLAYLIST_CHANGED
            }
            val nextTrackId = mediaItem?.mediaId
            val nextDurationMs = player.duration.takeIf { it > 0L } ?: 0L
            val sourceOverride = pendingStartSource.also { pendingStartSource = null }
            dispatchTelemetry(
                telemetryTracker.onMediaItemTransition(
                    newTrackId = nextTrackId,
                    newDurationMs = nextDurationMs,
                    reason = mappedReason,
                    isPlayingNow = player.isPlaying,
                    sourceOverride = sourceOverride
                )
            )
            if (player.isPlaying) {
                startTelemetryTickLoop()
            }

            val settings = currentSettings

            // When gapless is disabled (and crossfade is off), insert a clean 600ms inter-track pause
            if (!settings.gaplessPlaybackEnabled &&
                settings.crossfadeDurationSec == 0 &&
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                player.playWhenReady
            ) {
                cancelGapDelay()
                isInInterTrackGapPause = true
                player.pause()
                gapDelayJob = serviceScope.launch {
                    try {
                        delay(NON_GAPLESS_GAP_MS)
                        if (isActive && isInInterTrackGapPause && mediaSession != null) {
                            isInInterTrackGapPause = false
                            player.play()
                        }
                    } finally {
                        isInInterTrackGapPause = false
                    }
                }
                updateWidgetFromPlayer(player)
                return
            }

            if (!isPerformingHandoff && isCrossfading) {
                cancelAndReleaseCrossfadePlayer()
            }

            if (settings.crossfadeDurationSec > 0 && player.isPlaying) {
                maybeStartFadeMonitor()
            } else {
                crossfadeVolumeScale = 1.0f
                applyEffectiveVolume()
            }
            updateWidgetFromPlayer(player)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && !isPerformingHandoff) {
                val player = exoPlayer
                val isSameTrack = oldPosition.mediaItemIndex == newPosition.mediaItemIndex
                dispatchTelemetry(
                    telemetryTracker.onSeek(
                        trackId = player?.currentMediaItem?.mediaId,
                        isSameTrack = isSameTrack,
                        positionMs = newPosition.positionMs.coerceAtLeast(0L),
                        isUserSeek = true
                    )
                )
                cancelGapDelay()
                cancelAndReleaseCrossfadePlayer()
                crossfadeVolumeScale = 1.0f
                applyEffectiveVolume()
            }
        }

        @OptIn(UnstableApi::class)
        override fun onMetadata(metadata: Metadata) {
            val trackId = exoPlayer?.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: return
            for (i in 0 until metadata.length()) {
                when (val entry = metadata.get(i)) {
                    is VorbisComment -> {
                        val key = entry.key.trim().uppercase()
                        if (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "SYNCEDLYRICS" ||
                            key == "LYRIC" || key.startsWith("LYRICS-")
                        ) {
                            OfflineLyricsLoader.cacheMedia3MetadataLyrics(trackId, entry.value, "Embedded")
                        }
                    }

                    is TextInformationFrame -> {
                        val id = entry.id.uppercase()
                        val desc = entry.description.orEmpty().trim().uppercase()
                        val isLyricsFrame = id == "USLT" || id == "ULT" ||
                            (id == "TXXX" && (desc == "LYRICS" || desc == "UNSYNCEDLYRICS" ||
                                desc == "SYNCEDLYRICS" || desc == "LYRIC"))
                        if (isLyricsFrame) {
                            val combined = entry.values.joinToString("\n").trim()
                            if (combined.isNotEmpty()) {
                                OfflineLyricsLoader.cacheMedia3MetadataLyrics(trackId, combined, "Embedded")
                            }
                        }
                    }

                    is CommentFrame -> {
                        val desc = entry.description.trim().uppercase()
                        if (desc == "LYRICS" || desc == "UNSYNCEDLYRICS" || desc == "SYNCEDLYRICS") {
                            OfflineLyricsLoader.cacheMedia3MetadataLyrics(trackId, entry.text, "Embedded")
                        }
                    }

                    is BinaryFrame -> {
                        when (entry.id.uppercase()) {
                            "USLT" -> {
                                EmbeddedLyricsExtractor.parseId3UsltPayload(entry.data)?.let { text ->
                                    OfflineLyricsLoader.cacheMedia3MetadataLyrics(trackId, text, "Embedded")
                                }
                            }

                            "SYLT" -> {
                                EmbeddedLyricsExtractor.parseId3SyltPayload(entry.data)?.let { lines ->
                                    OfflineLyricsLoader.cacheMedia3SyncedLines(trackId, lines, "Embedded SYLT")
                                }
                            }
                        }
                    }
                }
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            if (isCrossfading) {
                crossfadePlayer?.let { secondary ->
                    if (secondary.playbackParameters != playbackParameters) {
                        secondary.playbackParameters = playbackParameters
                    }
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            dispatchTelemetry(telemetryTracker.onPlayerError())
            stopTelemetryTickLoop()
            pendingCrossfadeHandoffMediaId = null
            cancelGapDelay()
            stopFadeMonitor()
            cancelAndReleaseCrossfadePlayer()
            crossfadeVolumeScale = 1.0f
            applyEffectiveVolume()
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        sessionBroadcaster = AudioEffectSessionBroadcaster(applicationContext)
        val renderersFactory = FloatOutputRenderersFactory(this)
        val audioAttributes = buildMusicAudioAttributes()

        // Manage audio focus explicitly via AudioManager so AudioFocusBehavior (DUCK / PAUSE / IGNORE)
        // is strictly honored instead of ExoPlayer's fixed duck-only default.
        val player = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        player.addListener(transitionListener)
        exoPlayer = player

        val initialSessionId = player.audioSessionId
        if (initialSessionId != C.AUDIO_SESSION_ID_UNSET && initialSessionId > 0) {
            sessionBroadcaster.onAudioSessionIdChanged(initialSessionId)
            acousticEnhancer.update(currentSettings.acousticEnhanceEnabled, initialSessionId)
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityIntent)
            .build()

        val app = application as? com.example.CadenceApplication
        preferencesRepository = app?.preferencesRepository ?: PreferencesRepository(applicationContext)
        libraryRepository = app?.libraryRepository ?: LibraryRepository(applicationContext, preferencesRepository)
        startTelemetryConsumer()

        serviceScope.launch {
            preferencesRepository.audioSettingsFlow.collect { settings ->
                applyAudioSettings(settings)
            }
        }
    }

    private fun startTelemetryConsumer() {
        telemetryConsumerJob = telemetryIoScope.launch {
            for (entry in telemetryChannel) {
                val action = entry.action
                val isStaleHistoryAction = action !is TelemetryAction.Checkpoint &&
                    ::libraryRepository.isInitialized &&
                    entry.epoch < libraryRepository.historyResetEpoch.get()
                if (isStaleHistoryAction) continue
                val sink = telemetrySinkOverride ?: defaultTelemetrySink
                runCatching {
                    when (action) {
                        is TelemetryAction.PlayStarted ->
                            sink.onPlayStarted(action.trackId, action.timestampMs)
                        is TelemetryAction.CompletionEvent ->
                            sink.onPlaybackEvent(action.event)
                        is TelemetryAction.EarlySkipEvent ->
                            sink.onPlaybackEvent(action.event)
                        is TelemetryAction.Checkpoint ->
                            sink.onPositionCheckpoint(action.trackId, action.positionMs)
                        is TelemetryAction.ListeningTimeDelta ->
                            sink.onListeningTimeAdded(action.deltaMs)
                        is TelemetryAction.PlayEventLogged ->
                            sink.onPlayEventLogged(action.event)
                    }
                }
            }
        }
    }

    private val defaultTelemetrySink: PlaybackTelemetrySink by lazy {
        createDefaultTelemetrySink(
            preferencesRepository = preferencesRepository,
            libraryRepository = libraryRepository
        )
    }

    private fun dispatchTelemetry(actions: List<TelemetryAction>) {
        if (actions.isEmpty()) return
        val epoch = if (::libraryRepository.isInitialized) libraryRepository.historyResetEpoch.get() else 0L
        for (action in actions) {
            telemetryChannel.trySend(EpochedTelemetryAction(epoch = epoch, action = action))
        }
    }

    private fun startTelemetryTickLoop() {
        if (telemetryTickJob?.isActive == true) return
        telemetryTickJob = serviceScope.launch {
            while (isActive) {
                delay(PlaybackTelemetryTracker.TICK_INTERVAL_MS)
                val player = exoPlayer ?: break
                if (!player.isPlaying) break
                val trackId = player.currentMediaItem?.mediaId
                val durationMs = player.duration.takeIf { it > 0L } ?: 0L
                val positionMs = player.currentPosition.coerceAtLeast(0L)
                dispatchTelemetry(
                    telemetryTracker.onTick(
                        trackId = trackId,
                        durationMs = durationMs,
                        positionMs = positionMs
                    )
                )
            }
        }
    }

    private fun stopTelemetryTickLoop() {
        telemetryTickJob?.cancel()
        telemetryTickJob = null
    }

    @OptIn(UnstableApi::class)
    private fun applyAudioSettings(settings: AudioSettings) {
        currentSettings = settings
        val player = exoPlayer ?: return

        player.setHandleAudioBecomingNoisy(settings.pauseOnHeadphoneDisconnect)

        // Always keep USAGE_MEDIA + AUDIO_CONTENT_TYPE_MUSIC so system audio enhancers
        // (Dirac / Dolby / Bluetooth music codec profiles) stay engaged.
        player.setAudioAttributes(buildMusicAudioAttributes(), /* handleAudioFocus = */ false)

        if (settings.audioFocusBehavior == AudioFocusBehavior.IGNORE) {
            resumeOnAudioFocusGain = false
            audioFocusVolumeScale = 1.0f
            applyEffectiveVolume()
            abandonAudioFocus()
        } else if (player.isPlaying && !hasAudioFocus) {
            requestAudioFocus()
        }

        val sessionId = player.audioSessionId
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0 && ::sessionBroadcaster.isInitialized) {
            sessionBroadcaster.onAudioSessionIdChanged(sessionId)
        }
        acousticEnhancer.update(settings.acousticEnhanceEnabled, sessionId)

        if (settings.crossfadeDurationSec > 0 && player.isPlaying) {
            maybeStartFadeMonitor()
        } else {
            stopFadeMonitor()
            cancelAndReleaseCrossfadePlayer()
            crossfadeVolumeScale = 1.0f
            applyEffectiveVolume()
        }
    }

    private var latestWidgetStartId: Int = -1

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        val action = intent?.action
        val player = exoPlayer
        val isWidgetAction = action == CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE ||
            action == CadencePlayerWidgetProvider.ACTION_NEXT ||
            action == CadencePlayerWidgetProvider.ACTION_PREVIOUS
        if (isWidgetAction) {
            latestWidgetStartId = startId
            if (!postMinimalWidgetForeground()) {
                return START_NOT_STICKY
            }
            if (player == null) {
                stopIdleWidgetForegroundAndSelf(startId)
                return START_NOT_STICKY
            }
            if (player.mediaItemCount == 0 || player.currentMediaItem == null) {
                restoreQueueAndHandleWidgetAction(action, startId, foregroundAlreadyPosted = true)
                return START_NOT_STICKY
            }
            executeWidgetActionOnPlayer(player, action)
            reconcileWidgetForegroundAfterAction(player)
        }
        return result
    }

    private fun reconcileWidgetForegroundAfterAction(player: ExoPlayer) {
        if (player.playWhenReady) {
            mediaSession?.let { onUpdateNotification(it, true) }
            dismissIdleWidgetNotification()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
        }
    }

    private fun executeWidgetActionOnPlayer(player: ExoPlayer, action: String) {
        when (action) {
            CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE -> {
                if (player.isPlaying) {
                    player.pause()
                } else {
                    pendingStartSource = com.example.data.intelligence.PlayEventRecord.SOURCE_WIDGET
                    player.play()
                }
                updateWidgetFromPlayer(player)
            }

            CadencePlayerWidgetProvider.ACTION_NEXT -> {
                if (player.hasNextMediaItem()) {
                    pendingStartSource = com.example.data.intelligence.PlayEventRecord.SOURCE_WIDGET
                    player.seekToNextMediaItem()
                    if (!player.playWhenReady) player.play()
                }
                updateWidgetFromPlayer(player)
            }

            CadencePlayerWidgetProvider.ACTION_PREVIOUS -> {
                if (player.currentPosition > PREVIOUS_RESTART_THRESHOLD_MS) {
                    player.seekTo(0L)
                } else if (player.hasPreviousMediaItem()) {
                    pendingStartSource = com.example.data.intelligence.PlayEventRecord.SOURCE_WIDGET
                    player.seekToPreviousMediaItem()
                }
                updateWidgetFromPlayer(player)
            }
        }
    }

    /**
     * Satisfies Android 8–16's startForegroundService() contract immediately, restores the saved
     * queue from Room on IO, and performs the widget action. Stops cleanly only when no playable
     * tracks exist.
     */
    private fun restoreQueueAndHandleWidgetAction(
        action: String,
        startId: Int,
        foregroundAlreadyPosted: Boolean = false
    ) {
        if (!foregroundAlreadyPosted && !postMinimalWidgetForeground()) {
            return
        }
        widgetRestoreJob?.cancel()
        widgetRestoreJob = serviceScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val allTracks = runCatching { libraryRepository.getAllTracksOnce() }.getOrDefault(emptyList())
                if (allTracks.isEmpty()) return@withContext null
                val savedIds = runCatching { libraryRepository.loadSavedQueueTrackIds() }.getOrDefault(emptyList())
                val prefs = runCatching { preferencesRepository.playbackPreferencesFlow.first() }.getOrNull()
                val trackById = allTracks.associateBy { it.id }
                val queueTracks = savedIds.mapNotNull { trackById[it] }.ifEmpty { allTracks }
                val mapper = MediaItemMapper(applicationContext)
                val mappedPairs = queueTracks.mapNotNull { track ->
                    mapper.toMediaItem(track)?.let { track.id to it }
                }
                if (mappedPairs.isEmpty()) return@withContext null
                val startIdx = prefs?.lastTrackId?.let { lastId ->
                    mappedPairs.indexOfFirst { it.first == lastId }.takeIf { it >= 0 }
                } ?: 0
                RestoredWidgetQueue(
                    mediaItems = mappedPairs.map { it.second },
                    startIndex = startIdx,
                    startPositionMs = (prefs?.lastPositionMs ?: 0L).coerceAtLeast(0L),
                    repeatMode = prefs?.repeatMode ?: RepeatMode.ALL,
                    shuffleEnabled = prefs?.shuffleEnabled ?: false,
                    playbackSpeed = (prefs?.playbackSpeed ?: 1.0f).coerceIn(0.5f, 2.0f)
                )
            }

            val player = exoPlayer
            if (loaded == null || player == null) {
                if (startId == latestWidgetStartId) {
                    stopIdleWidgetForegroundAndSelf(startId)
                }
                return@launch
            }

            player.setMediaItems(loaded.mediaItems, loaded.startIndex, loaded.startPositionMs)
            player.repeatMode = when (loaded.repeatMode) {
                RepeatMode.OFF -> Player.REPEAT_MODE_OFF
                RepeatMode.ALL -> Player.REPEAT_MODE_ALL
                RepeatMode.ONE -> Player.REPEAT_MODE_ONE
            }
            player.shuffleModeEnabled = loaded.shuffleEnabled
            player.playbackParameters = PlaybackParameters(loaded.playbackSpeed)
            player.prepare()

            when (action) {
                CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE -> {
                    pendingStartSource = com.example.data.intelligence.PlayEventRecord.SOURCE_WIDGET
                    player.play()
                }
                CadencePlayerWidgetProvider.ACTION_NEXT -> {
                    if (player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                    }
                    pendingStartSource = com.example.data.intelligence.PlayEventRecord.SOURCE_WIDGET
                    player.play()
                }
                CadencePlayerWidgetProvider.ACTION_PREVIOUS -> {
                    if (player.currentPosition > PREVIOUS_RESTART_THRESHOLD_MS) {
                        player.seekTo(0L)
                    } else if (player.hasPreviousMediaItem()) {
                        player.seekToPreviousMediaItem()
                    }
                    pendingStartSource = com.example.data.intelligence.PlayEventRecord.SOURCE_WIDGET
                    player.play()
                }
            }
            updateWidgetFromPlayer(player)
            reconcileWidgetForegroundAfterAction(player)
        }
    }

    private data class RestoredWidgetQueue(
        val mediaItems: List<MediaItem>,
        val startIndex: Int,
        val startPositionMs: Long,
        val repeatMode: RepeatMode,
        val shuffleEnabled: Boolean,
        val playbackSpeed: Float
    )

    private fun postMinimalWidgetForeground(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm != null && nm.getNotificationChannel(IDLE_WIDGET_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        IDLE_WIDGET_CHANNEL_ID,
                        "Playback Controls",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        setShowBadge(false)
                        setSound(null, null)
                    }
                )
            }
            val notification: Notification = NotificationCompat.Builder(this, IDLE_WIDGET_CHANNEL_ID)
                .setSmallIcon(com.example.R.drawable.ic_widget_note)
                .setContentTitle(getString(com.example.R.string.app_name))
                .setOngoing(false)
                .setSilent(true)
                .build()
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, IDLE_WIDGET_NOTIFICATION_ID, notification, fgsType)
            true
        }.getOrElse { err ->
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Unable to satisfy foreground start for cold widget action", err)
            } else {
                Log.w(TAG, "Unable to satisfy foreground start for cold widget action: ${err.javaClass.simpleName}")
            }
            false
        }
    }

    private fun dismissIdleWidgetNotification() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(IDLE_WIDGET_NOTIFICATION_ID)
        }
    }

    private fun stopIdleWidgetForegroundAndSelf(startId: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
        }
        stopSelfResult(startId)
    }

    private fun updateWidgetFromPlayer(player: ExoPlayer) {
        val currentItem = player.currentMediaItem ?: return
        val metadata = currentItem.mediaMetadata
        val existing = CadencePlayerWidgetProvider.readSnapshot(this)
        val title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: existing.title
        val artist = metadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: existing.artist
        val artworkPath = metadata.artworkUri?.toString()?.takeIf { it.isNotBlank() } ?: existing.artworkPath
        CadencePlayerWidgetProvider.updateSnapshotAndRefresh(
            context = this,
            title = title,
            artist = artist,
            artworkPath = artworkPath,
            isPlaying = player.isPlaying
        )
    }

    private fun requestAudioFocus(): Boolean {
        val manager = audioManager ?: return true
        val result = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        PlatformAudioAttributes.Builder()
                            .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                            .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setWillPauseWhenDucked(currentSettings.audioFocusBehavior == AudioFocusBehavior.PAUSE)
                    .setOnAudioFocusChangeListener(audioFocusChangeListener)
                    .build()
                    .also { audioFocusRequest = it }
                manager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(
                    audioFocusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        hasAudioFocus = granted
        return granted
    }

    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { manager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(audioFocusChangeListener)
            }
        }
        hasAudioFocus = false
    }

    private fun applyEffectiveVolume() {
        val player = exoPlayer ?: return
        val effective = (crossfadeVolumeScale * audioFocusVolumeScale).coerceIn(0f, 1f)
        if (abs(player.volume - effective) > 0.01f) {
            player.volume = effective
        }
        val secondary = crossfadePlayer
        if (secondary != null && isCrossfading) {
            val secondaryEffective = (crossfadeIncomingScale * audioFocusVolumeScale).coerceIn(0f, 1f)
            if (abs(secondary.volume - secondaryEffective) > 0.01f) {
                secondary.volume = secondaryEffective
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun obtainCrossfadePlayer(): ExoPlayer {
        crossfadePlayer?.let { return it }
        // Secondary fade-in preview shares the primary player's wake lock (no duplicate WAKE_MODE_LOCAL).
        // Released immediately on handoff, pause, seek, error, or queue change.
        val renderersFactory = FloatOutputRenderersFactory(this)
        return ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(buildMusicAudioAttributes(), /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(false)
            .build()
            .also {
                it.volume = 0f
                it.addListener(crossfadeErrorListener)
                crossfadePlayer = it
            }
    }

    private val crossfadeErrorListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Crossfade preview failed; falling back to primary player", error)
            } else {
                Log.w(TAG, "Crossfade preview failed; falling back to primary player: ${error.errorCodeName}")
            }
            failedCrossfadeMediaId = crossfadeNextMediaId
            cancelAndReleaseCrossfadePlayer()
            crossfadeVolumeScale = 1.0f
            applyEffectiveVolume()
        }
    }

    private fun cancelAndReleaseCrossfadePlayer() {
        isCrossfading = false
        crossfadeNextMediaId = null
        crossfadeTotalMs = 0L
        crossfadeIncomingScale = 0f
        crossfadePlayer?.run {
            runCatching {
                removeListener(crossfadeErrorListener)
                stop()
                release()
            }
        }
        crossfadePlayer = null
    }

    private fun cancelGapDelay() {
        isInInterTrackGapPause = false
        gapDelayJob?.cancel()
        gapDelayJob = null
    }

    private fun maybeStartFadeMonitor() {
        val crossfadeSec = currentSettings.crossfadeDurationSec
        if (crossfadeSec <= 0) {
            stopFadeMonitor()
            return
        }
        if (fadeMonitorJob?.isActive == true) return

        fadeMonitorJob = serviceScope.launch {
            while (isActive) {
                val player = exoPlayer ?: break
                val fadeMs = currentSettings.crossfadeDurationSec * 1000L
                if (!player.isPlaying || fadeMs <= 0L) {
                    if (!isPerformingHandoff) {
                        cancelAndReleaseCrossfadePlayer()
                        crossfadeVolumeScale = 1.0f
                        applyEffectiveVolume()
                    }
                    break
                }

                val duration = player.duration
                val position = player.currentPosition
                val remaining = (duration - position).coerceAtLeast(0L)
                val canCrossfade = duration > fadeMs * 2L &&
                    player.hasNextMediaItem() &&
                    player.repeatMode != Player.REPEAT_MODE_ONE

                if (canCrossfade && remaining <= fadeMs) {
                    if (!isCrossfading) {
                        val nextIdx = player.nextMediaItemIndex
                        val nextItem = if (nextIdx != C.INDEX_UNSET && nextIdx < player.mediaItemCount) {
                            player.getMediaItemAt(nextIdx)
                        } else {
                            null
                        }
                        if (nextItem != null && nextItem.mediaId != failedCrossfadeMediaId) {
                            val secondary = obtainCrossfadePlayer()
                            secondary.setMediaItem(nextItem)
                            secondary.playbackParameters = player.playbackParameters
                            secondary.volume = 0f
                            secondary.prepare()
                            secondary.play()
                            isCrossfading = true
                            crossfadeNextMediaId = nextItem.mediaId
                            crossfadeTotalMs = remaining.coerceAtLeast(300L)
                        }
                    }

                    if (isCrossfading) {
                        crossfadePlayer?.let { secondary ->
                            if (secondary.playbackParameters != player.playbackParameters) {
                                secondary.playbackParameters = player.playbackParameters
                            }
                        }
                        val total = crossfadeTotalMs.coerceAtLeast(300L)
                        val progress = (1f - remaining.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        val (outGain, inGain) = computeEqualPowerCrossfadeGains(progress)
                        crossfadeVolumeScale = outGain
                        crossfadeIncomingScale = inGain
                        applyEffectiveVolume()

                        if (remaining <= CROSSFADE_HANDOFF_LEAD_MS || progress >= 0.99f) {
                            performCrossfadeHandoff(player)
                            delay(250L)
                            continue
                        }
                        delay(CROSSFADE_TICK_MS)
                        continue
                    }
                } else if (isCrossfading) {
                    cancelAndReleaseCrossfadePlayer()
                }

                crossfadeVolumeScale = 1.0f
                applyEffectiveVolume()
                val nextDelay = if (canCrossfade && remaining <= fadeMs + 1_200L) 80L else 400L
                delay(nextDelay)
            }
        }
    }

    private fun performCrossfadeHandoff(primary: ExoPlayer) {
        val targetMediaId = crossfadeNextMediaId
        val secondary = crossfadePlayer
        val nextIdx = primary.nextMediaItemIndex
        val resolvedIndex = if (targetMediaId != null &&
            nextIdx != C.INDEX_UNSET &&
            nextIdx < primary.mediaItemCount &&
            primary.getMediaItemAt(nextIdx).mediaId == targetMediaId
        ) {
            nextIdx
        } else {
            C.INDEX_UNSET
        }
        if (resolvedIndex == C.INDEX_UNSET || secondary == null) {
            cancelAndReleaseCrossfadePlayer()
            crossfadeVolumeScale = 1.0f
            applyEffectiveVolume()
            return
        }

        isPerformingHandoff = true
        pendingCrossfadeHandoffMediaId = targetMediaId
        try {
            val handoffPos = secondary.currentPosition.coerceAtLeast(0L)
            primary.seekTo(resolvedIndex, handoffPos)
            crossfadeVolumeScale = 1.0f
            crossfadeIncomingScale = 0.0f
            applyEffectiveVolume()
            if (!primary.playWhenReady) {
                primary.play()
            }
            cancelAndReleaseCrossfadePlayer()
            updateWidgetFromPlayer(primary)
        } finally {
            isPerformingHandoff = false
        }
    }

    private fun stopFadeMonitor() {
        fadeMonitorJob?.cancel()
        fadeMonitorJob = null
    }

    @OptIn(UnstableApi::class)
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        // Protect Android 13–16+ devices when POST_NOTIFICATIONS is denied or background FGS start is restricted.
        runCatching {
            super.onUpdateNotification(session, startInForegroundRequired)
        }.onFailure { err ->
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Failed to update playback notification", err)
            } else {
                Log.w(TAG, "Failed to update playback notification: ${err.javaClass.simpleName}")
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null ||
            (!player.playWhenReady && !isInInterTrackGapPause) ||
            player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        stopTelemetryTickLoop()
        val finalPos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
        dispatchTelemetry(telemetryTracker.onStop(finalPos))
        telemetryChannel.close()
        val consumerJob = telemetryConsumerJob
        if (consumerJob != null && consumerJob.isActive) {
            consumerJob.invokeOnCompletion { telemetryIoScope.cancel() }
        } else {
            telemetryIoScope.cancel()
        }
        pendingCrossfadeHandoffMediaId = null
        failedCrossfadeMediaId = null
        widgetRestoreJob?.cancel()
        widgetRestoreJob = null
        stopFadeMonitor()
        cancelGapDelay()
        cancelAndReleaseCrossfadePlayer()
        abandonAudioFocus()
        serviceScope.cancel()
        acousticEnhancer.release()
        if (::sessionBroadcaster.isInitialized) {
            sessionBroadcaster.closeActiveSession()
        }
        exoPlayer?.removeListener(transitionListener)
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        exoPlayer = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CadencePlaybackService"
        private const val IDLE_WIDGET_CHANNEL_ID = "cadence_playback_idle"
        private const val IDLE_WIDGET_NOTIFICATION_ID = 4209
        private const val NON_GAPLESS_GAP_MS = 600L
        private const val CROSSFADE_TICK_MS = 50L
        private const val CROSSFADE_HANDOFF_LEAD_MS = 80L
        private const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000L
        internal const val DUCK_VOLUME_SCALE = 0.22f

        /**
         * Equal-power crossfade gain curve avoiding mid-transition loudness dips.
         * Returns (outgoingGain, incomingGain) in [0f, 1f] where out² + in² ≈ 1.0.
         */
        internal fun computeEqualPowerCrossfadeGains(progress: Float): Pair<Float, Float> {
            val clamped = progress.coerceIn(0f, 1f)
            val angle = clamped.toDouble() * (PI / 2.0)
            val outgoing = cos(angle).toFloat().coerceIn(0f, 1f)
            val incoming = sin(angle).toFloat().coerceIn(0f, 1f)
            return outgoing to incoming
        }

        internal fun createDefaultTelemetrySink(
            preferencesRepository: PreferencesRepository,
            libraryRepository: LibraryRepository
        ): PlaybackTelemetrySink = object : PlaybackTelemetrySink {
            override suspend fun onPlayStarted(trackId: String, timestampMs: Long) {
                if (preferencesRepository.isPauseListeningHistoryEnabled()) return
                libraryRepository.recordTrackPlay(trackId, timestampMs)
            }

            override suspend fun onPlaybackEvent(event: com.example.data.intelligence.RawPlaybackEvent) {
                if (preferencesRepository.isPauseListeningHistoryEnabled()) return
                libraryRepository.processPlaybackEvent(event)
            }

            override suspend fun onPositionCheckpoint(trackId: String, positionMs: Long) {
                preferencesRepository.savePlaybackPosition(trackId, positionMs)
            }

            override suspend fun onListeningTimeAdded(deltaMs: Long) {
                if (preferencesRepository.isPauseListeningHistoryEnabled()) return
                preferencesRepository.addListeningTimeMs(deltaMs)
            }

            override suspend fun onPlayEventLogged(event: com.example.data.intelligence.PlayEventRecord) {
                if (preferencesRepository.isPauseListeningHistoryEnabled()) return
                libraryRepository.recordPlayEvent(event)
            }
        }
    }
}
