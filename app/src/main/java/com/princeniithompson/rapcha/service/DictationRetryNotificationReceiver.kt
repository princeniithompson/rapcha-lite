package com.princeniithompson.rapcha.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles the "Retry" button on the failed-talk notification.
 *
 * - The bubble is running: one talk is retried in the Retry box, more talks open the list.
 * - The bubble is not running: the last talk is retried here, and the text is copied.
 */
class DictationRetryNotificationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_RETRY_FAILED_DICTATION) return
        val appContext = context.applicationContext
        FailedDictationRetryManager.init(appContext)

        val service = FloatingBubbleService.instance
        if (service != null && service.openDictationRetry()) {
            // Close the notification panel, so the user can see the Retry box.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    RapchaAccessibilityService.instance?.performGlobalAction(
                        AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE
                    )
                }
            }
            return
        }

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                FailedDictationRetryManager.retryPending(
                    context = appContext,
                    triggerSource = "notification",
                    showToast = true
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_RETRY_FAILED_DICTATION = "com.princeniithompson.rapcha.action.RETRY_FAILED_DICTATION"
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}
