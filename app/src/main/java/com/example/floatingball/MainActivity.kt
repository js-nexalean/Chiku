package com.example.floatingball

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Simple, clean UI without complex XML
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 80, 48, 48)
        }

        val apiKeyInput = EditText(this).apply {
            hint = "Paste Gemini API Key (AIza...)"
        }

        val btnOverlay = Button(this).apply {
            text = "1. Allow Floating Ball Permission"
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }

        val btnAccessibility = Button(this).apply {
            text = "2. Allow WhatsApp/Gmail Reader"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val btnStart = Button(this).apply {
            text = "3. Start Floating Ball"
            setOnClickListener {
                val key = apiKeyInput.text.toString().trim()
                getSharedPreferences("prefs", MODE_PRIVATE)
                    .edit().putString("gemini_key", key).apply()

                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Pehle Floating permission allow karein", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                startService(Intent(this@MainActivity, FloatingBallService::class.java))
                Toast.makeText(this@MainActivity, "Floating Ball Started!", Toast.LENGTH_SHORT).show()
            }
        }

        layout.addView(apiKeyInput)
        layout.addView(btnOverlay)
        layout.addView(btnAccessibility)
        layout.addView(btnStart)
        setContentView(layout)
    }
}
