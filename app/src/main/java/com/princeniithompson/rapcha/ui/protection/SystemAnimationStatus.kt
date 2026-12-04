package com.princeniithompson.rapcha.ui.protection

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast

/**
 * Detects whether Android system animations are turned off (e.g. Pixel "Remove animations",
 * Samsung "Reduce animations", Xiaomi/Redmi "Remove animations", or Developer Options
 * "Animator duration scale = Off") and routes the user directly to the right settings page
 * on every Android OEM without misleading them.
 */
object SystemAnimationStatus {

    internal const val ACTION_COLOR_AND_MOTION_SETTINGS =
        "android.settings.ACCESSIBILITY_COLOR_MOTION_SETTINGS"
    internal const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
    internal const val EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args"

    private const val KEY_TOGGLE_DISABLE_ANIMATIONS = "toggle_disable_animations"
    private const val KEY_COLOR_AND_MOTION = "color_and_motion"
    private const val KEY_SAMSUNG_VISION_ENHANCEMENTS = "visibility_enhancement_preference"
    private const val KEY_ANIMATOR_DURATION_SCALE = "animator_duration_scale"

    @Volatile
    internal var overrideForTest: Boolean? = null

    @Volatile
    internal var manufacturerOverrideForTest: String? = null

    @Volatile
    internal var activityStarterForTest: ((Intent) -> Boolean)? = null

    @Volatile
    internal var toastPresenterForTest: ((String) -> Unit)? = null

    fun isSystemAnimationsDisabled(context: Context): Boolean {
        overrideForTest?.let { return it }
        return runCatching {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale <= 0f
        }.getOrDefault(false)
    }

    /**
     * Returns true when ONLY Animator duration scale was turned off in Developer options
     * (Window or Transition animation scale is still > 0), as opposed to Accessibility's
     * "Remove/Reduce animations" toggle which sets all three scales to 0 together.
     */
    internal fun isDisabledOnlyViaDeveloperOptions(context: Context): Boolean {
        return runCatching {
            val resolver = context.contentResolver
            val animator = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            val window = Settings.Global.getFloat(resolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f)
            val transition = Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
            animator <= 0f && (window > 0f || transition > 0f)
        }.getOrDefault(false)
    }

    /**
     * Builds the ordered list of settings intents from most direct to broadest fallback for the
     * current Android device so tapping the alert card lands on the exact animations screen.
     */
    internal fun buildCandidateIntents(
        context: Context,
        manufacturer: String = currentManufacturer()
    ): List<Pair<Intent, String?>> {
        val mfg = manufacturer.lowercase()
        val candidates = mutableListOf<Pair<Intent, String?>>()

        // 1. If the user disabled only Animator duration scale inside Developer Options, open it directly
        if (isDisabledOnlyViaDeveloperOptions(context)) {
            candidates += createSettingsIntent(
                action = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
                highlightKey = KEY_ANIMATOR_DURATION_SCALE
            ) to "Turn on Animator duration scale"
        }

        // 2. Direct exported AOSP/Pixel "Color & motion" sub-screen (Android 12–16+, Pixel, Motorola, Nothing, etc.)
        //    Opens straight to Color & motion and highlights "Remove animations".
        candidates += createSettingsIntent(
            action = ACTION_COLOR_AND_MOTION_SETTINGS,
            highlightKey = KEY_TOGGLE_DISABLE_ANIMATIONS
        ) to null

        // 3. OEM-specific Accessibility fallback with preference highlight key + clear 1-line guide
        //    for devices whose Settings app does not export ACTION_COLOR_AND_MOTION_SETTINGS
        //    (e.g. Samsung One UI, Xiaomi MIUI/HyperOS, OnePlus/OPPO/Realme).
        val (fallbackKey, fallbackGuide) = when {
            mfg.contains("samsung") ->
                KEY_SAMSUNG_VISION_ENHANCEMENTS to "Tap Vision enhancements, then turn off Reduce animations"
            mfg.contains("xiaomi") || mfg.contains("redmi") || mfg.contains("poco") ->
                KEY_COLOR_AND_MOTION to "Tap Vision, then turn off Remove animations"
            mfg.contains("oneplus") || mfg.contains("oppo") || mfg.contains("realme") ->
                KEY_COLOR_AND_MOTION to "Tap Vision, then turn off Remove animations"
            else ->
                KEY_COLOR_AND_MOTION to "Tap Color & motion, then turn off Remove animations"
        }
        candidates += createSettingsIntent(
            action = Settings.ACTION_ACCESSIBILITY_SETTINGS,
            highlightKey = fallbackKey
        ) to fallbackGuide

        // 4. Final guaranteed fallback
        candidates += createSettingsIntent(
            action = Settings.ACTION_SETTINGS,
            highlightKey = null
        ) to fallbackGuide

        return candidates
    }

    fun openReduceAnimationsSettings(context: Context) {
        val candidates = buildCandidateIntents(context)
        for ((intent, guideMessage) in candidates) {
            if (tryStartActivity(context, intent)) {
                if (!guideMessage.isNullOrBlank()) {
                    showGuideToast(context, guideMessage)
                }
                return
            }
        }
    }

    fun formatBadgeCount(count: Int): String = when {
        count <= 0 -> ""
        count > 99 -> "99+"
        else -> count.toString()
    }

    private fun currentManufacturer(): String =
        manufacturerOverrideForTest ?: Build.MANUFACTURER.orEmpty()

    private fun createSettingsIntent(action: String, highlightKey: String?): Intent {
        return Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!highlightKey.isNullOrBlank()) {
                putExtra(EXTRA_FRAGMENT_ARG_KEY, highlightKey)
                val args = Bundle().apply {
                    putString(EXTRA_FRAGMENT_ARG_KEY, highlightKey)
                }
                putExtra(EXTRA_SHOW_FRAGMENT_ARGS, args)
            }
        }
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        activityStarterForTest?.let { return it(intent) }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun showGuideToast(context: Context, message: String) {
        toastPresenterForTest?.let {
            it(message)
            return
        }
        runCatching {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }
}
