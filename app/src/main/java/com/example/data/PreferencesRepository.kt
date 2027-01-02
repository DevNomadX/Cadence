package com.example.data

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.cadenceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "cadence_preferences"
)

@Keep
@Immutable
data class UserProfile(
    val hasCompletedOnboarding: Boolean = false
)

@Immutable
data class ThemePreferences(
    val palette: ExpressivePalette = ExpressivePalette.DEFAULT,
    val appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    val artworkShape: ExpressiveArtworkShape = ExpressiveArtworkShape.SCALLOP,
    val wavyScrubberEnabled: Boolean = true,
    val ambientAuraEnabled: Boolean = true,
    val performanceModeEnabled: Boolean = false,
    val isAutoPerformanceMode: Boolean = false,
    val artworkColorsEnabled: Boolean = false,
    val blurEffectsEnabled: Boolean = false
) {
    val effectiveWavyScrubber: Boolean get() = wavyScrubberEnabled && !performanceModeEnabled
    val effectiveAmbientAura: Boolean get() = ambientAuraEnabled && !performanceModeEnabled
    val effectiveBlurEffects: Boolean get() = blurEffectsEnabled && !performanceModeEnabled
}

@Keep
@Immutable
data class AudioSettings(
    val gaplessPlaybackEnabled: Boolean = true,
    val crossfadeDurationSec: Int = 0,
    val pauseOnHeadphoneDisconnect: Boolean = true,
    val audioFocusBehavior: AudioFocusBehavior = AudioFocusBehavior.DUCK,
    val acousticEnhanceEnabled: Boolean = false
)

@Immutable
data class PlaybackPreferences(
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val playbackSpeed: Float = 1.0f,
    val lastTrackId: String? = null,
    val lastPositionMs: Long = 0L,
    val sortOrder: LibrarySortOrder = LibrarySortOrder.DATE_ADDED_DESC,
    val minTrackDurationSec: Int = PreferencesRepository.DEFAULT_MIN_TRACK_DURATION_SEC
)

@Immutable
data class UserPreferences(
    val palette: ExpressivePalette = ExpressivePalette.DEFAULT,
    val appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    val artworkShape: ExpressiveArtworkShape = ExpressiveArtworkShape.SCALLOP,
    val wavyScrubberEnabled: Boolean = true,
    val ambientAuraEnabled: Boolean = true,
    val performanceModeEnabled: Boolean = false,
    val artworkColorsEnabled: Boolean = false,
    val blurEffectsEnabled: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val playbackSpeed: Float = 1.0f,
    val lastTrackId: String? = null,
    val lastPositionMs: Long = 0L,
    val sortOrder: LibrarySortOrder = LibrarySortOrder.DATE_ADDED_DESC,
    val minTrackDurationSec: Int = PreferencesRepository.DEFAULT_MIN_TRACK_DURATION_SEC,
    val gaplessPlaybackEnabled: Boolean = true,
    val crossfadeDurationSec: Int = 0,
    val pauseOnHeadphoneDisconnect: Boolean = true,
    val audioFocusBehavior: AudioFocusBehavior = AudioFocusBehavior.DUCK,
    val acousticEnhanceEnabled: Boolean = false,
    val legacyFavoriteTrackIds: Set<String> = emptySet(),
    val legacyImportedTrackUris: Set<String> = emptySet()
)

class PreferencesRepository(private val context: Context) {

