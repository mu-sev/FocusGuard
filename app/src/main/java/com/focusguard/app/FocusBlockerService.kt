package com.focusguard.app

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class FocusBlockerService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var isRunning = false
    private var lastTickTimeMs = 0L
    private var lastBlockedPkg: String? = null
    private var lastBlockedAtMs: Long = 0L
    private var floatingTimerView: TextView? = null
    private var floatingWindowManager: WindowManager? = null

    companion object {
        const val CHANNEL_ID = "focus_guard_channel"
        const val ALERT_CHANNEL_ID = "focus_guard_alerts"
        const val NOTIF_ID = 101
        const val POLL_INTERVAL_MS = 1000L
    }

    private val monitorRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            try {
                checkForegroundAndEnforce()
            } catch (_: Exception) {
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForeground(NOTIF_ID, buildNotification("جاري مراقبة التطبيقات..."))
        isRunning = true
        lastTickTimeMs = System.currentTimeMillis()
        handler.post(monitorRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isRunning) {
            createChannels()
            startForeground(NOTIF_ID, buildNotification("جاري مراقبة التطبيقات..."))
            isRunning = true
            lastTickTimeMs = System.currentTimeMillis()
            handler.post(monitorRunnable)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(monitorRunnable)
        removeFloatingTimer()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val mainChannel = NotificationChannel(
                CHANNEL_ID,
                "مراقبة وضع التركيز",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "إشعار مستمر لمراقبة التطبيقات أثناء جلسات التركيز"
            }
            nm.createNotificationChannel(mainChannel)

            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "تنبيهات جلسة التركيز",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "تنبيهات اقتراب نهاية الجلسة أو بدء راحة بومودورو"
            }
            nm.createNotificationChannel(alertChannel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("FocusGuard نشط")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun sendAlertNotification(id: Int, title: String, body: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            id,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(body)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(id, notif)
        if (getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE).getBoolean("strict_vibration", false)) {
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(android.os.VibrationEffect.createOneShot(180L, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(180L)
                }
            } catch (_: Exception) { }
        }
    }

    private fun checkForegroundAndEnforce() {
        val prefs = getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        updateFloatingTimer(prefs, now)
        val deltaMs = if (lastTickTimeMs > 0L && now > lastTickTimeMs) {
            (now - lastTickTimeMs).coerceAtMost(10_000L)
        } else {
            POLL_INTERVAL_MS
        }
        lastTickTimeMs = now

        val fgPkg = getForegroundPackage(now)
        if (!fgPkg.isNullOrBlank() && fgPkg != packageName) {
            QuotaManager.addUsedMs(this, fgPkg, deltaMs)
        }

        val endTime = prefs.getLong("session_end_time", 0L)
        val breakEndTime = prefs.getLong("break_end_time", 0L)
        val focusPhaseEnd = prefs.getLong("focus_phase_end_time", 0L)
        val pomodoroBreakEnd = prefs.getLong("pomodoro_break_end_time", 0L)
        val scheduleActive = isScheduleWindowActive(prefs)

        if (endTime > now) {
            val countedComplete = prefs.getBoolean("session_counted_complete", false)
            val twoMinSent = prefs.getBoolean("two_min_alert_sent", false)
            val remMs = endTime - now
            if (!twoMinSent && remMs in 1L..120_000L) {
                prefs.edit().putBoolean("two_min_alert_sent", true).apply()
                sendAlertNotification(
                    202,
                    "⏳ اقتربت نهاية جلسة التركيز",
                    "باقي أقل من دقيقتين على إنهاء الجلسة وتسجيل الإنجاز."
                )
            }

            if (pomodoroBreakEnd > 0L && focusPhaseEnd in (now + 1L) until pomodoroBreakEnd) {
                val remFocusMins = ((focusPhaseEnd - now) / 60_000L).coerceAtLeast(1L)
                updateNotification("تركيز • باقي ~$remFocusMins د قبل الراحة")
            } else if (pomodoroBreakEnd > now && now >= focusPhaseEnd) {
                val notified = prefs.getBoolean("pomodoro_break_notified", false)
                if (!notified) {
                    prefs.edit().putBoolean("pomodoro_break_notified", true).apply()
                    sendAlertNotification(
                        203,
                        "☕ وقت راحة بومودورو!",
                        "أحسنت! استمتع براحتك القصيرة قبل عودة وضع الحظر."
                    )
                }
                val remBreakMins = ((pomodoroBreakEnd - now) / 60_000L).coerceAtLeast(1L)
                updateNotification("راحة بومودورو • متبقي ~$remBreakMins د")
                return
            } else {
                val remMins = (remMs / 60_000L).coerceAtLeast(1L)
                updateNotification("جلسة تركيز نشطة • متبقي ~$remMins د")
            }
            if (countedComplete) {
                prefs.edit().putBoolean("session_counted_complete", false).apply()
            }
        } else {
            if (endTime > 0L && !prefs.getBoolean("session_counted_complete", false)) {
                recordCompletedSession(prefs, now)
            }
            if (!scheduleActive && fgPkg.isNullOrBlank()) {
                updateNotification("في وضع الانتظار")
            } else if (scheduleActive) {
                val schedStart = prefs.getString("schedule_start", "16:00") ?: "16:00"
                val schedEnd = prefs.getString("schedule_end", "20:00") ?: "20:00"
                updateNotification("الجدول التلقائي نشط ($schedStart - $schedEnd)")
            } else {
                updateNotification("مراقبة الحدود اليومية للتطبيقات...")
            }
        }

        if (breakEndTime > now) {
            return
        }

        val blockedSet = prefs.getStringSet("blocked_packages", emptySet()) ?: emptySet()
        val quotaExceeded = !fgPkg.isNullOrBlank() && QuotaManager.isQuotaExceeded(this, fgPkg)
        val shouldEnforce = (endTime > now) || scheduleActive || quotaExceeded

        if (!shouldEnforce) return
        if (fgPkg.isNullOrBlank() || fgPkg == packageName) return
        if (isSystemOrLauncher(fgPkg)) return

        val strictBlockApps = prefs.getBoolean("strict_block_apps", true)
        val isTargeted = (strictBlockApps && blockedSet.contains(fgPkg)) || quotaExceeded
        if (!isTargeted) return

        if (fgPkg == lastBlockedPkg && (now - lastBlockedAtMs) < 1200L) {
            return
        }
        lastBlockedPkg = fgPkg
        lastBlockedAtMs = now

        val violations = prefs.getInt("violations_count", 0) + 1
        prefs.edit().putInt("violations_count", violations).apply()

        val appLabel = AppNameResolver.getAppLabel(this, fgPkg)
        val blockIntent = Intent(this, BlockedActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra("blocked_pkg", fgPkg)
            putExtra("blocked_app_name", appLabel)
        }
        startActivity(blockIntent)
    }

    private fun updateFloatingTimer(prefs: android.content.SharedPreferences, now: Long) {
        val enabled = prefs.getBoolean("floating_timer_enabled", false)
        val endTime = prefs.getLong("session_end_time", 0L)
        if (!enabled || endTime <= now || !Settings.canDrawOverlays(this)) {
            removeFloatingTimer()
            return
        }
        val remaining = ((endTime - now) / 1000L).coerceAtLeast(0L)
        val minutes = remaining / 60L
        val seconds = remaining % 60L
        val label = String.format(Locale.US, "FocusGuard  %02d:%02d", minutes, seconds)
        if (floatingTimerView == null) {
            try {
                val view = TextView(this).apply {
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setPadding(18, 10, 18, 10)
                    background = GradientDrawable().apply {
                        cornerRadius = 28f
                        setColor(Color.rgb(23, 25, 54))
                        setStroke(2, Color.rgb(167, 175, 224))
                    }
                }
                val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = 72
                }
                wm.addView(view, params)
                floatingWindowManager = wm
                floatingTimerView = view
            } catch (_: Exception) {
                removeFloatingTimer()
                return
            }
        }
        floatingTimerView?.text = label
    }

    private fun removeFloatingTimer() {
        val view = floatingTimerView ?: return
        try { floatingWindowManager?.removeView(view) } catch (_: Exception) {}
        floatingTimerView = null
        floatingWindowManager = null
    }

    private fun recordCompletedSession(prefs: android.content.SharedPreferences, nowMs: Long) {
        val mins = prefs.getLong("active_session_minutes", prefs.getLong("last_duration_minutes", 25L))
        val totalMins = prefs.getLong("total_focus_minutes", 0L) + mins
        val completedCount = prefs.getInt("completed_sessions_count", 0) + 1

        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val todayStr = sdf.format(Date(nowMs))
        val calYesterday = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val yesterdayStr = sdf.format(calYesterday.time)

        val lastActiveDay = prefs.getString("last_streak_day", "") ?: ""
        var streak = prefs.getInt("focus_streak_days", 0)

        when (lastActiveDay) {
            todayStr -> Unit
            yesterdayStr -> streak += 1
            else -> streak = 1
        }

        val todayKey = "focus_mins_$todayStr"
        val todayMins = prefs.getLong(todayKey, 0L) + mins

        prefs.edit()
            .putBoolean("session_counted_complete", true)
            .putLong("session_end_time", 0L)
            .putLong("focus_phase_end_time", 0L)
            .putLong("pomodoro_break_end_time", 0L)
            .putLong("total_focus_minutes", totalMins)
            .putInt("completed_sessions_count", completedCount)
            .putInt("focus_streak_days", streak)
            .putString("last_streak_day", todayStr)
            .putLong(todayKey, todayMins)
            .apply()

        // Continue with the next Pomodoro only when the user explicitly enabled it.
        if (prefs.getBoolean("pomodoro_enabled", false) &&
            prefs.getBoolean("pomodoro_auto_start_next", false)) {
            val nextCycle = prefs.getInt("pomodoro_cycle_count", 0) + 1
            val cyclesBeforeLong = prefs.getInt("pomodoro_cycles_before_long", 4).coerceIn(2, 12)
            val isLongBreak = nextCycle % cyclesBeforeLong == 0
            val focusMinutes = prefs.getInt("pomodoro_focus_minutes", 25).coerceIn(1, 180).toLong()
            val breaksDisabled = prefs.getBoolean("pomodoro_disable_breaks", false)
            val autoBreak = prefs.getBoolean("pomodoro_auto_start_break", true)
            val breakMinutes = (if (isLongBreak) {
                prefs.getInt("pomodoro_long_break_minutes", 15)
            } else {
                prefs.getInt("pomodoro_short_break_minutes", 5)
            }).coerceIn(1, 60).toLong()
            val breakMs = if (breaksDisabled || !autoBreak) 0L else breakMinutes * 60_000L
            val nextStart = nowMs
            val nextFocusEnd = nextStart + focusMinutes * 60_000L
            prefs.edit()
                .putInt("pomodoro_cycle_count", nextCycle)
                .putLong("session_start_time", nextStart)
                .putLong("focus_phase_end_time", nextFocusEnd)
                .putLong("pomodoro_break_end_time", if (breakMs > 0L) nextFocusEnd + breakMs else 0L)
                .putLong("session_end_time", nextFocusEnd + breakMs)
                .putLong("active_session_minutes", focusMinutes)
                .putBoolean("session_counted_complete", false)
                .putBoolean("two_min_alert_sent", false)
                .putBoolean("pomodoro_break_notified", false)
                .putLong("break_end_time", 0L)
                .apply()
        }
    }

    private fun isScheduleWindowActive(prefs: android.content.SharedPreferences): Boolean {
        val enabled = prefs.getBoolean("schedule_enabled", false)
        if (!enabled) return false

        val cal = Calendar.getInstance()
        val activeDays = prefs.getStringSet("schedule_days", setOf("1", "2", "3", "4", "5", "6", "7"))
            ?: setOf("1", "2", "3", "4", "5", "6", "7")
        val todayDayToken = cal.get(Calendar.DAY_OF_WEEK).toString()
        if (!activeDays.contains(todayDayToken)) return false

        val startStr = prefs.getString("schedule_start", "16:00") ?: "16:00"
        val endStr = prefs.getString("schedule_end", "20:00") ?: "20:00"

        val startMins = parseHhMmToMinutes(startStr) ?: return false
        val endMins = parseHhMmToMinutes(endStr) ?: return false

        val nowMins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

        return if (startMins <= endMins) {
            nowMins in startMins..endMins
        } else {
            nowMins >= startMins || nowMins <= endMins
        }
    }

    private fun parseHhMmToMinutes(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun getForegroundPackage(now: Long): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        if (usm != null) {
            val begin = now - 15_000L
            val events = usm.queryEvents(begin, now)
            var lastPkg: String? = null
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    lastPkg = event.packageName
                }
            }
            if (!lastPkg.isNullOrBlank()) return lastPkg
        }

        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val running = am?.runningAppProcesses
        if (running != null) {
            for (proc in running) {
                if (proc.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
                    val pkg = proc.pkgList?.firstOrNull()
                    if (!pkg.isNullOrBlank()) return pkg
                }
            }
        }
        return null
    }

    private fun isSystemOrLauncher(pkg: String): Boolean {
        if (pkg == "android" || pkg.startsWith("com.android.systemui")) return true
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        val resolveInfo = packageManager.resolveActivity(intent, 0)
        val homePkg = resolveInfo?.activityInfo?.packageName
        return !homePkg.isNullOrBlank() && homePkg == pkg
    }
}
