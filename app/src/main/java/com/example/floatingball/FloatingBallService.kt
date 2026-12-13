package com.example.floatingball

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class FloatingBallService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var container: LinearLayout
    private lateinit var ballButton: Button
    private lateinit var menuLayout: LinearLayout
    private lateinit var params: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private val autoHideRunnable = Runnable {
        ballButton.alpha = 0.45f
    }

    override fun onBind(intent: Intent?): IBinder? = null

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
            x = 40
            y = 300
        }

        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        ballButton = Button(this).apply {
            text = "✨"
            textSize = 18f
        }

        menuLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(0xEE1E293B.toInt())
            setPadding(16, 16, 16, 16)
        }

        // Simple 4-button menu
        menuLayout.addView(makeActionButton("✨ Formal Polish") { polishCurrentBox("formal") })
        menuLayout.addView(makeActionButton("😎 Witty Polish") { polishCurrentBox("witty") })
        menuLayout.addView(makeActionButton("🌐 EN ↔ HI Translate") { polishCurrentBox("translate") })
        menuLayout.addView(makeActionButton("📩 Reply WhatsApp/Email") { replyToLastMessage() })

        container.addView(ballButton)
        container.addView(menuLayout)

        setupDragAndTap()
        windowManager.addView(container, params)
        resetAutoHide()
    }

    private fun makeActionButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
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

        ballButton.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    ballButton.alpha = 1f
                    handler.removeCallbacks(autoHideRunnable)
                    initX = params.x; initY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > 10 || kotlin.math.abs(dy) > 10) moved = true
                    params.x = initX + dx
                    params.y = initY + dy
                    windowManager.updateViewLayout(container, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        menuLayout.visibility = if (menuLayout.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    }
                    resetAutoHide()
                    true
                }
                else -> false
            }
        }
    }

    private fun resetAutoHide() {
        ballButton.alpha = 1f
        handler.removeCallbacks(autoHideRunnable)
        if (menuLayout.visibility == View.GONE) {
            handler.postDelayed(autoHideRunnable, 3000)
        }
    }

    private fun polishCurrentBox(mode: String) {
        val currentText = ScreenReaderService.instance?.getActiveInputText().orEmpty()
        if (currentText.isBlank()) {
            Toast.makeText(this, "Pehle typing box mein kuch likhein!", Toast.LENGTH_SHORT).show()
            return
        }
        val prompt = when (mode) {
            "formal" -> "Rewrite in polite, professional formal English. Return ONLY the text:\n$currentText"
            "witty" -> "Rewrite in clever, witty English. Return ONLY the text:\n$currentText"
            else -> "If English translate to Hindi; if Hindi/Hinglish translate to English. Return ONLY the text:\n$currentText"
        }
        callGeminiAndPaste(prompt)
    }

    private fun replyToLastMessage() {
        val lastMsg = ScreenReaderService.instance?.lastReadMessage.orEmpty()
        if (lastMsg.isBlank()) {
            Toast.makeText(this, "Screen par koi incoming message nahi mila!", Toast.LENGTH_SHORT).show()
            return
        }
        val prompt = "Read this WhatsApp/Email message and write a short polite reply. Return ONLY the reply:\n$lastMsg"
        callGeminiAndPaste(prompt)
    }

    private fun callGeminiAndPaste(prompt: String) {
        val key = getSharedPreferences("prefs", MODE_PRIVATE).getString("gemini_key", "").orEmpty()
        if (key.isBlank()) {
            Toast.makeText(this, "Main app mein Gemini API Key daalein!", Toast.LENGTH_SHORT).show()
            return
        }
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
                val response = conn.inputStream.bufferedReader().readText()
                val replyText = JSONObject(response)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")
                    .getJSONObject(0).getString("text").trim()

                withContext(Dispatchers.Main) {
                    ScreenReaderService.instance?.pasteIntoActiveInput(replyText)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@FloatingBallService, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        windowManager.removeView(container)
    }
}
