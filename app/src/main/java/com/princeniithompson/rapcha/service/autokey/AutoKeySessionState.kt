package com.princeniithompson.rapcha.service.autokey

import com.princeniithompson.rapcha.core.ClipboardKeyGuard

/**
 * Modular feature flag for Automatic (Beta) external-browser API key fetching.
 * Flip to `false` to run Manual-only provisioning without touching core voice typing.
 */
object AutoKeyFeatureFlags {
    const val AUTOMATIC_BETA_ENABLED: Boolean = true
}

enum class AutoKeyPhase(val pillLabel: String) {
    IDLE(""),
    OPENING_BROWSER("Opening"),
    WAITING_FOR_SIGN_IN("Sign in"),
    SCANNING_PAGE("Finding"),
    CREATING_KEY("Creating"),
    COPYING_KEY("Copying"),
    RETURNING_TO_APP("Saving"),
    VERIFYING_KEY("Checking"),
    SUCCESS("Done"),
    STOPPED("Stopped"),
    FALLBACK_MANUAL("Try manual")
}

data class AutoKeySessionUiState(
    val phase: AutoKeyPhase = AutoKeyPhase.IDLE,
    val pillLabel: String = "",
    val isActive: Boolean = false,
    val needsAccessibility: Boolean = false,
    val capturedKey: String? = null,
    val errorMessage: String = ""
)