    private val syncThemePrefs by lazy(LazyThreadSafetyMode.NONE) {
        context.applicationContext.getSharedPreferences(SYNC_THEME_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val deviceIsLowRam: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        isDeviceLowRam(context)
    }

    private object Keys {
        val PALETTE = stringPreferencesKey("expressive_palette")
        val APPEARANCE = stringPreferencesKey("appearance_mode")
        val ARTWORK_SHAPE = stringPreferencesKey("artwork_shape")
        val WAVY_SCRUBBER = booleanPreferencesKey("wavy_scrubber_enabled")
        val AMBIENT_AURA = booleanPreferencesKey("ambient_aura_enabled")
        val PERFORMANCE_MODE = booleanPreferencesKey("performance_mode_enabled")
        val ARTWORK_COLORS = booleanPreferencesKey("artwork_colors_enabled")
        val BLUR_EFFECTS = booleanPreferencesKey("blur_effects_enabled")
        val SHUFFLE = booleanPreferencesKey("shuffle_enabled")
        val REPEAT = stringPreferencesKey("repeat_mode")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val LAST_TRACK_ID = stringPreferencesKey("last_track_id")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val SORT_ORDER = stringPreferencesKey("library_sort_order")
        val MIN_TRACK_DURATION_SEC = intPreferencesKey("min_track_duration_sec")
        val GAPLESS_PLAYBACK = booleanPreferencesKey("gapless_playback_enabled")
        val CROSSFADE_SEC = intPreferencesKey("crossfade_duration_sec")
        val PAUSE_ON_HEADPHONE_DISCONNECT = booleanPreferencesKey("pause_on_headphone_disconnect")
        val AUDIO_FOCUS_BEHAVIOR = stringPreferencesKey("audio_focus_behavior")
        val ACOUSTIC_ENHANCE = booleanPreferencesKey("acoustic_enhance_enabled")
        val LEGACY_FAVORITES = stringSetPreferencesKey("favorite_track_ids")
        val LEGACY_IMPORTED_URIS = stringSetPreferencesKey("imported_track_uris")
        val LEGACY_MIGRATED = booleanPreferencesKey("room_migration_v1_done")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val SCAN_ALL_FOLDERS = booleanPreferencesKey("scan_all_folders_enabled")
        val DISCOVER_REFRESH_NONCE = intPreferencesKey("discover_refresh_nonce")
        val DISCOVERY_BALANCE = floatPreferencesKey("discovery_balance")
        val PAUSE_LISTENING_HISTORY = booleanPreferencesKey("pause_listening_history")
        val TOTAL_LISTENING_MS = longPreferencesKey("total_listening_ms")
        val QUEUE_SOURCE_LABEL = stringPreferencesKey("queue_source_label")
        val DISPLAY_NAME = stringPreferencesKey("greeting_display_name")
        val LAST_HOME_VISIT_EPOCH_DAY = longPreferencesKey("last_home_visit_epoch_day")
    }

    private val safeDataFlow: Flow<Preferences> = context.cadenceDataStore.data.catch { error ->
        if (error is IOException || error is CorruptionException) {
            emit(emptyPreferences())
        } else {
            throw error
        }
    }

    private fun <T> Preferences.safeGet(key: Preferences.Key<T>): T? =
        runCatching { this[key] }.getOrNull()

    val userProfileFlow: Flow<UserProfile> = safeDataFlow.map { prefs ->
        val rawDone = prefs.safeGet(Keys.ONBOARDING_COMPLETED)
        val syncDone = runCatching {
            syncThemePrefs.getBoolean(SYNC_KEY_ONBOARDING_COMPLETED, false)
        }.getOrDefault(false)
        val resolvedDone = rawDone ?: syncDone
        if (rawDone != null && !syncThemePrefs.contains(SYNC_KEY_ONBOARDING_COMPLETED)) {
            syncThemePrefs.edit()
                .putBoolean(SYNC_KEY_ONBOARDING_COMPLETED, resolvedDone)
                .apply()
        }
        UserProfile(hasCompletedOnboarding = resolvedDone)
    }.distinctUntilChanged()

    val hasCompletedOnboarding: Flow<Boolean> = userProfileFlow
        .map { it.hasCompletedOnboarding }
        .distinctUntilChanged()

    val themePreferencesFlow: Flow<ThemePreferences> = safeDataFlow.map { prefs ->
        val manualPerf = prefs.safeGet(Keys.PERFORMANCE_MODE)
        val perfEnabled = manualPerf ?: deviceIsLowRam
        val resolved = ThemePreferences(
            palette = runCatching { ExpressivePalette.fromId(prefs.safeGet(Keys.PALETTE)) }
                .getOrDefault(ExpressivePalette.DEFAULT),
            appearanceMode = runCatching { AppearanceMode.fromId(prefs.safeGet(Keys.APPEARANCE)) }
                .getOrDefault(AppearanceMode.SYSTEM),
            artworkShape = runCatching { ExpressiveArtworkShape.fromId(prefs.safeGet(Keys.ARTWORK_SHAPE)) }
                .getOrDefault(ExpressiveArtworkShape.SCALLOP),
            wavyScrubberEnabled = prefs.safeGet(Keys.WAVY_SCRUBBER) ?: true,
            ambientAuraEnabled = prefs.safeGet(Keys.AMBIENT_AURA) ?: true,
            performanceModeEnabled = perfEnabled,
            isAutoPerformanceMode = manualPerf == null && deviceIsLowRam,
            artworkColorsEnabled = prefs.safeGet(Keys.ARTWORK_COLORS) ?: false,
            blurEffectsEnabled = prefs.safeGet(Keys.BLUR_EFFECTS) ?: false
        )
        // Backfill synchronous startup mirror if DataStore has values not yet mirrored
        if (!syncThemePrefs.contains(SYNC_KEY_APPEARANCE) || !syncThemePrefs.contains(SYNC_KEY_PALETTE)) {
            syncThemePrefs.edit()
                .putString(SYNC_KEY_PALETTE, resolved.palette.id)
                .putString(SYNC_KEY_APPEARANCE, resolved.appearanceMode.id)
                .putString(SYNC_KEY_ARTWORK_SHAPE, resolved.artworkShape.id)
                .putBoolean(SYNC_KEY_WAVY_SCRUBBER, resolved.wavyScrubberEnabled)
                .putBoolean(SYNC_KEY_AMBIENT_AURA, resolved.ambientAuraEnabled)
                .putBoolean(SYNC_KEY_ARTWORK_COLORS, resolved.artworkColorsEnabled)
                .putBoolean(SYNC_KEY_BLUR_EFFECTS, resolved.blurEffectsEnabled)
                .apply {
                    if (manualPerf != null) {
                        putBoolean(SYNC_KEY_HAS_MANUAL_PERF, true)
                        putBoolean(SYNC_KEY_PERFORMANCE_MODE, manualPerf)
                    }
                }
                .apply()
        }
        resolved
    }.distinctUntilChanged()

    val audioSettingsFlow: Flow<AudioSettings> = safeDataFlow.map { prefs ->
        AudioSettings(
            gaplessPlaybackEnabled = prefs.safeGet(Keys.GAPLESS_PLAYBACK) ?: true,
            crossfadeDurationSec = (prefs.safeGet(Keys.CROSSFADE_SEC) ?: 0).coerceIn(0, 12),
            pauseOnHeadphoneDisconnect = prefs.safeGet(Keys.PAUSE_ON_HEADPHONE_DISCONNECT) ?: true,
            audioFocusBehavior = runCatching { AudioFocusBehavior.fromId(prefs.safeGet(Keys.AUDIO_FOCUS_BEHAVIOR)) }
                .getOrDefault(AudioFocusBehavior.DUCK),
            acousticEnhanceEnabled = prefs.safeGet(Keys.ACOUSTIC_ENHANCE) ?: false
        )
    }.distinctUntilChanged()

    val playbackPreferencesFlow: Flow<PlaybackPreferences> = safeDataFlow.map { prefs ->
        val rawSpeed = prefs.safeGet(Keys.PLAYBACK_SPEED) ?: 1.0f
        val safeSpeed = if (rawSpeed.isFinite()) rawSpeed.coerceIn(0.5f, 2.0f) else 1.0f
        PlaybackPreferences(
            shuffleEnabled = prefs.safeGet(Keys.SHUFFLE) ?: false,
            repeatMode = runCatching { RepeatMode.fromId(prefs.safeGet(Keys.REPEAT)) }
                .getOrDefault(RepeatMode.ALL),
            playbackSpeed = safeSpeed,
            lastTrackId = prefs.safeGet(Keys.LAST_TRACK_ID),
            lastPositionMs = (prefs.safeGet(Keys.LAST_POSITION_MS) ?: 0L).coerceAtLeast(0L),
            sortOrder = runCatching { LibrarySortOrder.fromId(prefs.safeGet(Keys.SORT_ORDER)) }
                .getOrDefault(LibrarySortOrder.DATE_ADDED_DESC),
            minTrackDurationSec = (prefs.safeGet(Keys.MIN_TRACK_DURATION_SEC) ?: DEFAULT_MIN_TRACK_DURATION_SEC).coerceIn(0, 300)
        )
    }.distinctUntilChanged()

    val preferencesFlow: Flow<UserPreferences> = safeDataFlow.map { prefs ->
        val rawSpeed = prefs.safeGet(Keys.PLAYBACK_SPEED) ?: 1.0f
        val safeSpeed = if (rawSpeed.isFinite()) rawSpeed.coerceIn(0.5f, 2.0f) else 1.0f
        UserPreferences(
            palette = runCatching { ExpressivePalette.fromId(prefs.safeGet(Keys.PALETTE)) }
                .getOrDefault(ExpressivePalette.DEFAULT),
            appearanceMode = runCatching { AppearanceMode.fromId(prefs.safeGet(Keys.APPEARANCE)) }
                .getOrDefault(AppearanceMode.SYSTEM),
            artworkShape = runCatching { ExpressiveArtworkShape.fromId(prefs.safeGet(Keys.ARTWORK_SHAPE)) }
                .getOrDefault(ExpressiveArtworkShape.SCALLOP),
            wavyScrubberEnabled = prefs.safeGet(Keys.WAVY_SCRUBBER) ?: true,
            ambientAuraEnabled = prefs.safeGet(Keys.AMBIENT_AURA) ?: true,
            performanceModeEnabled = prefs.safeGet(Keys.PERFORMANCE_MODE) ?: deviceIsLowRam,
            artworkColorsEnabled = prefs.safeGet(Keys.ARTWORK_COLORS) ?: false,
            blurEffectsEnabled = prefs.safeGet(Keys.BLUR_EFFECTS) ?: false,
            shuffleEnabled = prefs.safeGet(Keys.SHUFFLE) ?: false,
            repeatMode = runCatching { RepeatMode.fromId(prefs.safeGet(Keys.REPEAT)) }
                .getOrDefault(RepeatMode.ALL),
            playbackSpeed = safeSpeed,
            lastTrackId = prefs.safeGet(Keys.LAST_TRACK_ID),
            lastPositionMs = (prefs.safeGet(Keys.LAST_POSITION_MS) ?: 0L).coerceAtLeast(0L),
            sortOrder = runCatching { LibrarySortOrder.fromId(prefs.safeGet(Keys.SORT_ORDER)) }
                .getOrDefault(LibrarySortOrder.DATE_ADDED_DESC),
            minTrackDurationSec = (prefs.safeGet(Keys.MIN_TRACK_DURATION_SEC) ?: DEFAULT_MIN_TRACK_DURATION_SEC).coerceIn(0, 300),
            gaplessPlaybackEnabled = prefs.safeGet(Keys.GAPLESS_PLAYBACK) ?: true,
            crossfadeDurationSec = (prefs.safeGet(Keys.CROSSFADE_SEC) ?: 0).coerceIn(0, 12),
            pauseOnHeadphoneDisconnect = prefs.safeGet(Keys.PAUSE_ON_HEADPHONE_DISCONNECT) ?: true,
            audioFocusBehavior = runCatching { AudioFocusBehavior.fromId(prefs.safeGet(Keys.AUDIO_FOCUS_BEHAVIOR)) }
                .getOrDefault(AudioFocusBehavior.DUCK),
            acousticEnhanceEnabled = prefs.safeGet(Keys.ACOUSTIC_ENHANCE) ?: false,
            legacyFavoriteTrackIds = prefs.safeGet(Keys.LEGACY_FAVORITES) ?: emptySet(),
            legacyImportedTrackUris = prefs.safeGet(Keys.LEGACY_IMPORTED_URIS) ?: emptySet()
        )
    }.distinctUntilChanged()

    val scanAllFoldersFlow: Flow<Boolean> = safeDataFlow
        .map { prefs -> prefs.safeGet(Keys.SCAN_ALL_FOLDERS) ?: false }
        .distinctUntilChanged()

    suspend fun isScanAllFoldersEnabled(): Boolean =
        safeDataFlow.first().safeGet(Keys.SCAN_ALL_FOLDERS) ?: false

    suspend fun setScanAllFoldersEnabled(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.SCAN_ALL_FOLDERS] = enabled }
    }

    val discoverRefreshNonceFlow: Flow<Int> = safeDataFlow.map { prefs ->
        val raw = prefs.safeGet(Keys.DISCOVER_REFRESH_NONCE)
        val sync = runCatching {
            syncThemePrefs.getInt(SYNC_KEY_DISCOVER_REFRESH_NONCE, 0)
        }.getOrDefault(0)
        val resolved = (raw ?: sync).coerceAtLeast(0)
        if (raw != null && !syncThemePrefs.contains(SYNC_KEY_DISCOVER_REFRESH_NONCE)) {
            syncThemePrefs.edit()
                .putInt(SYNC_KEY_DISCOVER_REFRESH_NONCE, resolved)
                .apply()
        }
        resolved
    }.distinctUntilChanged()

    suspend fun setDiscoverRefreshNonce(nonce: Int) {
        val safeNonce = nonce.coerceAtLeast(0)
        syncThemePrefs.edit()
            .putInt(SYNC_KEY_DISCOVER_REFRESH_NONCE, safeNonce)
            .apply()
        context.cadenceDataStore.edit { it[Keys.DISCOVER_REFRESH_NONCE] = safeNonce }
    }

    val discoveryBalanceFlow: Flow<Float> = safeDataFlow.map { prefs ->
        val raw = prefs.safeGet(Keys.DISCOVERY_BALANCE)
        val sync = runCatching {
            syncThemePrefs.getFloat(SYNC_KEY_DISCOVERY_BALANCE, DEFAULT_DISCOVERY_BALANCE)
        }.getOrDefault(DEFAULT_DISCOVERY_BALANCE)
        val resolved = (raw ?: sync).let { if (it.isFinite()) it.coerceIn(0f, 1f) else DEFAULT_DISCOVERY_BALANCE }
        if (raw != null && !syncThemePrefs.contains(SYNC_KEY_DISCOVERY_BALANCE)) {
            syncThemePrefs.edit()
                .putFloat(SYNC_KEY_DISCOVERY_BALANCE, resolved)
                .apply()
        }
        resolved
    }.distinctUntilChanged()

    suspend fun setDiscoveryBalance(balance: Float) {
        val safeBalance = if (balance.isFinite()) balance.coerceIn(0f, 1f) else DEFAULT_DISCOVERY_BALANCE
        syncThemePrefs.edit()
            .putFloat(SYNC_KEY_DISCOVERY_BALANCE, safeBalance)
            .apply()
        context.cadenceDataStore.edit { it[Keys.DISCOVERY_BALANCE] = safeBalance }
    }

    val queueSourceLabelFlow: Flow<String> = safeDataFlow.map { prefs ->
        val raw = prefs.safeGet(Keys.QUEUE_SOURCE_LABEL)
        val sync = runCatching {
            syncThemePrefs.getString(SYNC_KEY_QUEUE_SOURCE_LABEL, "").orEmpty()
        }.getOrDefault("")
        val resolved = (raw ?: sync).trim().take(MAX_QUEUE_SOURCE_LABEL_LENGTH)
        if (raw != null && !syncThemePrefs.contains(SYNC_KEY_QUEUE_SOURCE_LABEL)) {
            syncThemePrefs.edit()
                .putString(SYNC_KEY_QUEUE_SOURCE_LABEL, resolved)
                .apply()
        }
        resolved
    }.distinctUntilChanged()

    suspend fun setQueueSourceLabel(label: String) {
        val safeLabel = label.trim().take(MAX_QUEUE_SOURCE_LABEL_LENGTH)
        syncThemePrefs.edit()
            .putString(SYNC_KEY_QUEUE_SOURCE_LABEL, safeLabel)
            .apply()
        context.cadenceDataStore.edit { it[Keys.QUEUE_SOURCE_LABEL] = safeLabel }
    }

    val displayNameFlow: Flow<String> = safeDataFlow.map { prefs ->
        val raw = prefs.safeGet(Keys.DISPLAY_NAME)
        val sync = runCatching {
            syncThemePrefs.getString(SYNC_KEY_DISPLAY_NAME, "").orEmpty()
        }.getOrDefault("")
        val resolved = sanitizeDisplayName(raw ?: sync)
        if (raw != null && !syncThemePrefs.contains(SYNC_KEY_DISPLAY_NAME)) {
            syncThemePrefs.edit()
                .putString(SYNC_KEY_DISPLAY_NAME, resolved)
                .apply()
        }
        resolved
    }.distinctUntilChanged()

    suspend fun setDisplayName(name: String) {
        val safeName = sanitizeDisplayName(name)
        syncThemePrefs.edit()
            .putString(SYNC_KEY_DISPLAY_NAME, safeName)
            .apply()
        context.cadenceDataStore.edit { it[Keys.DISPLAY_NAME] = safeName }
    }

    suspend fun recordHomeVisitEpochDay(epochDay: Long) {
        val safeDay = epochDay.coerceAtLeast(0L)
        syncThemePrefs.edit()
            .putLong(SYNC_KEY_LAST_HOME_VISIT_EPOCH_DAY, safeDay)
            .apply()
        context.cadenceDataStore.edit { it[Keys.LAST_HOME_VISIT_EPOCH_DAY] = safeDay }
    }

    val pauseListeningHistoryFlow: Flow<Boolean> = safeDataFlow.map { prefs ->
        val raw = prefs.safeGet(Keys.PAUSE_LISTENING_HISTORY)
        val sync = runCatching {
            syncThemePrefs.getBoolean(SYNC_KEY_PAUSE_LISTENING_HISTORY, false)
        }.getOrDefault(false)
        val resolved = raw ?: sync
        if (raw != null && !syncThemePrefs.contains(SYNC_KEY_PAUSE_LISTENING_HISTORY)) {
            syncThemePrefs.edit()
                .putBoolean(SYNC_KEY_PAUSE_LISTENING_HISTORY, resolved)
                .apply()
        }
        resolved
    }.distinctUntilChanged()

    suspend fun isPauseListeningHistoryEnabled(): Boolean {
        val raw = safeDataFlow.first().safeGet(Keys.PAUSE_LISTENING_HISTORY)
        val sync = runCatching {
            syncThemePrefs.getBoolean(SYNC_KEY_PAUSE_LISTENING_HISTORY, false)
        }.getOrDefault(false)
        val resolved = raw ?: sync
        if (raw != null && !syncThemePrefs.contains(SYNC_KEY_PAUSE_LISTENING_HISTORY)) {
            syncThemePrefs.edit()
                .putBoolean(SYNC_KEY_PAUSE_LISTENING_HISTORY, resolved)
                .apply()
        }
        return resolved
    }

    suspend fun setPauseListeningHistoryEnabled(paused: Boolean) {
        syncThemePrefs.edit()
            .putBoolean(SYNC_KEY_PAUSE_LISTENING_HISTORY, paused)
            .apply()
        context.cadenceDataStore.edit { it[Keys.PAUSE_LISTENING_HISTORY] = paused }
    }

    val totalListeningMsFlow: Flow<Long> = safeDataFlow
        .map { prefs -> (prefs.safeGet(Keys.TOTAL_LISTENING_MS) ?: 0L).coerceAtLeast(0L) }
        .distinctUntilChanged()

    suspend fun getTotalListeningMs(): Long =
        (safeDataFlow.first().safeGet(Keys.TOTAL_LISTENING_MS) ?: 0L).coerceAtLeast(0L)

    suspend fun addListeningTimeMs(deltaMs: Long) {
        if (deltaMs <= 0L) return
        context.cadenceDataStore.edit { prefs ->
            val current = (prefs[Keys.TOTAL_LISTENING_MS] ?: 0L).coerceAtLeast(0L)
            prefs[Keys.TOTAL_LISTENING_MS] = current + deltaMs
        }
    }

    suspend fun resetListeningTimeMs() {
        context.cadenceDataStore.edit { prefs ->
            prefs[Keys.TOTAL_LISTENING_MS] = 0L
        }
    }

    suspend fun getMinTrackDurationSec(): Int =
        (safeDataFlow.first().safeGet(Keys.MIN_TRACK_DURATION_SEC) ?: DEFAULT_MIN_TRACK_DURATION_SEC).coerceIn(0, 300)

    suspend fun isLegacyMigrationDone(): Boolean =
        safeDataFlow.first().safeGet(Keys.LEGACY_MIGRATED) ?: false

    suspend fun markLegacyMigrationDone() {
        context.cadenceDataStore.edit { it[Keys.LEGACY_MIGRATED] = true }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.cadenceDataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
        }
        syncThemePrefs.edit()
            .putBoolean(SYNC_KEY_ONBOARDING_COMPLETED, completed)
            .apply()
    }

    suspend fun completeOnboarding() {
        setOnboardingCompleted(true)
    }

    suspend fun setPalette(palette: ExpressivePalette) {
        syncThemePrefs.edit().putString(SYNC_KEY_PALETTE, palette.id).apply()
        context.cadenceDataStore.edit { it[Keys.PALETTE] = palette.id }
    }

    suspend fun setAppearanceMode(mode: AppearanceMode) {
        syncThemePrefs.edit().putString(SYNC_KEY_APPEARANCE, mode.id).apply()
        context.cadenceDataStore.edit { it[Keys.APPEARANCE] = mode.id }
    }

    suspend fun setArtworkShape(shape: ExpressiveArtworkShape) {
        syncThemePrefs.edit().putString(SYNC_KEY_ARTWORK_SHAPE, shape.id).apply()
        context.cadenceDataStore.edit { it[Keys.ARTWORK_SHAPE] = shape.id }
    }

    suspend fun setWavyScrubberEnabled(enabled: Boolean) {
        syncThemePrefs.edit().putBoolean(SYNC_KEY_WAVY_SCRUBBER, enabled).apply()
        context.cadenceDataStore.edit { it[Keys.WAVY_SCRUBBER] = enabled }
    }

    suspend fun setAmbientAuraEnabled(enabled: Boolean) {
        syncThemePrefs.edit().putBoolean(SYNC_KEY_AMBIENT_AURA, enabled).apply()
        context.cadenceDataStore.edit { it[Keys.AMBIENT_AURA] = enabled }
    }

    suspend fun setPerformanceModeEnabled(enabled: Boolean) {
        syncThemePrefs.edit()
            .putBoolean(SYNC_KEY_HAS_MANUAL_PERF, true)
            .putBoolean(SYNC_KEY_PERFORMANCE_MODE, enabled)
            .apply()
        context.cadenceDataStore.edit { it[Keys.PERFORMANCE_MODE] = enabled }
    }

    suspend fun setArtworkColorsEnabled(enabled: Boolean) {
        syncThemePrefs.edit().putBoolean(SYNC_KEY_ARTWORK_COLORS, enabled).apply()
        context.cadenceDataStore.edit { it[Keys.ARTWORK_COLORS] = enabled }
    }

    suspend fun setBlurEffectsEnabled(enabled: Boolean) {
        syncThemePrefs.edit().putBoolean(SYNC_KEY_BLUR_EFFECTS, enabled).apply()
        context.cadenceDataStore.edit { it[Keys.BLUR_EFFECTS] = enabled }
    }

    suspend fun setMinTrackDurationSec(seconds: Int) {
        context.cadenceDataStore.edit { it[Keys.MIN_TRACK_DURATION_SEC] = seconds.coerceIn(0, 300) }
    }

    suspend fun setGaplessPlaybackEnabled(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.GAPLESS_PLAYBACK] = enabled }
    }

    suspend fun setCrossfadeDurationSec(seconds: Int) {
        context.cadenceDataStore.edit { it[Keys.CROSSFADE_SEC] = seconds.coerceIn(0, 12) }
    }

    suspend fun setPauseOnHeadphoneDisconnect(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.PAUSE_ON_HEADPHONE_DISCONNECT] = enabled }
    }

    suspend fun setAudioFocusBehavior(behavior: AudioFocusBehavior) {
        context.cadenceDataStore.edit { it[Keys.AUDIO_FOCUS_BEHAVIOR] = behavior.id }
    }

    suspend fun setAcousticEnhanceEnabled(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.ACOUSTIC_ENHANCE] = enabled }
    }

    suspend fun setShuffleEnabled(enabled: Boolean) {
        context.cadenceDataStore.edit { it[Keys.SHUFFLE] = enabled }
    }

    suspend fun setRepeatMode(mode: RepeatMode) {
        context.cadenceDataStore.edit { it[Keys.REPEAT] = mode.id }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        val safeSpeed = if (!speed.isFinite()) 1.0f else speed.coerceIn(0.5f, 2.0f)
        context.cadenceDataStore.edit { it[Keys.PLAYBACK_SPEED] = safeSpeed }
    }

    suspend fun setSortOrder(order: LibrarySortOrder) {
        context.cadenceDataStore.edit { it[Keys.SORT_ORDER] = order.id }
    }

    suspend fun savePlaybackPosition(trackId: String, positionMs: Long) {
        context.cadenceDataStore.edit { prefs ->
            prefs[Keys.LAST_TRACK_ID] = trackId
            prefs[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    internal suspend fun clearAllForTesting() {
        context.cadenceDataStore.edit { it.clear() }
        context.applicationContext
            .getSharedPreferences(SYNC_THEME_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    companion object {
        const val DEFAULT_MIN_TRACK_DURATION_SEC = 60
        const val DEFAULT_DISCOVERY_BALANCE = 0.5f
        const val SYNC_THEME_PREFS_NAME = "cadence_theme_sync_prefs"
        internal const val SYNC_KEY_PALETTE = "expressive_palette"
        internal const val SYNC_KEY_APPEARANCE = "appearance_mode"
        internal const val SYNC_KEY_ARTWORK_SHAPE = "artwork_shape"
        internal const val SYNC_KEY_WAVY_SCRUBBER = "wavy_scrubber_enabled"
        internal const val SYNC_KEY_AMBIENT_AURA = "ambient_aura_enabled"
        internal const val SYNC_KEY_HAS_MANUAL_PERF = "has_manual_performance_mode"
        internal const val SYNC_KEY_PERFORMANCE_MODE = "performance_mode_enabled"
        internal const val SYNC_KEY_ARTWORK_COLORS = "artwork_colors_enabled"
        internal const val SYNC_KEY_BLUR_EFFECTS = "blur_effects_enabled"
        internal const val SYNC_KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        internal const val SYNC_KEY_DISCOVER_REFRESH_NONCE = "discover_refresh_nonce"
        internal const val SYNC_KEY_DISCOVERY_BALANCE = "discovery_balance"
        internal const val SYNC_KEY_PAUSE_LISTENING_HISTORY = "pause_listening_history"
        internal const val SYNC_KEY_QUEUE_SOURCE_LABEL = "queue_source_label"
        internal const val SYNC_KEY_DISPLAY_NAME = "greeting_display_name"
        internal const val SYNC_KEY_LAST_HOME_VISIT_EPOCH_DAY = "last_home_visit_epoch_day"
        const val MAX_QUEUE_SOURCE_LABEL_LENGTH = 80
        const val MAX_DISPLAY_NAME_LENGTH = 20

        private fun sanitizeDisplayName(raw: String): String = raw
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
            .replace(Regex("\\s+"), " ")
            .take(MAX_DISPLAY_NAME_LENGTH)

        fun readStartupDiscoverRefreshNonce(context: Context): Int = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(
                SYNC_THEME_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            prefs.getInt(SYNC_KEY_DISCOVER_REFRESH_NONCE, 0).coerceAtLeast(0)
        }.getOrDefault(0)

        fun readStartupDiscoveryBalance(context: Context): Float = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(
                SYNC_THEME_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            val value = prefs.getFloat(SYNC_KEY_DISCOVERY_BALANCE, DEFAULT_DISCOVERY_BALANCE)
            if (value.isFinite()) value.coerceIn(0f, 1f) else DEFAULT_DISCOVERY_BALANCE
        }.getOrDefault(DEFAULT_DISCOVERY_BALANCE)

        fun readStartupPauseListeningHistory(context: Context): Boolean = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(
                SYNC_THEME_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            prefs.getBoolean(SYNC_KEY_PAUSE_LISTENING_HISTORY, false)
        }.getOrDefault(false)

        fun readStartupQueueSourceLabel(context: Context): String = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(
                SYNC_THEME_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            prefs.getString(SYNC_KEY_QUEUE_SOURCE_LABEL, "")
                .orEmpty()
                .trim()
                .take(MAX_QUEUE_SOURCE_LABEL_LENGTH)
        }.getOrDefault("")

        fun readStartupDisplayName(context: Context): String = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(
                SYNC_THEME_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            sanitizeDisplayName(prefs.getString(SYNC_KEY_DISPLAY_NAME, "").orEmpty())
        }.getOrDefault("")

        fun readStartupLastHomeVisitEpochDay(context: Context): Long = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(
                SYNC_THEME_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            prefs.getLong(SYNC_KEY_LAST_HOME_VISIT_EPOCH_DAY, -1L)
        }.getOrDefault(-1L)

        private fun isDeviceLowRam(context: Context): Boolean {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            return am?.isLowRamDevice == true
        }

        /**
         * Reads the mirrored onboarding state synchronously from SharedPreferences so
         * cold start resolves the onboarding gate with zero frame-1 flicker.
         */
        fun readStartupUserProfileSnapshot(context: Context): UserProfile = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(
                SYNC_THEME_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            UserProfile(
                hasCompletedOnboarding = runCatching {
                    prefs.getBoolean(SYNC_KEY_ONBOARDING_COMPLETED, false)
                }.getOrDefault(false)
            )
        }.getOrDefault(UserProfile())

        /**
         * Reads the mirrored theme settings synchronously from SharedPreferences so
         * MainActivity.onCreate() and Compose frame 1 resolve the exact user theme
         * (Light/Dark/Auto + palette) immediately with zero dark-to-light startup flash.
         */
        fun readStartupThemeSnapshot(context: Context): ThemePreferences = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(
                SYNC_THEME_PREFS_NAME,
                Context.MODE_PRIVATE
            )
            val lowRam = isDeviceLowRam(context)
            val hasManualPerf = runCatching { prefs.getBoolean(SYNC_KEY_HAS_MANUAL_PERF, false) }.getOrDefault(false)
            val perfEnabled = if (hasManualPerf) {
                runCatching { prefs.getBoolean(SYNC_KEY_PERFORMANCE_MODE, lowRam) }.getOrDefault(lowRam)
            } else {
                lowRam
            }
            ThemePreferences(
                palette = runCatching { ExpressivePalette.fromId(prefs.getString(SYNC_KEY_PALETTE, null)) }
                    .getOrDefault(ExpressivePalette.DEFAULT),
                appearanceMode = runCatching { AppearanceMode.fromId(prefs.getString(SYNC_KEY_APPEARANCE, null)) }
                    .getOrDefault(AppearanceMode.SYSTEM),
                artworkShape = runCatching { ExpressiveArtworkShape.fromId(prefs.getString(SYNC_KEY_ARTWORK_SHAPE, null)) }
                    .getOrDefault(ExpressiveArtworkShape.SCALLOP),
                wavyScrubberEnabled = runCatching { prefs.getBoolean(SYNC_KEY_WAVY_SCRUBBER, true) }.getOrDefault(true),
                ambientAuraEnabled = runCatching { prefs.getBoolean(SYNC_KEY_AMBIENT_AURA, true) }.getOrDefault(true),
                performanceModeEnabled = perfEnabled,
                isAutoPerformanceMode = !hasManualPerf && lowRam,
                artworkColorsEnabled = runCatching { prefs.getBoolean(SYNC_KEY_ARTWORK_COLORS, false) }.getOrDefault(false),
                blurEffectsEnabled = runCatching { prefs.getBoolean(SYNC_KEY_BLUR_EFFECTS, false) }.getOrDefault(false)
            )
        }.getOrDefault(ThemePreferences())
    }
}
