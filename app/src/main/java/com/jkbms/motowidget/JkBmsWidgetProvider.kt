package com.jkbms.motowidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class JkBmsWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "com.jkbms.motowidget.ACTION_REFRESH"

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, JkBmsWidgetProvider::class.java))
            for (id in ids) {
                updateWidget(context, manager, id)
            }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_jk_bms)
            val config = MotoPrefs.loadConfig(context)
            val last = MotoPrefs.loadLastReading(context)
            val status = MotoPrefs.loadLastStatus(context)

            if (last != null) {
                val estKm = RangeCalculator.estimateKm(last.socPercent, config)
                views.setTextViewText(R.id.tv_soc, "${last.socPercent}%")
                views.setProgressBar(R.id.pb_soc, 100, last.socPercent, false)
                views.setTextViewText(R.id.tv_temp, String.format(Locale.getDefault(), "%.1f °C", last.displayTempC))
                views.setTextViewText(R.id.tv_range, String.format(Locale.getDefault(), "%.0f km", estKm))
                views.setTextViewText(
                    R.id.tv_weight_hint,
                    "Piloto ${config.riderWeightKg.toInt()} kg"
                )
                val timeStr = if (last.timestampMs > 0) {
                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(last.timestampMs))
                } else "--:--"
                views.setTextViewText(R.id.tv_status, "$status · $timeStr")
            } else {
                views.setTextViewText(R.id.tv_soc, "--%")
                views.setProgressBar(R.id.pb_soc, 100, 0, false)
                views.setTextViewText(R.id.tv_temp, "-- °C")
                views.setTextViewText(R.id.tv_range, "-- km")
                views.setTextViewText(R.id.tv_weight_hint, "Piloto ${config.riderWeightKg.toInt()} kg")
                views.setTextViewText(R.id.tv_status, status)
            }

            // Tocar el botón Actualizar solicita una lectura BLE única
            val refreshIntent = Intent(context, JkBmsWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                0,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_refresh, refreshPending)

            // Tocar el cuerpo del widget abre la pantalla de configuración
            val openAppIntent = Intent(context, MainActivity::class.java)
            val openAppPending = PendingIntent.getActivity(
                context,
                1,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openAppPending)

            manager.updateAppWidget(widgetId, views)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateAllWidgets(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val config = MotoPrefs.loadConfig(context)
            if (config.macAddress.isBlank()) {
                MotoPrefs.saveStatus(context, "Configura MAC en la app")
                updateAllWidgets(context)
                return
            }

            MotoPrefs.saveStatus(context, "Leyendo...")
            updateAllWidgets(context)

            val pendingResult = goAsync()
            val reader = JkBmsBleReader(context.applicationContext)
            reader.readOnce(config.macAddress) { result ->
                result.onSuccess { data ->
                    MotoPrefs.saveLastReading(context.applicationContext, data, "OK")
                }.onFailure { err ->
                    MotoPrefs.saveStatus(context.applicationContext, err.message ?: "Error BLE")
                }
                updateAllWidgets(context.applicationContext)
                pendingResult.finish()
            }
        }
    }
}
