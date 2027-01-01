package com.princeniithompson.rapcha.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.princeniithompson.rapcha.service.floating.FloatingNotificationManager
import com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles the one-tap "Undo" button on the magnifier (Telescope) replacement notification.
 * Runs as a BroadcastReceiver so tapping Undo never launches an Activity or steals focus from
 * the active text field (e.g. Google Keep, Samsung Notes, WhatsApp).
 */
class TelescopeUndoNotificationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_TELESCOPE_UNDO) return
        val snapshotId = intent.getStringExtra(FloatingNotificationManager.EXTRA_UNDO_SNAPSHOT_ID)
        val appContext = context.applicationContext
        val pendingResult = goAsync()

        receiverScope.launch {
            try {
                val outcome = TelescopeReplaceUndoManager.undoReplacement(
                    context = appContext,
                    snapshotId = snapshotId
                )
                val copied = when (outcome) {
                    is TelescopeReplaceUndoManager.TelescopeUndoOutcome.BlockedWrongApp -> outcome.copied
                    is TelescopeReplaceUndoManager.TelescopeUndoOutcome.FieldUnavailable -> outcome.copied
                    else -> false
                }
                val toastMsg = if (copied) "Copied. Now paste it where you want." else null
                if (toastMsg != null) {
                    Toast.makeText(appContext, toastMsg, Toast.LENGTH_SHORT).show()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_TELESCOPE_UNDO = "com.princeniithompson.rapcha.action.TELESCOPE_UNDO"
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}
