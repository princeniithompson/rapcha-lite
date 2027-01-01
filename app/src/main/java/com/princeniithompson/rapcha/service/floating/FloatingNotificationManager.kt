package com.princeniithompson.rapcha.service.floating

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.LearningCandidate
import com.princeniithompson.rapcha.data.VocabularyLearningEngine
import com.princeniithompson.rapcha.service.DictationRetryNotificationReceiver
import com.princeniithompson.rapcha.service.FloatingBubbleService
import com.princeniithompson.rapcha.service.TelescopeUndoNotificationReceiver
import com.princeniithompson.rapcha.service.VocabularyNotificationReceiver
import com.princeniithompson.rapcha.service.VocabularySpeechHelper

object FloatingNotificationManager {
    private const val TAG = "FloatingNotifMgr"
    const val CHANNEL_ID = "voxstream_floating_channel"
    const val STATUS_CHANNEL_ID = "rapcha_bubble_status_channel"
    const val VOCAB_CHANNEL_ID = "rapcha_vocab_learning_channel"
    const val TELESCOPE_UNDO_CHANNEL_ID = "rapcha_telescope_undo_channel"
    const val DICTATION_RETRY_CHANNEL_ID = "rapcha_dictation_retry_channel"
    const val NOTIFICATION_ID = 2001
    const val RESTORE_NOTIFICATION_ID = 2002
    const val ATTENTION_NOTIFICATION_ID = 2003
    const val VOCAB_NOTIFICATION_ID = 2004
    const val TELESCOPE_UNDO_NOTIFICATION_ID = 2005
    const val DICTATION_RETRY_NOTIFICATION_ID = 2006

