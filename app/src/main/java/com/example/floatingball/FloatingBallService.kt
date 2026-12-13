package com.example.floatingball

import android.Manifest
import android.animation.ValueAnimator
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot

class FloatingBallService : Service() {

    companion object {
        const val ACTION_STOP = "com.nexalean.chiku.action.STOP"
        private const val CHANNEL_ID = "ai_typing_ball"
        private const val NOTIF_ID = 77

        @Volatile
        var isRunning = false
    }

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var ball: TextView? = null
    private lateinit var ballParams: WindowManager.LayoutParams
    private var menu: LinearLayout? = null
    private var closeBtn: TextView? = null
    private var resultCard: LinearLayout? = null
    private lateinit var closeParams: WindowManager.LayoutParams

    private var xAnim: ValueAnimator? = null
    private var dockLeft = false
    private var isHidden = false
    private var dragging = false
    private var nearClose = false
    private var lastOutsideTime = 0L
    private var speechRecognizer: SpeechRecognizer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------------------------------------------------------- helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun ballSize(): Int = dp(44)

    private fun screenW(): Int =
        if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.width()
        else resources.displayMetrics.widthPixels

    private fun screenH(): Int =
        if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.height()
        else resources.displayMetrics.heightPixels

    private fun toast(msg: String, long: Boolean = false) {
        Toast.makeText(applicationContext, msg, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    private fun micGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun safeUpdate(v: View?, p: WindowManager.LayoutParams) {
        if (v == null) return
        try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
    }

    private val overlayFlags =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        goForeground()
        if (ball == null) {
            if (!Settings.canDrawOverlays(this)) {
                toast("Please allow the floating (overlay) permission", true)
                stopSelf()
                return START_NOT_STICKY
            }
            createBall()
        }
        isRunning = true
        return START_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Chiku AI", NotificationManager.IMPORTANCE_LOW)
        )
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, FloatingBallService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_sparkle)
            .setContentTitle("Chiku AI is running")
            .setContentText("Tap Stop to close the floating ball")
            .setContentIntent(openPi)
            .addAction(0, "Stop", stopPi)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                if (micGranted()) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                ServiceCompat.startForeground(this, NOTIF_ID, notif, type)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (e: Exception) {
            toast("Service start error: ${e.message}", true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        xAnim?.cancel()
        scope.cancel()
        speechRecognizer?.destroy()
        hideClose()
        dismissMenu()
        dismissResult()
        ball?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        ball = null
    }

    // ---------------------------------------------------------------- ball

    private fun createBall() {
        val size = ballSize()
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#6366F1"), Color.parseColor("#7C3AED"))
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(2), Color.parseColor("#CCFFFFFF"))
        }
        val b = TextView(this).apply {
            text = "✨"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = bg
        }
        ballParams = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            overlayFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW() - size
            y = dp(220)
        }
        dockLeft = false
        setupTouch(b)
        try {
            wm.addView(b, ballParams)
            ball = b
        } catch (e: Exception) {
            toast("Could not show the ball: ${e.message}", true)
            stopSelf()
            return
        }
        scheduleHide()
    }

    /** Releasing near a screen edge = just move the ball. Releasing mid-screen over text = translate. */
    private fun isInEdgeZone(centerX: Int): Boolean {
        val edge = screenW() * 0.18f
        return centerX < edge || centerX > screenW() - edge
    }

    private fun visibleX(left: Boolean): Int = if (left) 0 else screenW() - ballSize()

    /** Sirf 25% ball screen ke andar dikhti hai. */
    private fun hiddenX(left: Boolean): Int {
        val size = ballSize()
        return if (left) -(size * 0.75f).toInt() else screenW() - (size * 0.25f).toInt()
    }

    private fun animateX(to: Int) {
        xAnim?.cancel()
        val from = ballParams.x
        if (from == to) return
        xAnim = ValueAnimator.ofInt(from, to).apply {
            duration = 220
            addUpdateListener {
                ballParams.x = it.animatedValue as Int
                safeUpdate(ball, ballParams)
            }
            start()
        }
    }

    private val hideRunnable = Runnable {
        val b = ball ?: return@Runnable
        if (menu != null || dragging) return@Runnable
        dockLeft = ballParams.x + ballSize() / 2 < screenW() / 2
        animateX(hiddenX(dockLeft))
        b.animate().alpha(0.4f).setDuration(250).start()
        isHidden = true
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        if (menu == null && !dragging) handler.postDelayed(hideRunnable, 3000)
    }

    private fun setupTouch(b: TextView) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var wasOpen = false
        val slop = dp(10)

        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(hideRunnable)
                    xAnim?.cancel()
                    b.animate().cancel()
                    b.alpha = 1f
                    if (isHidden) {
                        ballParams.x = visibleX(dockLeft)
                        safeUpdate(b, ballParams)
                        isHidden = false
                    }
                    initX = ballParams.x
                    initY = ballParams.y
                    touchX = e.rawX
                    touchY = e.rawY
                    moved = false
                    wasOpen = menu != null || (SystemClock.uptimeMillis() - lastOutsideTime < 300)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - touchX).toInt()
                    val dy = (e.rawY - touchY).toInt()
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) {
                        moved = true
                        dragging = true
                        dismissMenu()
                    }
                    if (moved) {
                        val size = ballSize()
                        ballParams.x = (initX + dx).coerceIn(0, screenW() - size)
                        ballParams.y = (initY + dy).coerceIn(0, screenH() - size)
                        safeUpdate(b, ballParams)
                        val centerX = ballParams.x + size / 2
                        val centerY = ballParams.y + size / 2
                        if (centerY > screenH() * 0.65f) {
                            showClose()
                            updateNearClose()
                        } else {
                            hideClose()
                        }
                        val inEdge = isInEdgeZone(centerX)
                        b.text = if (!inEdge && !nearClose) "🌐" else "✨"
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        dragging = false
                        val closeIt = nearClose && e.action == MotionEvent.ACTION_UP
                        val cx = ballParams.x + ballSize() / 2
                        val cy = ballParams.y + ballSize() / 2
                        val dropTranslate = !isInEdgeZone(cx) && e.action == MotionEvent.ACTION_UP
                        hideClose()
                        b.text = "✨"
                        if (closeIt) {
                            stopSelf()
                        } else {
                            dockLeft = cx < screenW() / 2
                            animateX(visibleX(dockLeft))
                            scheduleHide()
                            if (dropTranslate) translateAt(cx, cy)
                        }
                    } else if (e.action == MotionEvent.ACTION_UP) {
                        if (wasOpen) dismissMenu() else showMenu()
                        scheduleHide()
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ---------------------------------------------------------------- close (X) button

    private fun showClose() {
        if (closeBtn != null) return
        val size = dp(56)
        val tv = TextView(this).apply {
            text = "✕"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E6334155"))
                setStroke(dp(2), Color.WHITE)
            }
            alpha = 0f
        }
        closeParams = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            overlayFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW() - size) / 2
            y = screenH() - size - dp(64)
        }
        try {
            wm.addView(tv, closeParams)
            closeBtn = tv
            tv.animate().alpha(1f).setDuration(150).start()
        } catch (_: Exception) {}
    }

    private fun hideClose() {
        closeBtn?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        closeBtn = null
        nearClose = false
    }

    private fun updateNearClose() {
        val c = closeBtn ?: return
        val half = ballSize() / 2
        val bx = ballParams.x + half
        val by = ballParams.y + half
        val cx = closeParams.x + closeParams.width / 2
        val cy = closeParams.y + closeParams.height / 2
        val near = hypot((bx - cx).toDouble(), (by - cy).toDouble()) < dp(90)
        if (near != nearClose) {
            nearClose = near
            val s = if (near) 1.3f else 1f
            c.animate().scaleX(s).scaleY(s).setDuration(120).start()
            (c.background as? GradientDrawable)
                ?.setColor(Color.parseColor(if (near) "#EFEF4444" else "#E6334155"))
        }
    }

    // ---------------------------------------------------------------- menu

    private fun makeMenuButton(label: String, hexBg: String, onClick: () -> Unit): TextView {
        val btnBg = GradientDrawable().apply {
            setColor(Color.parseColor(hexBg))
            cornerRadius = dp(10).toFloat()
        }
        return TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(Color.WHITE)
            background = btnBg
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
            setOnClickListener {
                dismissMenu()
                scheduleHide()
                onClick()
            }
        }
    }

    private fun iconButton(symbol: String, color: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = symbol
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(color))
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { onClick() }
        }

    /** Top row: small app name (left), gear + close (right). */
    private fun headerRow(title: String, onTitle: (() -> Unit)?, showGear: Boolean): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (onTitle != null) setOnClickListener { onTitle() }
        })
        if (showGear) {
            row.addView(iconButton("⚙", "#CBD5E1") {
                dismissMenu()
                showMenu(true)
            })
        }
        row.addView(iconButton("✕", "#FCA5A5") { stopSelf() })
        return row
    }

    private fun showMenu(settings: Boolean = false) {
        if (menu != null) return
        val native = Languages.native(this)
        val readerOn = ScreenReaderService.instance != null

        val m = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50F172A"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#475569"))
            }
            setPadding(dp(12), dp(6), dp(8), dp(8))
        }

        if (!settings) {
            m.addView(headerRow("Chiku AI", null, true))
            m.addView(TextView(this).apply {
                textSize = 11f
                text = "Reader: ${if (readerOn) "ON ✓" else "OFF ✗"}  •  Language: $native"
                setTextColor(Color.parseColor(if (readerOn) "#34D399" else "#FBBF24"))
                setPadding(dp(4), 0, dp(4), dp(8))
            })
            m.addView(makeMenuButton("🎙️ Voice → Formal English", "#334155") { startVoiceToFormal() })
            m.addView(makeMenuButton("✨ Formal English", "#312E81") { polishCurrentBox("formal") })
            m.addView(makeMenuButton("😎 Witty English", "#78350F") { polishCurrentBox("witty") })
            m.addView(makeMenuButton("❤️ Romantic English", "#881337") { polishCurrentBox("romantic") })
            if (native.equals("English", ignoreCase = true)) {
                m.addView(makeMenuButton("🌐 Translate to English", "#064E3B") { polishCurrentBox("translate") })
                m.addView(makeMenuButton("✍️ Fix grammar", "#581C87") { polishCurrentBox("native") })
            } else {
                m.addView(makeMenuButton("🌐 Translate ↔ $native", "#064E3B") { polishCurrentBox("translate") })
                m.addView(makeMenuButton("✍️ Polish my $native", "#581C87") { polishCurrentBox("native") })
            }
            m.addView(makeMenuButton("📩 Smart Reply", "#0E7490") { replyToLastMessage() })
            m.addView(TextView(this).apply {
                textSize = 10f
                text = "Tip: drag the ball onto any message and drop it to translate it to $native."
                setTextColor(Color.parseColor("#64748B"))
                setPadding(dp(4), dp(2), dp(4), 0)
            })
        } else {
            m.addView(headerRow("‹  Settings", { dismissMenu(); showMenu(false) }, false))
            m.addView(TextView(this).apply {
                text = "Your native language"
                textSize = 13f
                setTextColor(Color.WHITE)
                setPadding(dp(4), dp(2), dp(4), dp(2))
            })
            m.addView(TextView(this).apply {
                text = "Chiku AI detects any language automatically and translates / replies in yours."
                textSize = 10f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(dp(4), 0, dp(4), dp(8))
            })
            val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for ((name, _) in Languages.list) {
                val selected = name == native
                listLayout.addView(TextView(this).apply {
                    text = (if (selected) "✓  " else "     ") + name
                    textSize = 13f
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor(if (selected) "#4338CA" else "#1E293B"))
                        cornerRadius = dp(8).toFloat()
                    }
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(4) }
                    setOnClickListener {
                        Languages.setNative(this@FloatingBallService, name)
                        toast("Native language: $name")
                        dismissMenu()
                        showMenu(true)
                    }
                })
            }
            m.addView(ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(250)
                )
                addView(listLayout)
            })
        }

        m.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) {
                lastOutsideTime = SystemClock.uptimeMillis()
                dismissMenu()
                scheduleHide()
            }
            false
        }

        val w = dp(240)
        m.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val h = m.measuredHeight
        val sw = screenW()
        val sh = screenH()
        val size = ballSize()
        val margin = dp(8)

        var mx = if (dockLeft) ballParams.x else ballParams.x + size - w
        mx = mx.coerceIn(margin, (sw - w - margin).coerceAtLeast(margin))
        var my = ballParams.y + size + margin
        if (my + h > sh - margin) my = ballParams.y - h - margin
        if (my < margin) my = margin

        val p = WindowManager.LayoutParams(
            w, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            overlayFlags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = mx
            y = my
        }
        try {
            wm.addView(m, p)
            menu = m
            handler.removeCallbacks(hideRunnable)
        } catch (e: Exception) {
            toast("Menu error: ${e.message}", true)
        }
    }

    private fun dismissMenu() {
        menu?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        menu = null
    }

    // ---------------------------------------------------------------- result card (translation)

    private fun showResult(title: String, message: String) {
        dismissResult()
        val sw = screenW()
        val sh = screenH()
        val w = minOf(sw - dp(24), dp(360))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50F172A"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#475569"))
            }
            setPadding(dp(14), dp(6), dp(10), dp(12))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            this.text = title
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(iconButton("✕", "#FCA5A5") { dismissResult() })
        card.addView(head)

        val body = TextView(this).apply {
            this.text = message
            textSize = 15f
            setTextColor(Color.WHITE)
            setLineSpacing(0f, 1.15f)
            setPadding(0, dp(2), dp(4), dp(8))
        }
        body.measure(
            View.MeasureSpec.makeMeasureSpec(w - dp(24), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val maxH = dp(240)
        if (body.measuredHeight > maxH) {
            card.addView(ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH)
                addView(body)
            })
        } else {
            card.addView(body)
        }
        card.addView(TextView(this).apply {
            this.text = "Copy"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#4338CA"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Chiku AI", message))
                toast("Copied")
            }
        })

        card.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) dismissResult()
            false
        }
        card.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val h = card.measuredHeight
        val p = WindowManager.LayoutParams(
            w, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            overlayFlags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (sw - w) / 2
            y = (sh - h - dp(120)).coerceAtLeast(dp(40))
        }
        try {
            wm.addView(card, p)
            resultCard = card
        } catch (e: Exception) {
            toast("Could not show result: ${e.message}", true)
        }
    }

    private fun dismissResult() {
        resultCard?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        resultCard = null
    }

    // ---------------------------------------------------------------- actions

    private fun requireReader(): ScreenReaderService? {
        val r = ScreenReaderService.instance
        if (r == null) {
            toast("Accessibility is OFF. Turn on \"Chiku AI Reader\" in Settings.", true)
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        }
        return r
    }

    private fun startVoiceToFormal() {
        if (!micGranted()) {
            toast("Microphone permission missing. Open the app and tap Start.", true)
            try {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Voice recognition (Google app) is not available on this phone", true)
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { toast("🎙️ Speak now...") }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) {
                        runAi(
                            "Convert this rough spoken text (any language, possibly mixed) into clear, polite, " +
                                "formal English. Return ONLY the text:\n" + spoken
                        ) { pasteResult(it) }
                    } else {
                        toast("Could not hear anything, try again")
                    }
                }
                override fun onError(error: Int) {
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Microphone permission missing. Tap Start again in the app."
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "Did not catch that, please try again"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "Check your internet connection"
                        else -> "Microphone error ($error)"
                    }
                    toast(msg, true)
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Languages.speechTag(Languages.native(this@FloatingBallService)))
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun polishCurrentBox(mode: String) {
        val reader = requireReader() ?: return
        val currentText = reader.getActiveInputText()
        if (currentText.isBlank()) {
            toast("The text box is empty. Type something first.")
            return
        }
        val native = Languages.native(this)
        val prompt = when (mode) {
            "formal" -> "Rewrite this rough text (any language) into polite, professional formal English. Return ONLY the rewritten text:\n"
            "witty" -> "Rewrite this rough text (any language) into clever, witty English. Return ONLY the rewritten text:\n"
            "romantic" -> "Rewrite this rough text (any language) into warm, romantic English. Return ONLY the rewritten text:\n"
            "native" ->
                if (native.equals("English", true))
                    "Fix the grammar and polish this text into clean, natural English. Keep the meaning. Return ONLY the polished text:\n"
                else
                    "Polish this rough text into clean, natural $native (use the normal script of $native). Keep the meaning. Return ONLY the polished text:\n"
            else ->
                if (native.equals("English", true))
                    "Translate this text into natural English. If it is already English, just fix the grammar. Return ONLY the result:\n"
                else
                    "Detect the language of this text. If it is not $native, translate it into natural $native. " +
                        "If it is already $native, translate it into English. Return ONLY the translation:\n"
        }
        runAi(prompt + currentText) { pasteResult(it) }
    }

    private fun replyToLastMessage() {
        val reader = requireReader() ?: return
        val convo = reader.getRecentConversation()
        if (convo.isBlank()) {
            toast("No message found on screen. Open a chat or email first.")
            return
        }
        runAi(
            "Below is text from a chat or email screen. Lines starting with THEM: are from the other person, " +
                "lines starting with ME: are from me. Write a short, natural, polite reply from me to the latest " +
                "THEM message. Reply in the same language and style the other person used. " +
                "Return ONLY the reply text:\n" + convo
        ) { pasteResult(it) }
    }

    /** Ball dropped on a message: detect its language and translate to the user's native language. */
    private fun translateAt(x: Int, y: Int) {
        val reader = requireReader() ?: return
        val text = reader.getTextAt(x, y)
        if (text.isBlank()) {
            toast("No text under the ball. Drop it right on a message.")
            return
        }
        val native = Languages.native(this)
        val prompt = if (native.equals("English", true))
            "Detect the language of the following message and translate it into natural English. " +
                "If it is already English, return it unchanged. Return ONLY the translation, no explanations:\n" + text
        else
            "Detect the language of the following message and translate it into natural $native. " +
                "If it is already in $native, translate it into English instead. " +
                "Return ONLY the translation, no explanations:\n" + text
        runAi(prompt) { showResult("Translation", it) }
    }

    private fun pasteResult(result: String) {
        val reader = ScreenReaderService.instance
        val pasted = reader?.pasteIntoActiveInput(result) ?: false
        if (!pasted) {
            reader?.copyToClipboard(result)
            toast("Copied to clipboard. Tap the box and paste.", true)
        }
    }

    private fun runAi(prompt: String, onResult: (String) -> Unit) {
        toast("✨ Working...")
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { GeminiClient.generate(applicationContext, prompt) }
                onResult(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Error: ${e.message}", true)
            }
        }
    }
}
