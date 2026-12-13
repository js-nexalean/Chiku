package com.example.floatingball

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class FloatingBallService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var container: LinearLayout
    private lateinit var ballView: TextView
    private lateinit var menuLayout: LinearLayout
    private lateinit var statusLine: TextView
    private lateinit var params: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private val autoHideRunnable = Runnable {
        ballView.alpha = 0.55f
        val screenWidth = resources.displayMetrics.widthPixels
        val sizePx = dp(54)
        params.x = if (params.x + sizePx / 2 < screenWidth / 2) -dp(18) else screenWidth - dp(36)
        try { windowManager.updateViewLayout(container, params) } catch (_: Exception) {}
    }

    private var speechRecognizer: SpeechRecognizer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - dp(70)
            y = dp(220)
        }

        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }

        val ballBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#6366F1"), Color.parseColor("#7C3AED"))
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(2), Color.parseColor("#CCFFFFFF"))
        }

        val size = dp(54)
        ballView = TextView(this).apply {
            text = "✨"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = ballBg
            elevation = dp(8).toFloat()
            layoutParams = LinearLayout.LayoutParams(size, size)
        }

        val menuBg = GradientDrawable().apply {
            setColor(Color.parseColor("#F50F172A"))
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), Color.parseColor("#475569"))
        }

        menuLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = menuBg
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(230), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }

        statusLine = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        menuLayout.addView(statusLine)

        menuLayout.addView(makeMenuButton("🎙️ Mic → Formal EN", "#334155") { startVoiceToFormal() })
        menuLayout.addView(makeMenuButton("✨ Polish: Formal", "#312E81") { polishCurrentBox("formal") })
        menuLayout.addView(makeMenuButton("😎 Polish: Witty", "#78350F") { polishCurrentBox("witty") })
        menuLayout.addView(makeMenuButton("❤️ Polish: Romantic", "#881337") { polishCurrentBox("romantic") })
        menuLayout.addView(makeMenuButton("🌐 EN ↔ HI Translate", "#064E3B") { polishCurrentBox("translate") })
        menuLayout.addView(makeMenuButton("🇮🇳 Polish: HI → HI", "#581C87") { polishCurrentBox("hi_to_hi") })
        menuLayout.addView(makeMenuButton("📩 Reply WhatsApp/Email", "#0E7490") { replyToLastMessage() })

        container.addView(ballView)
        container.addView(menuLayout)

        setupDragAndTap()
        windowManager.addView(container, params)
        resetAutoHide()
    }

    private fun refreshStatusLine() {
        val accOk = ScreenReaderService.instance != null
        val keyOk = getSharedPreferences("prefs", MODE_PRIVATE).getString("gemini_key", "").orEmpty().isNotBlank()
        statusLine.text = "Reader: ${if (accOk) "ON ✓" else "OFF ✗"}  •  AI Key: ${if (keyOk) "OK ✓" else "Missing ✗"}"
        statusLine.setTextColor(if (accOk && keyOk) Color.parseColor("#34D399") else Color.parseColor("#FBBF24"))
    }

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
            ).apply {
                bottomMargin = dp(6)
            }
            setOnClickListener {
                menuLayout.visibility = View.GONE
                onClick()
                resetAutoHide()
            }
        }
    }

    private fun setupDragAndTap() {
        var initX = 0; var initY = 0
        var touchX = 0f; var touchY = 0f
        var moved = false
        val tapSlop = dp(12)

        ballView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    ballView.alpha = 1f
                    handler.removeCallbacks(autoHideRunnable)
                    initX = params.x; initY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > tapSlop || kotlin.math.abs(dy) > tapSlop) {
                        moved = true
                    }
                    if (moved) {
                        params.x = initX + dx
                        params.y = initY + dy
                        windowManager.updateViewLayout(container, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val opening = menuLayout.visibility != View.VISIBLE
                        if (opening) {
                            refreshStatusLine()
                            val screenWidth = resources.displayMetrics.widthPixels
                            if (params.x < dp(12)) params.x = dp(12)
                            if (params.x > screenWidth - dp(240)) params.x = screenWidth - dp(240)
                            windowManager.updateViewLayout(container, params)
                        }
                        menuLayout.visibility = if (opening) View.VISIBLE else View.GONE
                    }
                    resetAutoHide()
                    true
                }
                else -> false
            }
        }
    }

    private fun resetAutoHide() {
        ballView.alpha = 1f
        handler.removeCallbacks(autoHideRunnable)
        if (menuLayout.visibility == View.GONE) {
            handler.postDelayed(autoHideRunnable, 3000)
        }
    }

    private fun startVoiceToFormal() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Voice recognition available nahi hai", Toast.LENGTH_SHORT).show()
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    Toast.makeText(this@FloatingBallService, "🎙️ Boliye...", Toast.LENGTH_SHORT).show()
                }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) {
                        val prompt = "Convert this rough spoken Hindi/Hinglish/English into clear, polite formal English. Return ONLY the text:\n$spoken"
                        callGeminiAndPaste(prompt)
                    }
                }
                override fun onError(error: Int) {
                    Toast.makeText(this@FloatingBallService, "Mic error ($error) — Mic permission check karein", Toast.LENGTH_SHORT).show()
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
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        }
        speechRecognizer?.startListening(intent)
    }

    private fun polishCurrentBox(mode: String) {
        val reader = ScreenReaderService.instance
        if (reader == null) {
            Toast.makeText(this, "Accessibility OFF hai! Settings mein jakar ON karein.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val currentText = reader.getActiveInputText()
        if (currentText.isBlank()) {
            Toast.makeText(this, "Typing box khali hai—pehle kuch type karein!", Toast.LENGTH_SHORT).show()
            return
        }
        val prompt = when (mode) {
            "formal" -> "Rewrite this rough Hindi/Hinglish/English text into polite, professional formal English. Return ONLY the rewritten text:\n$currentText"
            "witty" -> "Rewrite this rough Hindi/Hinglish/English text into clever, witty English. Return ONLY the rewritten text:\n$currentText"
            "romantic" -> "Rewrite this rough Hindi/Hinglish/English text into warm, romantic English. Return ONLY the rewritten text:\n$currentText"
            "hi_to_hi" -> "Polish this rough Hindi/Hinglish text into clean, natural Hindi (Devanagari). Return ONLY the polished Hindi:\n$currentText"
            else -> "If English translate to Hindi (Devanagari); if Hindi/Hinglish translate to natural English. Return ONLY the translation:\n$currentText"
        }
        callGeminiAndPaste(prompt)
    }

    private fun replyToLastMessage() {
        val reader = ScreenReaderService.instance
        if (reader == null) {
            Toast.makeText(this, "Accessibility OFF hai! Settings mein jakar ON karein.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val lastMsg = reader.getLastIncomingMessage()
        if (lastMsg.isBlank()) {
            Toast.makeText(this, "Screen par message nahi mila!", Toast.LENGTH_SHORT).show()
            return
        }
        val prompt = "Read this WhatsApp/Email message and write a short, natural, polite reply. Return ONLY the reply:\n$lastMsg"
        callGeminiAndPaste(prompt)
    }

    private fun callGeminiAndPaste(prompt: String) {
        val key = getSharedPreferences("prefs", MODE_PRIVATE).getString("gemini_key", "").orEmpty()
        if (key.isBlank()) {
            Toast.makeText(this, "App kholkar apni Gemini API Key save karein!", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "✨ AI likh raha hai...", Toast.LENGTH_SHORT).show()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$key")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val body = JSONObject().put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                ))
                conn.outputStream.write(body.toString().toByteArray())

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val response = stream.bufferedReader().readText()
                if (code !in 200..299) {
                    throw Exception("API $code: ${response.take(120)}")
                }

                val replyText = JSONObject(response)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")
                    .getJSONObject(0).getString("text").trim()

                withContext(Dispatchers.Main) {
                    val pasted = ScreenReaderService.instance?.pasteIntoActiveInput(replyText) ?: false
                    if (!pasted) {
                        Toast.makeText(this@FloatingBallService, "Reply copied! Box mein tap karke Paste karein.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@FloatingBallService, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer?.destroy()
        try { windowManager.removeView(container) } catch (_: Exception) {}
    }
}
