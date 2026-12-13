package com.example.floatingball

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var apiKeyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var statusView: TextView
    private lateinit var testResult: TextView

    private val reqPermissions = 101

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(32))
        }

        layout.addView(TextView(this).apply {
            text = "✨ AI Typing Ball"
            textSize = 24f
        })

        statusView = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(12), 0, dp(12))
        }
        layout.addView(statusView)

        apiKeyInput = EditText(this).apply {
            hint = "Gemini API Key (AIza...)"
            setText(prefs.getString("gemini_key", "").orEmpty())
            setSingleLine(true)
        }
        layout.addView(apiKeyInput)

        modelInput = EditText(this).apply {
            hint = "Model (optional, khali chhodein to auto)"
            setText(prefs.getString("gemini_model", "").orEmpty())
            setSingleLine(true)
        }
        layout.addView(modelInput)

        layout.addView(button("Test API Key") { testKey() })
        testResult = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(4), 0, dp(8))
        }
        layout.addView(testResult)

        layout.addView(button("1. Floating Ball Permission") {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        })
        layout.addView(button("2. Accessibility ON karein (AI Typing Ball Reader)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        layout.addView(TextView(this).apply {
            textSize = 12f
            text = "Agar Accessibility me option grey/blocked ho: neeche wale button se App Info kholein, " +
                "upar ⋮ (3 dots) dabakar \"Allow restricted settings\" karein, phir dobara ON karein."
        })
        layout.addView(button("App Info (Allow restricted settings)") {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        })
        layout.addView(button("3. Start Floating Ball") { onStartClicked() })
        layout.addView(button("Stop Floating Ball") {
            startService(Intent(this, FloatingBallService::class.java).setAction(FloatingBallService.ACTION_STOP))
            Toast.makeText(this, "Ball band", Toast.LENGTH_SHORT).show()
            statusView.postDelayed({ refreshStatus() }, 500)
        })

        setContentView(ScrollView(this).apply { addView(layout) })
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setOnClickListener { onClick() }
    }

    private fun saveInputs() {
        getSharedPreferences("prefs", MODE_PRIVATE).edit()
            .putString("gemini_key", apiKeyInput.text.toString().trim())
            .putString("gemini_model", modelInput.text.toString().trim())
            .apply()
    }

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

    private fun refreshStatus() {
        val keyOk = getSharedPreferences("prefs", MODE_PRIVATE).getString("gemini_key", "").orEmpty().isNotBlank()
        fun mark(ok: Boolean) = if (ok) "✓" else "✗"
        statusView.text =
            "${mark(Settings.canDrawOverlays(this))} Floating permission\n" +
                "${mark(accessibilityOn())} Accessibility Reader\n" +
                "${mark(micGranted())} Mic permission\n" +
                "${mark(keyOk)} API Key saved\n" +
                "${mark(FloatingBallService.isRunning)} Ball chal rahi hai"
    }

    private fun testKey() {
        saveInputs()
        testResult.text = "Test ho raha hai..."
        Thread {
            val msg = try {
                "✓ Key kaam kar rahi hai. AI ka jawab: " + GeminiClient.generate(this, "Reply with exactly one word: OK")
            } catch (e: Exception) {
                "✗ " + e.message
            }
            runOnUiThread { testResult.text = msg }
        }.start()
    }

    private fun onStartClicked() {
        saveInputs()
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Pehle step 1: Floating permission allow karein", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val need = mutableListOf<String>()
        if (!micGranted()) need.add(Manifest.permission.RECORD_AUDIO)
        if (!notifGranted()) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, need.toTypedArray(), reqPermissions)
        } else {
            startBall()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqPermissions) startBall()
    }

    private fun startBall() {
        ContextCompat.startForegroundService(this, Intent(this, FloatingBallService::class.java))
        Toast.makeText(this, "Floating Ball Started!", Toast.LENGTH_SHORT).show()
        statusView.postDelayed({ refreshStatus() }, 700)
        if (!accessibilityOn()) {
            Toast.makeText(this, "Polish/Reply ke liye step 2 (Accessibility) ON karna zaroori hai", Toast.LENGTH_LONG).show()
        }
    }
}
