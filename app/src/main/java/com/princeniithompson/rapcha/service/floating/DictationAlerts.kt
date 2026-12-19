package com.princeniithompson.rapcha.service.floating

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.princeniithompson.rapcha.R

/**
 * High-importance dictation alerts. These are separate from the ongoing
 * foreground-service notification. v25 lean: no haptics; nothing is shown when
 * notification permission is denied.
 */
object DictationAlerts {
    const val CHANNEL_ID = "rapcha_dictation_alerts"
    const val NOTIFICATION_ID = 2002

    fun endingSoon(context: Context) {
        alert(context, "1 minute left in this session")
    }

    fun sessionEnded(context: Context, copied: Boolean) {
        val text = if (copied) {
            "Session ended at 10 minutes. Your text was copied"
        } else {
            "Session ended at 10 minutes. Your text was typed in"
        }
        alert(context, text)
    }

    fun connectionDropped(context: Context) {
        alert(context, "Connection dropped. Audio is not being sent.")
    }

    fun apiKeyInvalid(context: Context) {
        alert(context, "Gemini API key was rejected. Open Rapcha to refresh it.")
    }

    fun microphoneFailed(context: Context) {
        alert(context, "Microphone isn't capturing audio.")
    }

    fun finalTextLost(context: Context) {
        alert(context, "Final transcript was lost.")
    }

    fun placementFailed(context: Context) {
        alert(context, "Rapcha couldn't place your text.")
    }

    fun textCopied(context: Context) {
        alert(context, "Your text was copied.")
    }

    fun accuracyLogNearFull(context: Context) {
        if (!canPost(context)) return
        createChannel(context)
        val text = "Audio log is 80% full. Open Diagnostics to export before old talks are deleted."
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Rapcha Accuracy Log")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(2003, notification)
    }

    fun cancel(context: Context, notificationId: Int) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(notificationId)
    }

    private fun alert(context: Context, text: String) {
        if (!canPost(context)) return
        createChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Rapcha")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Dictation alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Warnings when a dictation is about to end or something goes wrong"
        }
        manager.createNotificationChannel(channel)
    }

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
}
