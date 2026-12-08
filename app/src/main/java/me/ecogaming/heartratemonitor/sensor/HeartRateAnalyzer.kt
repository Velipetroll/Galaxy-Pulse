package me.ecogaming.heartratemonitor.sensor

import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Biometric analyzer for Samsung TYPE_HEART_RATE (MAX86902):
 * - 10-second calibration phase followed by clean post-calibration averaging
 * - Optional auto-stop after calibration + 5s high-precision capture (15s total)
 * - Real-time HRV (RMSSD in ms) computed from nanosecond hardware inter-beat intervals
 * - Spike-resistant median display + trimmed mean final average
 */
class HeartRateAnalyzer {

    enum class SignalQuality {
        NO_CONTACT,
        CALIBRATING,
        GOOD,
        HIGH
    }

    data class Snapshot(
        val liveBpm: Int,
        val filteredAverage: Int,
        val minBpm: Int,
        val maxBpm: Int,
        val sampleCount: Int,
        val jitterBpm: Int,
        val rmssdMs: Int?,               // null until >= 4 clean successive intervals exist
        val ibiCount: Int,
        val precisionPercent: Int,
        val isStable: Boolean,
        val isWarmingUp: Boolean,
        val calibrationRemainingSec: Int,
        val autoStopRemainingSec: Int,
        val shouldAutoStop: Boolean,
        val quality: SignalQuality
    )

    companion object {
        private const val MIN_VALID_BPM = 38
        private const val MAX_VALID_BPM = 210
        const val CALIBRATION_DURATION_MS = 10_000L
        const val AUTO_CAPTURE_EXTRA_MS = 5_000L
        private const val MAX_SINGLE_JUMP_BPM = 14
        private const val MIN_IBI_MS = 350L
        private const val MAX_IBI_MS = 1450L
        private const val MAX_SUCCESSIVE_IBI_DIFF_MS = 280L
    }

    private val acceptedSamples = mutableListOf<Int>()
    private val postCalibrationSamples = mutableListOf<Int>()
    private val validIbisMs = mutableListOf<Long>()
    private val successiveDiffsSq = mutableListOf<Double>()

    private var pendingOutlier: Int? = null
    private var sensorQuality = SignalQuality.NO_CONTACT
    private var lastDisplayedBpm = 0
    private var calibrationStartMs = 0L
    private var lastBeatTimestampNs = 0L
    private var autoStopEnabled = true

    fun reset(autoStop: Boolean = true) {
        acceptedSamples.clear()
        postCalibrationSamples.clear()
        validIbisMs.clear()
        successiveDiffsSq.clear()
        pendingOutlier = null
        sensorQuality = SignalQuality.NO_CONTACT
        lastDisplayedBpm = 0
        calibrationStartMs = 0L
        lastBeatTimestampNs = 0L
        autoStopEnabled = autoStop
    }

    fun markContactLost(nowMs: Long): Snapshot {
        sensorQuality = SignalQuality.NO_CONTACT
        pendingOutlier = null
        lastBeatTimestampNs = 0L
        return buildSnapshot(live = lastDisplayedBpm, nowMs = nowMs)
    }

    fun updateAccuracy(sensorAccuracy: Int, nowMs: Long): SignalQuality {
        sensorQuality = mapAccuracy(sensorAccuracy)
        return effectiveQuality(nowMs)
    }

