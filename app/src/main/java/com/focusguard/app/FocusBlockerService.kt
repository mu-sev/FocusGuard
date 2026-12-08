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
import android.view.View
import android.widget.TextView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.text.InputType
import android.graphics.Typeface
import android.widget.Toast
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
    private var blockedOverlayView: View? = null
    private var blockedOverlayManager: WindowManager? = null
    private var blockedOverlayParams: WindowManager.LayoutParams? = null
    private var blockedOverlayPkg: String? = null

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
        removeBlockedOverlay()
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
            removeBlockedOverlay()
            return
        }

        val blockedSet = prefs.getStringSet("blocked_packages", emptySet()) ?: emptySet()
        val quotaExceeded = !fgPkg.isNullOrBlank() && QuotaManager.isQuotaExceeded(this, fgPkg)
        val shouldEnforce = (endTime > now) || scheduleActive || quotaExceeded

        if (!shouldEnforce) { removeBlockedOverlay(); return }
        if (fgPkg.isNullOrBlank() || fgPkg == packageName) { removeBlockedOverlay(); return }
        if (isSystemOrLauncher(fgPkg)) { removeBlockedOverlay(); return }

        val strictBlockApps = prefs.getBoolean("strict_block_apps", true)
        val isTargeted = (strictBlockApps && blockedSet.contains(fgPkg)) || quotaExceeded
        if (!isTargeted) { removeBlockedOverlay(); return }

        val appLabel = AppNameResolver.getAppLabel(this, fgPkg)
        if (blockedOverlayPkg != fgPkg || blockedOverlayView == null) {
            if (fgPkg != lastBlockedPkg || (now - lastBlockedAtMs) >= 1200L) {
                lastBlockedPkg = fgPkg
                lastBlockedAtMs = now
                val violations = prefs.getInt("violations_count", 0) + 1
                prefs.edit().putInt("violations_count", violations).apply()
            }
            if (Settings.canDrawOverlays(this)) {
                showBlockedOverlay(fgPkg, appLabel)
            } else {
                val blockIntent = Intent(this, BlockedActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("blocked_pkg", fgPkg)
                    putExtra("blocked_app_name", appLabel)
                }
                try { startActivity(blockIntent) } catch (_: Exception) { }
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun overlayText(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean = false
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun overlayButton(label: String, color: Int, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(color)
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { action() }
        }

    private fun showBlockedOverlay(pkg: String, appName: String) {
        if (!Settings.canDrawOverlays(this)) return
        removeBlockedOverlay()
        try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }
            val root = buildBlockedOverlay(pkg, appName)
            wm.addView(root, params)
            blockedOverlayManager = wm
            blockedOverlayParams = params
            blockedOverlayView = root
            blockedOverlayPkg = pkg
        } catch (_: Exception) {
            removeBlockedOverlay()
        }
    }

    private fun buildBlockedOverlay(pkg: String, appName: String): View {
        val prefs = getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(9, 10, 24))
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val shield = TextView(this).apply {
            text = "✦"
            textSize = 42f
            setTextColor(Color.rgb(216, 204, 255))
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(70, 58, 120), Color.rgb(33, 26, 61))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.rgb(144, 124, 219))
            }
            layoutParams = LinearLayout.LayoutParams(dp(104), dp(104)).apply {
                bottomMargin = dp(12)
            }
        }
        content.addView(shield)
        content.addView(overlayText("ممنوع الفتح وقت التركيز!", 22f, Color.rgb(182, 156, 255), true))
        val appChip = overlayText(appName, 18f, Color.WHITE, true).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.rgb(33, 29, 57))
                setStroke(dp(1), Color.rgb(85, 74, 131))
            }
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        content.addView(appChip)
        content.addView(overlayText(pkg, 10f, Color.rgb(153, 146, 184)))
        val goal = prefs.getString("current_session_goal", "").orEmpty().trim()
        if (goal.isNotEmpty()) {
            content.addView(overlayText("🎯 هدف جلستك الحالية\n$goal", 15f, Color.rgb(196, 181, 253), true))
        }
        val customQuote = prefs.getString("custom_block_message", "").orEmpty().trim()
        val quotes = listOf(
            "التركيز دلوقتي هو اللي هيوفر عليك ندم بعدين. ارجع لمهمتك!",
            "دقيقة التزام واحدة أقوى من ساعة تشتيت. كمل!",
            "هدفك يستاهل إنك تقفل التشتيت لحد ما تخلص اللي عليك."
        )
        val quote = if (customQuote.isNotEmpty()) customQuote else quotes.random()
        content.addView(overlayText("“$quote”", 15f, Color.WHITE).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.rgb(25, 26, 48))
            }
            setPadding(dp(18), dp(18), dp(18), dp(18))
        })
        val streak = prefs.getInt("focus_streak_days", 0)
        if (streak > 0) {
            content.addView(overlayText("🔥 سلسلة التزامك: $streak يوم", 13f, Color.rgb(251, 191, 36), true))
        }
        val endTime = prefs.getLong("session_end_time", 0L)
        val remaining = (endTime - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L
        val countdown = if (endTime > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", remaining / 3600L, (remaining % 3600L) / 60L, remaining % 60L)
        } else "الحظر حسب الجدول أو الحد اليومي"
        content.addView(overlayText("الوقت المتبقي: $countdown", 14f, Color.rgb(215, 210, 234)))
        val home = overlayButton("الرجوع للشاشة الرئيسية", Color.rgb(75, 63, 125)) {
            removeBlockedOverlay()
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { startActivity(intent) } catch (_: Exception) { }
        }
        content.addView(home, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })
        val challenge = overlayButton("🧮 تحدي فك الطوارئ (إنهاء الجلسة)", Color.rgb(75, 62, 35)) {
            showOverlayChallenge()
        }
        content.addView(challenge, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT
        ))
        return root
    }

    private fun replaceBlockedOverlayContent(view: View) {
        val wm = blockedOverlayManager ?: return
        val old = blockedOverlayView ?: return
        val params = blockedOverlayParams ?: return
        try {
            wm.removeView(old)
            wm.addView(view, params)
            blockedOverlayView = view
        } catch (_: Exception) {
            removeBlockedOverlay()
        }
    }

    private fun showOverlayChallenge() {
        val a = kotlin.random.Random.nextInt(14, 29)
        val b = kotlin.random.Random.nextInt(12, 24)
        val c = kotlin.random.Random.nextInt(15, 65)
        val expected = a * b + c
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(9, 10, 24))
            setPadding(dp(28), dp(36), dp(28), dp(36))
        }
        panel.addView(overlayText("🧮 تحدي فك الطوارئ", 22f, Color.rgb(196, 181, 253), true))
        panel.addView(overlayText("حل المعادلة التالية بدقة لإنهاء الجلسة:\n($a × $b) + $c = ؟", 18f, Color.WHITE))
        val input = EditText(this).apply {
            hint = "اكتب الناتج هنا..."
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setSingleLine(true)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.rgb(29, 29, 52))
                setStroke(dp(1), Color.rgb(144, 124, 219))
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        panel.addView(input, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(18); bottomMargin = dp(14) })
        panel.addView(overlayButton("تأكيد الإلغاء", Color.rgb(91, 72, 150)) {
            if (input.text.toString().trim().toIntOrNull() == expected) {
                getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE).edit()
                    .putLong("session_end_time", 0L)
                    .putLong("focus_phase_end_time", 0L)
                    .putLong("pomodoro_break_end_time", 0L)
                    .putLong("break_end_time", 0L)
                    .putBoolean("session_counted_complete", true)
                    .apply()
                removeBlockedOverlay()
                Toast.makeText(this, "تم حل التحدي وإنهاء الجلسة", Toast.LENGTH_SHORT).show()
            } else {
                input.error = "إجابة غير صحيحة، حاول مرة أخرى"
            }
        })
        panel.addView(overlayButton("رجوع", Color.rgb(55, 53, 79)) {
            val pkg = blockedOverlayPkg ?: return@overlayButton
            replaceBlockedOverlayContent(buildBlockedOverlay(pkg, AppNameResolver.getAppLabel(this, pkg)))
        })
        replaceBlockedOverlayContent(panel)
        input.requestFocus()
    }

    private fun removeBlockedOverlay() {
        val view = blockedOverlayView ?: run {
            blockedOverlayPkg = null
            return
        }
        try { blockedOverlayManager?.removeView(view) } catch (_: Exception) { }
        blockedOverlayView = null
        blockedOverlayManager = null
        blockedOverlayParams = null
        blockedOverlayPkg = null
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
