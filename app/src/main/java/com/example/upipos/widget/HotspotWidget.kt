package com.example.upipos.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.example.upipos.R
import com.example.upipos.connectivity.ProxyService

/**
 * Home screen widget that displays hotspot status and provides a toggle button.
 */
class HotspotWidget : AppWidgetProvider() {

    companion object {
        private const val ACTION_TOGGLE = "com.example.upipos.TOGGLE_HOTSPOT"
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            val prefs = context.getSharedPreferences("UpiPosHotspotPrefs", Context.MODE_PRIVATE)
            val isActive = prefs.getBoolean("hotspot_active", false)
            val serviceIntent = Intent(context, ProxyService::class.java)
            if (isActive) {
                serviceIntent.action = "STOP"
                context.startService(serviceIntent)
            } else {
                serviceIntent.action = "START"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }
            // Trigger widget update
            val manager = AppWidgetManager.getInstance(context)
            val widgetIds = manager.getAppWidgetIds(
                android.content.ComponentName(context, HotspotWidget::class.java)
            )
            onUpdate(context, manager, widgetIds)
        }
    }

    private fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
        val prefs = context.getSharedPreferences("UpiPosHotspotPrefs", Context.MODE_PRIVATE)
        val isActive = prefs.getBoolean("hotspot_active", false)

        val views = RemoteViews(context.packageName, R.layout.widget_hotspot)
        views.setTextViewText(R.id.widget_status, if (isActive) "Hotspot ON" else "Hotspot OFF")
        views.setTextViewText(R.id.widget_toggle_btn, if (isActive) "Stop" else "Start")

        val toggleIntent = Intent(context, HotspotWidget::class.java).apply {
            action = ACTION_TOGGLE
        }
        val togglePending = PendingIntent.getBroadcast(
            context, 0, toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePending)

        appWidgetManager.updateAppWidget(appWidgetId, views)
    }
}
