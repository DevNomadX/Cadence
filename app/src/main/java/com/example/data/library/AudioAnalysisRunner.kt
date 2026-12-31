package com.example.data.library

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import com.example.data.Track
import com.example.data.db.TrackDao
import com.example.data.db.TrackEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** Reasons why background on-device audio analysis pauses cleanly and resumes later. */
enum class AnalysisPauseReason {
    SCANNING,
    LOW_BATTERY,
    POWER_SAVE
}

data class AudioAnalysisBatchSummary(
    val analyzedCount: Int = 0,
    val skippedBadFileCount: Int = 0,
    val pausedReason: AnalysisPauseReason? = null
)

fun interface AudioSampleDecoder {
    suspend fun analyze(track: TrackEntity): AudioAnalysisResult?
}

fun interface AnalysisConditionChecker {
    fun checkPauseReason(): AnalysisPauseReason?
}

/**
 * Zero-permission device health checker that pauses analysis during active library scans,
 * low battery (<= 15% while discharging), or Android battery saver mode while discharging.
 */
class AndroidAnalysisConditionChecker(
    private val context: Context,
    private val isScanningProvider: () -> Boolean,
    private val lowBatteryThresholdPercent: Int = DEFAULT_LOW_BATTERY_PERCENT
) : AnalysisConditionChecker {
    private val appContext = context.applicationContext

    override fun checkPauseReason(): AnalysisPauseReason? {
        if (isScanningProvider()) return AnalysisPauseReason.SCANNING

        val batteryIntent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        if (!isCharging && batteryIntent != null) {
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0 && (level * 100) / scale <= lowBatteryThresholdPercent) {
                return AnalysisPauseReason.LOW_BATTERY
            }
        }

        if (!isCharging) {
            val powerManager = appContext.getSystemService(PowerManager::class.java)
            if (powerManager?.isPowerSaveMode == true) {
                return AnalysisPauseReason.POWER_SAVE
            }
        }

        return null
    }

    companion object {
        const val DEFAULT_LOW_BATTERY_PERCENT: Int = 15
    }
}

/**
 * Runs on-device audio analysis in small background batches, pausing cleanly during library scans
 * or low battery and resuming later from the first unanalyzed track. Failed/corrupt files are
 * stamped with [currentAnalysisVersion] so they are skipped instead of retried forever.
 */
class AudioAnalysisRunner(
    private val trackDao: TrackDao,
    private val decoder: AudioSampleDecoder,
    private val conditionChecker: AnalysisConditionChecker,
    private val currentAnalysisVersion: Int = Track.CURRENT_ANALYSIS_VERSION,
    private val interBatchDelayMs: Long = DEFAULT_INTER_BATCH_DELAY_MS
) {
    private val runMutex = Mutex()

    suspend fun runPendingAnalysis(
        batchSize: Int = DEFAULT_BATCH_SIZE,
        maxBatches: Int = Int.MAX_VALUE
    ): AudioAnalysisBatchSummary {
        if (!runMutex.tryLock()) return AudioAnalysisBatchSummary()
        return try {
            withContext(Dispatchers.IO) {
                var analyzed = 0
                var skippedBad = 0
                var batchesRun = 0
                val safeBatchSize = batchSize.coerceIn(1, 16)

                while (batchesRun < maxBatches) {
                    currentCoroutineContext().ensureActive()
                    conditionChecker.checkPauseReason()?.let { reason ->
                        return@withContext AudioAnalysisBatchSummary(analyzed, skippedBad, reason)
                    }

                    val pending = trackDao.getTracksPendingAudioAnalysis(
                        currentVersion = currentAnalysisVersion,
                        limit = safeBatchSize
                    )
                    if (pending.isEmpty()) break

                    for (entity in pending) {
                        currentCoroutineContext().ensureActive()
                        conditionChecker.checkPauseReason()?.let { reason ->
                            return@withContext AudioAnalysisBatchSummary(analyzed, skippedBad, reason)
                        }

                        val (result, isTransientPermissionError) = try {
                            decoder.analyze(entity) to false
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: SecurityException) {
                            null to true
                        } catch (_: Throwable) {
                            null to false
                        }

                        if (isTransientPermissionError) {
                            yield()
                            continue
                        }

                        if (result != null) {
                            trackDao.updateTrackAudioAnalysis(
                                trackId = entity.id,
                                estimatedBpm = result.estimatedBpm.coerceIn(0, AudioSignalAnalyzer.MAX_BPM),
                                bpmConfidence = result.bpmConfidence.coerceIn(0f, 1f),
                                loudness = if (result.loudness in 0f..1f) result.loudness else -1f,
                                brightness = if (result.brightness in 0f..1f) result.brightness else -1f,
                                analysisVersion = currentAnalysisVersion
                            )
                            analyzed++
                        } else {
                            // Stamp failed/corrupt files so they are skipped until analysisVersion bumps.
                            trackDao.updateTrackAudioAnalysis(
                                trackId = entity.id,
                                estimatedBpm = 0,
                                bpmConfidence = 0f,
                                loudness = -1f,
                                brightness = -1f,
                                analysisVersion = currentAnalysisVersion
                            )
                            skippedBad++
                        }
                        yield()
                    }

                    batchesRun++
                    if (batchesRun < maxBatches && interBatchDelayMs > 0L) {
                        delay(interBatchDelayMs)
                    }
                }

                AudioAnalysisBatchSummary(analyzed, skippedBad, null)
            }
        } finally {
            runMutex.unlock()
        }
    }

    companion object {
        const val DEFAULT_BATCH_SIZE: Int = 3
        const val DEFAULT_INTER_BATCH_DELAY_MS: Long = 150L
    }
}
