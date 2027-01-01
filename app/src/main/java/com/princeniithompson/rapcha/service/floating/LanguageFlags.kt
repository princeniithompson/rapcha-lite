package com.princeniithompson.rapcha.service.floating

import java.util.Locale

/**
 * The flag for a language in the Translate tray, and the voice for Listen. The user types the name of his
 * own languages by hand, so the name is all there is. An unknown name has no flag: then the tile shows its
 * first letter.
 */
internal object LanguageFlags {
    private class Known(val country: String, val language: String)

    private val known: Map<String, Known> = buildMap {
        fun add(country: String, language: String, vararg names: String) {
            for (name in names) put(name, Known(country, language))
        }
        add("GB", "en-GB", "english", "british english", "uk english")
        add("US", "en-US", "american english", "us english", "english us", "english (us)")
        add("ES", "es-ES", "spanish", "español", "castilian")
        add("MX", "es-MX", "mexican spanish", "latin american spanish", "spanish (latin america)")
        add("FR", "fr-FR", "french", "français")
        add("DE", "de-DE", "german", "deutsch")
        add("IT", "it-IT", "italian", "italiano")
        add("PT", "pt-PT", "portuguese", "português", "european portuguese")
        add("BR", "pt-BR", "brazilian portuguese", "portuguese (brazil)", "brazilian")
        add("NL", "nl-NL", "dutch", "nederlands")
        add("BE", "nl-BE", "flemish")
        add("PL", "pl-PL", "polish", "polski")
        add("CZ", "cs-CZ", "czech")
        add("SK", "sk-SK", "slovak")
        add("HU", "hu-HU", "hungarian")
        add("RO", "ro-RO", "romanian")
        add("BG", "bg-BG", "bulgarian")
        add("GR", "el-GR", "greek")
        add("TR", "tr-TR", "turkish", "türkçe")
        add("RU", "ru-RU", "russian")
        add("UA", "uk-UA", "ukrainian")
        add("RS", "sr-RS", "serbian")
        add("HR", "hr-HR", "croatian")
        add("SI", "sl-SI", "slovenian", "slovene")
        add("AL", "sq-AL", "albanian")
        add("SE", "sv-SE", "swedish")
        add("NO", "nb-NO", "norwegian")
        add("DK", "da-DK", "danish")
        add("FI", "fi-FI", "finnish")
        add("IS", "is-IS", "icelandic")
        add("IE", "ga-IE", "irish")
        add("EE", "et-EE", "estonian")
        add("LV", "lv-LV", "latvian")
        add("LT", "lt-LT", "lithuanian")
        add("GE", "ka-GE", "georgian")
        add("AM", "hy-AM", "armenian")
        add("AZ", "az-AZ", "azerbaijani")
        add("KZ", "kk-KZ", "kazakh")
        add("UZ", "uz-UZ", "uzbek")
        add("SA", "ar-SA", "arabic")
        add("EG", "ar-EG", "egyptian arabic")
        add("IL", "he-IL", "hebrew")
        add("IR", "fa-IR", "persian", "farsi")
        add("AF", "ps-AF", "pashto", "dari")
        add("PK", "ur-PK", "urdu")
        add("IN", "hi-IN", "hindi")
        add("IN", "pa-IN", "punjabi")
        add("IN", "ta-IN", "tamil")
        add("IN", "te-IN", "telugu")
        add("IN", "gu-IN", "gujarati")
        add("IN", "mr-IN", "marathi")
        add("IN", "ml-IN", "malayalam")
        add("IN", "kn-IN", "kannada")
        add("BD", "bn-BD", "bengali", "bangla")
        add("LK", "si-LK", "sinhala", "sinhalese")
        add("NP", "ne-NP", "nepali")
        add("CN", "zh-CN", "chinese", "mandarin", "simplified chinese", "chinese (simplified)")
        add("TW", "zh-TW", "traditional chinese", "chinese (traditional)")
        add("HK", "yue-HK", "cantonese")
        add("JP", "ja-JP", "japanese")
        add("KR", "ko-KR", "korean")
        add("VN", "vi-VN", "vietnamese")
        add("TH", "th-TH", "thai")
        add("LA", "lo-LA", "lao")
        add("KH", "km-KH", "khmer")
        add("MM", "my-MM", "burmese")
        add("ID", "id-ID", "indonesian", "bahasa indonesia")
        add("MY", "ms-MY", "malay", "malaysian")
        add("PH", "fil-PH", "filipino", "tagalog")
        add("GH", "ak-GH", "twi", "akan", "asante twi", "fante", "ghanaian twi")
        add("GH", "ee-GH", "ewe")
        add("GH", "gaa-GH", "ga")
        add("GH", "dag-GH", "dagbani")
        add("NG", "yo-NG", "yoruba")
        add("NG", "ig-NG", "igbo")
        add("NG", "ha-NG", "hausa")
        add("NG", "pcm-NG", "pidgin", "nigerian pidgin", "pidgin english")
        add("KE", "sw-KE", "swahili", "kiswahili")
        add("ET", "am-ET", "amharic")
        add("SO", "so-SO", "somali")
        add("ZA", "zu-ZA", "zulu")
        add("ZA", "xh-ZA", "xhosa")
        add("ZA", "af-ZA", "afrikaans")
        add("ZW", "sn-ZW", "shona")
        add("SN", "wo-SN", "wolof")
        add("RW", "rw-RW", "kinyarwanda")
        add("UG", "lg-UG", "luganda")
        add("HT", "ht-HT", "haitian creole", "creole")
    }

    private fun find(name: String): Known? = known[name.trim().lowercase(Locale.ROOT)]

    /** The flag as an emoji, or an empty text. */
    fun flag(name: String): String {
        val country = find(name)?.country ?: return ""
        return country.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
    }

    fun locale(name: String): Locale? = find(name)?.let { Locale.forLanguageTag(it.language) }
}
