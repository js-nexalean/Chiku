package com.example.floatingball

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusView: TextView
    private val reqPermissions = 101

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(32))
        }

        layout.addView(TextView(this).apply {
            text = "✨ Chiku AI"
            textSize = 26f
        })
        layout.addView(TextView(this).apply {
            text = "Your AI typing assistant. Polish text, translate any message and write replies, right from a floating ball."
            textSize = 13f
            setPadding(0, dp(4), 0, dp(8))
        })

        statusView = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(8), 0, dp(12))
        }
        layout.addView(statusView)

        layout.addView(TextView(this).apply {
            text = "Your native language"
            textSize = 13f
        })
        val names = Languages.list.map { it.first }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, names)
            setSelection(names.indexOf(Languages.native(this@MainActivity)).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    Languages.setNative(this@MainActivity, names[pos])
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        layout.addView(spinner)
        layout.addView(TextView(this).apply {
            text = "Messages you drop the ball on are translated into this language. Replies and polish adapt automatically."
            textSize = 11f
            setPadding(0, dp(2), 0, dp(12))
        })

        layout.addView(button("1. Allow floating ball (overlay)") {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        })
        layout.addView(button("2. Turn on \"Chiku AI Reader\" (Accessibility)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        layout.addView(TextView(this).apply {
            textSize = 11f
            text = "If the option is greyed out: open App info below, tap ⋮ (top right) → \"Allow restricted settings\", then try again."
        })
        layout.addView(button("App info (Allow restricted settings)") {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        })
        layout.addView(button("3. Start floating ball") { onStartClicked() })
        layout.addView(button("Stop floating ball") {
            startService(Intent(this, FloatingBallService::class.java).setAction(FloatingBallService.ACTION_STOP))
            statusView.postDelayed({ refreshStatus() }, 500)
        })

        layout.addView(TextView(this).apply {
            text = "How to use\n" +
                "• Tap the ball: Polish, Translate, Voice and Smart Reply.\n" +
                "• Drag the ball onto any message or email and drop it: instant translation.\n" +
                "• Drag the ball to the bottom and drop it on ✕ to close."
            textSize = 12f
            setPadding(0, dp(16), 0, 0)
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
        fun mark(ok: Boolean) = if (ok) "✓" else "✗"
        statusView.text =
            "${mark(Settings.canDrawOverlays(this))} Overlay permission\n" +
                "${mark(accessibilityOn())} Accessibility reader\n" +
                "${mark(micGranted())} Microphone permission\n" +
                "${mark(FloatingBallService.isRunning)} Floating ball running"
    }

    private fun onStartClicked() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Step 1 first: allow the floating ball permission", Toast.LENGTH_LONG).show()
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
        Toast.makeText(this, "Floating ball started!", Toast.LENGTH_SHORT).show()
        statusView.postDelayed({ refreshStatus() }, 700)
        if (!accessibilityOn()) {
            Toast.makeText(this, "Step 2 (Accessibility) is required for polish, reply and translate", Toast.LENGTH_LONG).show()
        }
    }
}
