package me.ecogaming.heartratemonitor.widget

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import me.ecogaming.heartratemonitor.MainActivity
import me.ecogaming.heartratemonitor.R
import me.ecogaming.heartratemonitor.database.HeartRateHistory
import me.ecogaming.heartratemonitor.database.HeartRateHistoryEntry
import me.ecogaming.heartratemonitor.sensor.HeartRateAnalyzer
import java.util.Date

class PulseWidgetScanService : Service(), SensorEventListener {

    companion object {
        const val ACTION_START_SCAN = "me.ecogaming.heartratemonitor.widget.ACTION_START_SCAN"
        const val ACTION_STOP_SCAN = "me.ecogaming.heartratemonitor.widget.ACTION_STOP_SCAN"
        private const val CHANNEL_ID = "galaxy_pulse_widget_scan"
        private const val NOTIFICATION_ID = 4001
        private const val NO_CONTACT_TIMEOUT_MS = 25_000L
    }

    private lateinit var sensorManager: SensorManager
    private var heartRateSensor: Sensor? = null
    private val analyzer = HeartRateAnalyzer()

    private var isScanning = false
    private var sessionDate = Date()
    private var startElapsedMs = 0L
    private var lastUiUpdateMs = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!isScanning) return
            val now = SystemClock.elapsedRealtime()
            val snap = analyzer.currentSnapshot(now)
            if (snap.shouldAutoStop) {
                finishAndStop()
                return
            }
            if (snap.sampleCount == 0 && (now - startElapsedMs) > NO_CONTACT_TIMEOUT_MS) {
                finishAndStop()
                return
            }
            updateWidgetProgress(snap)
            handler.postDelayed(this, 500L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        heartRateSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SCAN -> {
                finishAndStop()
                return START_NOT_STICKY
            }
            ACTION_START_SCAN, null -> {
                if (isScanning) return START_STICKY
                startScan()
            }
        }
        return START_STICKY
    }

    private fun startScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            // Permission missing: open MainActivity so user can grant BODY_SENSORS
            val permIntent = Intent(this, MainActivity::class.java).apply {
                this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_AUTO_START, true)
            }
            startActivity(permIntent)
            stopSelf()
            return
        }

        val sensor = heartRateSensor
        if (sensor == null) {
            PulseWidgetProvider.updateScanningState(
                this,
                bpmText = "--",
                subtitle = getString(R.string.status_no_sensor),
                isScanning = false
            )
            stopSelf()
            return
        }

        ensureChannel()
        val notification = buildNotification(getString(R.string.widget_scanning_notif))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        isScanning = true
        sessionDate = Date()
        startElapsedMs = SystemClock.elapsedRealtime()
        lastUiUpdateMs = 0L
        analyzer.reset(autoStop = true)

        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_FASTEST)
        PulseWidgetProvider.updateScanningState(
            this,
            bpmText = "--",
            subtitle = getString(R.string.status_place_finger),
            isScanning = true
        )
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 500L)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_HEART_RATE || !isScanning) return
        val now = SystemClock.elapsedRealtime()
        val snap = analyzer.onHeartRateReading(event.values[0], event.accuracy, event.timestamp, now)
        if (snap.sampleCount == 1) {
            sessionDate = Date()
        }
        if (snap.shouldAutoStop) {
            finishAndStop()
            return
        }
        if (now - lastUiUpdateMs >= 450L) {
            lastUiUpdateMs = now
            updateWidgetProgress(snap)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type != Sensor.TYPE_HEART_RATE || !isScanning) return
        analyzer.updateAccuracy(accuracy, SystemClock.elapsedRealtime())
    }

    private fun updateWidgetProgress(snap: HeartRateAnalyzer.Snapshot) {
        val isCalibrating = snap.isWarmingUp || snap.calibrationRemainingSec > 0
        val bpmText = if (!isCalibrating && snap.liveBpm > 0) snap.liveBpm.toString() else "--"
        val subtitle = when {
            snap.calibrationRemainingSec > 0 ->
                getString(R.string.status_calibrating_countdown, snap.calibrationRemainingSec)
            snap.autoStopRemainingSec > 0 ->
                getString(R.string.precision_auto_capturing, snap.autoStopRemainingSec)
            snap.liveBpm > 0 ->
                getString(R.string.status_measuring)
            else ->
                getString(R.string.status_place_finger)
        }
        PulseWidgetProvider.updateScanningState(
            this,
            bpmText = bpmText,
            subtitle = subtitle,
            isScanning = true
        )
    }

    private fun finishAndStop() {
        if (!isScanning) {
            stopSelf()
            return
        }
        isScanning = false
        handler.removeCallbacks(ticker)
        sensorManager.unregisterListener(this)

        val snap = analyzer.currentSnapshot(SystemClock.elapsedRealtime())
        val finalBpm = snap.filteredAverage.takeIf { it > 0 } ?: snap.liveBpm
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        if (prefs.getBoolean("pref_save_history", true) && finalBpm > 0) {
            HeartRateHistory(this).pushValue(HeartRateHistoryEntry(sessionDate, finalBpm))
        }

        PulseWidgetProvider.updateAllWidgets(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        if (isScanning) {
            sensorManager.unregisterListener(this)
            isScanning = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(text: String): Notification {
        val stopIntent = Intent(this, PulseWidgetScanService::class.java).apply {
            action = ACTION_STOP_SCAN
        }
        val stopPending = PendingIntent.getService(
            this,
            4002,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_heart)
            .setColor(ContextCompat.getColor(this, R.color.pulse_crimson))
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, getString(R.string.widget_btn_stop), stopPending)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.widget_scan_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }
    }
}
