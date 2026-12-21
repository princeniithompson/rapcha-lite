package com.princeniithompson.rapcha.ui.screens.onboarding

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.ui.VoiceTypingViewModel
import com.princeniithompson.rapcha.ui.screens.onboarding.provisioning.AiStudioAutomationEngine

internal fun isNetworkOnline(context: Context): Boolean {
    return runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
}

/**
 * Main Onboarding Entry Point:
 * Launches directly into the 6-stage 3D Material 3 Expressive onboarding flow
 * (3D Pouch Reveal -> 3D Ring Greeting -> 8-App Orbit + Permissions -> API Key -> Start Hero -> WhatsApp Live Demo).
 */
@Composable
fun OnboardingScreen(
    viewModel: VoiceTypingViewModel,
    onFinishOnboarding: () -> Unit,
    modifier: Modifier = Modifier,
    isSimulationMode: Boolean = false,
    @Suppress("UNUSED_PARAMETER") sharedAutomationEngine: AiStudioAutomationEngine? = null
) {
    SetupChecklistScreen(
        viewModel = viewModel,
        onFinishSetup = onFinishOnboarding,
        isSimulationMode = isSimulationMode,
        modifier = modifier
    )
}

@Composable
internal fun OnboardingNoInternetScreen(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("onboarding_no_internet_screen"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Text(
                text = "No internet connection",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Button(
                onClick = onRetry,
                modifier = Modifier.testTag("btn_no_internet_retry")
            ) {
                Text("Retry")
            }
        }
    }
}
