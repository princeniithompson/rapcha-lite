package com.princeniithompson.rapcha.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles the one-tap "Retry" action on the failed-dictation notification without launching an
 * Activity or stealing focus from the active app.
 */
class DictationRetryNotificationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_RETRY_FAILED_DICTATION) return
        val appContext = context.applicationContext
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
