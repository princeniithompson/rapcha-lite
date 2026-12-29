package com.princeniithompson.rapcha.screens

import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO

class ScreensCheckTest {

    companion object {
        val EXPECTED_NAMES: List<String> = listOf(
            // Group A - Home (001-015)
            "001_home",
            "002_home_card_mini",
            "003_home_card_pixel_glow",
            "004_home_card_words",
            "005_home_card_speed",
            "006_home_history",
            "007_home_more_menu",
            "008_home_delete_ask",
            "009_home_deleted_message",
            "010_home_empty",
            "011_home_failed_talks",
            "012_home_resume",
            "013_home_key_needed",
            "014_home_needs_fix",
            "015_home_new_word",
            // Group B - Dictionary (016-027)
            "016_dictionary",
            "017_dictionary_search",
            "018_dictionary_search_nothing",
            "019_dictionary_empty",
            "020_dictionary_add",
            "021_dictionary_add_error",
            "022_dictionary_edit",
            "023_dictionary_delete_ask",
            "024_dictionary_swipe_right",
            "025_dictionary_swipe_left",
            "026_dictionary_not_used",
            "027_new_word_review",
            // Group C - Modules (028-040)
            "028_modules",
            "029_module_grammar",
            "030_module_translate",
            "031_module_reply",
            "032_module_tone",
            "033_module_own",
            "034_module_off",
            "035_module_new",
            "036_module_new_error",
            "037_module_edit",
            "038_module_delete_ask",
            "039_picker_icons",
            "040_picker_emoji",
            // Group D - Inside the Modules (041-055)
            "041_tones",
            "042_tone_sheet",
            "043_tone_new",
            "044_languages",
            "045_language_sheet",
            "046_language_new",
            "047_picker_flags",
            "048_replies",
            "049_reply_long_sheet",
            "050_persona_new",
            "051_persona_sheet",
            "052_persona_edit",
            "053_persona_history",
            "054_persona_history_empty",
            "055_persona_rules",
            // Group E - Menu, API Key, Today (056-074)
            "056_menu",
            "057_menu_no_key",
            "058_menu_animations_off",
            "059_key_works",
            "060_key_missing",
            "061_key_rejected",
            "062_key_checking",
            "063_key_automatic",
            "064_key_manual",
            "065_key_manual_type",
            "066_key_manual_wrong",
            "067_key_remove_ask",
            "068_key_getting",
            "069_key_getting_finished",
            "070_key_getting_slow",
            "071_key_getting_sign_in",
            "072_today",
            "073_today_backup",
            "074_today_modules",
            // Group F - Settings (075-097)
            "075_settings_top",
            "076_settings_bottom",
            "077_smart_mode_on",
            "078_smart_mode_off",
            "079_voice_ring_on",
            "080_voice_ring_off",
            "081_always_on_on",
            "082_always_on_off",
            "083_pixel_glow_on",
            "084_pixel_glow_off",
            "085_keep_working",
            "086_keep_working_events",
            "087_diagnostics",
            "088_diagnostics_save",
            "089_diagnostics_talk",
            "090_diagnostics_clear_ask",
            "091_voice_practice",
            "092_voice_practice_talking",
            "093_practice_skip_ask",
            "094_highlight_practice",
            "095_highlight_practice_done",
            "096_typing_permission",
            "097_welcome_key_step",
            // Group G - Outside the App (098-110)
            "098_bubble_ring",
            "099_bubble_original",
            "100_bubble_mini",
            "101_bubble_pixel_glow",
            "102_retry",
            "103_retry_typing",
            "104_retry_problem",
            "105_retry_paste",
            "106_retry_list",
            "107_highlight_bar",
            "108_highlight_loading",
            "109_highlight_result",
            "110_highlight_select_many",
            // Group H - Dark Theme (111-120)
            "111_dark_home",
            "112_dark_home_delete_ask",
            "113_dark_dictionary",
            "114_dark_modules",
            "115_dark_module_own",
            "116_dark_menu",
            "117_dark_key_works",
            "118_dark_today",
            "119_dark_settings_top",
            "120_dark_smart_mode_on"
        )

        fun resolveDocsScreensDir(): File {
            val direct = File("docs/screens")
            if (direct.exists() || !File("app").exists()) return direct
            return direct
        }

        fun resolveProjectRoot(): File {
            val cwd = File(".").canonicalFile
            return if (cwd.name == "app") cwd.parentFile else cwd
        }
    }

    @Test
    fun check_all_120_screens() {
        val root = resolveProjectRoot()
        val dir = File(root, "docs/screens")
        val seenHashes = mutableMapOf<String, String>()
        var okCount = 0

        EXPECTED_NAMES.forEach { baseName ->
            val num = baseName.substringBefore("_")
            val name = baseName.substringAfter("_")
            val file = File(dir, "$baseName.png")
            if (!file.exists()) {
                println("$num $name MISSING (file not found)")
                return@forEach
            }
            val bytes = file.readBytes()
            val sha = sha256(bytes)
            val dupOf = seenHashes.putIfAbsent(sha, baseName)
            val img: BufferedImage? = runCatching { ImageIO.read(file) }.getOrNull()
            if (img == null) {
                println("$num $name MISSING (unreadable PNG)")
                return@forEach
            }
            val w = img.width
            val h = img.height
            val colours = countDistinctColors(img)
            val reasons = mutableListOf<String>()
            if (w < 1000 || h < 2000) reasons.add("size=${w}x${h}<1000x2000")
            if (colours <= 40) reasons.add("colours=$colours<=40")
            if (dupOf != null) reasons.add("duplicate_of=$dupOf")

            if (reasons.isEmpty()) {
                okCount++
                println("$num $name ${w}x${h} colours=$colours OK")
            } else {
                println("$num $name ${w}x${h} colours=$colours MISSING (${reasons.joinToString(", ")})")
            }
        }
        println("$okCount of 120 OK")
        assertEquals("Expected 120 of 120 valid screenshots", 120, okCount)
    }

    private fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun countDistinctColors(img: BufferedImage): Int {
        val colors = HashSet<Int>(256)
        val stepX = (img.width / 120).coerceAtLeast(1)
        val stepY = (img.height / 180).coerceAtLeast(1)
        var y = 0
        while (y < img.height) {
            var x = 0
            while (x < img.width) {
                colors.add(img.getRGB(x, y) and 0x00FFFFFF)
                if (colors.size > 500) return colors.size
                x += stepX
            }
            y += stepY
        }
        return colors.size
    }
}
