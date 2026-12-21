package com.princeniithompson.rapcha.core

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Launches Google AI Studio's API keys page directly inside the user's own default system browser
 * (Chrome, Opera, Brave, Samsung Internet, Edge, Firefox, etc.) where they are already signed in.
 */
object ExternalBrowserLauncher {

    const val AI_STUDIO_API_KEYS_URL = "https://aistudio.google.com/api-keys"

    fun openAiStudioApiKeys(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(AI_STUDIO_API_KEYS_URL)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
