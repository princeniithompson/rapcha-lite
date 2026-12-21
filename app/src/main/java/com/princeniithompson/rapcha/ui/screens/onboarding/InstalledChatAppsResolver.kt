package com.princeniithompson.rapcha.ui.screens.onboarding

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Icon item displayed in the Welcome ring orbit and Finish burst.
 * Uses real installed app icons ONLY from the Play-compliant fixed `<queries>` list,
 * falling back to clean generic vector icons when fewer than 4 are installed.
 */
internal sealed interface OrbitAppBadge {
    val key: String

    data class InstalledApp(
        override val key: String,
        val bitmap: ImageBitmap
    ) : OrbitAppBadge

    data class GenericIcon(
        override val key: String,
        val icon: ImageVector
    ) : OrbitAppBadge
}

internal object InstalledChatAppsResolver {

    /**
     * Fixed allowlist matching `<queries>` in AndroidManifest.xml (no QUERY_ALL_PACKAGES).
     */
    private val FIXED_PACKAGES = listOf(
        "com.whatsapp",
        "com.google.android.gm",
        "com.google.android.apps.messaging",
        "org.telegram.messenger",
        "com.instagram.android",
        "com.twitter.android",
        "com.android.chrome"
    )

    private const val MIN_ORBIT_ICONS = 4
    private const val MAX_ORBIT_ICONS = 6

    internal fun defaultFallbackBadges(): List<OrbitAppBadge> = listOf(
        OrbitAppBadge.GenericIcon("fallback_chat", RapchaIcons.ChatFallback),
        OrbitAppBadge.GenericIcon("fallback_mail", RapchaIcons.MailFallback),
        OrbitAppBadge.GenericIcon("fallback_message", RapchaIcons.MessageFallback),
        OrbitAppBadge.GenericIcon("fallback_notes", RapchaIcons.NotesFallback)
    )

    suspend fun resolveOrbitBadges(context: Context): List<OrbitAppBadge> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val installed = mutableListOf<OrbitAppBadge>()

        for (pkg in FIXED_PACKAGES) {
            if (installed.size >= MAX_ORBIT_ICONS) break
            val bitmap = runCatching {
                val drawable = pm.getApplicationIcon(pkg)
                drawableToImageBitmap(drawable, sizePx = 96)
            }.getOrNull()
            if (bitmap != null) {
                installed.add(OrbitAppBadge.InstalledApp(key = pkg, bitmap = bitmap))
            }
        }

        if (installed.size >= MIN_ORBIT_ICONS) {
            return@withContext installed
        }

        val fallbacks = defaultFallbackBadges()
        val combined = installed.toMutableList()
        for (fallback in fallbacks) {
            if (combined.size >= MIN_ORBIT_ICONS) break
            combined.add(fallback)
        }
        combined
    }

    private fun drawableToImageBitmap(drawable: Drawable, sizePx: Int): ImageBitmap? {
        if (sizePx <= 0) return null
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }
}

@Composable
internal fun rememberOnboardingOrbitBadges(context: Context): List<OrbitAppBadge> {
    var badges by remember { mutableStateOf(InstalledChatAppsResolver.defaultFallbackBadges()) }
    LaunchedEffect(context) {
        badges = InstalledChatAppsResolver.resolveOrbitBadges(context)
    }
    return badges
}
