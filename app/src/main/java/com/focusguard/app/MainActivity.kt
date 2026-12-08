package com.focusguard.app

import android.Manifest
import android.app.AlertDialog
import android.animation.ValueAnimator
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class InstalledAppItem(
    val appName: String,
    val packageName: String,
    val icon: Drawable
)

class MainActivity : AppCompatActivity() {

    private val prefs by lazy {
        getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE)
    }

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var drawerContentContainer: LinearLayout

    // عناصر الشاشة الرئيسية المشابهة للصورة
    private lateinit var btnOpenDrawer: TextView
    private lateinit var taskPillText: TextView
    private lateinit var radialDialView: RadialTimerDialView
    private lateinit var mainTimerText: WheelTimerPickerView
    private lateinit var btnPrimaryAction: Button
    private lateinit var btnSecondaryAction: Button
    private lateinit var bottomBarRow: LinearLayout

    // مراجع عناصر القائمة الجانبية عند فتحها
    private var appsListContainer: LinearLayout? = null
    private var selectedCountTv: TextView? = null
    private var usagePermTv: TextView? = null
    private var overlayPermTv: TextView? = null
    private var batteryPermTv: TextView? = null

    private var allApps: List<InstalledAppItem> = emptyList()
    private val selectedPackages = mutableSetOf<String>()
    private var uiTimer: CountDownTimer? = null
    private var drawerSection = "apps" // apps or settings
    private var settingsPage = "home"
    private var showOnlyBlockedInDrawer = false
    private var currentSearchQuery = ""
    private val whiteNoisePlayer = WhiteNoisePlayer()

    private val isEnglish: Boolean
        get() = (prefs.getString("app_lang", "ar") ?: "ar") == "en"

    private fun s(ar: String, en: String): String = if (isEnglish) en else ar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        selectedPackages.addAll(prefs.getStringSet("blocked_packages", emptySet()) ?: emptySet())
        requestNotificationPermissionIfNeeded()
        buildScreen()
        if (prefs.getBoolean("strict_full_screen", false)) applyImmersiveMode(true)
        loadInstalledApps()
        applyLanguageToHomeUi()
        refreshPermissionTexts()
        updateTimerAndDialUi()
        startUiTicker()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionTexts()
        updateTimerAndDialUi()
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
            if (drawerSection == "apps") {
                renderDrawerAppsList(currentSearchQuery)
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (prefs.getBoolean("strict_block_exit", false) &&
            prefs.getLong("session_end_time", 0L) > System.currentTimeMillis()) {
            Toast.makeText(this, s("أنت في جلسة تركيز — ارجع لهدفك لما تقدر", "Focus session active — return to your task when ready"), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        uiTimer?.cancel()
        whiteNoisePlayer.stop()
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Subtle premium press feedback; returns false so normal click handling remains intact. */
    private fun addPremiumPressAnimation(view: View) {
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> target.animate()
                    .scaleX(0.97f).scaleY(0.97f).alpha(0.88f)
                    .setDuration(110L).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> target.animate()
                    .scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(180L).start()
            }
            false
        }
    }

    private fun buildScreen() {
        drawerLayout = DrawerLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setScrimColor(Color.parseColor("#99000000"))
        }

        // 1. الشاشة الرئيسية: مشهد جبلي ليلي هادئ + مؤقت دائري + أزرار تحكم فقط
        val homeRoot = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val bgCanvas = MountainNightBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        homeRoot.addView(bgCanvas)

        val foregroundCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(22), dp(20), dp(18))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // شريط علوي بسيط جداً: زر القائمة الجانبية على اليسار ونقاط خيارات مدة سريعة على اليمين
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        btnOpenDrawer = TextView(this).apply {
            text = "☰"
            textSize = 22f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                openDrawerWithSection(drawerSection)
            }
        }

        val spacerTop = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val quickDurationDots = TextView(this).apply {
            text = "•••"
            textSize = 18f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showQuickSessionDialog() }
        }

        topBar.addView(btnOpenDrawer)
        topBar.addView(spacerTop)
        topBar.addView(quickDurationDots)
        foregroundCol.addView(topBar)

        // كبسولة اختيار المهمة / الهدف في الأعلى مثل "Select a task..."
        taskPillText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#553B326B"))
                setStroke(dp(1), Color.parseColor("#668F7BDA"))
            }
            setPadding(dp(24), dp(10), dp(24), dp(10))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(10)
            layoutParams = lp
            setOnClickListener { showTaskDialog() }
        }
        foregroundCol.addView(taskPillText)

        // منطقة المؤقت الدائري الأوسط
        val centerDialBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        radialDialView = RadialTimerDialView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(290),
                dp(290),
                Gravity.CENTER
            )
        }
        centerDialBox.addView(radialDialView)

        val centerStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        mainTimerText = WheelTimerPickerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(190), dp(154))
            setMinutes(prefs.getLong("last_duration_minutes", 25L).toInt().coerceIn(1, 600))
            onMinutesChanged = { minutes ->
                prefs.edit().putLong("last_duration_minutes", minutes.toLong()).apply()
                updateTimerAndDialUi()
            }
        }
        centerStack.addView(mainTimerText)

        centerDialBox.addView(centerStack)
        foregroundCol.addView(centerDialBox)

        // أزرار التحكم الأساسية (بيضاء ممتلئة + شفافة بإطار مثل Continue / Stop)
        val mainActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(24)
            layoutParams = lp
        }

        btnPrimaryAction = Button(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#1B1E2B"))
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(Color.WHITE)
            }
            layoutParams = LinearLayout.LayoutParams(dp(145), dp(48)).apply {
                marginEnd = dp(14)
            }
            setOnClickListener { handlePrimaryAction() }
        }

        btnSecondaryAction = Button(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(Color.parseColor("#331E2436"))
                setStroke(dp(1), Color.parseColor("#99FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(145), dp(48))
            setOnClickListener { handleSecondaryAction() }
        }

        mainActionRow.addView(btnPrimaryAction)
        mainActionRow.addView(btnSecondaryAction)
        addPremiumPressAnimation(btnPrimaryAction)
        addPremiumPressAnimation(btnSecondaryAction)
        addPremiumPressAnimation(btnOpenDrawer)
        addPremiumPressAnimation(quickDurationDots)
        addPremiumPressAnimation(taskPillText)
        foregroundCol.addView(mainActionRow)

        // شريط سفلي بسيط بـ 4 أيقونات صغيرة فقط
        bottomBarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        foregroundCol.addView(bottomBarRow)

        homeRoot.addView(foregroundCol)
        drawerLayout.addView(homeRoot)

        // 2. القائمة الجانبية (تحتوي على التطبيقات + الإعدادات + اللغة + الأذونات)
        val drawerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#11112A"))
            setPadding(dp(18), dp(24), dp(18), dp(24))
            val lp = DrawerLayout.LayoutParams(
                dp(310).coerceAtMost(resources.displayMetrics.widthPixels - dp(40)),
                ViewGroup.LayoutParams.MATCH_PARENT,
                GravityCompat.START
            )
            layoutParams = lp
        }

        val drawerTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        val drawerIconIv = ImageView(this).apply {
            setImageDrawable(CrescentNightDrawable(dp(26), dp(26)))
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                marginEnd = dp(10)
            }
        }

        val drawerHeader = TextView(this).apply {
            text = "FocusGuard"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }

        drawerTitleRow.addView(drawerIconIv)
        drawerTitleRow.addView(drawerHeader)
        drawerPanel.addView(drawerTitleRow)

        // تبويبات القائمة الجانبية: التطبيقات | الإعدادات
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        val tabAppsBtn = Button(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#292447"))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                drawerSection = "apps"
                renderDrawerContent()
            }
        }

        val tabSettingsBtn = Button(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#292447"))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginStart = dp(6)
            }
            setOnClickListener {
                drawerSection = "settings"
                renderDrawerContent()
            }
        }

        tabsRow.addView(tabAppsBtn)
        tabsRow.addView(tabSettingsBtn)
        drawerPanel.addView(tabsRow)

        drawerContentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        drawerPanel.addView(drawerContentContainer)

        drawerLayout.addView(drawerPanel)
        setContentView(drawerLayout)

        refreshDrawerTabLabels(tabAppsBtn, tabSettingsBtn)
    }

    private fun refreshDrawerTabLabels(tabAppsBtn: Button, tabSettingsBtn: Button) {
        tabAppsBtn.text = s("التطبيقات", "Apps")
        tabSettingsBtn.text = s("الإعدادات", "Settings")
    }

    private fun openDrawerWithSection(section: String) {
        drawerSection = section
        renderDrawerContent()
        drawerLayout.openDrawer(GravityCompat.START)
    }

    private fun renderDrawerContent() {
        drawerContentContainer.removeAllViews()
        if (drawerSection == "apps") {
            buildAppsDrawerView()
        } else {
            buildSettingsDrawerView()
        }
    }

    private fun buildAppsDrawerView() {
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val titleTv = TextView(this).apply {
            text = s("التطبيقات المحظورة والحد", "Blocked Apps & Quotas")
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        selectedCountTv = TextView(this).apply {
            text = "${s("محدد", "Selected")}: ${selectedPackages.size}"
            textSize = 12f
            setTextColor(Color.parseColor("#F87171"))
        }

        headerRow.addView(titleTv)
        headerRow.addView(selectedCountTv)
        drawerContentContainer.addView(headerRow)

        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val allBtn = Button(this).apply {
            text = s("الكل", "All")
            textSize = 11f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (!showOnlyBlockedInDrawer) Color.parseColor("#51458A") else Color.parseColor("#19172F"))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                showOnlyBlockedInDrawer = false
                renderDrawerContent()
            }
        }

        val blockedBtn = Button(this).apply {
            text = s("المحظورة", "Blocked")
            textSize = 11f
            setTextColor(Color.parseColor("#FCA5A5"))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (showOnlyBlockedInDrawer) Color.parseColor("#51458A") else Color.parseColor("#19172F"))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
            setOnClickListener {
                showOnlyBlockedInDrawer = true
                renderDrawerContent()
            }
        }

        filterRow.addView(allBtn)
        filterRow.addView(blockedBtn)
        drawerContentContainer.addView(filterRow)

        val searchBox = EditText(this).apply {
            hint = s("بحث...", "Search...")
            setText(currentSearchQuery)
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#191F30"))
                setStroke(dp(1), Color.parseColor("#2B3552"))
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    currentSearchQuery = s?.toString().orEmpty()
                    renderDrawerAppsList(currentSearchQuery)
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        drawerContentContainer.addView(searchBox)

        val listScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        appsListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        listScroll.addView(appsListContainer)
        drawerContentContainer.addView(listScroll)

        renderDrawerAppsList(currentSearchQuery)
    }

    private fun renderDrawerAppsList(query: String) {
        val container = appsListContainer ?: return
        container.removeAllViews()
        selectedCountTv?.text = "${s("محدد", "Selected")}: ${selectedPackages.size}"

        val q = query.trim().lowercase(Locale.getDefault())
        val quotas = QuotaManager.getQuotasMap(this)
        val usedMsMap = QuotaManager.getTodayUsedMsMap(this)

        val filtered = allApps.filter { item ->
            val matchQ = q.isEmpty() ||
                item.appName.lowercase(Locale.getDefault()).contains(q) ||
                item.packageName.lowercase(Locale.getDefault()).contains(q)
            val matchF = !showOnlyBlockedInDrawer ||
                selectedPackages.contains(item.packageName) ||
                (quotas[item.packageName] ?: 0) > 0
            matchQ && matchF
        }

        for (item in filtered) {
            val isBlocked = selectedPackages.contains(item.packageName)
            val quotaMins = quotas[item.packageName] ?: 0
            val usedMins = (usedMsMap[item.packageName] ?: 0L) / 60_000L

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (isBlocked) Color.parseColor("#2A1922") else Color.parseColor("#181E2E"))
                    if (isBlocked) setStroke(dp(1), Color.parseColor("#7F1D1D"))
                }
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }

            val iconView = ImageView(this).apply {
                setImageDrawable(item.icon)
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginEnd = dp(10)
                }
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            val nameView = TextView(this).apply {
                text = item.appName
                textSize = 13f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
            }

            val subInfo = if (quotaMins > 0) {
                "${s("حد", "Limit")}: $usedMins/$quotaMins ${s("د", "m")}"
            } else {
                item.packageName
            }

            val subView = TextView(this).apply {
                text = subInfo
                textSize = 10f
                setTextColor(if (quotaMins > 0) Color.parseColor("#FBBF24") else Color.parseColor("#64748B"))
                maxLines = 1
            }

            infoCol.addView(nameView)
            infoCol.addView(subView)

            val quotaChip = TextView(this).apply {
                text = if (quotaMins > 0) "${quotaMins}${s("د", "m")}" else s("حد", "Limit")
                textSize = 11f
                setTextColor(if (quotaMins > 0) Color.parseColor("#FBBF24") else Color.parseColor("#94A3B8"))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor("#232B42"))
                }
                setPadding(dp(8), dp(4), dp(8), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener { showQuotaDialog(item, quotaMins) }
            }

            val checkBox = CheckBox(this).apply {
                this.isChecked = isBlocked
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedPackages.add(item.packageName) else selectedPackages.remove(item.packageName)
                    prefs.edit().putStringSet("blocked_packages", selectedPackages.toSet()).apply()
                    selectedCountTv?.text = "${s("محدد", "Selected")}: ${selectedPackages.size}"
                    row.background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(if (checked) Color.parseColor("#2A1922") else Color.parseColor("#181E2E"))
                        if (checked) setStroke(dp(1), Color.parseColor("#7F1D1D"))
                    }
                }
            }

            row.addView(iconView)
            row.addView(infoCol)
            row.addView(quotaChip)
            row.addView(checkBox)
            container.addView(row)
        }
    }

    private fun buildSettingsDrawerView() {
        if (settingsPage == "home") {
            val scroll = ScrollView(this)
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(16))
            }
            scroll.addView(content)
            content.addView(TextView(this).apply {
                text = s("إعدادات FocusGuard", "FocusGuard Settings")
                textSize = 20f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(8), dp(4), dp(4))
            })
            content.addView(TextView(this).apply {
                text = s("كل حاجة في مكانها، من غير قوائم متكدسة", "Everything organized in its own place")
                textSize = 12f
                setTextColor(Color.parseColor("#A9A5C5"))
                setPadding(dp(4), 0, dp(4), dp(16))
            })
            val entries = listOf(
                Triple("timer", "⏱", s("التركيز والمؤقت", "Focus & Timer")) ,
                Triple("schedule", "▦", s("الجدولة التلقائية", "Automatic Schedule")),
                Triple("language", "文", s("اللغة والمظهر", "Language & Appearance")),
                Triple("permissions", "◇", s("الأذونات والخصوصية", "Permissions & Privacy")),
                Triple("behavior", "⚙", s("سلوك التطبيق", "App Behavior"))
            )
            for ((key, symbol, label) in entries) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = GradientDrawable().apply {
                        cornerRadius = dp(16).toFloat()
                        setColor(Color.parseColor("#1C2038"))
                        setStroke(dp(1), Color.parseColor("#343052"))
                    }
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(10) }
                    setOnClickListener { settingsPage = key; renderDrawerContent() }
                }
                val icon = TextView(this).apply {
                    text = symbol
                    textSize = 22f
                    setTextColor(Color.parseColor("#C4B5FD"))
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                }
                val title = TextView(this).apply {
                    text = label
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setPadding(dp(10), 0, dp(8), 0)
                }
                val arrow = TextView(this).apply {
                    text = if (isEnglish) "›" else "‹"
                    textSize = 24f
                    setTextColor(Color.parseColor("#A99BE8"))
                }
                card.addView(icon); card.addView(title); card.addView(arrow)
                content.addView(card)
            }
            drawerContentContainer.addView(scroll)
            return
        }

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val back = TextView(this).apply {
            text = s("‹  رجوع للإعدادات", "‹  Back to settings")
            textSize = 14f
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(4), dp(8), dp(4), dp(14))
            setOnClickListener { settingsPage = "home"; renderDrawerContent() }
        }
        page.addView(back)
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(18))
        }
        scroll.addView(col)
        page.addView(scroll, LinearLayout.LayoutParams( ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun heading(ar: String, en: String) {
            col.addView(TextView(this).apply {
                text = s(ar, en); textSize = 18f; setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(4), dp(4), dp(14))
            })
        }
        fun cardRow(view: View) {
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.parseColor("#1B2037"))
                    setStroke(dp(1), Color.parseColor("#30304F"))
                }
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            wrapper.addView(view); col.addView(wrapper)
        }
        fun addToggle(key: String, ar: String, en: String, defaultValue: Boolean = false, onChanged: ((Boolean) -> Unit)? = null) {
            val toggle = android.widget.Switch(this).apply {
                text = s(ar, en); textSize = 13f; setTextColor(Color.WHITE)
                isChecked = prefs.getBoolean(key, defaultValue)
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean(key, checked).apply()
                    onChanged?.invoke(checked)
                }
            }
            cardRow(toggle)
        }

        when (settingsPage) {
            "language" -> {
                heading("اللغة والمظهر", "Language & Appearance")
                col.addView(TextView(this).apply {
                    text = s("لغة التطبيق", "App language"); textSize = 14f
                    setTextColor(Color.parseColor("#C4B5FD")); setPadding(4, dp(6), 4, dp(8))
                })
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for ((code, label) in listOf("ar" to "العربية", "en" to "ENGLISH")) {
                    val b = Button(this).apply {
                        text = label; setTextColor(Color.WHITE); textSize = 13f
                        background = GradientDrawable().apply {
                            cornerRadius = dp(12).toFloat()
                            setColor(if ((prefs.getString("app_lang", "ar") ?: "ar") == code) Color.parseColor("#51458A") else Color.parseColor("#25223F"))
                        }
                        layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(6) }
                        setOnClickListener {
                            prefs.edit().putString("app_lang", code).apply()
                            applyLanguageToHomeUi(); settingsPage = "language"; renderDrawerContent()
                        }
                    }
                    row.addView(b)
                }
                col.addView(row)
                col.addView(TextView(this).apply {
                    text = s("الثيم الحالي: Midnight Flow", "Current theme: Midnight Flow")
                    textSize = 13f; setTextColor(Color.parseColor("#A9A5C5"))
                    setPadding(4, dp(18), 4, dp(8))
                })
            }
            "permissions" -> {
                heading("الأذونات والخصوصية", "Permissions & Privacy")
                usagePermTv = TextView(this).apply {
                    textSize = 13f; setPadding(dp(6), dp(12), dp(6), dp(12))
                    setOnClickListener { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                }
                overlayPermTv = TextView(this).apply {
                    textSize = 13f; setPadding(dp(6), dp(12), dp(6), dp(12))
                    setOnClickListener { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                }
                batteryPermTv = TextView(this).apply {
                    textSize = 13f; setPadding(dp(6), dp(12), dp(6), dp(12))
                    setOnClickListener {
                        try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
                        catch (_: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                }
                cardRow(usagePermTv!!); cardRow(overlayPermTv!!); cardRow(batteryPermTv!!)
                col.addView(TextView(this).apply {
                    text = s("FocusGuard يستخدم هذه الصلاحيات لمراقبة جلسات التركيز وعرض شاشة الحظر والمؤقت. يمكنك مراجعة كل صلاحية أو إيقافها من إعدادات النظام.", "FocusGuard uses these permissions for focus-session monitoring and its blocker/timer overlay. You can review or revoke each permission in Android settings.")
                    textSize = 12f; setTextColor(Color.parseColor("#A9A5C5"))
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                })
            }
            "schedule" -> {
                heading("الجدولة التلقائية", "Automatic Schedule")
                addToggle("schedule_enabled", "تفعيل الجدول التلقائي", "Enable automatic schedule") { ensureServiceRunningIfNeeded() }
                col.addView(TextView(this).apply {
                    text = s("يمكنك تشغيل أو إيقاف الجدولة التلقائية من هنا. إعداد أوقات وأيام مخصصة غير متاح في النسخة الحالية.", "You can enable or disable automatic scheduling here. Custom day/time configuration is not available in this version.")
                    textSize = 12f; setTextColor(Color.parseColor("#A9A5C5")); setPadding(dp(6), dp(8), dp(6), dp(8))
                })
            }
            "timer" -> {
                heading("التركيز والمؤقت", "Focus & Timer")
                addToggle("pomodoro_enabled", "تفعيل نظام Pomodoro", "Enable Pomodoro")
                addToggle("pomodoro_auto_start_next", "بدء جلسة التركيز التالية تلقائياً", "Auto-start next focus session")
                addToggle("pomodoro_auto_start_break", "بدء الاستراحة تلقائياً", "Auto-start breaks automatically", true)
                addToggle("pomodoro_disable_breaks", "إلغاء الاستراحات", "Disable breaks")
                addToggle("white_noise_enabled", "صوت ضوضاء هادئة", "White Noise") { enabled ->
                    if (enabled) try { whiteNoisePlayer.start(prefs.getFloat("white_noise_volume", 0.18f)) }
                    catch (_: Exception) { prefs.edit().putBoolean("white_noise_enabled", false).apply() }
                    else whiteNoisePlayer.stop()
                }
                val pom = Button(this).apply {
                    text = s("إعدادات Pomodoro ومدد الاستراحة", "Pomodoro & break durations")
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.parseColor("#39315F")) }
                    setOnClickListener { showPomodoroSettingsDialog() }
                }
                cardRow(pom)
                val mode = Button(this).apply {
                    text = s("طريقة المؤقت: عد تنازلي / تصاعدي", "Timer mode: Count down / Count up")
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.parseColor("#39315F")) }
                    setOnClickListener {
                        val modes = arrayOf(s("عد تنازلي", "Count down"), s("عد تصاعدي", "Count up"))
                        AlertDialog.Builder(this@MainActivity).setTitle(s("طريقة المؤقت", "Timer mode"))
                            .setSingleChoiceItems(modes, if (prefs.getBoolean("timer_count_up", false)) 1 else 0) { dialog, which ->
                                prefs.edit().putBoolean("timer_count_up", which == 1).apply(); dialog.dismiss()
                            }.setNegativeButton(s("إلغاء", "Cancel"), null).show()
                    }
                }
                cardRow(mode)
            }
            "behavior" -> {
                heading("سلوك التطبيق", "App Behavior")
                addToggle("strict_block_apps", "حظر التطبيقات المختارة", "Block selected apps", true) { ensureServiceRunningIfNeeded() }
                addToggle("strict_full_screen", "ملء الشاشة أثناء التركيز", "Full Screen during focus") { applyImmersiveMode(it) }
                addToggle("strict_vibration", "اهتزاز عند التنبيهات", "Vibrate on focus alerts")
                addToggle("strict_block_exit", "تنبيه عند محاولة الخروج", "Warn when leaving the app")
                addToggle("floating_timer_enabled", "المؤقت العائم", "Floating Pomodoro Timer") { ensureServiceRunningIfNeeded() }
            }
        }
        drawerContentContainer.addView(page)
        refreshPermissionTexts()
    }

    private fun showPomodoroSettingsDialog() {
        val focus = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(prefs.getInt("pomodoro_focus_minutes", 25).toString()) }
        val shortBreak = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(prefs.getInt("pomodoro_short_break_minutes", 5).toString()) }
        val longBreak = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(prefs.getInt("pomodoro_long_break_minutes", 15).toString()) }
        val cycles = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(prefs.getInt("pomodoro_cycles_before_long", 4).toString()) }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), dp(4)) }
        fun addField(label: String, field: EditText) {
            layout.addView(TextView(this).apply { text = label; setTextColor(Color.WHITE); textSize = 12f })
            layout.addView(field)
        }
        addField(s("مدة التركيز (1-180 دقيقة)", "Focus duration (1-180 min)"), focus)
        addField(s("الاستراحة القصيرة (1-60)", "Short break (1-60 min)"), shortBreak)
        addField(s("الاستراحة الطويلة (1-60)", "Long break (1-60 min)"), longBreak)
        addField(s("الجلسات قبل الطويلة (2-12)", "Sessions before long break (2-12)"), cycles)
        AlertDialog.Builder(this).setTitle("Pomodoro").setView(layout)
            .setPositiveButton(s("حفظ", "Save")) { _, _ ->
                val f = focus.text.toString().toIntOrNull()
                val sb = shortBreak.text.toString().toIntOrNull()
                val lb = longBreak.text.toString().toIntOrNull()
                val cy = cycles.text.toString().toIntOrNull()
                if (f == null || f !in 1..180 || sb == null || sb !in 1..60 || lb == null || lb !in 1..60 || cy == null || cy !in 2..12) {
                    Toast.makeText(this, s("راجع القيم المدخلة", "Check the values"), Toast.LENGTH_SHORT).show()
                } else {
                    prefs.edit().putInt("pomodoro_focus_minutes", f).putInt("pomodoro_short_break_minutes", sb)
                        .putInt("pomodoro_long_break_minutes", lb).putInt("pomodoro_cycles_before_long", cy).apply()
                }
            }.setNegativeButton(s("إلغاء", "Cancel"), null).show()
    }

    private fun refreshPermissionTexts() {
        val usageOk = hasUsageStatsPermission()
        usagePermTv?.apply {
            text = if (usageOk) {
                s("• إحصائيات الاستخدام: مفعل", "• Usage Access: Enabled")
            } else {
                s("• إحصائيات الاستخدام: غير مفعل", "• Usage Access: Disabled")
            }
            setTextColor(if (usageOk) Color.parseColor("#4ADE80") else Color.parseColor("#FBBF24"))
        }

        val overlayOk = Settings.canDrawOverlays(this)
        overlayPermTv?.apply {
            text = if (overlayOk) {
                s("• الظهور فوق التطبيقات: مفعل", "• Display Over Apps: Enabled")
            } else {
                s("• الظهور فوق التطبيقات: غير مفعل", "• Display Over Apps: Disabled")
            }
            setTextColor(if (overlayOk) Color.parseColor("#4ADE80") else Color.parseColor("#FBBF24"))
        }

        val batteryOk = isIgnoringBatteryOptimizations()
        batteryPermTv?.apply {
            text = if (batteryOk) {
                s("• تحسين البطارية: مستثنى", "• Battery Optimization: Unrestricted")
            } else {
                s("• تحسين البطارية: مفعل", "• Battery Optimization: Restricted")
            }
            setTextColor(if (batteryOk) Color.parseColor("#4ADE80") else Color.parseColor("#94A3B8"))
        }
    }

    private fun applyLanguageToHomeUi() {
        val savedTask = prefs.getString("current_session_goal", "").orEmpty().trim()
        taskPillText.text = if (savedTask.isNotEmpty()) savedTask else s("اختر مهمة...", "Select a task...")

        bottomBarRow.removeAllViews()

        // العنصر الأول يستخدم أيقونة الهلال المزدوج المرسومة مباشرة
        val moonCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { startBreakMinutes(5L) }
        }
        val moonIv = CrescentNightIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        }
        val moonCap = TextView(this).apply {
            text = s("راحة 5د", "5m Break")
            textSize = 10f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(4)
            layoutParams = lp
        }
        moonCol.addView(moonIv)
        moonCol.addView(moonCap)
        bottomBarRow.addView(moonCol)

        val items = listOf(
            Triple("⏳", s("المؤقت", "Timer")) { startFocusSession(25L) },
            Triple("25", s("ملء الشاشة", "Full Screen")) { toggleImmersiveMode() },
            Triple("•••", s("المدد", "Durations")) { showQuickSessionDialog() }
        )

        for ((symbol, label, action) in items) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { action() }
            }
            val iconTv = TextView(this).apply {
                text = symbol
                textSize = 15f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            val capTv = TextView(this).apply {
                text = label
                textSize = 10f
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.CENTER
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                lp.topMargin = dp(4)
                layoutParams = lp
            }
            col.addView(iconTv)
            col.addView(capTv)
            bottomBarRow.addView(col)
        }
    }

    private fun toggleImmersiveMode() {
        val enabled = !prefs.getBoolean("strict_full_screen", false)
        prefs.edit().putBoolean("strict_full_screen", enabled).apply()
        applyImmersiveMode(enabled)
        Toast.makeText(this, if (enabled) s("تم تفعيل ملء الشاشة", "Full screen enabled") else s("تم إيقاف ملء الشاشة", "Full screen disabled"), Toast.LENGTH_SHORT).show()
    }

    private fun applyImmersiveMode(enabled: Boolean) {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (enabled) {
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        } else View.SYSTEM_UI_FLAG_VISIBLE
    }

    private fun handlePrimaryAction() {
        val now = System.currentTimeMillis()
        val endTime = prefs.getLong("session_end_time", 0L)
        if (endTime > now) {
            startBreakMinutes(5L)
        } else {
            val mins = prefs.getLong("last_duration_minutes", 25L).coerceAtLeast(1L)
            startFocusSession(mins)
        }
    }

    private fun handleSecondaryAction() {
        val now = System.currentTimeMillis()
        val endTime = prefs.getLong("session_end_time", 0L)
        if (endTime > now) {
            stopSession()
        } else {
            showQuickSessionDialog()
        }
    }

    private fun addOneMinute() {
        val now = System.currentTimeMillis()
        val endTime = prefs.getLong("session_end_time", 0L)
        if (endTime > now) {
            prefs.edit().putLong("session_end_time", endTime + 60_000L).apply()
            updateTimerAndDialUi()
            notifyWidgets()
        } else {
            val current = prefs.getLong("last_duration_minutes", 25L).coerceAtLeast(1L)
            prefs.edit().putLong("last_duration_minutes", current + 1L).apply()
            updateTimerAndDialUi()
        }
    }

    private fun showTaskDialog() {
        val input = EditText(this).apply {
            hint = s("اكتب هدف الجلسة...", "Enter session task...")
            setText(prefs.getString("current_session_goal", ""))
        }
        AlertDialog.Builder(this)
            .setTitle(s("المهمة الحالية", "Current Task"))
            .setView(input)
            .setPositiveButton(s("حفظ", "Save")) { _, _ ->
                val txt = input.text?.toString()?.trim().orEmpty()
                prefs.edit().putString("current_session_goal", txt).apply()
                applyLanguageToHomeUi()
            }
            .setNegativeButton(s("إلغاء", "Cancel"), null)
            .show()
    }

    private fun showQuickSessionDialog() {
        val density = resources.displayMetrics.density
        fun d(value: Int) = (value * density).toInt()
        fun roundedBackground(color: String, stroke: String? = null): GradientDrawable =
            GradientDrawable().apply {
                cornerRadius = d(18).toFloat()
                setColor(Color.parseColor(color))
                if (stroke != null) setStroke(d(1), Color.parseColor(stroke))
            }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(22), d(22), d(22), d(18))
            background = roundedBackground("#17172F", "#554F467E")
        }

        val eyebrow = TextView(this).apply {
            text = s("جلسة جديدة", "NEW SESSION")
            textSize = 11f
            letterSpacing = 0.16f
            setTextColor(Color.parseColor("#B9A6FF"))
            typeface = Typeface.DEFAULT_BOLD
        }
        val title = TextView(this).apply {
            text = s("مدة جلسة التركيز", "Focus duration")
            textSize = 23f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, d(7), 0, d(5))
        }
        val subtitle = TextView(this).apply {
            text = s("اختار المدة اللي تناسب تركيزك", "Choose a duration that works for you")
            textSize = 13f
            setTextColor(Color.parseColor("#A9A8C4"))
        }
        content.addView(eyebrow)
        content.addView(title)
        content.addView(subtitle)

        val presets = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, d(20), 0, d(16))
        }
        val presetValues = listOf(25, 50, 90)
        val presetLabels = listOf(
            s("سريع", "Quick"),
            s("عميق", "Deep"),
            s("ممتد", "Extended")
        )
        presetValues.forEachIndexed { index, minutes ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedBackground(
                    if (index == 1) "#39305F" else "#24223F",
                    if (index == 1) "#A78BFA" else "#514B70"
                )
                setPadding(d(7), d(14), d(7), d(13))
                isClickable = true
                isFocusable = true
                val lp = LinearLayout.LayoutParams(0, d(100), 1f)
                if (index > 0) lp.marginStart = d(8)
                layoutParams = lp
            }
            val value = TextView(this).apply {
                text = minutes.toString()
                textSize = 27f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            }
            val unit = TextView(this).apply {
                text = s("دقيقة", "MIN")
                textSize = 10f
                setTextColor(Color.parseColor("#C7BDF0"))
                setPadding(0, d(1), 0, d(4))
            }
            val label = TextView(this).apply {
                text = presetLabels[index]
                textSize = 11f
                setTextColor(Color.parseColor("#D8D3ED"))
            }
            card.addView(value)
            card.addView(unit)
            card.addView(label)
            card.setOnClickListener { startFocusSession(minutes.toLong()) }
            presets.addView(card)
        }
        content.addView(presets)

        val customLabel = TextView(this).apply {
            text = s("أو حدد مدة بنفسك", "OR SET A CUSTOM DURATION")
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(Color.parseColor("#B9A6FF"))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, d(3), 0, d(9))
        }
        val customInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#77758F"))
            hint = s("المدة بالدقائق (1 - 600)", "Minutes (1 - 600)")
            background = roundedBackground("#22213D", "#62558D")
            setPadding(d(15), d(12), d(15), d(12))
        }
        content.addView(customLabel)
        content.addView(customInput)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(17), 0, 0)
        }
        val cancel = TextView(this).apply {
            text = s("إلغاء", "Cancel")
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C4C1D8"))
            background = roundedBackground("#292740", "#514B70")
            setPadding(d(18), d(13), d(18), d(13))
        }
        val start = TextView(this).apply {
            text = s("ابدأ التركيز  →", "Start focus  →")
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#8B5CF6"), Color.parseColor("#6D5AE6"))
            ).apply { cornerRadius = d(15).toFloat() }
            setPadding(d(20), d(13), d(20), d(13))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = d(9) }
        }
        actions.addView(cancel)
        actions.addView(start)
        content.addView(actions)

        val dialog = AlertDialog.Builder(this)
            .setView(content)
            .create()
        cancel.setOnClickListener { dialog.dismiss() }
        start.setOnClickListener {
            val minutes = customInput.text.toString().trim().toLongOrNull()
            if (minutes == null || minutes !in 1L..600L) {
                customInput.error = s("اكتب مدة من 1 إلى 600 دقيقة", "Enter 1 to 600 minutes")
            } else {
                dialog.dismiss()
                startFocusSession(minutes)
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels - d(36)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun startFocusSession(minutes: Long) {
        if (!hasUsageStatsPermission() || !Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                s("فعّل الأذونات من القائمة الجانبية أولاً", "Enable permissions from the side menu first"),
                Toast.LENGTH_LONG
            ).show()
            openDrawerWithSection("settings")
            return
        }
        if (selectedPackages.isEmpty()) {
            Toast.makeText(
                this,
                s("اختر تطبيقاً من القائمة الجانبية أولاً", "Select at least one app from the side menu"),
                Toast.LENGTH_SHORT
            ).show()
            openDrawerWithSection("apps")
            return
        }

        val now = System.currentTimeMillis()
        val pomodoroEnabled = prefs.getBoolean("pomodoro_enabled", false)
        // The wheel is the source of truth: never silently replace the chosen duration.
        val selectedFocusMinutes = minutes.coerceIn(1L, 600L)
        val focusMs = selectedFocusMinutes * 60L * 1000L
        val breaksDisabled = prefs.getBoolean("pomodoro_disable_breaks", false)
        val breakMinutes = prefs.getInt("pomodoro_short_break_minutes", 5).coerceIn(1, 60).toLong()
        // Keep the focus countdown equal to the selected minutes. A break must not
        // be added to this timer's duration.
        val focusEnd = now + focusMs
        val pomodoroBreakEnd = if (pomodoroEnabled && !breaksDisabled) {
            focusEnd + breakMinutes * 60L * 1000L
        } else 0L

        prefs.edit()
            .putLong("session_start_time", now)
            .putLong("focus_phase_end_time", focusEnd)
            .putLong("pomodoro_break_end_time", pomodoroBreakEnd)
            .putLong("session_end_time", focusEnd)
            .putLong("break_end_time", 0L)
            .putBoolean("session_break_used", false)
            .putBoolean("pomodoro_break_notified", false)
            .putLong("last_duration_minutes", selectedFocusMinutes)
            .putLong("active_session_minutes", selectedFocusMinutes)
            .putBoolean("session_counted_complete", false)
            .putBoolean("two_min_alert_sent", false)
            .apply()

        startBlockerService()
        updateTimerAndDialUi()
        notifyWidgets()
    }

    private fun startBreakMinutes(breakMins: Long) {
        val now = System.currentTimeMillis()
        val endTime = prefs.getLong("session_end_time", 0L)
        if (endTime <= now) return
        if (prefs.getBoolean("session_break_used", false)) return

        prefs.edit()
            .putLong("break_end_time", now + breakMins * 60L * 1000L)
            .putBoolean("session_break_used", true)
            .apply()
        updateTimerAndDialUi()
    }

    private fun stopSession() {
        prefs.edit()
            .putLong("session_end_time", 0L)
            .putLong("focus_phase_end_time", 0L)
            .putLong("pomodoro_break_end_time", 0L)
            .putLong("break_end_time", 0L)
            .putBoolean("session_counted_complete", true)
            .apply()
        updateTimerAndDialUi()
        notifyWidgets()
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
                updateTimerAndDialUi()
            }

            override fun onFinish() = Unit
        }.start()
    }

    private fun updateTimerAndDialUi() {
        val now = System.currentTimeMillis()
        val endTime = prefs.getLong("session_end_time", 0L)
        val startTime = prefs.getLong("session_start_time", now)

        if (endTime > now) {
            val remSec = ((endTime - now) / 1000L).coerceAtLeast(0L)
            val displaySec = if (prefs.getBoolean("timer_count_up", false)) {
                ((now - startTime) / 1000L).coerceAtLeast(0L)
            } else remSec
            val mins = displaySec / 60L
            val secs = displaySec % 60L
            mainTimerText.setTimerValue(mins.toInt(), secs.toInt(), editable = false)

            val totalMs = (endTime - startTime).coerceAtLeast(1L)
            val elapsedFraction = ((now - startTime).toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            radialDialView.progressFraction = elapsedFraction

            btnPrimaryAction.text = s("راحة", "Break")
            btnSecondaryAction.text = s("إيقاف", "Stop")
        } else {
            val defaultMins = prefs.getLong("last_duration_minutes", 25L).coerceAtLeast(1L)
            mainTimerText.setTimerValue(defaultMins.toInt(), 0, editable = true)
            radialDialView.progressFraction = 0f
            btnPrimaryAction.text = s("ابدأ", "Start")
            btnSecondaryAction.text = s("المدة", "Timer")
        }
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
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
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

    private fun showQuotaDialog(item: InstalledAppItem, currentQuotaMins: Int) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            if (currentQuotaMins > 0) setText(currentQuotaMins.toString())
            hint = "0 = ${s("إلغاء الحد", "No limit")}"
        }
        AlertDialog.Builder(this)
            .setTitle(item.appName)
            .setMessage(s("الحد اليومي بالدقائق:", "Daily limit in minutes:"))
            .setView(input)
            .setPositiveButton(s("حفظ", "Save")) { _, _ ->
                val mins = input.text.toString().trim().toIntOrNull() ?: 0
                if (mins >= 0) {
                    QuotaManager.setQuotaMinutes(this, item.packageName, mins)
                    if (mins > 0) startBlockerService()
                    renderDrawerAppsList(currentSearchQuery)
                }
            }
            .setNegativeButton(s("إلغاء", "Cancel"), null)
            .show()
    }
}