data class BrowserNodeSnapshot(
    val nodeIndex: Int,
    val text: String = "",
    val contentDescription: String = "",
    val viewId: String = "",
    val className: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false
) {
    val combinedLabel: String
        get() = listOf(text.trim(), contentDescription.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
}

sealed interface BrowserPageAction {
    data object Wait : BrowserPageAction
    data object PauseForGoogleSignIn : BrowserPageAction
    data class CaptureDirectKey(val apiKey: String) : BrowserPageAction
    data class ClickCopy(val nodeIndex: Int) : BrowserPageAction
    data class ClickConfirmCreate(val nodeIndex: Int) : BrowserPageAction
    data class ClickCreateKey(val nodeIndex: Int) : BrowserPageAction
    data class ClickConsent(val nodeIndex: Int) : BrowserPageAction
    data class ClickKeyRow(val nodeIndex: Int) : BrowserPageAction
}

/**
 * Pure cross-browser Accessibility tree analyzer for Google AI Studio (`aistudio.google.com/api-keys`).
 * Works across Chrome, Opera, Brave, Samsung Internet, Edge, Firefox, and other Android browsers
 * by inspecting semantic Accessibility nodes rather than browser-specific menus.
 */
object BrowserPageAnalyzer {

    private val KNOWN_BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.opera.gx",
        "com.opera.touch",
        "com.brave.browser",
        "com.sec.android.app.sbrowser",
        "com.microsoft.emmx",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "org.mozilla.focus",
        "com.vivaldi.browser",
        "com.duckduckgo.mobile.android",
        "com.kiwibrowser.browser",
        "com.mi.globalbrowser",
        "com.android.browser",
        "com.UCMobile.intl",
        "com.huawei.browser"
    )

    private val NON_BROWSER_PREFIXES = listOf(
        "com.princeniithompson.rapcha",
        "com.android.systemui",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher",
        "com.android.settings"
    )

    fun isSupportedBrowserPackage(packageName: String?): Boolean {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return false
        if (NON_BROWSER_PREFIXES.any { pkg.startsWith(it) }) return false
        if (pkg in KNOWN_BROWSER_PACKAGES) return true
        return pkg.contains("browser") ||
            pkg.contains("chrome") ||
            pkg.contains("firefox") ||
            pkg.contains("opera") ||
            pkg.contains("brave") ||
            pkg.contains("sbrowser") ||
            pkg.contains("emmx") ||
            pkg.contains("vivaldi")
    }

    fun detectVisibleGeminiKey(nodes: List<BrowserNodeSnapshot>): String? {
        for (node in nodes) {
            val fromText = ClipboardKeyGuard.extractGeminiKey(node.text)
            if (fromText != null) return fromText
            val fromDesc = ClipboardKeyGuard.extractGeminiKey(node.contentDescription)
            if (fromDesc != null) return fromDesc
        }
        return null
    }

    fun isGoogleSignInScreen(nodes: List<BrowserNodeSnapshot>): Boolean {
        val joined = nodes.joinToString("\n") { it.combinedLabel.lowercase() }
        if (joined.isBlank()) return false

        val hasAiStudioUrl = joined.contains("aistudio.google.com/api-keys") ||
            joined.contains("aistudio.google.com/apikey") ||
            joined.contains("create api key") ||
            joined.contains("api keys")

        val hasAccountsUrl = joined.contains("accounts.google.com")
        val hasSignInHeading = joined.contains("choose an account") ||
            joined.contains("use another account") ||
            joined.contains("enter your password") ||
            joined.contains("2-step verification") ||
            joined.contains("verify it's you") ||
            joined.contains("verify it\u2019s you") ||
            joined.contains("sign in with google") ||
            (joined.contains("sign in") && (joined.contains("email or phone") || joined.contains("forgot email") || joined.contains("forgot password")))

        if (hasAccountsUrl && !hasAiStudioUrl) return true
        if (hasSignInHeading && !hasAiStudioUrl) return true
        return false
    }

    fun analyze(
        nodes: List<BrowserNodeSnapshot>,
        hasClickedCreateKey: Boolean = false
    ): BrowserPageAction {
        if (nodes.isEmpty()) return BrowserPageAction.Wait

        // 1. Direct visible Gemini key on page (e.g., freshly created key dialog).
        val directKey = detectVisibleGeminiKey(nodes)
        if (directKey != null) {
            return BrowserPageAction.CaptureDirectKey(directKey)
        }

        // 2. Google Sign-In / 2FA screen -> Pause completely until user finishes signing in.
        if (isGoogleSignInScreen(nodes)) {
            return BrowserPageAction.PauseForGoogleSignIn
        }

        val allTextLower = nodes.joinToString(" ") { it.combinedLabel.lowercase() }
        val looksLikeAiStudio = allTextLower.contains("aistudio") ||
            allTextLower.contains("ai studio") ||
            allTextLower.contains("api key") ||
            allTextLower.contains("gemini") ||
            allTextLower.contains("aiza")

        if (!looksLikeAiStudio) {
            return BrowserPageAction.Wait
        }

        // 3. Look for a Copy button for an API key (preferred fastest path!).
        val copyCandidate = nodes.firstOrNull { node ->
            val label = node.combinedLabel.lowercase()
            val isExplicitCopyKey = label == "copy api key" ||
                label == "copy key" ||
                label.contains("copy api key") ||
                label.contains("copy key")
            val isGenericCopyButton = (label == "copy" || label.startsWith("copy ")) &&
                !label.contains("copyright") &&
                (node.clickable || node.className.contains("Button", ignoreCase = true) ||
                    allTextLower.contains("aiza") || allTextLower.contains("api key created") || hasClickedCreateKey)
            isExplicitCopyKey || isGenericCopyButton
        }
        if (copyCandidate != null) {
            return BrowserPageAction.ClickCopy(copyCandidate.nodeIndex)
        }

        // 4. First-time AI Studio terms / consent prompt.
        val consentCandidate = nodes.firstOrNull { node ->
            val label = node.combinedLabel.lowercase()
            label == "i consent" ||
                label == "i accept" ||
                label == "accept and continue" ||
                (label == "continue" && allTextLower.contains("terms of service"))
        }
        if (consentCandidate != null) {
            return BrowserPageAction.ClickConsent(consentCandidate.nodeIndex)
        }

        // 5. Confirm creating the key inside the Create API Key modal/dialog.
        val confirmCreateCandidate = nodes.firstOrNull { node ->
            val label = node.combinedLabel.lowercase()
            label.contains("create api key in new project") ||
                label.contains("create api key in existing project") ||
                label == "create key" ||
                (hasClickedCreateKey && (label == "create" || label == "confirm" || label == "generate"))
        }
        if (confirmCreateCandidate != null) {
            return BrowserPageAction.ClickConfirmCreate(confirmCreateCandidate.nodeIndex)
        }

        // 6. Main "Create API key" CTA on AI Studio API Keys page.
        val createKeyCandidate = nodes.firstOrNull { node ->
            val label = node.combinedLabel.lowercase()
            label == "create api key" ||
                label == "+ create api key" ||
                label.contains("create api key") ||
                label == "get api key"
        }
        if (createKeyCandidate != null && !hasClickedCreateKey) {
            return BrowserPageAction.ClickCreateKey(createKeyCandidate.nodeIndex)
        }

        // 7. Masked existing key row (`AIza...` / `...` key item) that expands or opens copy dialog.
        val maskedKeyRow = nodes.firstOrNull { node ->
            val label = node.combinedLabel
            (label.contains("AIza") || label.contains("AQ.")) &&
                !label.contains("aistudio.google.com", ignoreCase = true) &&
                node.clickable
        }
        if (maskedKeyRow != null) {
            return BrowserPageAction.ClickKeyRow(maskedKeyRow.nodeIndex)
        }

        return BrowserPageAction.Wait
    }
}
