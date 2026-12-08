package com.focusguard.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews

class FocusWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_START_50_MIN = "com.focusguard.app.ACTION_START_50_MIN"
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_START_50_MIN) {
            val prefs = context.getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val currentEnd = prefs.getLong("session_end_time", 0L)
            if (currentEnd <= now) {
                val mins = 50L
                val focusMs = mins * 60L * 1000L
                val pomodoroEnabled = prefs.getBoolean("pomodoro_enabled", false)
                val breakMs = if (pomodoroEnabled) 10L * 60L * 1000L else 0L
                val sessionEnd = now + focusMs + breakMs

                prefs.edit()
                    .putLong("session_start_time", now)
                    .putLong("focus_phase_end_time", now + focusMs)
                    .putLong("pomodoro_break_end_time", if (pomodoroEnabled) sessionEnd else 0L)
                    .putLong("session_end_time", sessionEnd)
                    .putLong("break_end_time", 0L)
                    .putBoolean("session_break_used", false)
                    .putBoolean("pomodoro_break_notified", false)
                    .putLong("last_duration_minutes", mins)
                    .putLong("active_session_minutes", mins)
                    .putBoolean("session_counted_complete", false)
                    .putBoolean("two_min_alert_sent", false)
                    .apply()

                val serviceIntent = Intent(context, FocusBlockerService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(
                android.content.ComponentName(context, FocusWidgetProvider::class.java)
            )
            for (id in ids) {
                updateAppWidget(context, mgr, id)
            }
        }
    }

    private fun updateAppWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int
    ) {
        val prefs = context.getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val endTime = prefs.getLong("session_end_time", 0L)
        val streakDays = prefs.getInt("focus_streak_days", 0)

        val statusText = if (endTime > now) {
            val remMins = ((endTime - now) / 60_000L).coerceAtLeast(1L)
            "جلسة نشطة • متبقي ~$remMins د • 🔥 $streakDays يوم"
        } else {
            "سلسلة الالتزام: $streakDays يوم 🔥 • جاهز للبدء"
        }

        val views = RemoteViews(context.packageName, R.layout.widget_focus_guard)
        views.setTextViewText(R.id.widget_status, statusText)

        val startIntent = Intent(context, FocusWidgetProvider::class.java).apply {
            action = ACTION_START_50_MIN
        }
        val startPendingIntent = PendingIntent.getBroadcast(
            context,
            77,
            startIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        views.setOnClickPendingIntent(R.id.widget_btn_start_50, startPendingIntent)

        val openAppIntent = Intent(context, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            context,
            78,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        views.setOnClickPendingIntent(R.id.widget_title, openPendingIntent)

        appWidgetManager.updateAppWidget(appWidgetId, views)
    }
}
