package com.princeniithompson.rapcha.core

import android.content.Context

/**
 * Preferred transcription language hint passed to Gemini 3.5 Transcribe (Live & Batch).
 *
 * Official supported English hints include `en-GB` and `en-US` (`en-GH` is not listed in the
 * model's static `language_codes` table). Leaving `languageCodes` empty enables automatic
 * multi-language detection and code-switching across 85+ languages.
 */
enum class DictationLanguageHint(
    val bcp47Code: String,
    val label: String,
    val shortTag: String
) {
    AUTO(bcp47Code = "", label = "Auto", shortTag = "auto"),
    EN_GB(bcp47Code = "en-GB", label = "UK", shortTag = "en-GB"),
    EN_US(bcp47Code = "en-US", label = "US", shortTag = "en-US");

    fun toLanguageCodes(): List<String> =
        if (bcp47Code.isBlank()) emptyList() else listOf(bcp47Code)

    companion object {
        fun fromStored(value: String?): DictationLanguageHint =
            entries.firstOrNull { it.shortTag.equals(value?.trim(), ignoreCase = true) } ?: AUTO
    }
}

object LanguageHintSetting {
    const val PREFS = "voxstream_settings"
    const val KEY = "dictation_language_hint"
    val DEFAULT = DictationLanguageHint.AUTO

    fun getSelected(context: Context): DictationLanguageHint {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY, DEFAULT.shortTag)
        if (!DEFAULT.shortTag.equals(stored?.trim(), ignoreCase = true)) {
            prefs.edit().putString(KEY, DEFAULT.shortTag).apply()
        }
        return DEFAULT
    }

    fun setSelected(context: Context, @Suppress("UNUSED_PARAMETER") hint: DictationLanguageHint) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, DEFAULT.shortTag)
            .apply()
    }
}
