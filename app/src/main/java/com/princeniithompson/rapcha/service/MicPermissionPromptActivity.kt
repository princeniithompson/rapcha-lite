package com.princeniithompson.rapcha.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Translucent, zero-UI trampoline activity launched from the floating bubble when the user
 * taps it inside another app (e.g., WhatsApp, Chrome, Telegram) without microphone permission.
 * Shows Android's native RECORD_AUDIO permission dialog directly on top of the current app,
 * starts voice typing immediately if allowed, and falls back to App Info Settings if
 * permanently denied.
 */
class MicPermissionPromptActivity : ComponentActivity() {

    private var requestedThisLaunch = false

    private val requestMicLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            // Start voice typing immediately while this activity is still foregrounded (Android 14+ FGS rule)
            FloatingBubbleService.instance?.onMicrophonePermissionGranted()
        } else {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val alreadyAskedBefore = prefs.getBoolean(KEY_ALREADY_ASKED, false)
            val canAskAgain = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            if (!canAskAgain && alreadyAskedBefore) {
                Toast.makeText(
                    this,
                    "Turn on Microphone in Permissions",
                    Toast.LENGTH_LONG
                ).show()
                runCatching {
                    startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName")
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            } else {
                Toast.makeText(
                    this,
                    "Microphone needed to type",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ALREADY_ASKED, true)
            .apply()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            FloatingBubbleService.instance?.onMicrophonePermissionGranted()
            finish()
            return
        }

        if (savedInstanceState == null && !requestedThisLaunch) {
            requestedThisLaunch = true
            requestMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    companion object {
        private const val PREFS_NAME = "rapcha_mic_prompt_prefs"
        private const val KEY_ALREADY_ASKED = "mic_permission_asked_once"

        fun createIntent(context: Context): Intent {
            return Intent(context, MicPermissionPromptActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
        }
    }
}
