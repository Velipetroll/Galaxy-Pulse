package me.ecogaming.heartratemonitor.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import me.ecogaming.heartratemonitor.MainActivity
import me.ecogaming.heartratemonitor.R
import me.ecogaming.heartratemonitor.database.HeartRateHistory
import java.text.SimpleDateFormat
import java.util.Locale

class PulseWidgetProvider : AppWidgetProvider() {

    companion object {
        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PulseWidgetProvider::class.java))
            for (id in ids) {
                updateSingleWidget(context, manager, id)
            }
        }

        fun updateScanningState(
            context: Context,
            bpmText: String,
            subtitle: String,
            isScanning: Boolean
        ) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PulseWidgetProvider::class.java))
            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_galaxy_pulse)
                views.setTextViewText(R.id.widget_bpm, bpmText)
                views.setTextViewText(R.id.widget_subtitle, subtitle)
                views.setTextColor(
                    R.id.widget_subtitle,
                    ContextCompat.getColor(
                        context,
                        if (isScanning) R.color.zone_amber else R.color.text_secondary
                    )
                )
                views.setTextViewText(
                    R.id.widget_btn_scan_text,
                    context.getString(if (isScanning) R.string.widget_btn_stop else R.string.widget_btn_scan)
                )
                attachClickIntents(context, views, isScanning)
                manager.updateAppWidget(id, views)
            }
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_galaxy_pulse)

            val latest = HeartRateHistory(context).queryList().firstOrNull()
            if (latest != null) {
                val bpm = latest.heartRateValue
                val (zoneRes, colorRes) = when {
                    bpm < 75 -> R.string.zone_resting to R.color.zone_green
                    bpm < 100 -> R.string.zone_normal to R.color.zone_green
                    bpm < 130 -> R.string.zone_elevated to R.color.zone_amber
                    else -> R.string.zone_intense to R.color.pulse_crimson
                }
                val timeFmt = SimpleDateFormat("dd MMM · HH:mm", Locale.getDefault())
                views.setTextViewText(R.id.widget_bpm, bpm.toString())
                views.setTextViewText(
                    R.id.widget_subtitle,
                    "${context.getString(zoneRes)} · ${timeFmt.format(latest.dateTime)}"
                )
                views.setTextColor(R.id.widget_subtitle, ContextCompat.getColor(context, colorRes))
            } else {
                views.setTextViewText(R.id.widget_bpm, "--")
                views.setTextViewText(R.id.widget_subtitle, context.getString(R.string.widget_no_data))
                views.setTextColor(R.id.widget_subtitle, ContextCompat.getColor(context, R.color.text_secondary))
            }

            views.setTextViewText(R.id.widget_btn_scan_text, context.getString(R.string.widget_btn_scan))
            attachClickIntents(context, views, isScanning = false)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun attachClickIntents(
            context: Context,
            views: RemoteViews,
            isScanning: Boolean
        ) {
            // Tap on widget body opens app
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPending = PendingIntent.getActivity(
                context,
                1001,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPending)

            // Tap on Scan/Stop button starts or stops background sensor scan without opening app
            val serviceIntent = Intent(context, PulseWidgetScanService::class.java).apply {
                action = if (isScanning) {
                    PulseWidgetScanService.ACTION_STOP_SCAN
                } else {
                    PulseWidgetScanService.ACTION_START_SCAN
                }
            }
            val servicePending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context,
                    1002,
                    serviceIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    context,
                    1002,
                    serviceIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            views.setOnClickPendingIntent(R.id.widget_btn_scan, servicePending)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, appWidgetId)
        }
    }
}
