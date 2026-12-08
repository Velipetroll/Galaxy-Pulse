package me.ecogaming.heartratemonitor.fragments

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.navigation.fragment.findNavController
import androidx.preference.PreferenceManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.ecogaming.heartratemonitor.MainActivity
import me.ecogaming.heartratemonitor.R
import me.ecogaming.heartratemonitor.database.HeartRateHistory
import me.ecogaming.heartratemonitor.database.HeartRateHistoryEntry
import me.ecogaming.heartratemonitor.databinding.FragmentHomeBinding
import me.ecogaming.heartratemonitor.sensor.HeartRateAnalyzer
import me.ecogaming.heartratemonitor.sensor.HeartRateAnalyzer.SignalQuality
import me.ecogaming.heartratemonitor.sensor.HeartRateEvaluator
import me.ecogaming.heartratemonitor.widget.PulseWidgetProvider
import java.util.Date
import java.util.Locale

class HomeFragment : Fragment(), SensorEventListener {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private lateinit var sensorManager: SensorManager
    private var heartRateSensor: Sensor? = null

    private var measure = false
    private var sessionDate: Date = Date()
    private var sessionStartElapsed = 0L
    private var lastValidEventElapsed = 0L
    private var notifiedStableLock = false
    private var beatHapticsEnabled = true
    private var autoStopEnabled = true
    private var keepScreenOnEnabled = true

    private val analyzer = HeartRateAnalyzer()
    private var lastReport: HeartRateEvaluator.EvaluationReport? = null

    private lateinit var heartRateHistory: HeartRateHistory

    private val timerHandler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (!measure || _binding == null) return
            val now = SystemClock.elapsedRealtime()
            val elapsedSec = ((now - sessionStartElapsed) / 1000L).coerceAtLeast(0L)
            val mins = elapsedSec / 60
            val secs = elapsedSec % 60
            binding.textSessionTimer.text = String.format(Locale.US, "%02d:%02d", mins, secs)

