package com.example.floatingball

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini API client. Purana "gemini-2.5-flash" deprecated ho chuka hai, isliye
 * kai models ek ke baad ek try kiye jate hain aur jo chal jaye wahi yaad rakha jata hai.
 */
object GeminiClient {

    private val FALLBACK_MODELS = listOf(
        "gemini-flash-latest",
        "gemini-3.8-flash",
        "gemini-3.5-flash",
        "gemini-3.5-flash-lite",
        "gemini-2.5-flash"
    )

    /** Blocking call - background thread se hi chalayein. */
    fun generate(context: Context, prompt: String): String {
        val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val key = prefs.getString("gemini_key", "").orEmpty().trim()
        if (key.isBlank()) throw IOException("Gemini API Key save nahi hai. App kholkar key daalein.")

        val models = (listOf(
            prefs.getString("gemini_model", "").orEmpty().trim(),
            prefs.getString("gemini_model_ok", "").orEmpty().trim()
        ) + FALLBACK_MODELS).filter { it.isNotBlank() }.distinct()

        val body = JSONObject().put(
            "contents", JSONArray().put(
                JSONObject().put(
                    "parts", JSONArray().put(JSONObject().put("text", prompt))
                )
            )
        ).toString()

        var lastError = "Koi model reply nahi de paya"
        for (model in models) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("x-goog-api-key", key)
                conn.connectTimeout = 15000
                conn.readTimeout = 60000
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

                if (code in 200..299) {
                    val text = extractText(response)
                    if (text.isNotBlank()) {
                        prefs.edit().putString("gemini_model_ok", model).apply()
                        return text
                    }
                    lastError = "$model: khali reply (safety block ho sakta hai)"
                    continue
                }

                val msg = errorMessage(response)
                lastError = "$model ($code): $msg"
                // Key galat hai to dusre models try karne ka fayda nahi
                if (code == 400 && msg.contains("API key", ignoreCase = true)) {
                    throw IOException("API Key galat hai. Nayi key AI Studio se banakar paste karein.")
                }
            } catch (e: java.net.UnknownHostException) {
                throw IOException("Internet nahi chal raha. Net check karein.")
            } catch (e: java.net.SocketTimeoutException) {
                lastError = "$model: timeout"
            } finally {
                conn?.disconnect()
            }
        }
        throw IOException(lastError)
    }

    private fun extractText(response: String): String {
        val root = JSONObject(response)
        val candidates = root.optJSONArray("candidates") ?: return ""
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

    private fun errorMessage(response: String): String {
        return try {
            JSONObject(response).optJSONObject("error")?.optString("message").orEmpty().take(160)
        } catch (_: Exception) {
            response.take(160)
        }
    }
}