/**
 * رسم أيقونة الهلال المزاح مع الخط الكحلي بنفس أسلوب الصورة المرفقة
 */
private fun drawCrescentNightIcon(canvas: Canvas, left: Float, top: Float, width: Float, height: Float) {
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9BA9E0")
        style = Paint.Style.FILL
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#16193B")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = (minOf(width, height) * 0.10f).coerceAtLeast(2f)
    }

    // الهلال الخلفي الأزرق الفاتح
    val moonRect = RectF(
        left + width * 0.22f,
        top + height * 0.14f,
        left + width * 0.94f,
        top + height * 0.92f
    )
    val cutoutRect = RectF(
        left + width * 0.36f,
        top + height * 0.06f,
        left + width * 1.06f,
        top + height * 0.78f
    )
    val moonPath = Path().apply {
        addOval(moonRect, Path.Direction.CW)
    }
    val cutoutPath = Path().apply {
        addOval(cutoutRect, Path.Direction.CW)
    }
    moonPath.op(cutoutPath, Path.Op.DIFFERENCE)
    canvas.drawPath(moonPath, fillPaint)

    // الخط الكحلي الخارجي والداخلي للهلال
    val outerArc = RectF(
        left + width * 0.10f,
        top + height * 0.08f,
        left + width * 0.88f,
        top + height * 0.88f
    )
    canvas.drawArc(outerArc, 38f, 225f, false, strokePaint)

    val innerArc = RectF(
        left + width * 0.28f,
        top + height * 0.22f,
        left + width * 0.90f,
        top + height * 0.80f
    )
    canvas.drawArc(innerArc, 15f, 155f, false, strokePaint)
}

