package com.focusguard.app

import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Process
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class InstalledAppItem(
    val appName: String,
    val packageName: String,
    val icon: Drawable
)

class MainActivity : AppCompatActivity() {

    private val prefs by lazy {
        getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE)
    }

    private lateinit var statusBadge: TextView
    private lateinit var timerText: TextView
    private lateinit var phaseSubText: TextView
    private lateinit var sessionCard: LinearLayout
    private lateinit var statsSummaryText: TextView
    private lateinit var weeklyChartContainer: LinearLayout
    private lateinit var appsListContainer: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var selectedCountText: TextView
    private lateinit var permUsageStatus: TextView
    private lateinit var permOverlayStatus: TextView
    private lateinit var permBatteryStatus: TextView
    private lateinit var goalInput: EditText
    private lateinit var customQuoteInput: EditText
    private lateinit var btnStart25: Button
    private lateinit var btnStart50: Button
    private lateinit var btnStart90: Button
    private lateinit var btnCustomMinutes: Button
    private lateinit var btnBreak5: Button
    private lateinit var btnStopSession: Button
    private lateinit var btnToggleSchedule: Button
    private lateinit var scheduleWindowText: TextView
    private lateinit var btnTogglePomodoro: Button
    private lateinit var btnTogglePrivacy: Button
    private lateinit var privacyNoteText: TextView

    private var allApps: List<InstalledAppItem> = emptyList()
    private val selectedPackages = mutableSetOf<String>()
    private var uiTimer: CountDownTimer? = null
    private var showOnlyBlocked = false

    private val dayTokensOrdered = listOf(
        Calendar.SATURDAY.toString() to "سبت",
        Calendar.SUNDAY.toString() to "أحد",
        Calendar.MONDAY.toString() to "إثنين",
        Calendar.TUESDAY.toString() to "ثلاثاء",
        Calendar.WEDNESDAY.toString() to "أربعاء",
        Calendar.THURSDAY.toString() to "خميس",
        Calendar.FRIDAY.toString() to "جمعة"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        selectedPackages.addAll(prefs.getStringSet("blocked_packages", emptySet()) ?: emptySet())
        requestNotificationPermissionIfNeeded()
        buildUi()
        loadInstalledApps()
        renderAppsList(searchInput.text?.toString().orEmpty())
        refreshPermissionStatuses()
        refreshStatsAndChart()
        startUiTicker()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatuses()
        refreshStatsAndChart()
        renderAppsList(searchInput.text?.toString().orEmpty())
        updateTimerUi()
    }

    override fun onDestroy() {
        uiTimer?.cancel()
        super.onDestroy()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    301
                )
            }
        }
    }

    private fun buildUi() {
        val rootScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#07080B"))
            isFillViewport = true
        }

        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 48)
        }
        rootScroll.addView(mainCol)

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(this).apply {
            text = "🛡️ FocusGuard v9.0"
            textSize = 24f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusBadge = TextView(this).apply {
            text = "جاهز"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(16, 8, 16, 8)
        }
        headerRow.addView(titleTv)
        headerRow.addView(statusBadge)
        mainCol.addView(headerRow)

        val subTv = TextView(this).apply {
            text = "تحكم ذكي في وقت التركيز • حدود يومية • ويدجت • سلسلة التزام"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 4, 0, 18)
        }
        mainCol.addView(subTv)

        // بطاقة المؤقت والجلسة
        sessionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(24, 24, 24, 24)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
            layoutParams = lp
        }

        timerText = TextView(this).apply {
            text = "00:00:00"
            textSize = 40f
            setTextColor(Color.WHITE)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
        }
        sessionCard.addView(timerText)

        phaseSubText = TextView(this).apply {
            text = "لا توجد جلسة تركيز نشطة الآن"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 16)
        }
        sessionCard.addView(phaseSubText)

        goalInput = EditText(this).apply {
            hint = "🎯 هدف هذه الجلسة (مثال: حل 20 مسألة فيزياء)"
            setText(prefs.getString("current_session_goal", ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 13f
            setBackgroundResource(R.drawable.bg_app_row)
            setPadding(18, 14, 18, 14)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
            layoutParams = lp
        }
        sessionCard.addView(goalInput)

        customQuoteInput = EditText(this).apply {
            hint = "💬 رسالة تحفيز مخصصة عند الحظر (اختياري)"
            setText(prefs.getString("custom_block_message", ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 13f
            setBackgroundResource(R.drawable.bg_app_row)
            setPadding(18, 14, 18, 14)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
            layoutParams = lp
        }
        sessionCard.addView(customQuoteInput)

        val durationsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
            layoutParams = lp
        }

        fun makeDurBtn(label: String, mins: Long): Button {
            return Button(this).apply {
                text = label
                setBackgroundResource(R.drawable.bg_btn_primary)
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                textSize = 13f
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = 8
                }
                layoutParams = lp
                setOnClickListener { startFocusSession(mins) }
            }
        }

        btnStart25 = makeDurBtn("25 د", 25L)
        btnStart50 = makeDurBtn("50 د", 50L)
        btnStart90 = makeDurBtn("90 د", 90L).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        }

        durationsRow.addView(btnStart25)
        durationsRow.addView(btnStart50)
        durationsRow.addView(btnStart90)
        sessionCard.addView(durationsRow)

        val secondaryActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
            layoutParams = lp
        }

        btnCustomMinutes = Button(this).apply {
            text = "⏱️ مدة مخصصة"
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(Color.WHITE)
            textSize = 12f
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = 8
            }
            layoutParams = lp
            setOnClickListener { showCustomDurationDialog() }
        }

        btnBreak5 = Button(this).apply {
            text = "☕ راحة 5 د"
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(Color.parseColor("#4ADE80"))
            textSize = 12f
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            layoutParams = lp
            setOnClickListener { startBreakMinutes(5L) }
        }

        secondaryActionsRow.addView(btnCustomMinutes)
        secondaryActionsRow.addView(btnBreak5)
        sessionCard.addView(secondaryActionsRow)

        btnStopSession = Button(this).apply {
            text = "إيقاف الجلسة الحالية"
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 13f
            setOnClickListener { stopSession() }
        }
        sessionCard.addView(btnStopSession)

        mainCol.addView(sessionCard)

        // بطاقة بومودورو والجدول التلقائي وأيام الأسبوع
        val scheduleCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(22, 20, 22, 20)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
            layoutParams = lp
        }

        val pomEnabled = prefs.getBoolean("pomodoro_enabled", false)
        btnTogglePomodoro = Button(this).apply {
            text = if (pomEnabled) "🍅 وضع بومودورو: مفعّل (+10 د راحة)" else "🍅 وضع بومودورو: متوقف"
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(if (pomEnabled) Color.parseColor("#4ADE80") else Color.WHITE)
            textSize = 13f
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
            layoutParams = lp
            setOnClickListener {
                val next = !prefs.getBoolean("pomodoro_enabled", false)
                prefs.edit().putBoolean("pomodoro_enabled", next).apply()
                text = if (next) "🍅 وضع بومودورو: مفعّل (+10 د راحة)" else "🍅 وضع بومودورو: متوقف"
                setTextColor(if (next) Color.parseColor("#4ADE80") else Color.WHITE)
            }
        }
        scheduleCard.addView(btnTogglePomodoro)

        val schedEnabled = prefs.getBoolean("schedule_enabled", false)
        val schedStart = prefs.getString("schedule_start", "16:00") ?: "16:00"
        val schedEnd = prefs.getString("schedule_end", "20:00") ?: "20:00"

        btnToggleSchedule = Button(this).apply {
            text = if (schedEnabled) "🗓️ الجدول التلقائي: مفعّل" else "🗓️ الجدول التلقائي: متوقف"
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(if (schedEnabled) Color.parseColor("#4ADE80") else Color.WHITE)
            textSize = 13f
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
            layoutParams = lp
            setOnClickListener {
                val next = !prefs.getBoolean("schedule_enabled", false)
                prefs.edit().putBoolean("schedule_enabled", next).apply()
                text = if (next) "🗓️ الجدول التلقائي: مفعّل" else "🗓️ الجدول التلقائي: متوقف"
                setTextColor(if (next) Color.parseColor("#4ADE80") else Color.WHITE)
                ensureServiceRunningIfNeeded()
            }
        }
        scheduleCard.addView(btnToggleSchedule)

        scheduleWindowText = TextView(this).apply {
            text = "الفترة اليومية: $schedStart إلى $schedEnd (اضغط لتعديل الوقت)"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(6, 6, 6, 12)
            setOnClickListener { showScheduleTimeDialog() }
        }
        scheduleCard.addView(scheduleWindowText)

        val daysLabel = TextView(this).apply {
            text = "أيام تفعيل الجدول:"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 8)
        }
        scheduleCard.addView(daysLabel)

        val daysScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val daysRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val savedDays = (prefs.getStringSet("schedule_days", setOf("1", "2", "3", "4", "5", "6", "7"))
            ?: setOf("1", "2", "3", "4", "5", "6", "7")).toMutableSet()

        for ((token, label) in dayTokensOrdered) {
            val cb = CheckBox(this).apply {
                text = label
                isChecked = savedDays.contains(token)
                setTextColor(Color.WHITE)
                textSize = 12f
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(12, 8, 16, 8)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                layoutParams = lp
                setOnCheckedChangeListener { _, checked ->
                    val current = (prefs.getStringSet("schedule_days", setOf("1", "2", "3", "4", "5", "6", "7"))
                        ?: setOf("1", "2", "3", "4", "5", "6", "7")).toMutableSet()
                    if (checked) current.add(token) else current.remove(token)
                    prefs.edit().putStringSet("schedule_days", current).apply()
                }
            }
            daysRow.addView(cb)
        }
        daysScroll.addView(daysRow)
        scheduleCard.addView(daysScroll)

        mainCol.addView(scheduleCard)

        // بطاقة الإحصائيات والالتزام والرسم البياني الأسبوعي
        val statsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(22, 20, 22, 20)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
            layoutParams = lp
        }

        val statsHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
            layoutParams = lp
        }

        val statsTitle = TextView(this).apply {
            text = "📊 إحصائيات التركيز وسلسلة الالتزام"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnResetStats = Button(this).apply {
            text = "تصفير"
            setBackgroundResource(R.drawable.bg_chip)
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 11f
            setOnClickListener {
                prefs.edit()
                    .putLong("total_focus_minutes", 0L)
                    .putInt("completed_sessions_count", 0)
                    .putInt("violations_count", 0)
                    .putInt("focus_streak_days", 0)
                    .putString("last_streak_day", "")
                    .apply()
                refreshStatsAndChart()
                Toast.makeText(this@MainActivity, "تم تصفير الإحصائيات", Toast.LENGTH_SHORT).show()
            }
        }

        statsHeaderRow.addView(statsTitle)
        statsHeaderRow.addView(btnResetStats)
        statsCard.addView(statsHeaderRow)

        statsSummaryText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
            layoutParams = lp
        }
        statsCard.addView(statsSummaryText)

        weeklyChartContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        statsCard.addView(weeklyChartContainer)

        mainCol.addView(statsCard)

        // بطاقة الأذونات والخصوصية المحلية
        val permCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(22, 20, 22, 20)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 16 }
            layoutParams = lp
        }

        val permTitle = TextView(this).apply {
            text = "🔐 الأذونات والخصوصية"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
            layoutParams = lp
        }
        permCard.addView(permTitle)

        permUsageStatus = TextView(this).apply {
            textSize = 13f
            setPadding(0, 4, 0, 8)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
        permCard.addView(permUsageStatus)

        permOverlayStatus = TextView(this).apply {
            textSize = 13f
            setPadding(0, 4, 0, 8)
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }
        permCard.addView(permOverlayStatus)

        permBatteryStatus = TextView(this).apply {
            textSize = 13f
            setPadding(0, 4, 0, 12)
            setOnClickListener {
                try {
                    val intent = Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }
        permCard.addView(permBatteryStatus)

        btnTogglePrivacy = Button(this).apply {
            text = "🔒 بيان الخصوصية المحلية (اضغط للقراءة)"
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 12f
            setOnClickListener {
                val visible = privacyNoteText.visibility == LinearLayout.VISIBLE
                privacyNoteText.visibility = if (visible) LinearLayout.GONE else LinearLayout.VISIBLE
            }
        }
        permCard.addView(btnTogglePrivacy)

        privacyNoteText = TextView(this).apply {
            text = "• جميع بياناتك (الجلسات، الحدود اليومية، سلسلة الالتزام، التطبيقات المختارة) تُحفظ محلياً على جهازك فقط.\n• لا يتم إرسال أي بيانات أو سجل استخدام إلى أي خوادم خارجية أو أطراف ثالثة."
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(6, 12, 6, 4)
            visibility = LinearLayout.GONE
        }
        permCard.addView(privacyNoteText)

        mainCol.addView(permCard)

        // قسم التطبيقات والحد اليومي لكل تطبيق
        val appsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 }
            layoutParams = lp
        }

        val appsTitle = TextView(this).apply {
            text = "📱 التطبيقات والحد اليومي"
            textSize = 16f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        selectedCountText = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#EF4444"))
            typeface = Typeface.DEFAULT_BOLD
        }

        appsHeader.addView(appsTitle)
        appsHeader.addView(selectedCountText)
        mainCol.addView(appsHeader)

        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 }
            layoutParams = lp
        }

        val btnAllApps = Button(this).apply {
            text = "الكل"
            setBackgroundResource(R.drawable.bg_chip)
            setTextColor(Color.WHITE)
            textSize = 12f
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = 8
            }
            layoutParams = lp
            setOnClickListener {
                showOnlyBlocked = false
                renderAppsList(searchInput.text?.toString().orEmpty())
            }
        }

        val btnBlockedOnly = Button(this).apply {
            text = "المحظورة فقط"
            setBackgroundResource(R.drawable.bg_chip)
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 12f
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            layoutParams = lp
            setOnClickListener {
                showOnlyBlocked = true
                renderAppsList(searchInput.text?.toString().orEmpty())
            }
        }

        filterRow.addView(btnAllApps)
        filterRow.addView(btnBlockedOnly)
        mainCol.addView(filterRow)

        searchInput = EditText(this).apply {
            hint = "ابحث عن تطبيق بالاسم أو الحزمة..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 14f
            setBackgroundResource(R.drawable.bg_app_row)
            setPadding(20, 16, 20, 16)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
            layoutParams = lp
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    renderAppsList(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        mainCol.addView(searchInput)

        appsListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        mainCol.addView(appsListContainer)

        setContentView(rootScroll)
    }

    private fun saveGoalAndQuote() {
        prefs.edit()
            .putString("current_session_goal", goalInput.text?.toString()?.trim().orEmpty())
            .putString("custom_block_message", customQuoteInput.text?.toString()?.trim().orEmpty())
            .apply()
    }

    private fun showCustomDurationDialog() {
        val input = EditText(this).apply {
            hint = "عدد الدقائق (مثال: 45)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        AlertDialog.Builder(this)
            .setTitle("⏱️ مدة جلسة مخصصة")
            .setMessage("أدخل مدة التركيز بالدقائق (من 1 إلى 600):")
            .setView(input)
            .setPositiveButton("بدء") { _, _ ->
                val mins = input.text.toString().trim().toLongOrNull() ?: 0L
                if (mins in 1L..600L) {
                    startFocusSession(mins)
                } else {
                    Toast.makeText(this, "أدخل رقماً صحيحاً بين 1 و 600", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showScheduleTimeDialog() {
        val currentStart = prefs.getString("schedule_start", "16:00") ?: "16:00"
        val currentEnd = prefs.getString("schedule_end", "20:00") ?: "20:00"

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 16, 36, 8)
        }
        val startEd = EditText(this).apply {
            hint = "وقت البداية HH:MM (مثال: 16:00)"
            setText(currentStart)
            setTextColor(Color.WHITE)
        }
        val endEd = EditText(this).apply {
            hint = "وقت النهاية HH:MM (مثال: 20:00)"
            setText(currentEnd)
            setTextColor(Color.WHITE)
        }
        box.addView(startEd)
        box.addView(endEd)

        AlertDialog.Builder(this)
            .setTitle("🗓️ تحديد فترة الجدول التلقائي")
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                val s = startEd.text.toString().trim()
                val e = endEd.text.toString().trim()
                if (isValidHhMm(s) && isValidHhMm(e)) {
                    prefs.edit()
                        .putString("schedule_start", s)
                        .putString("schedule_end", e)
                        .apply()
                    scheduleWindowText.text = "الفترة اليومية: $s إلى $e (اضغط لتعديل الوقت)"
                    ensureServiceRunningIfNeeded()
                } else {
                    Toast.makeText(this, "صيغة الوقت يجب أن تكون HH:MM مثل 16:00", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun isValidHhMm(value: String): Boolean {
        val parts = value.split(":")
        if (parts.size != 2) return false
        val h = parts[0].toIntOrNull() ?: return false
        val m = parts[1].toIntOrNull() ?: return false
        return h in 0..23 && m in 0..59
    }

    private fun startFocusSession(minutes: Long) {
        if (!hasUsageStatsPermission() || !Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "يرجى تفعيل إذن إحصائيات الاستخدام والظهور فوق التطبيقات أولاً",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (selectedPackages.isEmpty()) {
            Toast.makeText(this, "اختر تطبيقاً واحداً على الأقل لحظره أثناء الجلسة", Toast.LENGTH_SHORT).show()
            return
        }

        saveGoalAndQuote()

        val now = System.currentTimeMillis()
        val focusMs = minutes * 60L * 1000L
        val pomodoroEnabled = prefs.getBoolean("pomodoro_enabled", false)
        val breakMs = if (pomodoroEnabled) 10L * 60L * 1000L else 0L
        val totalEnd = now + focusMs + breakMs

        prefs.edit()
            .putLong("session_start_time", now)
            .putLong("focus_phase_end_time", now + focusMs)
            .putLong("pomodoro_break_end_time", if (pomodoroEnabled) totalEnd else 0L)
            .putLong("session_end_time", totalEnd)
            .putLong("break_end_time", 0L)
            .putBoolean("session_break_used", false)
            .putBoolean("pomodoro_break_notified", false)
            .putLong("last_duration_minutes", minutes)
            .putLong("active_session_minutes", minutes)
            .putBoolean("session_counted_complete", false)
            .putBoolean("two_min_alert_sent", false)
            .apply()

        startBlockerService()
        updateTimerUi()
        notifyWidgets()
        Toast.makeText(this, "بدأت جلسة التركيز ($minutes دقيقة)", Toast.LENGTH_SHORT).show()
    }

    private fun startBreakMinutes(breakMins: Long) {
        val now = System.currentTimeMillis()
        val endTime = prefs.getLong("session_end_time", 0L)
        if (endTime <= now) {
            Toast.makeText(this, "لا توجد جلسة تركيز نشطة حالياً", Toast.LENGTH_SHORT).show()
            return
        }
        val breakUsed = prefs.getBoolean("session_break_used", false)
        if (breakUsed) {
            Toast.makeText(this, "تم استخدام راحة هذه الجلسة بالفعل", Toast.LENGTH_SHORT).show()
            return
        }

        val breakUntil = now + breakMins * 60L * 1000L
        prefs.edit()
            .putLong("break_end_time", breakUntil)
            .putBoolean("session_break_used", true)
            .apply()
        updateTimerUi()
        Toast.makeText(this, "تم تفعيل راحة $breakMins دقائق", Toast.LENGTH_SHORT).show()
    }

    private fun stopSession() {
        prefs.edit()
            .putLong("session_end_time", 0L)
            .putLong("focus_phase_end_time", 0L)
            .putLong("pomodoro_break_end_time", 0L)
            .putLong("break_end_time", 0L)
            .putBoolean("session_counted_complete", true)
            .apply()
        updateTimerUi()
        notifyWidgets()
        Toast.makeText(this, "تم إنهاء الجلسة", Toast.LENGTH_SHORT).show()
    }

    private fun ensureServiceRunningIfNeeded() {
        val schedEnabled = prefs.getBoolean("schedule_enabled", false)
        val endTime = prefs.getLong("session_end_time", 0L)
        val hasQuotas = QuotaManager.getQuotasMap(this).isNotEmpty()
        if (schedEnabled || endTime > System.currentTimeMillis() || hasQuotas) {
            startBlockerService()
        }
    }

    private fun startBlockerService() {
        val intent = Intent(this, FocusBlockerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun notifyWidgets() {
        val intent = Intent(this, FocusWidgetProvider::class.java).apply {
            action = "android.appwidget.action.APPWIDGET_UPDATE"
        }
        sendBroadcast(intent)
    }

    private fun startUiTicker() {
        uiTimer?.cancel()
        uiTimer = object : CountDownTimer(Long.MAX_VALUE, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                updateTimerUi()
            }

            override fun onFinish() = Unit
        }.start()
    }

    private fun updateTimerUi() {
        val now = System.currentTimeMillis()
        val endTime = prefs.getLong("session_end_time", 0L)
        val breakEnd = prefs.getLong("break_end_time", 0L)
        val focusPhaseEnd = prefs.getLong("focus_phase_end_time", 0L)
        val pomodoroBreakEnd = prefs.getLong("pomodoro_break_end_time", 0L)

        if (endTime > now) {
            val remSec = (endTime - now) / 1000L
            val h = remSec / 3600L
            val m = (remSec % 3600L) / 60L
            val s = remSec % 60L
            timerText.text = String.format("%02d:%02d:%02d", h, m, s)

            if (breakEnd > now) {
                val bRem = ((breakEnd - now) / 1000L).coerceAtLeast(1L)
                phaseSubText.text = "☕ في فترة راحة مؤقتة (${bRem / 60L}د ${bRem % 60L}ث) — الحظر متوقف مؤقتاً"
                phaseSubText.setTextColor(Color.parseColor("#4ADE80"))
                sessionCard.setBackgroundResource(R.drawable.bg_card_break)
                statusBadge.text = "راحة"
                statusBadge.setTextColor(Color.parseColor("#4ADE80"))
            } else if (pomodoroBreakEnd > now && now >= focusPhaseEnd) {
                phaseSubText.text = "🍅 مرحلة راحة بومودورو — يمكنك أخذ نفس قبل الجلسة القادمة"
                phaseSubText.setTextColor(Color.parseColor("#4ADE80"))
                sessionCard.setBackgroundResource(R.drawable.bg_card_break)
                statusBadge.text = "بومودورو راحة"
                statusBadge.setTextColor(Color.parseColor("#4ADE80"))
            } else {
                val goal = prefs.getString("current_session_goal", "").orEmpty().trim()
                phaseSubText.text = if (goal.isNotEmpty()) "🎯 الهدف: $goal" else "وضع التركيز النشط — التطبيقات المحددة محظورة"
                phaseSubText.setTextColor(Color.parseColor("#FCA5A5"))
                sessionCard.setBackgroundResource(R.drawable.bg_card_active)
                statusBadge.text = "نشط"
                statusBadge.setTextColor(Color.parseColor("#EF4444"))
            }
            btnBreak5.isEnabled = (breakEnd <= now) && !prefs.getBoolean("session_break_used", false)
        } else {
            if (endTime > 0L && !prefs.getBoolean("session_counted_complete", false)) {
                refreshStatsAndChart()
            }
            timerText.text = "00:00:00"
            phaseSubText.text = "لا توجد جلسة تركيز نشطة الآن"
            phaseSubText.setTextColor(Color.parseColor("#94A3B8"))
            sessionCard.setBackgroundResource(R.drawable.bg_card)
            statusBadge.text = "جاهز"
            statusBadge.setTextColor(Color.parseColor("#94A3B8"))
            btnBreak5.isEnabled = false
        }
    }

    private fun refreshStatsAndChart() {
        val totalMins = prefs.getLong("total_focus_minutes", 0L)
        val completed = prefs.getInt("completed_sessions_count", 0)
        val violations = prefs.getInt("violations_count", 0)
        val streak = prefs.getInt("focus_streak_days", 0)

        statsSummaryText.text =
            "🔥 سلسلة الالتزام: $streak يوم  •  إجمالي التركيز: $totalMins دقيقة\n" +
                "✅ الجلسات المكتملة: $completed  •  محاولات التشتت: $violations"

        weeklyChartContainer.removeAllViews()
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dayLabelSdf = SimpleDateFormat("EEE", Locale("ar"))

        val dayValues = mutableListOf<Pair<String, Long>>()
        var maxMins = 30L
        for (offset in -6..0) {
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
            val dateKey = sdf.format(cal.time)
            val label = dayLabelSdf.format(cal.time)
            val mins = prefs.getLong("focus_mins_$dateKey", 0L)
            if (mins > maxMins) maxMins = mins
            dayValues.add(label to mins)
        }

        for ((label, mins) in dayValues) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 6 }
                layoutParams = lp
            }

            val dayTv = TextView(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.parseColor("#94A3B8"))
                layoutParams = LinearLayout.LayoutParams(90, LinearLayout.LayoutParams.WRAP_CONTENT)
            }

            val track = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundResource(R.drawable.bg_app_row)
                val lp = LinearLayout.LayoutParams(0, 18, 1f).apply { marginEnd = 8 }
                layoutParams = lp
            }

            val ratio = (mins.toFloat() / maxMins.toFloat()).coerceIn(0f, 1f)
            val bar = LinearLayout(this).apply {
                setBackgroundColor(if (mins > 0L) Color.parseColor("#EF4444") else Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, ratio.coerceAtLeast(0.01f))
            }
            val spacer = LinearLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, (1f - ratio).coerceAtLeast(0.01f))
            }
            if (mins > 0L) {
                track.addView(bar)
                track.addView(spacer)
            }

            val valTv = TextView(this).apply {
                text = "${mins}د"
                textSize = 11f
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(64, LinearLayout.LayoutParams.WRAP_CONTENT)
            }

            row.addView(dayTv)
            row.addView(track)
            row.addView(valTv)
            weeklyChartContainer.addView(row)
        }
    }

    private fun refreshPermissionStatuses() {
        val usageOk = hasUsageStatsPermission()
        permUsageStatus.text = if (usageOk) {
            "✅ إذن إحصائيات الاستخدام: مفعّل"
        } else {
            "⚠️ إذن إحصائيات الاستخدام: غير مفعّل (اضغط للتفعيل)"
        }
        permUsageStatus.setTextColor(if (usageOk) Color.parseColor("#4ADE80") else Color.parseColor("#FBBF24"))

        val overlayOk = Settings.canDrawOverlays(this)
        permOverlayStatus.text = if (overlayOk) {
            "✅ إذن الظهور فوق التطبيقات: مفعّل"
        } else {
            "⚠️ إذن الظهور فوق التطبيقات: غير مفعّل (اضغط للتفعيل)"
        }
        permOverlayStatus.setTextColor(if (overlayOk) Color.parseColor("#4ADE80") else Color.parseColor("#FBBF24"))

        val batteryOk = isIgnoringBatteryOptimizations()
        permBatteryStatus.text = if (batteryOk) {
            "✅ تحسين البطارية: مستثنى (عمل مستمر أفضل)"
        } else {
            "ℹ️ تحسين البطارية: مفعّل (اضغط للاستثناء)"
        }
        permBatteryStatus.setTextColor(if (batteryOk) Color.parseColor("#4ADE80") else Color.parseColor("#94A3B8"))
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun loadInstalledApps() {
        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val map = LinkedHashMap<String, InstalledAppItem>()
        for (ri in resolveInfos) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == packageName) continue
            if (!map.containsKey(pkg)) {
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
                val icon = ri.loadIcon(pm)
                map[pkg] = InstalledAppItem(label, pkg, icon)
            }
        }

        allApps = map.values.sortedBy { it.appName.lowercase(Locale.getDefault()) }
    }

    private fun renderAppsList(query: String) {
        selectedCountText.text = "محدد: ${selectedPackages.size}"
        appsListContainer.removeAllViews()

        val q = query.trim().lowercase(Locale.getDefault())
        val quotas = QuotaManager.getQuotasMap(this)
        val usedMinsMap = QuotaManager.getTodayUsedMsMap(this)

        val filtered = allApps.filter { item ->
            val matchesQuery = q.isEmpty() ||
                item.appName.lowercase(Locale.getDefault()).contains(q) ||
                item.packageName.lowercase(Locale.getDefault()).contains(q)
            val matchesFilter = !showOnlyBlocked || selectedPackages.contains(item.packageName) || (quotas[item.packageName] ?: 0) > 0
            matchesQuery && matchesFilter
        }

        if (filtered.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "لا توجد تطبيقات مطابقة."
                textSize = 13f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(0, 24, 0, 24)
            }
            appsListContainer.addView(emptyTv)
            return
        }

        for (item in filtered) {
            val isChecked = selectedPackages.contains(item.packageName)
            val quotaMins = quotas[item.packageName] ?: 0
            val usedMins = (usedMinsMap[item.packageName] ?: 0L) / 60_000L

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isChecked) R.drawable.bg_app_row_blocked else R.drawable.bg_app_row)
                setPadding(16, 12, 16, 12)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 8 }
                layoutParams = lp
            }

            val iconIv = ImageView(this).apply {
                setImageDrawable(item.icon)
                layoutParams = LinearLayout.LayoutParams(76, 76).apply { marginEnd = 14 }
            }

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val nameTv = TextView(this).apply {
                text = item.appName
                textSize = 14f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            }

            val quotaInfo = if (quotaMins > 0) {
                " • حد يومي: ${usedMins}/${quotaMins} د"
            } else {
                ""
            }

            val pkgTv = TextView(this).apply {
                text = "${item.packageName}$quotaInfo"
                textSize = 11f
                setTextColor(if (quotaMins > 0) Color.parseColor("#FBBF24") else Color.parseColor("#64748B"))
            }

            textCol.addView(nameTv)
            textCol.addView(pkgTv)

            val quotaBtn = Button(this).apply {
                text = if (quotaMins > 0) "${quotaMins}د" else "حد"
                setBackgroundResource(R.drawable.bg_chip)
                setTextColor(if (quotaMins > 0) Color.parseColor("#FBBF24") else Color.parseColor("#94A3B8"))
                textSize = 11f
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                layoutParams = lp
                setOnClickListener { showAppQuotaDialog(item, quotaMins) }
            }

            val cb = CheckBox(this).apply {
                isChecked = isChecked
                setOnCheckedChangeListener { _, checked ->
                    if (checked) {
                        selectedPackages.add(item.packageName)
                    } else {
                        selectedPackages.remove(item.packageName)
                    }
                    prefs.edit().putStringSet("blocked_packages", selectedPackages.toSet()).apply()
                    selectedCountText.text = "محدد: ${selectedPackages.size}"
                    row.setBackgroundResource(if (checked) R.drawable.bg_app_row_blocked else R.drawable.bg_app_row)
                }
            }

            row.addView(iconIv)
            row.addView(textCol)
            row.addView(quotaBtn)
            row.addView(cb)

            appsListContainer.addView(row)
        }
    }

    private fun showAppQuotaDialog(item: InstalledAppItem, currentQuotaMins: Int) {
        val input = EditText(this).apply {
            hint = "الحد اليومي بالدقائق (0 لإلغاء الحد)"
            inputType = InputType.TYPE_CLASS_NUMBER
            if (currentQuotaMins > 0) setText(currentQuotaMins.toString())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }

        AlertDialog.Builder(this)
            .setTitle("⏳ حد يومي: ${item.appName}")
            .setMessage("أدخل الحد اليومي المسموح بالدقائق (أدخل 0 لإلغاء الحد):")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                val mins = input.text.toString().trim().toIntOrNull() ?: 0
                if (mins >= 0) {
                    QuotaManager.setQuotaMinutes(this, item.packageName, mins)
                    if (mins > 0) {
                        startBlockerService()
                    }
                    renderAppsList(searchInput.text?.toString().orEmpty())
                    Toast.makeText(
                        this,
                        if (mins > 0) "تم ضبط حد ${mins} دقيقة لـ ${item.appName}" else "تم إلغاء الحد اليومي",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }
}