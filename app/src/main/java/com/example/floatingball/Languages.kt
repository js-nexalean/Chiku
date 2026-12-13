package com.example.floatingball

import android.content.Context
import java.util.Locale

/** Supported native languages: display name (English) to speech-recognition locale tag. */
object Languages {

    val list: List<Pair<String, String>> = listOf(
        "English" to "en-US",
        "Hindi" to "hi-IN",
        "Spanish" to "es-ES",
        "French" to "fr-FR",
        "German" to "de-DE",
        "Portuguese" to "pt-BR",
        "Italian" to "it-IT",
        "Russian" to "ru-RU",
        "Arabic" to "ar-SA",
        "Urdu" to "ur-PK",
        "Bengali" to "bn-IN",
        "Punjabi" to "pa-IN",
        "Gujarati" to "gu-IN",
        "Marathi" to "mr-IN",
        "Tamil" to "ta-IN",
        "Telugu" to "te-IN",
        "Kannada" to "kn-IN",
        "Malayalam" to "ml-IN",
        "Nepali" to "ne-NP",
        "Indonesian" to "id-ID",
        "Vietnamese" to "vi-VN",
        "Thai" to "th-TH",
        "Turkish" to "tr-TR",
        "Japanese" to "ja-JP",
        "Korean" to "ko-KR",
        "Chinese" to "zh-CN",
        "Swahili" to "sw-KE"
    )

    private fun deviceDefault(): String {
        val name = Locale.getDefault().getDisplayLanguage(Locale.ENGLISH)
        return list.firstOrNull { it.first.equals(name, ignoreCase = true) }?.first ?: "English"
    }

    fun native(ctx: Context): String =
        ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
            .getString("native_lang", null) ?: deviceDefault()

    fun setNative(ctx: Context, name: String) {
        ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
            .edit().putString("native_lang", name).apply()
    }

    fun speechTag(name: String): String =
        list.firstOrNull { it.first == name }?.second ?: "en-US"

    fun translatePrompt(native: String, text: String): String =
        if (native.equals("English", true))
            "Detect the language of the following message and translate it into natural English. " +
                "If it is already English, return it unchanged. Return ONLY the translation, no explanations:\n" + text
        else
            "Detect the language of the following message and translate it into natural $native. " +
                "If it is already in $native, translate it into English instead. " +
                "Return ONLY the translation, no explanations:\n" + text
}
