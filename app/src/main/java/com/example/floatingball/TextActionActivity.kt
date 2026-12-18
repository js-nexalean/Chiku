package com.example.floatingball

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Works WITHOUT the Accessibility permission: the user selects text in any app and picks
 * "AI-Writer: ..." from the selection menu (Android's PROCESS_TEXT). In editable boxes the
 * result can replace the selected text directly.
 */
open class TextActionActivity : AppCompatActivity() {

    open val mode: String get() = "translate"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
        val readOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
        if (text.isBlank()) {
            finish()
            return
        }
        val prompt = if (mode == "formal")
            "Rewrite this rough text (any language) into polite, professional formal English. Return ONLY the rewritten text:\n$text"
        else
            Languages.translatePrompt(Languages.native(this), text)

        Toast.makeText(this, "✨ Working...", Toast.LENGTH_SHORT).show()
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { GeminiClient.generate(applicationContext, prompt) }
                deliver(result, readOnly)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(applicationContext, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun replaceSelection(result: String) {
        setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, result))
        finish()
    }

    private fun deliver(result: String, readOnly: Boolean) {
        if (mode == "formal" && !readOnly) {
            replaceSelection(result)
            return
        }
        val b = AlertDialog.Builder(this)
            .setTitle(if (mode == "formal") "Formal English" else "Translation")
            .setMessage(result)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("AI-Writer", result))
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .setOnDismissListener { if (!isFinishing) finish() }
        if (!readOnly) b.setNeutralButton("Replace") { _, _ -> replaceSelection(result) }
        b.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}

class TranslateTextActivity : TextActionActivity() {
    override val mode: String get() = "translate"
}

class FormalTextActivity : TextActionActivity() {
    override val mode: String get() = "formal"
}