    fun onHeartRateReading(
        rawValue: Float,
        sensorAccuracy: Int,
        eventTimestampNs: Long,
        nowMs: Long
    ): Snapshot {
        val bpm = rawValue.roundToInt()
        val mapped = mapAccuracy(sensorAccuracy)

        if (sensorAccuracy == SensorManager.SENSOR_STATUS_NO_CONTACT || bpm <= 0) {
            sensorQuality = SignalQuality.NO_CONTACT
            pendingOutlier = null
            lastBeatTimestampNs = 0L
            return buildSnapshot(live = 0, nowMs = nowMs)
        }

        if (bpm !in MIN_VALID_BPM..MAX_VALID_BPM) {
            sensorQuality = SignalQuality.CALIBRATING
            return buildSnapshot(live = lastDisplayedBpm, nowMs = nowMs)
        }

        if (calibrationStartMs == 0L) {
            calibrationStartMs = nowMs
        }

        sensorQuality = mapped

        val isCalibrated = (nowMs - calibrationStartMs) >= CALIBRATION_DURATION_MS

        // Spike rejection: single > 14 bpm spike ignored unless confirmed by next beat
        if (acceptedSamples.size >= 2) {
            val recentRef = median(acceptedSamples.takeLast(4))
            if (abs(bpm - recentRef) > MAX_SINGLE_JUMP_BPM) {
                val prevOutlier = pendingOutlier
                if (prevOutlier != null && abs(bpm - prevOutlier) <= 10) {
                    acceptedSamples.add(bpm)
                    if (isCalibrated) postCalibrationSamples.add(bpm)
                    pendingOutlier = null
                } else {
                    pendingOutlier = bpm
                    // Do not record IBI or sample for a rejected glitch spike
                    return buildSnapshot(live = lastDisplayedBpm.takeIf { it > 0 } ?: recentRef, nowMs = nowMs)
                }
            } else {
                pendingOutlier = null
                acceptedSamples.add(bpm)
                if (isCalibrated) postCalibrationSamples.add(bpm)
            }
        } else {
            if (acceptedSamples.size == 1 && abs(bpm - acceptedSamples[0]) > 25) {
                acceptedSamples[0] = bpm
            } else {
                acceptedSamples.add(bpm)
            }
            if (isCalibrated) postCalibrationSamples.add(bpm)
        }

        // Record real inter-beat interval (IBI) only for accepted non-glitch beats
        if (lastBeatTimestampNs > 0L && eventTimestampNs > lastBeatTimestampNs) {
            val ibiMs = (eventTimestampNs - lastBeatTimestampNs) / 1_000_000L
            if (ibiMs in MIN_IBI_MS..MAX_IBI_MS) {
                val prevIbi = validIbisMs.lastOrNull()
                if (prevIbi != null) {
                    val diff = abs(ibiMs - prevIbi)
                    if (diff <= MAX_SUCCESSIVE_IBI_DIFF_MS) {
                        successiveDiffsSq.add((diff * diff).toDouble())
                    }
                }
                validIbisMs.add(ibiMs)
            }
        }
        lastBeatTimestampNs = eventTimestampNs

        lastDisplayedBpm = if (acceptedSamples.size >= 3) {
            median(acceptedSamples.takeLast(3))
        } else {
            acceptedSamples.last()
        }

        return buildSnapshot(live = lastDisplayedBpm, nowMs = nowMs)
    }

    fun currentSnapshot(nowMs: Long): Snapshot = buildSnapshot(live = lastDisplayedBpm, nowMs = nowMs)

    private fun computeRmssdMs(): Int? {
        if (successiveDiffsSq.size < 4) return null
        val meanSq = successiveDiffsSq.average()
        return sqrt(meanSq).roundToInt().coerceIn(4, 250)
    }

    private fun effectiveQuality(nowMs: Long): SignalQuality {
        val count = acceptedSamples.size
        if (sensorQuality == SignalQuality.NO_CONTACT) return SignalQuality.NO_CONTACT
        if (calibrationStartMs == 0L) return SignalQuality.CALIBRATING

        val elapsedMs = (nowMs - calibrationStartMs).coerceAtLeast(0L)
        if (elapsedMs < CALIBRATION_DURATION_MS) {
            return SignalQuality.CALIBRATING
        }

        val jitter = recentJitter()
        return when {
            sensorQuality == SignalQuality.HIGH || (count >= 4 && jitter <= 4) -> SignalQuality.HIGH
            else -> SignalQuality.GOOD
        }
    }

    private fun recentJitter(): Int {
        val source = if (postCalibrationSamples.size >= 2) postCalibrationSamples else acceptedSamples
        val recent = source.takeLast(4)
        return if (recent.size >= 2) {
            ((recent.max() - recent.min()) / 2.0).roundToInt()
        } else {
            0
        }
    }

