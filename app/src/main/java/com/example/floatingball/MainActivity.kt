package com.example.floatingball

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {

    // ---- palette
    private val cBg = Color.parseColor("#0B1020")
    private val cCard = Color.parseColor("#141B2E")
    private val cLine = Color.parseColor("#232C45")
    private val cText = Color.parseColor("#F1F5F9")
    private val cSub = Color.parseColor("#94A3B8")
    private val cOk = Color.parseColor("#34D399")
    private val cWarn = Color.parseColor("#FBBF24")
    private val cAccent1 = Color.parseColor("#6366F1")
    private val cAccent2 = Color.parseColor("#8B5CF6")

    private enum class Step { OVERLAY, RUNTIME, ACCESS }

    private val reqPermissions = 101
    private val handler = Handler(Looper.getMainLooper())
    private val wizardRun = Runnable { continueWizard() }
    private lateinit var dynamic: LinearLayout

    private var wizard = false
    private var lastStep: Step? = null
    private var askedRuntime = false
    private var askingRuntime = false

    private val prefs by lazy { getSharedPreferences("prefs", MODE_PRIVATE) }

    // ---------------------------------------------------------------- small UI helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun bg(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun ripple(v: View, radius: Int) {
        v.foreground = RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#33FFFFFF")), null,
            GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(radius).toFloat() }
        )
        v.isClickable = true
    }

    private fun pill(text: String, fg: Int, bgColor: Int) = label(text, 10f, fg, true).apply {
        background = bg(bgColor, 20)
        setPadding(dp(10), dp(4), dp(10), dp(4))
    }

    private fun primaryButton(text: String, onClick: () -> Unit) = label(text, 16f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(cAccent1, cAccent2)
        ).apply { cornerRadius = dp(16).toFloat() }
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = lp(14)
        ripple(this, 16)
        setOnClickListener { onClick() }
    }

    private fun ghostButton(text: String, onClick: () -> Unit) = label(text, 15f, cText, true).apply {
        gravity = Gravity.CENTER
        background = bg(Color.TRANSPARENT, 16, cSub)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = lp(14)
        ripple(this, 16)
        setOnClickListener { onClick() }
    }

    private fun link(text: String, onClick: () -> Unit) = label(text, 12f, Color.parseColor("#A5B4FC")).apply {
        setPadding(0, dp(8), dp(16), 0)
        setOnClickListener { onClick() }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = cBg
        window.navigationBarColor = cBg
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(32))
        }

        // Hero
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#4F46E5"), Color.parseColor("#7C3AED"), Color.parseColor("#C026D3"))
            ).apply { cornerRadius = dp(28).toFloat() }
            setPadding(dp(22), dp(24), dp(22), dp(24))
        }
        hero.addView(label("✨", 26f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = bg(Color.parseColor("#33FFFFFF"), 18)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
        })
        hero.addView(label("AI-Writer", 30f, Color.WHITE, true).apply { setPadding(0, dp(14), 0, 0) })
        hero.addView(label(
            "Translate, polish, reply & compose\nin any app from one floating orb.",
            14f, Color.parseColor("#E0E7FF")
        ).apply { setPadding(0, dp(4), 0, 0); setLineSpacing(0f, 1.15f) })
        root.addView(hero)

        dynamic = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(dynamic)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(cBg)
            isVerticalScrollBarEnabled = false
            addView(root)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            root.setPadding(
                dp(18) + bars.left,
                dp(20) + bars.top,
                dp(18) + bars.right,
                dp(28) + bars.bottom
            )
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        render()
        if (wizard && !askingRuntime) scheduleWizard()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
    }

    // ---------------------------------------------------------------- permission state

    private fun overlayOn() = Settings.canDrawOverlays(this)

    private fun micGranted() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun notifGranted() =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun accessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        return enabled.split(':').any { it.contains(packageName) && it.contains("ScreenReaderService") }
    }

    private fun accessSkipped() = prefs.getBoolean("skip_access", false)

    private fun nextStep(): Step? = when {
        !overlayOn() -> Step.OVERLAY
        !askedRuntime && (!micGranted() || !notifGranted()) -> Step.RUNTIME
        !accessibilityOn() && !accessSkipped() -> Step.ACCESS
        else -> null
    }

    // ---------------------------------------------------------------- guided setup (one permission after another)

    private fun scheduleWizard(delay: Long = 300) {
        handler.removeCallbacks(wizardRun)
        handler.postDelayed(wizardRun, delay)
    }

    private fun continueWizard() {
        if (!wizard) return
        val step = nextStep()
        if (step == null) {
            wizard = false
            lastStep = null
            finishSetup()
            return
        }
        if (step == lastStep) {
            // User came back without completing this step: stop instead of nagging in a loop.
            wizard = false
            lastStep = null
            render()
            Toast.makeText(this, "Setup paused. Tap \"Continue setup\" when ready.", Toast.LENGTH_LONG).show()
            return
        }
        lastStep = step
        when (step) {
            Step.OVERLAY -> {
                Toast.makeText(this, "Turn ON \"AI-Writer\", then press back", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            Step.RUNTIME -> {
                askedRuntime = true
                val need = mutableListOf<String>()
                if (!micGranted()) need.add(Manifest.permission.RECORD_AUDIO)
                if (!notifGranted()) need.add(Manifest.permission.POST_NOTIFICATIONS)
                askingRuntime = true
                ActivityCompat.requestPermissions(this, need.toTypedArray(), reqPermissions)
            }
            Step.ACCESS -> askAccessibility()
        }
    }

    /** Short, honest explanation before sending the user to the (sensitive) Accessibility screen. */
    private fun askAccessibility(fromWizard: Boolean = true) {
        AlertDialog.Builder(this)
            .setTitle("Accessibility permission (optional)")
            .setMessage(
                "AI-Writer uses Android's Accessibility service only when you trigger a feature, to:\n\n" +
                    "• read the message you drop the ball on\n" +
                    "• read the text box you are typing in\n" +
                    "• read the last chat messages for Smart Reply\n" +
                    "• look at the colour behind a message (a momentary screenshot, never saved or sent) so the translation blends in\n\n" +
                    "Text is sent to the AI only when you use a feature. Nothing is stored.\n\n" +
                    "Without it, you can still select text in any app and choose AI-Writer in the menu."
            )
            .setCancelable(false)
            .setPositiveButton("Open settings") { _, _ ->
                Toast.makeText(this, "Find \"AI-Writer Reader\" and turn it ON", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNegativeButton(if (fromWizard) "Skip" else "Not now") { _, _ ->
                if (fromWizard) {
                    prefs.edit().putBoolean("skip_access", true).apply()
                    scheduleWizard()
                }
            }
            .show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqPermissions) {
            askingRuntime = false
            render()
            if (wizard) scheduleWizard()
        }
    }

    private fun finishSetup() {
        render()
        if (overlayOn()) startBall()
    }

    private fun startBall() {
        ContextCompat.startForegroundService(this, Intent(this, FloatingBallService::class.java))
        Toast.makeText(this, "AI-Writer is ready ✨", Toast.LENGTH_SHORT).show()
        handler.postDelayed({ render() }, 700)
    }

    private fun stopBall() {
        startService(Intent(this, FloatingBallService::class.java).setAction(FloatingBallService.ACTION_STOP))
        handler.postDelayed({ render() }, 500)
    }

    // ---------------------------------------------------------------- screen

    private fun render() {
        dynamic.removeAllViews()

        // --- setup / start card
        val total = if (Build.VERSION.SDK_INT >= 33) 4 else 3
        val ready = listOf(
            overlayOn(), accessibilityOn(), micGranted(), Build.VERSION.SDK_INT < 33 || notifGranted()
        ).count { it }
        val running = FloatingBallService.isRunning
        val next = nextStep()

        val setup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(cCard, 20, cLine)
            setPadding(dp(18), dp(16), dp(18), dp(18))
            layoutParams = lp(16)
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(
            when {
                running -> "AI-Writer is running"
                overlayOn() -> "Ready to start"
                else -> "Let's set things up"
            }, 18f, cText, true
        ).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        head.addView(pill(
            if (running) "● LIVE" else "$ready / $total ON",
            if (running) cOk else cSub,
            if (running) Color.parseColor("#2634D399") else Color.parseColor("#26FFFFFF")
        ))
        setup.addView(head)
        setup.addView(label(
            if (overlayOn()) "Only \"Floating ball\" is required. Everything else is optional."
            else "One tap and AI-Writer walks you through each permission, step by step.",
            13f, cSub
        ).apply { setPadding(0, dp(6), 0, 0) })

        when {
            next != null -> setup.addView(primaryButton(if (overlayOn()) "Continue setup" else "Set up AI-Writer") {
                wizard = true
                lastStep = null
                askedRuntime = false
                scheduleWizard(0)
            })
            !running -> setup.addView(primaryButton("Start AI-Writer") { startBall() })
            else -> setup.addView(ghostButton("Stop AI-Writer") { stopBall() })
        }
        if (next != null && overlayOn() && !running) {
            setup.addView(ghostButton("Start without finishing setup") { startBall() })
        }
        dynamic.addView(setup)

        // --- permissions
        dynamic.addView(label("PERMISSIONS", 11f, cSub, true).apply { setPadding(dp(4), dp(22), 0, 0) })

        dynamic.addView(permRow(
            "🫧", "Floating ball",
            "Lets the ball float above other apps.",
            overlayOn(), optional = false
        ) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })

        val accessExtra = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (!accessibilityOn()) {
            accessExtra.addView(link("Option greyed out?") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                Toast.makeText(this, "Tap ⋮ (top right) → Allow restricted settings", Toast.LENGTH_LONG).show()
            })
            if (!accessSkipped()) {
                accessExtra.addView(link("Skip for now") {
                    prefs.edit().putBoolean("skip_access", true).apply()
                    render()
                })
            }
        }
        dynamic.addView(permRow(
            "👁️", "Screen reader",
            "Reads the message under the ball, your text box and chats. Without it: select text → AI-Writer.",
            accessibilityOn(), optional = true, extra = accessExtra
        ) {
            if (accessibilityOn()) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                askAccessibility(fromWizard = false)
            }
        })

        dynamic.addView(permRow(
            "🎙️", "Microphone",
            "For \"Voice → Formal English\".",
            micGranted(), optional = true
        ) {
            if (micGranted()) openAppInfo()
            else ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 202)
        })

        if (Build.VERSION.SDK_INT >= 33) {
            dynamic.addView(permRow(
                "🔔", "Notifications",
                "Shows the small \"running\" notice with a Stop button.",
                notifGranted(), optional = true
            ) {
                if (notifGranted()) openAppInfo()
                else ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 203)
            })
        }

        // --- language
        dynamic.addView(label("TRANSLATE INTO", 11f, cSub, true).apply { setPadding(dp(4), dp(22), 0, 0) })
        val langRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = bg(cCard, 16, cLine)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = lp(10)
            ripple(this, 16)
            setOnClickListener { pickLanguage() }
        }
        langRow.addView(label("🌐", 20f, cText).apply { setPadding(0, 0, dp(12), 0) })
        langRow.addView(label(Languages.native(this), 16f, cText, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        langRow.addView(label("Change  ›", 13f, Color.parseColor("#A5B4FC")))
        dynamic.addView(langRow)

        // --- how it works
        dynamic.addView(label("HOW IT WORKS", 11f, cSub, true).apply { setPadding(dp(4), dp(22), 0, 0) })
        dynamic.addView(tip("👆", "Drop the ball on a message", "The translation replaces the text right on that message. Tap it to see the original, hold to copy."))
        dynamic.addView(tip("✍️", "Compose", "Type 2-3 rough lines or speak. Get a formal WhatsApp message or email with bullets, bold and italics."))
        dynamic.addView(tip("✨", "Tap the ball", "Polish your text, speak to type, or get a Smart Reply."))
        dynamic.addView(tip("✂️", "No screen reader? Select text", "Select text in any app, tap ⋮ or More, then choose AI-Writer."))

        // --- legal & support footer
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(26), dp(8), dp(8))
        }
        val linksRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        linksRow.addView(link("Privacy Policy") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://jsappstudio.vercel.app/ai-writer-privacy.html")))
            } catch (_: Exception) {
                Toast.makeText(this, "Visit: https://jsappstudio.vercel.app/ai-writer-privacy.html", Toast.LENGTH_LONG).show()
            }
        }.apply { setPadding(dp(12), dp(6), dp(12), dp(6)) })
        linksRow.addView(label("•", 12f, cSub))
        linksRow.addView(link("Support") {
            try {
                startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:jsconsultanttt@gmail.com")))
            } catch (_: Exception) {
                Toast.makeText(this, "Email: jsconsultanttt@gmail.com", Toast.LENGTH_LONG).show()
            }
        }.apply { setPadding(dp(12), dp(6), dp(12), dp(6)) })
        footer.addView(linksRow)
        footer.addView(label("AI-Writer v3.4 • JS App Studio", 11f, cSub).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
        dynamic.addView(footer)
    }

    private fun permRow(
        emoji: String, title: String, sub: String, on: Boolean, optional: Boolean,
        extra: View? = null, onClick: () -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(cCard, 16, cLine)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = lp(10)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(label(emoji, 22f, cText).apply { setPadding(0, 0, dp(12), 0) })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(label(title, 15f, cText, true))
        col.addView(label(sub, 12f, cSub).apply { setPadding(0, dp(2), dp(8), 0) })
        top.addView(col)
        top.addView(
            if (on) pill("ON", cOk, Color.parseColor("#2634D399"))
            else pill(if (optional) "OPTIONAL" else "REQUIRED", cWarn, Color.parseColor("#26FBBF24"))
        )
        box.addView(top)
        extra?.let { box.addView(it) }
        ripple(box, 16)
        box.setOnClickListener { onClick() }
        return box
    }

    private fun tip(emoji: String, title: String, body: String): View {
        val row = LinearLayout(this).apply {
            setPadding(dp(4), dp(14), dp(4), 0)
        }
        row.addView(label(emoji, 20f, cText).apply {
            gravity = Gravity.CENTER
            background = bg(Color.parseColor("#1E2640"), 12)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) }
        })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(title, 14f, cText, true))
        col.addView(label(body, 12f, cSub).apply { setPadding(0, dp(2), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun pickLanguage() {
        val names = Languages.list.map { it.first }.toTypedArray()
        val cur = names.indexOf(Languages.native(this)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Translate messages into")
            .setSingleChoiceItems(names, cur) { d, which ->
                Languages.setNative(this, names[which])
                d.dismiss()
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }
}
