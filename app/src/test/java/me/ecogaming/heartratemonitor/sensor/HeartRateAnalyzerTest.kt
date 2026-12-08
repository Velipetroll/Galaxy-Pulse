package me.ecogaming.heartratemonitor.sensor

import android.hardware.SensorManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRateAnalyzerTest {

    @Test
    fun calibrationLasts10sAndAutoStopsAt15s() {
        val analyzer = HeartRateAnalyzer()
        analyzer.reset(autoStop = true)

        var tsNs = 1_000_000_000L
        var nowMs = 1_000L

        // Feed steady ~72 bpm beats (every ~833ms) for 16 seconds
        var snap = analyzer.onHeartRateReading(72f, SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM, tsNs, nowMs)
        assertEquals(10, snap.calibrationRemainingSec)
        assertFalse(snap.shouldAutoStop)

        // At +5s: still calibrating
        for (i in 1..6) {
            tsNs += 833_000_000L
            nowMs += 833L
            snap = analyzer.onHeartRateReading(72f, SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM, tsNs, nowMs)
        }
        assertTrue(snap.calibrationRemainingSec in 4..6)
        assertFalse(snap.shouldAutoStop)

        // At +10.8s: calibration complete, now in 5s auto-capture window
        for (i in 1..7) {
            tsNs += 833_000_000L
            nowMs += 833L
            snap = analyzer.onHeartRateReading(72f, SensorManager.SENSOR_STATUS_ACCURACY_HIGH, tsNs, nowMs)
        }
        assertEquals(0, snap.calibrationRemainingSec)
        assertTrue(snap.autoStopRemainingSec in 3..5)
        assertFalse(snap.shouldAutoStop)

        // Advance past 15s total -> shouldAutoStop becomes true
        for (i in 1..6) {
            tsNs += 833_000_000L
            nowMs += 833L
            snap = analyzer.onHeartRateReading(72f, SensorManager.SENSOR_STATUS_ACCURACY_HIGH, tsNs, nowMs)
        }
        assertTrue(snap.shouldAutoStop)
        assertEquals(100, snap.precisionPercent)
        assertEquals(72, snap.filteredAverage)
    }

    @Test
    fun rejectsIsolated150BpmSpikeAndComputesRmssd() {
        val analyzer = HeartRateAnalyzer()
        analyzer.reset(autoStop = false)

        // Alternating 800ms / 840ms IBIs -> successive diff is 40ms -> RMSSD should be ~40ms
        val ibisMs = listOf(800L, 840L, 800L, 840L, 800L, 840L, 800L)
        var tsNs = 1_000_000_000L
        var nowMs = 1_000L

        var snap = analyzer.onHeartRateReading(73f, SensorManager.SENSOR_STATUS_ACCURACY_HIGH, tsNs, nowMs)
        assertNull(snap.rmssdMs)

        for (ibi in ibisMs) {
            tsNs += ibi * 1_000_000L
            nowMs += ibi
            analyzer.onHeartRateReading(73f, SensorManager.SENSOR_STATUS_ACCURACY_HIGH, tsNs, nowMs)
        }

        // Inject a single 150 bpm spike -> must be rejected
        tsNs += 800_000_000L
        nowMs += 800L
        val afterSpike = analyzer.onHeartRateReading(150f, SensorManager.SENSOR_STATUS_ACCURACY_HIGH, tsNs, nowMs)
        assertEquals(73, afterSpike.liveBpm)
        assertEquals(73, afterSpike.maxBpm)

        assertNotNull(afterSpike.rmssdMs)
        assertEquals(40, afterSpike.rmssdMs)
        assertFalse(afterSpike.shouldAutoStop)
    }
}