    private fun buildSnapshot(live: Int, nowMs: Long): Snapshot {
        val quality = effectiveQuality(nowMs)
        val elapsedCalMs = if (calibrationStartMs > 0L) (nowMs - calibrationStartMs).coerceAtLeast(0L) else 0L

        val calRemainingSec = if (calibrationStartMs > 0L && elapsedCalMs < CALIBRATION_DURATION_MS) {
            (((CALIBRATION_DURATION_MS - elapsedCalMs) + 999L) / 1000L).toInt().coerceIn(1, 10)
        } else {
            0
        }
        val calibrated = calibrationStartMs > 0L && elapsedCalMs >= CALIBRATION_DURATION_MS
        val warmingUp = !calibrated && calibrationStartMs > 0L

        val totalAutoTargetMs = CALIBRATION_DURATION_MS + AUTO_CAPTURE_EXTRA_MS
        val autoStopRemainingSec = if (autoStopEnabled && calibrated && elapsedCalMs < totalAutoTargetMs) {
            (((totalAutoTargetMs - elapsedCalMs) + 999L) / 1000L).toInt().coerceIn(1, 5)
        } else {
            0
        }

        val metricSamples = if (postCalibrationSamples.size >= 2) {
            postCalibrationSamples
        } else {
            acceptedSamples
        }

        val count = acceptedSamples.size
        val filteredAvg = computeTrimmedMean(metricSamples)
        val minVal = metricSamples.minOrNull() ?: 0
        val maxVal = metricSamples.maxOrNull() ?: 0
        val jitter = recentJitter()
        val rmssd = computeRmssdMs()

        val precision = when {
            calibrationStartMs == 0L -> 0
            autoStopEnabled -> {
                ((elapsedCalMs.toFloat() / totalAutoTargetMs) * 100f).roundToInt().coerceIn(5, 100)
            }
            !calibrated -> {
                ((elapsedCalMs.toFloat() / CALIBRATION_DURATION_MS) * 95f).roundToInt().coerceIn(5, 95)
            }
            else -> 100
        }

        val stable = calibrated && count >= 3 && quality != SignalQuality.NO_CONTACT
        val triggerAutoStop = autoStopEnabled &&
            calibrationStartMs > 0L &&
            elapsedCalMs >= totalAutoTargetMs &&
            count >= 3 &&
            quality != SignalQuality.NO_CONTACT

        return Snapshot(
            liveBpm = live,
            filteredAverage = filteredAvg,
            minBpm = minVal,
            maxBpm = maxVal,
            sampleCount = count,
            jitterBpm = jitter,
            rmssdMs = rmssd,
            ibiCount = successiveDiffsSq.size,
            precisionPercent = precision,
            isStable = stable,
            isWarmingUp = warmingUp,
            calibrationRemainingSec = calRemainingSec,
            autoStopRemainingSec = autoStopRemainingSec,
            shouldAutoStop = triggerAutoStop,
            quality = quality
        )
    }

    private fun computeTrimmedMean(samples: List<Int>): Int {
        if (samples.isEmpty()) return 0
        if (samples.size < 5) {
            return samples.average().roundToInt()
        }
        val sorted = samples.sorted()
        val trim = (sorted.size * 0.15).toInt().coerceAtLeast(1)
        val core = sorted.subList(trim, sorted.size - trim)
        return if (core.isNotEmpty()) core.average().roundToInt() else sorted.average().roundToInt()
    }

    private fun median(values: List<Int>): Int {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2
        } else {
            sorted[mid]
        }
    }

    private fun mapAccuracy(accuracy: Int): SignalQuality = when (accuracy) {
        SensorManager.SENSOR_STATUS_NO_CONTACT -> SignalQuality.NO_CONTACT
        SensorManager.SENSOR_STATUS_UNRELIABLE,
        SensorManager.SENSOR_STATUS_ACCURACY_LOW -> SignalQuality.CALIBRATING
        SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> SignalQuality.GOOD
        SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> SignalQuality.HIGH
        else -> SignalQuality.CALIBRATING
    }
}