    const val EXTRA_OPEN_DESTINATION = "com.princeniithompson.rapcha.extra.OPEN_DESTINATION"
    const val EXTRA_VOCAB_CANDIDATE_ID = "com.princeniithompson.rapcha.extra.VOCAB_CANDIDATE_ID"
    const val EXTRA_VOCAB_NOTIFICATION_ID = "com.princeniithompson.rapcha.extra.VOCAB_NOTIFICATION_ID"
    const val EXTRA_UNDO_SNAPSHOT_ID = "com.princeniithompson.rapcha.extra.UNDO_SNAPSHOT_ID"
    const val EXTRA_RETRY_ID = "com.princeniithompson.rapcha.extra.RETRY_ID"
    const val DEST_KEEP_AWAKE = "keep_awake"
    const val DEST_ACCESSIBILITY_GUIDE = "accessibility_guide"
    const val DEST_VOCAB_REVIEW = "vocab_review"

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Rapcha Voice Typing Bubble",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the floating voice typing bubble active across apps"
            }
            val statusChannel = NotificationChannel(
                STATUS_CHANNEL_ID,
                "Rapcha Bubble Recovery & Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when the floating bubble needs restoring or accessibility attention"
            }
            val vocabChannel = NotificationChannel(
                VOCAB_CHANNEL_ID,
                "Rapcha Smart Vocabulary",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Asks to save new custom words or personal shortcuts after dictation"
            }
            val undoChannel = NotificationChannel(
                TELESCOPE_UNDO_CHANNEL_ID,
                "Rapcha Magnifier Undo",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Offers a quick Undo button after the magnifier replaces text in a field"
                enableVibration(false)
            }
            val retryChannel = NotificationChannel(
                DICTATION_RETRY_CHANNEL_ID,
                "Failed Dictation Retry",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Lets you retry a failed dictation"
            }
            notificationManager.createNotificationChannel(channel)
            notificationManager.createNotificationChannel(statusChannel)
            notificationManager.createNotificationChannel(vocabChannel)
            notificationManager.createNotificationChannel(undoChannel)
            notificationManager.createNotificationChannel(retryChannel)
        }
    }

    fun buildNotification(context: Context, contentText: String): Notification {
        val openAppIntent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val restoreIntent = Intent(context, FloatingBubbleService::class.java).apply {
            action = FloatingBubbleService.ACTION_RESTORE
        }
        val restorePendingIntent = servicePendingIntent(context, 101, restoreIntent)

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("Rapcha Voice Typing")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .addAction(0, "Restore bubble", restorePendingIntent)
            .build()
    }

    /** The same standing notification, while the ring waits for internet. "Turn on" opens Android's own switches. */
    fun buildInternetOffNotification(context: Context): Notification {
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val turnOn = PendingIntent.getActivity(
            context,
            102,
            InternetWatch.switchPage(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("Internet is off")
            .setContentText("The ring comes back when you turn it on")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Turn on", turnOn)
            .build()
    }

    fun postRestoreNotification(context: Context) {
        if (!canPostNotifications(context)) return
        createChannel(context)
        try {
            val restoreIntent = Intent(context, FloatingBubbleService::class.java).apply {
                action = FloatingBubbleService.ACTION_RESTORE
            }
            val restorePending = servicePendingIntent(context, RESTORE_NOTIFICATION_ID, restoreIntent)
            val notification = NotificationCompat.Builder(context, STATUS_CHANNEL_ID)
                .setContentTitle("Rapcha bubble is hidden")
                .setContentText("Tap to bring it back.")
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(restorePending)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(RESTORE_NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to post restore notification", t)
        }
    }

    fun cancelRestoreNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(RESTORE_NOTIFICATION_ID)
        } catch (_: Throwable) {}
    }

    fun postAttentionNotification(
        context: Context,
        body: String,
        destination: String = DEST_ACCESSIBILITY_GUIDE,
        urgent: Boolean = false
    ) {
        if (!canPostNotifications(context)) return
        createChannel(context)
        try {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_DESTINATION, destination)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                ATTENTION_NOTIFICATION_ID,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(context, STATUS_CHANNEL_ID)
                .setContentTitle("Rapcha needs attention")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(
                    if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT
                )
                .build()
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(ATTENTION_NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to post attention notification", t)
        }
    }

    fun cancelAttentionNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(ATTENTION_NOTIFICATION_ID)
        } catch (_: Throwable) {}
    }

    /**
     * Posts all learning notifications discovered in a single dictation batch and reads the
     * entire batch aloud in one smooth spoken sentence when Read Notifications Aloud is ON.
     */
    fun postVocabularyLearningBatch(
        context: Context,
        candidates: List<LearningCandidate>
    ) {
        if (candidates.isEmpty()) return
        CustomVocabularyRepository.init(context)
        if (CustomVocabularyRepository.isReadNotificationsAloud()) {
            val combinedPrompt = VocabularyLearningEngine.buildBatchSpokenPrompt(candidates)
            if (combinedPrompt.isNotBlank()) {
                VocabularySpeechHelper.speak(context, combinedPrompt)
            }
        }
        candidates.forEachIndexed { idx, candidate ->
            postVocabularyLearningNotification(
                context = context,
                candidate = candidate,
                indexOffset = idx,
                speakAloud = false
            )
        }
    }

    /**
     * Posts a standard WhatsApp/Telegram-style notification asking the user whether to save a
     * newly detected custom word or personal shortcut, with "Yes", "No", and "Edit" actions.
     */
    fun postVocabularyLearningNotification(
        context: Context,
        candidate: LearningCandidate,
        indexOffset: Int = 0,
        speakAloud: Boolean = (indexOffset == 0)
    ) {
        CustomVocabularyRepository.init(context)
        if (speakAloud && CustomVocabularyRepository.isReadNotificationsAloud()) {
            VocabularySpeechHelper.speak(context, candidate.spokenPrompt)
        }
        if (!canPostNotifications(context)) return
        createChannel(context)
        try {
            val notifId = VOCAB_NOTIFICATION_ID + (indexOffset.coerceIn(0, 1))
            val reqBase = notifId * 10

            val yesIntent = Intent(context, VocabularyNotificationReceiver::class.java).apply {
                action = VocabularyNotificationReceiver.ACTION_VOCAB_YES
                putExtra(EXTRA_VOCAB_CANDIDATE_ID, candidate.id)
                putExtra(EXTRA_VOCAB_NOTIFICATION_ID, notifId)
            }
            val yesPending = PendingIntent.getBroadcast(
                context,
                reqBase + 1,
                yesIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val noIntent = Intent(context, VocabularyNotificationReceiver::class.java).apply {
                action = VocabularyNotificationReceiver.ACTION_VOCAB_NO
                putExtra(EXTRA_VOCAB_CANDIDATE_ID, candidate.id)
                putExtra(EXTRA_VOCAB_NOTIFICATION_ID, notifId)
            }
            val noPending = PendingIntent.getBroadcast(
                context,
                reqBase + 2,
                noIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val editIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_DESTINATION, DEST_VOCAB_REVIEW)
                putExtra(EXTRA_VOCAB_CANDIDATE_ID, candidate.id)
                putExtra(EXTRA_VOCAB_NOTIFICATION_ID, notifId)
            }
            val editPending = PendingIntent.getActivity(
                context,
                reqBase + 3,
                editIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val notification = NotificationCompat.Builder(context, VOCAB_CHANNEL_ID)
                .setContentTitle(candidate.displayTitle)
                .setContentText(candidate.spokenPrompt)
                .setStyle(NotificationCompat.BigTextStyle().bigText(candidate.spokenPrompt))
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(editPending)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .addAction(0, "Yes", yesPending)
                .addAction(0, "No", noPending)
                .addAction(0, "Edit", editPending)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(notifId, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to post vocabulary learning notification", t)
        }
    }

    fun cancelVocabularyNotification(context: Context, notificationId: Int = VOCAB_NOTIFICATION_ID) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(notificationId)
            nm.cancel(VOCAB_NOTIFICATION_ID)
            nm.cancel(VOCAB_NOTIFICATION_ID + 1)
        } catch (_: Throwable) {}
    }

    /**
     * Posts a quiet heads-up Undo notification right after the magnifier replaces text in an
     * editable field. Tapping either the Undo button or the banner restores the original text
     * without stealing window focus and places the replaced version on the clipboard.
     */
    fun postTelescopeUndoNotification(
        context: Context,
        snapshot: TelescopeReplaceUndoManager.UndoSnapshot
    ) {
        if (!canPostNotifications(context)) return
        createChannel(context)
        try {
            val undoIntent = Intent(context, TelescopeUndoNotificationReceiver::class.java).apply {
                action = TelescopeUndoNotificationReceiver.ACTION_TELESCOPE_UNDO
                putExtra(EXTRA_UNDO_SNAPSHOT_ID, snapshot.id)
            }
            val undoPending = PendingIntent.getBroadcast(
                context,
                TELESCOPE_UNDO_NOTIFICATION_ID,
                undoIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val shortPreview = snapshot.injectedText.replace('\n', ' ').trim().take(54)
            val bodyText = if (shortPreview.isNotEmpty()) {
                "Tap Undo to restore original text. New version copies to clipboard."
            } else {
                "Tap Undo to bring back your original text."
            }

            val notification = NotificationCompat.Builder(context, TELESCOPE_UNDO_CHANNEL_ID)
                .setContentTitle("Text replaced")
                .setContentText(bodyText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(undoPending)
                .setAutoCancel(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setTimeoutAfter(60_000L)
                .addAction(0, "Undo", undoPending)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(TELESCOPE_UNDO_NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to post Telescope Undo notification", t)
        }
    }

    fun cancelTelescopeUndoNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(TELESCOPE_UNDO_NOTIFICATION_ID)
        } catch (_: Throwable) {}
    }

    /**
     * Tells the user how many failed talks wait. Posted when the Retry box goes away without a tap.
     * The Retry button retries one talk, or opens the list when more talks wait. A tap on the
     * notification itself opens Home.
     */
    fun postDictationRetryNotification(
        context: Context,
        talks: List<FailedDictationRetryManager.PendingRetryDictation>,
        quiet: Boolean = false
    ) {
        if (talks.isEmpty()) {
            cancelDictationRetryNotification(context)
            return
        }
        if (!canPostNotifications(context)) return
        createChannel(context)
        try {
            val retryIntent = Intent(context, DictationRetryNotificationReceiver::class.java).apply {
                action = DictationRetryNotificationReceiver.ACTION_RETRY_FAILED_DICTATION
                putExtra(EXTRA_RETRY_ID, talks.first().id)
            }
            val retryPending = PendingIntent.getBroadcast(
                context,
                DICTATION_RETRY_NOTIFICATION_ID,
                retryIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val openHome = PendingIntent.getActivity(
                context,
                DICTATION_RETRY_NOTIFICATION_ID,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val notification = NotificationCompat.Builder(context, DICTATION_RETRY_CHANNEL_ID)
                .setContentTitle(if (talks.size == 1) "1 talk saved" else "${talks.size} talks saved")
                .setContentText("Tap Retry to type it")
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(openHome)
                .setAutoCancel(false)
                .setOnlyAlertOnce(quiet)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .addAction(0, "Retry", retryPending)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(DICTATION_RETRY_NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to post dictation retry notification", t)
        }
    }

    /** Keeps the number right after a talk was typed or deleted. Never shows a new notification. */
    fun refreshDictationRetryNotification(
        context: Context,
        talks: List<FailedDictationRetryManager.PendingRetryDictation>
    ) {
        if (talks.isEmpty()) {
            cancelDictationRetryNotification(context)
            return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val visible = runCatching {
            nm.activeNotifications.any { it.id == DICTATION_RETRY_NOTIFICATION_ID }
        }.getOrDefault(false)
        if (visible) postDictationRetryNotification(context, talks, quiet = true)
    }

    fun cancelDictationRetryNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(DICTATION_RETRY_NOTIFICATION_ID)
        } catch (_: Throwable) {}
    }

    private fun servicePendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(context, requestCode, intent, flags)
        } else {
            PendingIntent.getService(context, requestCode, intent, flags)
        }
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
}