            // If hardware stopped sending beats for > 4.5s after having readings, notify contact lost
            if (lastValidEventElapsed > 0L && now - lastValidEventElapsed > 4500L) {
                val snap = analyzer.markContactLost(now)
                renderMeasuringSnapshot(snap)
            } else if (lastValidEventElapsed > 0L) {
                val snap = analyzer.currentSnapshot(now)
                renderMeasuringSnapshot(snap)
                if (snap.shouldAutoStop) {
                    triggerAutoStopFinish()
                    return
                }
            }
            timerHandler.postDelayed(this, 500L)
        }
    }

    private enum class ChipTone { IDLE, WARN, ACTIVE }

    private val heartRateRequestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted: Boolean ->
            if (isGranted) {
                measureHeartRate()
            } else {
                showBodySensorRationale(requireContext())
                measure = false
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        sensorManager = requireContext().getSystemService(Context.SENSOR_SERVICE) as SensorManager
        heartRateSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        heartRateHistory = HeartRateHistory(requireContext())

        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    menuInflater.inflate(R.menu.menu_main, menu)
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    return when (menuItem.itemId) {
                        R.id.action_settings -> {
                            findNavController().navigate(R.id.action_homeFragment_to_settingsFragment)
                            true
                        }
                        R.id.action_about -> {
                            findNavController().navigate(R.id.action_homeFragment_to_aboutFragment)
                            true
                        }
                        else -> false
                    }
                }
            },
            viewLifecycleOwner, Lifecycle.State.RESUMED
        )

        binding.textWaveSource.text = getString(R.string.wave_tag_sensor)

        binding.precisionContainer.setOnClickListener {
            if (!measure) {
                lastReport?.let { showEvaluationSheet(it) }
            }
        }

        applyIdleUi(saved = false, finalSnap = null, report = null)

        binding.buttonMeasureHeartRate.setOnClickListener { btn ->
            btn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            measure = !measure
            if (measure) {
                measureHeartRate()
            } else {
                stopMeasuringHeartRate()
            }
        }
    }

    override fun onDestroyView() {
        timerHandler.removeCallbacks(timerRunnable)
        setKeepScreenOn(false)
        super.onDestroyView()
        _binding = null
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_HEART_RATE || !measure || _binding == null) return

        val now = SystemClock.elapsedRealtime()
        val rawBpm = event.values[0]
        val snap = analyzer.onHeartRateReading(rawBpm, event.accuracy, event.timestamp, now)

        if (rawBpm > 0f && event.accuracy != SensorManager.SENSOR_STATUS_NO_CONTACT) {
            lastValidEventElapsed = now
            if (snap.sampleCount == 1) {
                sessionDate = Date()
            }

            // Trigger ONE genuine beat impulse on the oscilloscope at the exact hardware event time
            val qualityWeight = when (snap.quality) {
                SignalQuality.HIGH -> 1.0f
                SignalQuality.GOOD -> 0.85f
                SignalQuality.CALIBRATING -> 0.60f
                SignalQuality.NO_CONTACT -> 0f
            }
            if (qualityWeight > 0f) {
                binding.pulseWaveView.onRealBeatDetected(qualityWeight)
                animateSingleHeartBeat()
                if (beatHapticsEnabled) {
                    binding.root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }

        renderMeasuringSnapshot(snap)
        if (snap.shouldAutoStop) {
            triggerAutoStopFinish()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type != Sensor.TYPE_HEART_RATE || !measure || _binding == null) return
        val now = SystemClock.elapsedRealtime()
        analyzer.updateAccuracy(accuracy, now)
        renderMeasuringSnapshot(analyzer.currentSnapshot(now))
    }

    override fun onResume() {
        super.onResume()
        val mainAct = activity as? MainActivity
        if (mainAct?.consumeAutoStart() == true && !measure) {
            measure = true
            measureHeartRate()
        }
    }

    override fun onPause() {
        super.onPause()
        if (measure) {
            stopMeasuringHeartRate(showSheet = false)
            measure = false
        }
    }

    private fun measureHeartRate() {
        if (heartRateSensor == null) {
            setStatusChip(ChipTone.WARN, getString(R.string.status_no_sensor))
            binding.textGuidance.text = getString(R.string.hint_no_sensor)
            measure = false
            return
        }

        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
            autoStopEnabled = prefs.getBoolean("pref_auto_stop", true)
            keepScreenOnEnabled = prefs.getBoolean("pref_keep_screen_on", true)
            beatHapticsEnabled = prefs.getBoolean("pref_beat_haptics", true)

            analyzer.reset(autoStop = autoStopEnabled)
            lastReport = null
            notifiedStableLock = false
            lastValidEventElapsed = 0L
            sessionDate = Date()
            sessionStartElapsed = SystemClock.elapsedRealtime()
            setKeepScreenOn(keepScreenOnEnabled)

            // Register ONLY TYPE_HEART_RATE so Samsung's MAX86902 runs full RED + IR LEDs without conflict
            sensorManager.registerListener(this, heartRateSensor, SensorManager.SENSOR_DELAY_FASTEST)

            binding.textHeartRate.text = getString(R.string.text_heart_rate_idle)
            binding.textHeartRateAverage.text = getString(R.string.text_heart_rate_idle)
            binding.textMinMax.text = getString(R.string.text_heart_rate_idle)
            binding.textHeartZone.text = getString(R.string.zone_idle)
            binding.textHeartZone.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
            binding.textSessionTimer.text = "00:00"
            binding.progressPrecision.setProgressCompat(0, false)
            binding.textPrecisionLabel.text = getString(R.string.precision_waiting_contact)
            binding.textPrecisionMeta.text = "0%"

            binding.pulseHaloView.setMeasuring(true)
            binding.pulseHaloView.setContactState(false)
            binding.pulseWaveView.setMeasuring(true)
            binding.pulseWaveView.setQualityState(contact = false, isLocked = false)

            setStatusChip(ChipTone.WARN, getString(R.string.status_place_finger))
            binding.textGuidance.text = getString(R.string.hint_place_finger)
            styleActionButton(isMeasuring = true)

            timerHandler.removeCallbacks(timerRunnable)
            timerHandler.post(timerRunnable)
        } else {
            if (ActivityCompat.shouldShowRequestPermissionRationale(requireActivity(), Manifest.permission.BODY_SENSORS)) {
                showBodySensorRationale(requireContext())
                measure = false
            } else {
                heartRateRequestPermissionLauncher.launch(Manifest.permission.BODY_SENSORS)
            }
        }
    }

    private fun triggerAutoStopFinish() {
        if (!measure) return
        measure = false
        binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        stopMeasuringHeartRate(showSheet = true)
    }

    private fun stopMeasuringHeartRate(showSheet: Boolean = true) {
        sensorManager.unregisterListener(this)
        timerHandler.removeCallbacks(timerRunnable)
        setKeepScreenOn(false)
        binding.pulseHaloView.setMeasuring(false)
        binding.pulseWaveView.setMeasuring(false)

        val now = SystemClock.elapsedRealtime()
        val elapsedSec = ((now - sessionStartElapsed) / 1000L).toInt().coerceAtLeast(1)
        val finalSnap = analyzer.currentSnapshot(now)
        val finalBpm = finalSnap.filteredAverage.takeIf { it > 0 } ?: finalSnap.liveBpm

        // Query previous personal baseline BEFORE saving the new measurement
        val previousEntries = heartRateHistory.queryList()

        var savedEntry = false
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        if (sharedPreferences.getBoolean("pref_save_history", true) && finalBpm > 0) {
            val entry = HeartRateHistoryEntry(sessionDate, finalBpm)
            heartRateHistory.pushValue(entry)
            savedEntry = true
            PulseWidgetProvider.updateAllWidgets(requireContext())
        }

        val report = if (finalBpm > 0) {
            HeartRateEvaluator.evaluate(
                context = requireContext(),
                snapshot = finalSnap,
                durationSec = elapsedSec,
                previousHistory = previousEntries
            )
        } else {
            null
        }

        lastReport = report
        applyIdleUi(saved = savedEntry, finalSnap = finalSnap, report = report)

        if (showSheet && report != null) {
            showEvaluationSheet(report)
        }
    }

    private fun renderMeasuringSnapshot(snap: HeartRateAnalyzer.Snapshot) {
        val ctx = requireContext()
        val isCalibrating = snap.isWarmingUp || snap.calibrationRemainingSec > 0

        if (isCalibrating) {
            binding.textHeartRate.text = getString(R.string.text_heart_rate_idle)
            binding.textHeartRateAverage.text = getString(R.string.text_heart_rate_idle)
            binding.textMinMax.text = getString(R.string.text_heart_rate_idle)
            binding.textHeartZone.text = getString(R.string.zone_idle)
            binding.textHeartZone.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            if (snap.liveBpm > 0) {
                binding.pulseHaloView.updateBpm(snap.liveBpm)
            }
        } else {
            if (snap.liveBpm > 0) {
                binding.textHeartRate.text = snap.liveBpm.toString()
                binding.pulseHaloView.updateBpm(snap.liveBpm)
                updateHeartZone(snap.liveBpm)
            }
            if (snap.filteredAverage > 0) {
                binding.textHeartRateAverage.text = snap.filteredAverage.toString()
            }
            if (snap.minBpm > 0 && snap.maxBpm > 0) {
                binding.textMinMax.text = getString(R.string.format_min_max, snap.minBpm, snap.maxBpm)
            }
        }

        when (snap.quality) {
            SignalQuality.NO_CONTACT -> {
                binding.pulseHaloView.setContactState(false)
                binding.pulseWaveView.setQualityState(contact = false, isLocked = false)
                setStatusChip(ChipTone.WARN, getString(R.string.status_no_contact))
                binding.textGuidance.text = getString(R.string.hint_place_finger)
            }
            SignalQuality.CALIBRATING -> {
                binding.pulseHaloView.setContactState(true)
                binding.pulseWaveView.setQualityState(contact = true, isLocked = false)
                val chipLabel = if (snap.calibrationRemainingSec > 0) {
                    getString(R.string.status_calibrating_countdown, snap.calibrationRemainingSec)
                } else {
                    getString(R.string.status_calibrating)
                }
                setStatusChip(ChipTone.WARN, chipLabel)
                binding.textGuidance.text = getString(R.string.hint_hold_still)
            }
            SignalQuality.GOOD -> {
                binding.pulseHaloView.setContactState(true)
                binding.pulseWaveView.setQualityState(contact = true, isLocked = true)
                setStatusChip(
                    ChipTone.ACTIVE,
                    if (snap.isStable) getString(R.string.status_locked) else getString(R.string.status_good_signal)
                )
                binding.textGuidance.text = if (snap.isStable) {
                    getString(R.string.hint_stable_ready)
                } else {
                    getString(R.string.hint_stabilizing)
                }
            }
            SignalQuality.HIGH -> {
                binding.pulseHaloView.setContactState(true)
                binding.pulseWaveView.setQualityState(contact = true, isLocked = true)
                setStatusChip(
                    ChipTone.ACTIVE,
                    if (snap.isStable) getString(R.string.status_locked) else getString(R.string.status_high_precision)
                )
                binding.textGuidance.text = if (snap.isStable) {
                    getString(R.string.hint_stable_ready)
                } else {
                    getString(R.string.hint_stabilizing)
                }
            }
        }

        binding.progressPrecision.setProgressCompat(snap.precisionPercent, true)
        val indicatorColor = when {
            snap.isStable -> ContextCompat.getColor(ctx, R.color.zone_green)
            snap.precisionPercent >= 45 -> ContextCompat.getColor(ctx, R.color.pulse_crimson)
            else -> ContextCompat.getColor(ctx, R.color.zone_amber)
        }
        binding.progressPrecision.setIndicatorColor(indicatorColor)

        val hrvSuffix = snap.rmssdMs?.let { " · HRV ${it}ms" } ?: ""
        binding.textPrecisionLabel.text = when {
            snap.autoStopRemainingSec > 0 ->
                getString(R.string.precision_auto_capturing, snap.autoStopRemainingSec) + hrvSuffix
            snap.isStable ->
                getString(R.string.precision_locked, snap.sampleCount, snap.jitterBpm) + hrvSuffix
            snap.calibrationRemainingSec > 0 ->
                getString(R.string.precision_calibrating_countdown, snap.calibrationRemainingSec)
            snap.isWarmingUp -> getString(R.string.precision_calibrating)
            snap.sampleCount > 0 ->
                getString(R.string.precision_sampling, snap.sampleCount, snap.jitterBpm) + hrvSuffix
            else -> getString(R.string.precision_waiting_contact)
        }
        binding.textPrecisionMeta.text = "${snap.precisionPercent}%"
        binding.textPrecisionMeta.setTextColor(
            if (snap.isStable) ContextCompat.getColor(ctx, R.color.zone_green)
            else ContextCompat.getColor(ctx, R.color.text_primary)
        )

        if (snap.isStable && !notifiedStableLock) {
            notifiedStableLock = true
            binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private fun applyIdleUi(
        saved: Boolean,
        finalSnap: HeartRateAnalyzer.Snapshot?,
        report: HeartRateEvaluator.EvaluationReport?
    ) {
        val ctx = requireContext()
        styleActionButton(isMeasuring = false)

        if (report != null && finalSnap != null) {
            binding.textHeartRate.text = report.bpm.toString()
            binding.textHeartRateAverage.text = report.bpm.toString()
            binding.textMinMax.text = getString(R.string.format_min_max, report.minBpm, report.maxBpm)
            updateHeartZone(report.bpm)

            val chipTone = when (report.level) {
                HeartRateEvaluator.VerdictLevel.OPTIMAL,
                HeartRateEvaluator.VerdictLevel.GOOD -> ChipTone.ACTIVE
                HeartRateEvaluator.VerdictLevel.BORDERLINE,
                HeartRateEvaluator.VerdictLevel.ATTENTION -> ChipTone.WARN
            }
            setStatusChip(chipTone, report.verdictBadge)
            binding.textGuidance.text = report.headline
            binding.progressPrecision.setProgressCompat(report.precisionPercent, true)
            binding.progressPrecision.setIndicatorColor(ContextCompat.getColor(ctx, report.accentColorRes))
            binding.textPrecisionLabel.text = getString(R.string.eval_tap_review)
            binding.textPrecisionMeta.text = if (saved) "${report.precisionPercent}%" else "--"
            binding.textPrecisionMeta.setTextColor(ContextCompat.getColor(ctx, report.accentColorRes))
        } else {
            binding.textHeartRate.text = getString(R.string.text_heart_rate_idle)
            binding.textHeartRateAverage.text = getString(R.string.text_heart_rate_idle)
            binding.textMinMax.text = getString(R.string.text_heart_rate_idle)
            binding.textHeartZone.text = getString(R.string.zone_idle)
            binding.textHeartZone.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            binding.textSessionTimer.text = "00:00"
            binding.progressPrecision.setProgressCompat(0, false)
            binding.textPrecisionLabel.text = getString(R.string.precision_idle)
            binding.textPrecisionMeta.text = "0%"
            binding.textPrecisionMeta.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))

            val hasSensor = heartRateSensor != null
            setStatusChip(
                if (hasSensor) ChipTone.IDLE else ChipTone.WARN,
                if (hasSensor) getString(R.string.status_ready) else getString(R.string.status_no_sensor)
            )
            binding.textGuidance.text = if (hasSensor) {
                getString(R.string.hint_idle)
            } else {
                getString(R.string.hint_no_sensor)
            }
        }
    }

    private fun showEvaluationSheet(report: HeartRateEvaluator.EvaluationReport) {
        val ctx = requireContext()
        val dialog = BottomSheetDialog(ctx)
        val sheetView = layoutInflater.inflate(R.layout.dialog_evaluation_sheet, null)
        dialog.setContentView(sheetView)

        val accentColor = ContextCompat.getColor(ctx, report.accentColorRes)

        val badgeView = sheetView.findViewById<TextView>(R.id.eval_verdict_badge)
        badgeView.text = report.verdictBadge
        badgeView.setTextColor(accentColor)
        badgeView.setBackgroundResource(
            when (report.level) {
                HeartRateEvaluator.VerdictLevel.OPTIMAL,
                HeartRateEvaluator.VerdictLevel.GOOD -> R.drawable.bg_status_chip_active
                HeartRateEvaluator.VerdictLevel.BORDERLINE,
                HeartRateEvaluator.VerdictLevel.ATTENTION -> R.drawable.bg_status_chip_warn
            }
        )

        sheetView.findViewById<TextView>(R.id.eval_headline).text = report.headline
        sheetView.findViewById<TextView>(R.id.eval_bpm_value).text = report.bpm.toString()
        sheetView.findViewById<TextView>(R.id.eval_range_text).text =
            getString(R.string.eval_range_format, report.minBpm, report.maxBpm)
        sheetView.findViewById<TextView>(R.id.eval_precision_text).text =
            getString(R.string.eval_precision_format, report.precisionPercent)
        sheetView.findViewById<TextView>(R.id.eval_clinical_detail).text = report.clinicalDetail
        sheetView.findViewById<TextView>(R.id.eval_factor_stability).text = report.stabilityLabel
        sheetView.findViewById<TextView>(R.id.eval_factor_hrv).text = report.hrvStressLabel
        sheetView.findViewById<TextView>(R.id.eval_factor_reliability).text = report.reliabilityLabel
        sheetView.findViewById<TextView>(R.id.eval_factor_baseline).text = report.baselineComparison
        sheetView.findViewById<TextView>(R.id.eval_recommendation).text = report.recommendation

        sheetView.findViewById<MaterialButton>(R.id.btn_eval_close).setOnClickListener {
            dialog.dismiss()
        }
        sheetView.findViewById<MaterialButton>(R.id.btn_eval_remeasure).setOnClickListener {
            dialog.dismiss()
            if (!measure) {
                measure = true
                measureHeartRate()
            }
        }

        dialog.show()
    }

    private fun animateSingleHeartBeat() {
        val heart = _binding?.iconHeart ?: return
        heart.animate().cancel()
        heart.scaleX = 1.24f
        heart.scaleY = 1.24f
        heart.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240L)
            .start()
    }

    private fun styleActionButton(isMeasuring: Boolean) {
        val ctx = requireContext()
        val btn = binding.buttonMeasureHeartRate
        if (isMeasuring) {
            btn.text = getString(R.string.button_measure_heart_rate_stop)
            btn.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.amoled_surface_elevated))
            btn.strokeColor = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.pulse_crimson))
            btn.strokeWidth = (1.5f * resources.displayMetrics.density).toInt()
            btn.setTextColor(ContextCompat.getColor(ctx, R.color.pulse_rose_soft))
            btn.setIconResource(R.drawable.ic_stop_square)
            btn.iconTint = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.pulse_rose_soft))
        } else {
            btn.text = getString(R.string.button_measure_heart_rate)
            btn.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.pulse_crimson))
            btn.strokeWidth = 0
            btn.setTextColor(ContextCompat.getColor(ctx, R.color.white))
            btn.setIconResource(R.drawable.ic_heart)
            btn.iconTint = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.white))
        }
    }

    private fun setStatusChip(tone: ChipTone, label: String) {
        val ctx = requireContext()
        binding.textSensorStatus.text = label
        when (tone) {
            ChipTone.ACTIVE -> {
                binding.statusChip.setBackgroundResource(R.drawable.bg_status_chip_active)
                binding.textSensorStatus.setTextColor(ContextCompat.getColor(ctx, R.color.zone_green))
                binding.statusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.zone_green))
            }
            ChipTone.WARN -> {
                binding.statusChip.setBackgroundResource(R.drawable.bg_status_chip_warn)
                binding.textSensorStatus.setTextColor(ContextCompat.getColor(ctx, R.color.zone_amber))
                binding.statusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.zone_amber))
            }
            ChipTone.IDLE -> {
                binding.statusChip.setBackgroundResource(R.drawable.bg_status_chip_idle)
                binding.textSensorStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                binding.statusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.text_muted))
            }
        }
    }

    private fun updateHeartZone(bpm: Int) {
        val ctx = requireContext()
        val (zoneRes, colorRes) = when {
            bpm < 75 -> R.string.zone_resting to R.color.zone_green
            bpm < 100 -> R.string.zone_normal to R.color.zone_green
            bpm < 130 -> R.string.zone_elevated to R.color.zone_amber
            else -> R.string.zone_intense to R.color.pulse_crimson
        }
        binding.textHeartZone.text = getString(zoneRes)
        binding.textHeartZone.setTextColor(ContextCompat.getColor(ctx, colorRes))
    }

    private fun setKeepScreenOn(enable: Boolean) {
        val window = activity?.window ?: return
        if (enable) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun showBodySensorRationale(context: Context) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.body_sensors_permission_dialog_title)
            .setMessage(R.string.body_sensors_permission_dialog_message)
            .setPositiveButton(R.string.body_sensors_permission_dialog_go_to_settings) { _, _ ->
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                intent.data = Uri.fromParts("package", context.packageName, null)
                context.startActivity(intent)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