private class CrescentNightIconView(context: Context) : View(context) {
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawCrescentNightIcon(canvas, 0f, 0f, width.toFloat(), height.toFloat())
    }
}

private class CrescentNightDrawable(
    private val wPx: Int,
    private val hPx: Int
) : Drawable() {
    override fun draw(canvas: Canvas) {
        val b = bounds
        drawCrescentNightIcon(
            canvas,
            b.left.toFloat(),
            b.top.toFloat(),
            b.width().toFloat(),
            b.height().toFloat()
        )
    }

    override fun getIntrinsicWidth(): Int = wPx
    override fun getIntrinsicHeight(): Int = hPx
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * خلفية ليلية هادئة مستوحاة من المشهد الجبلي والبحيرة تحت السماء المرصعة بالنجوم
 */
private class MountainNightBackdropView(context: Context) : View(context) {
    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val mountainPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val waterPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val stars = listOf(
        0.12f to 0.14f to 2.2f,
        0.28f to 0.09f to 1.8f,
        0.46f to 0.17f to 2.5f,
        0.67f to 0.11f to 1.7f,
        0.84f to 0.19f to 2.3f,
        0.19f to 0.27f to 1.6f,
        0.55f to 0.24f to 2.0f,
        0.76f to 0.29f to 1.9f,
        0.37f to 0.33f to 1.5f,
        0.91f to 0.25f to 1.8f
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        skyPaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.68f,
            intArrayOf(
                Color.parseColor("#2A2D4A"),
                Color.parseColor("#4B507A"),
                Color.parseColor("#75769E"),
                Color.parseColor("#3B3E5E")
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, skyPaint)

        for (star in stars) {
            val (pos, r) = star
            canvas.drawCircle(w * pos.first, h * pos.second, r, starPaint)
        }

        // قمة جبلية هادئة في المنتصف السفلي
        val horizonY = h * 0.63f
        val peakPath = Path().apply {
            moveTo(0f, horizonY)
            lineTo(w * 0.22f, horizonY - h * 0.05f)
            lineTo(w * 0.50f, horizonY - h * 0.14f)
            lineTo(w * 0.78f, horizonY - h * 0.05f)
            lineTo(w, horizonY)
            close()
        }
        mountainPaint.color = Color.parseColor("#292344")
        canvas.drawPath(peakPath, mountainPaint)

        // بحيرة ليلية منخفضة
        waterPaint.shader = LinearGradient(
            0f, horizonY, 0f, h,
            intArrayOf(
                Color.parseColor("#312B55"),
                Color.parseColor("#1B1936"),
                Color.parseColor("#090A18")
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, horizonY, w, h, waterPaint)
    }
}

/**
 * منتقي مدة رأسي قابل للسحب، مع حركة تمرير وتثبيت ناعمة.
 */
private class WheelTimerPickerView(context: Context) : View(context) {
    var onMinutesChanged: ((Int) -> Unit)? = null
    private var selectedMinutes = 25
    private var seconds = 0
    private var editable = true
    private val rowHeight = 34f * resources.displayMetrics.density
    private var dragOffset = 0f
    private var lastTouchY = 0f
    private var snapAnimator: ValueAnimator? = null
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }

    fun setMinutes(value: Int) {
        selectedMinutes = value.coerceIn(1, 600)
        invalidate()
    }

    fun setTimerValue(minutes: Int, secs: Int, editable: Boolean) {
        selectedMinutes = minutes.coerceIn(0, 600)
        seconds = secs.coerceIn(0, 59)
        this.editable = editable
        isClickable = editable
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val density = resources.displayMetrics.scaledDensity
        val inset = dpLocal(5f)
        val panel = RectF(inset, inset, width - inset, height - inset)
        val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f, panel.top, width.toFloat(), panel.bottom,
                intArrayOf(Color.parseColor("#E91B1A38"), Color.parseColor("#D91A1735"),
                    Color.parseColor("#E9161830")), null, Shader.TileMode.CLAMP
            )
        }
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#557C5CDB")
            style = Paint.Style.STROKE
            strokeWidth = dpLocal(1.4f)
            setShadowLayer(dpLocal(10f), 0f, 0f, Color.parseColor("#887C5CDB"))
        }
        val corner = dpLocal(22f)
        canvas.drawRoundRect(panel, corner, corner, panelPaint)
        canvas.drawRoundRect(panel, corner, corner, glowPaint)
        panelPaint.shader = null
        glowPaint.clearShadowLayer()

        if (!editable) {
            textPaint.color = Color.WHITE
            textPaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textPaint.textSize = 40f * density
            canvas.drawText(String.format(Locale.US, "%02d:%02d", selectedMinutes, seconds),
                cx, cy + textPaint.textSize * 0.34f, textPaint)
            return
        }

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B9A7F5")
            textAlign = Paint.Align.CENTER
            textSize = 9.5f * density
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.12f
        }
        canvas.drawText("FOCUS DURATION", cx, panel.top + dpLocal(21f), labelPaint)

        val selectedRect = RectF(panel.left + dpLocal(13f), cy - dpLocal(27f),
            panel.right - dpLocal(13f), cy + dpLocal(27f))
        val selectedBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#553E2D78")
            style = Paint.Style.FILL
        }
        val selectedStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AA9B7BFF")
            style = Paint.Style.STROKE
            strokeWidth = dpLocal(1f)
        }
        canvas.drawRoundRect(selectedRect, dpLocal(15f), dpLocal(15f), selectedBg)
        canvas.drawRoundRect(selectedRect, dpLocal(15f), dpLocal(15f), selectedStroke)

        for (slot in -1..1) {
            val value = selectedMinutes - slot
            if (value !in 1..600) continue
            val y = cy + slot * rowHeight + dragOffset
            if (slot == 0) {
                textPaint.color = Color.WHITE
                textPaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                textPaint.textSize = 34f * density
            } else {
                textPaint.color = Color.argb(105, 205, 195, 238)
                textPaint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                textPaint.textSize = 19f * density
            }
            canvas.drawText(String.format(Locale.US, "%02d", value),
                cx, y + textPaint.textSize * 0.34f, textPaint)
        }

        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C9BDF5")
            textAlign = Paint.Align.CENTER
            textSize = 10f * density
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        canvas.drawText("MINUTES  •  SWIPE TO ADJUST", cx, panel.bottom - dpLocal(12f), unitPaint)
    }

    private fun dpLocal(value: Float): Float = value * resources.displayMetrics.density

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editable) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                snapAnimator?.cancel()
                lastTouchY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                dragOffset += event.y - lastTouchY
                lastTouchY = event.y
                while (dragOffset <= -rowHeight) {
                    changeMinutes(1)
                    dragOffset += rowHeight
                }
                while (dragOffset >= rowHeight) {
                    changeMinutes(-1)
                    dragOffset -= rowHeight
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val startOffset = dragOffset
                snapAnimator = ValueAnimator.ofFloat(startOffset, 0f).apply {
                    duration = 230L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        dragOffset = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
                performClick()
                return true
            }
        }
        return true
    }

    private fun changeMinutes(delta: Int) {
        val next = (selectedMinutes + delta).coerceIn(1, 600)
        if (next == selectedMinutes) return
        selectedMinutes = next
        onMinutesChanged?.invoke(selectedMinutes)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * عداد دائري بتدريج شرط دقيقة ومؤشر أحمر في الأعلى مثل الصورة
 */
private class RadialTimerDialView(context: Context) : View(context) {
    private var animatedProgress = 0f
    private var progressAnimator: ValueAnimator? = null
    var progressFraction: Float
        get() = animatedProgress
        set(value) {
            val target = value.coerceIn(0f, 1f)
            progressAnimator?.cancel()
            progressAnimator = ValueAnimator.ofFloat(animatedProgress, target).apply {
                duration = 520L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    animatedProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#263044")
        style = Paint.Style.STROKE
        strokeWidth = 13f
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#667C5CDB")
        style = Paint.Style.STROKE
        strokeWidth = 25f
        strokeCap = Paint.Cap.ROUND
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B69CFF")
        style = Paint.Style.STROKE
        strokeWidth = 9f
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 3.2f
        strokeCap = Paint.Cap.ROUND
    }
    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E9DDFF")
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
    }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B69CFF")
        style = Paint.Style.FILL
    }

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) / 2f) - 23f
        if (radius <= 0f) return
        val arcRect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

        canvas.drawCircle(cx, cy, radius, trackPaint)
        if (animatedProgress > 0f) {
            glowPaint.setShadowLayer(18f, 0f, 0f, Color.parseColor("#997C5CDB"))
            canvas.drawArc(arcRect, -90f, 360f * animatedProgress, false, glowPaint)
            glowPaint.clearShadowLayer()
            canvas.drawArc(arcRect, -90f, 360f * animatedProgress, false, progressPaint)
        }

        val ticks = 90
        val innerR = radius - 17f
        val outerR = radius + 1f
        val activeTicks = (ticks * animatedProgress).toInt()
        for (i in 0 until ticks) {
            val angle = (-90.0 + i * 360.0 / ticks) * PI / 180.0
            val x1 = cx + (innerR * cos(angle)).toFloat()
            val y1 = cy + (innerR * sin(angle)).toFloat()
            val x2 = cx + (outerR * cos(angle)).toFloat()
            val y2 = cy + (outerR * sin(angle)).toFloat()
            tickPaint.color = if (i <= activeTicks) Color.parseColor("#E9DDFF")
                else Color.parseColor("#554D4778")
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }

        val pointerAngle = (-90.0 + 360.0 * animatedProgress) * PI / 180.0
        val px = cx + (radius * cos(pointerAngle)).toFloat()
        val py = cy + (radius * sin(pointerAngle)).toFloat()
        canvas.drawLine(cx, cy, px, py, pointerPaint)
        canvas.drawCircle(cx, cy, 5.5f, centerPaint)
    }

    override fun onDetachedFromWindow() {
        progressAnimator?.cancel()
        progressAnimator = null
        super.onDetachedFromWindow()
    }
}
