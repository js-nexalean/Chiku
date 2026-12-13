package com.example.floatingball

import android.Manifest
import android.animation.ValueAnimator
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
    private fun ballSize(): Int = dp(54)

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
                toast("Floating permission allow karein", true)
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
            NotificationChannel(CHANNEL_ID, "AI Typing Ball", NotificationManager.IMPORTANCE_LOW)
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
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("AI Typing Ball chalu hai")
            .setContentText("Band karne ke liye Stop dabayein")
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
            toast("Foreground start error: ${e.message}", true)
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
            textSize = 22f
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
            toast("Ball nahi bana: ${e.message}", true)
            stopSelf()
            return
        }
        scheduleHide()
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
                        val centerY = ballParams.y + size / 2
                        if (centerY > screenH() * 0.65f) {
                            showClose()
                            updateNearClose()
                        } else {
                            hideClose()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        dragging = false
                        val closeIt = nearClose && e.action == MotionEvent.ACTION_UP
                        hideClose()
                        if (closeIt) {
                            stopSelf()
                        } else {
                            dockLeft = ballParams.x + ballSize() / 2 < screenW() / 2
                            animateX(visibleX(dockLeft))
                            scheduleHide()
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
        val size = dp(64)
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

    private fun showMenu() {
        if (menu != null) return
        val readerOn = ScreenReaderService.instance != null
        val keyOk = getSharedPreferences("prefs", MODE_PRIVATE)
            .getString("gemini_key", "").orEmpty().isNotBlank()

        val m = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50F172A"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#475569"))
            }
            setPadding(dp(12), dp(12), dp(12), dp(6))
        }
        m.addView(TextView(this).apply {
            textSize = 11f
            text = "Reader: ${if (readerOn) "ON ✓" else "OFF ✗"}  •  AI Key: ${if (keyOk) "OK ✓" else "Missing ✗"}"
            setTextColor(Color.parseColor(if (readerOn && keyOk) "#34D399" else "#FBBF24"))
            setPadding(dp(4), 0, dp(4), dp(8))
        })
        m.addView(makeMenuButton("🎙️ Mic → Formal EN", "#334155") { startVoiceToFormal() })
        m.addView(makeMenuButton("✨ Polish: Formal", "#312E81") { polishCurrentBox("formal") })
        m.addView(makeMenuButton("😎 Polish: Witty", "#78350F") { polishCurrentBox("witty") })
        m.addView(makeMenuButton("❤️ Polish: Romantic", "#881337") { polishCurrentBox("romantic") })
        m.addView(makeMenuButton("🌐 EN ↔ HI Translate", "#064E3B") { polishCurrentBox("translate") })
        m.addView(makeMenuButton("🇮🇳 Polish: HI → HI", "#581C87") { polishCurrentBox("hi_to_hi") })
        m.addView(makeMenuButton("📩 Reply WhatsApp/Email", "#0E7490") { replyToLastMessage() })
        m.addView(makeMenuButton("✕ Ball band karein", "#7F1D1D") { stopSelf() })

        m.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) {
                lastOutsideTime = SystemClock.uptimeMillis()
                dismissMenu()
                scheduleHide()
            }
            false
        }

        val w = dp(230)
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

    // ---------------------------------------------------------------- actions

    private fun requireReader(): ScreenReaderService? {
        val r = ScreenReaderService.instance
        if (r == null) {
            toast("Accessibility OFF hai! Settings me 'AI Typing Ball Reader' ON karein.", true)
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        }
        return r
    }

    private fun startVoiceToFormal() {
        if (!micGranted()) {
            toast("Mic permission nahi hai. App kholkar Start dabayein.", true)
            try {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Is phone par voice recognition (Google app) available nahi hai", true)
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { toast("🎙️ Boliye...") }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) {
                        runAi(
                            "Convert this rough spoken Hindi/Hinglish/English into clear, polite formal English. " +
                                "Return ONLY the text:\n" + spoken
                        )
                    } else {
                        toast("Kuch sunai nahi diya, dobara try karein")
                    }
                }
                override fun onError(error: Int) {
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Mic permission nahi mili. App me Start dobara dabayein."
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "Awaaz nahi suni, dobara bolein"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "Internet check karein"
                        else -> "Mic error ($error)"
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
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun polishCurrentBox(mode: String) {
        val reader = requireReader() ?: return
        val currentText = reader.getActiveInputText()
        if (currentText.isBlank()) {
            toast("Typing box khali hai. Pehle kuch type karein!")
            return
        }
        val prompt = when (mode) {
            "formal" -> "Rewrite this rough Hindi/Hinglish/English text into polite, professional formal English. Return ONLY the rewritten text:\n"
            "witty" -> "Rewrite this rough Hindi/Hinglish/English text into clever, witty English. Return ONLY the rewritten text:\n"
            "romantic" -> "Rewrite this rough Hindi/Hinglish/English text into warm, romantic English. Return ONLY the rewritten text:\n"
            "hi_to_hi" -> "Polish this rough Hindi/Hinglish text into clean, natural Hindi (Devanagari). Return ONLY the polished Hindi:\n"
            else -> "If the text is English translate it to Hindi (Devanagari); if Hindi/Hinglish translate it to natural English. Return ONLY the translation:\n"
        }
        runAi(prompt + currentText)
    }

    private fun replyToLastMessage() {
        val reader = requireReader() ?: return
        val convo = reader.getRecentConversation()
        if (convo.isBlank()) {
            toast("Screen par message nahi mila! Chat kholkar try karein.")
            return
        }
        runAi(
            "Below is text from a chat or email screen. Lines starting with THEM: are from the other person, " +
                "lines starting with ME: are from me. Write a short, natural, polite reply from me to the latest " +
                "THEM message. Reply in the same language and style the other person used (Hindi/Hinglish/English). " +
                "Return ONLY the reply text:\n" + convo
        )
    }

    private fun runAi(prompt: String) {
        toast("✨ AI likh raha hai...")
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { GeminiClient.generate(applicationContext, prompt) }
                val reader = ScreenReaderService.instance
                val pasted = reader?.pasteIntoActiveInput(result) ?: false
                if (!pasted) {
                    reader?.copyToClipboard(result)
                    toast("Text copy ho gaya. Box me tap karke Paste karein.", true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Error: ${e.message}", true)
            }
        }
    }
}
