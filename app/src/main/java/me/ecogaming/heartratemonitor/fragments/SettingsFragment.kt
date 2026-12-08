package me.ecogaming.heartratemonitor.fragments

import android.Manifest
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import me.ecogaming.heartratemonitor.R
import me.ecogaming.heartratemonitor.reminder.ReminderScheduler
import java.util.Locale

class SettingsFragment : PreferenceFragmentCompat() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                ReminderScheduler.scheduleFromPreferences(requireContext())
            } else {
                findPreference<SwitchPreferenceCompat>(ReminderScheduler.PREF_REMINDER_ENABLED)?.isChecked = false
                ReminderScheduler.cancel(requireContext())
            }
        }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.root_preferences, rootKey)

        findPreference<ListPreference>("theme")?.setOnPreferenceChangeListener { _, newValue ->
            when (newValue) {
                "system" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
                "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
            }
            true
        }

        findPreference<SwitchPreferenceCompat>("pref_amoled_theme")?.setOnPreferenceChangeListener { _, _ ->
            requireActivity().recreate()
            true
        }

        val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val timePref = findPreference<Preference>(ReminderScheduler.PREF_REMINDER_TIME)
        val currentTime = prefs.getString(ReminderScheduler.PREF_REMINDER_TIME, ReminderScheduler.DEFAULT_TIME)
            ?: ReminderScheduler.DEFAULT_TIME
        timePref?.summary = currentTime

        findPreference<SwitchPreferenceCompat>(ReminderScheduler.PREF_REMINDER_ENABLED)?.setOnPreferenceChangeListener { _, newValue ->
            val enable = newValue as Boolean
            if (enable) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    val time = prefs.getString(ReminderScheduler.PREF_REMINDER_TIME, ReminderScheduler.DEFAULT_TIME)
                        ?: ReminderScheduler.DEFAULT_TIME
                    val (h, m) = ReminderScheduler.parseTime(time)
                    ReminderScheduler.scheduleDaily(requireContext(), h, m)
                }
            } else {
                ReminderScheduler.cancel(requireContext())
            }
            true
        }

        timePref?.setOnPreferenceClickListener {
            val saved = prefs.getString(ReminderScheduler.PREF_REMINDER_TIME, ReminderScheduler.DEFAULT_TIME)
                ?: ReminderScheduler.DEFAULT_TIME
            val (hour, minute) = ReminderScheduler.parseTime(saved)
            TimePickerDialog(
                requireContext(),
                { _, selectedHour, selectedMinute ->
                    val formatted = String.format(Locale.US, "%02d:%02d", selectedHour, selectedMinute)
                    prefs.edit().putString(ReminderScheduler.PREF_REMINDER_TIME, formatted).apply()
                    timePref.summary = formatted
                    ReminderScheduler.scheduleDaily(requireContext(), selectedHour, selectedMinute)
                },
                hour,
                minute,
                true
            ).show()
            true
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.amoled_bg))
        listView.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.amoled_bg))
    }
}
