package com.example.floatingball

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini client. The API key is baked into the app at build time (BuildConfig).
 * Restores the original working model fallback order and exposes concise error details
 * for troubleshooting.
 */
object GeminiClient {

    private val MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "gemini-3.5-flash",
        "gemini-flash-latest",
        "gemini-2.5-flash"
    )

    /** Blocking call: run from a background thread. */
    fun generate(context: Context, prompt: String): String {
        val key = BuildConfig.GEMINI_API_KEY.trim()
        if (key.isBlank()) {
            throw IOException("AI key is missing in this build. Check GEMINI_API_KEY secret and rebuild.")
        }

        val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val cached = prefs.getString("model_ok_v4", "").orEmpty()
        val models = (listOf(cached) + MODELS)
            .filter { it.isNotBlank() }
            .distinct()

        var lastError = "No model answered"
        for (model in models) {
            val body = JSONObject().put(
                "contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )
            // Keep latency low on 2.5 models by disabling thinking tokens.
            if (model.contains("2.5")) {
                body.put(
                    "generationConfig",
                    JSONObject().put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                )
            }

            var conn: HttpURLConnection? = null
            try {
                conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("x-goog-api-key", key)
                conn.connectTimeout = 10000
                conn.readTimeout = 25000
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

                if (code in 200..299) {
                    val text = extractText(response)
                    if (text.isNotBlank()) {
                        prefs.edit().putString("model_ok_v4", model).apply()
                        return text
                    }
                    lastError = "$model: empty reply"
                    continue
                }

                val msg = errorMessage(response)
                lastError = "$model ($code): $msg"
                if (code == 400 && msg.contains("API key", ignoreCase = true)) {
                    throw IOException("API key error ($code): $msg")
                }
                if (code == 403 && msg.contains("API key", ignoreCase = true)) {
                    throw IOException("API key rejected ($code): $msg")
                }
            } catch (e: java.net.UnknownHostException) {
                throw IOException("No internet connection.")
            } catch (e: java.net.SocketTimeoutException) {
                lastError = "$model: timed out"
            } finally {
                conn?.disconnect()
            }
        }
        throw IOException(lastError)
    }

    private fun extractText(response: String): String {
        val candidates = JSONObject(response).optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (p.optBoolean("thought", false)) continue
            sb.append(p.optString("text", ""))
        }
        return sb.toString().trim()
    }

    private fun errorMessage(response: String): String = try {
        JSONObject(response).optJSONObject("error")?.optString("message").orEmpty().take(160)
    } catch (_: Exception) {
        response.take(160)
    }
}
