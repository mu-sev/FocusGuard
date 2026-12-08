package com.focusguard.app

import android.content.Context
import android.content.Intent
import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlin.random.Random

class BlockedActivity : AppCompatActivity() {

    private var timer: CountDownTimer? = null
    private lateinit var infoText: TextView
    private var shieldPulse: ValueAnimator? = null

    private val defaultQuotes = listOf(
        "التركيز دلوقتي هو اللي هيوفر عليك ندم بعدين. ارجع لمذاكرتك!",
        "دقيقة التزام واحدة أقوى من ساعة تشتيت. كمل والوقت هيعدي.",
        "هدفك يستاهل إنك تقفل التشتيت لحد ما تخلص اللي عليك.",
        "الانضباط الحقيقي بيظهر لما تكون عايز تفتح ومبتفتحش.",
        "شوية تركيز صافي دلوقتي = راحة بال بليل."
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        vibrateAlert()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                goHome()
            }
        })

        val prefs = getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE)
        val blockedPkg = intent.getStringExtra("blocked_pkg").orEmpty()
        val passedName = intent.getStringExtra("blocked_app_name").orEmpty()
        val resolvedName = passedName.ifEmpty { AppNameResolver.getAppLabel(this, blockedPkg) }

        val sessionGoal = prefs.getString("current_session_goal", "").orEmpty().trim()
        val customQuote = prefs.getString("custom_block_message", "").orEmpty().trim()
        val quote = if (customQuote.isNotEmpty()) customQuote else defaultQuotes.random()
        val streakDays = prefs.getInt("focus_streak_days", 0)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#090A18"))
            setPadding(48, 56, 48, 56)
        }

        val shield = TextView(this).apply {
            text = "✦"
            textSize = 42f
            setTextColor(Color.parseColor("#D8CCFF"))
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#463A78"), Color.parseColor("#211A3D"))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(2, Color.parseColor("#907CDB"))
            }
            elevation = 12f
            layoutParams = LinearLayout.LayoutParams(112, 112).apply { bottomMargin = 8 }
        }
        layout.addView(shield)
        shieldPulse = ValueAnimator.ofFloat(1f, 1.055f).apply {
            duration = 1250L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val scale = it.animatedValue as Float
                shield.scaleX = scale
                shield.scaleY = scale
                shield.alpha = 0.88f + ((scale - 1f) * 2.5f)
            }
            start()
        }

        val title = TextView(this).apply {
            text = "ممنوع الفتح وقت التركيز!"
            textSize = 22f
            setTextColor(Color.parseColor("#B69CFF"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 6)
        }
        layout.addView(title)

        val appNameTv = TextView(this).apply {
            text = resolvedName
            textSize = 18f
            setTextColor(Color.parseColor("#F8FAFC"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = 22f
                setColor(Color.parseColor("#211D39"))
                setStroke(1, Color.parseColor("#554A83"))
            }
            setPadding(30, 14, 30, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10; bottomMargin = 4 }
        }
        layout.addView(appNameTv)

        val pkgLabel = TextView(this).apply {
            text = blockedPkg
            textSize = 11f
            setTextColor(Color.parseColor("#9992B8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 18)
        }
        layout.addView(pkgLabel)

        if (sessionGoal.isNotEmpty()) {
            val goalCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card_active)
                setPadding(24, 18, 24, 18)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 14 }
                layoutParams = lp
            }
            val goalHeader = TextView(this).apply {
                text = "🎯 هدف جلستك الحالية:"
                textSize = 12f
                setTextColor(Color.parseColor("#C4B5FD"))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            goalCard.addView(goalHeader)

            val goalBody = TextView(this).apply {
                text = sessionGoal
                textSize = 16f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(0, 4, 0, 0)
            }
            goalCard.addView(goalBody)
            layout.addView(goalCard)
        }

        val quoteCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(26, 22, 26, 22)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 20 }
            layoutParams = lp
        }

        val quoteTv = TextView(this).apply {
            text = "“$quote”"
            textSize = 14f
            setTextColor(Color.parseColor("#F8FAFC"))
            gravity = Gravity.CENTER
        }
        quoteCard.addView(quoteTv)
        layout.addView(quoteCard)

        infoText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#D7D2EA"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 28)
        }
        layout.addView(infoText)

        if (streakDays > 0) {
            val streakBadge = TextView(this).apply {
                text = "🔥 سلسلة التزامك الحالية: $streakDays يوم متواصل"
                textSize = 12f
                setTextColor(Color.parseColor("#FBBF24"))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 20)
            }
            layout.addView(streakBadge)
        }

        val btnHome = Button(this).apply {
            text = "الرجوع للشاشة الرئيسية"
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(42, 24, 42, 24)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
            layoutParams = lp
            setOnClickListener { goHome() }
        }
        layout.addView(btnHome)

        val btnChallenge = Button(this).apply {
            text = "🧮 تحدي فك الطوارئ (إنهاء الجلسة)"
            setBackgroundResource(R.drawable.bg_chip)
            setTextColor(Color.parseColor("#FBBF24"))
            typeface = Typeface.DEFAULT_BOLD
            textSize = 12f
            setPadding(32, 20, 32, 20)
            setOnClickListener { showMathChallengeDialog() }
        }
        layout.addView(btnChallenge)

        setContentView(layout)
        layout.alpha = 0f
        layout.translationY = 18f
        layout.animate().alpha(1f).translationY(0f).setDuration(420L)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        startCountdown()
    }

    private fun showMathChallengeDialog() {
        val a = Random.nextInt(14, 29)
        val b = Random.nextInt(12, 24)
        val c = Random.nextInt(15, 65)
        val expected = (a * b) + c

        val input = EditText(this).apply {
            hint = "اكتب الناتج هنا..."
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }

        AlertDialog.Builder(this)
            .setTitle("🧮 تحدي فك الطوارئ")
            .setMessage("حل المعادلة التالية بدقة لإلغاء الجلسة الحالية:\n\n($a × $b) + $c = ؟")
            .setView(input)
            .setPositiveButton("تأكيد الإلغاء") { _, _ ->
                val userAnswer = input.text.toString().trim().toIntOrNull()
                if (userAnswer == expected) {
                    getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE).edit()
                        .putLong("session_end_time", 0L)
                        .putLong("focus_phase_end_time", 0L)
                        .putLong("pomodoro_break_end_time", 0L)
                        .putLong("break_end_time", 0L)
                        .putBoolean("session_counted_complete", true)
                        .apply()
                    Toast.makeText(this, "تم حل التحدي وإنهاء الجلسة", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    Toast.makeText(this, "إجابة غير صحيحة! حاول مرة أخرى.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun vibrateAlert() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(95L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createOneShot(95L, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(95L)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun startCountdown() {
        val prefs = getSharedPreferences("FocusGuardPrefs", Context.MODE_PRIVATE)
        val endTime = prefs.getLong("session_end_time", 0L)
        val now = System.currentTimeMillis()
        val violations = prefs.getInt("violations_count", 1)

        if (endTime <= now) {
            val schedStart = prefs.getString("schedule_start", "16:00") ?: "16:00"
            val schedEnd = prefs.getString("schedule_end", "20:00") ?: "20:00"
            infoText.text = "محظور ضمن الجدول التلقائي أو الحد اليومي ($schedStart - $schedEnd)\nمحاولات التشتت: $violations"
            return
        }

        val remainingMs = (endTime - now).coerceAtLeast(1000L)
        timer?.cancel()
        timer = object : CountDownTimer(remainingMs, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val sec = millisUntilFinished / 1000L
                val h = sec / 3600L
                val m = (sec % 3600L) / 60L
                val s = sec % 60L
                val formatted = String.format("%02d:%02d:%02d", h, m, s)
                infoText.text = "الوقت المتبقي: $formatted\nمحاولات التشتت: $violations"
            }

            override fun onFinish() {
                finish()
            }
        }.start()
    }

    override fun onDestroy() {
        timer?.cancel()
        shieldPulse?.cancel()
        shieldPulse = null
        super.onDestroy()
    }

    private fun goHome() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(homeIntent)
        finish()
    }
}
