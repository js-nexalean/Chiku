package com.example.floatingball

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 80, 48, 48)
        }

        val savedKey = getSharedPreferences("prefs", MODE_PRIVATE).getString("gemini_key", "").orEmpty()
        val apiKeyInput = EditText(this).apply {
            hint = "Paste Gemini API Key (AIza...)"
            setText(savedKey)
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

        val btnMic = Button(this).apply {
            text = "3. Allow Microphone Permission"
            setOnClickListener {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                } else {
                    Toast.makeText(this@MainActivity, "Mic permission already granted!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val btnStart = Button(this).apply {
            text = "4. Start Floating Ball"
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
        layout.addView(btnMic)
        layout.addView(btnStart)
        setContentView(layout)
    }
}
