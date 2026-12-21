package com.princeniithompson.rapcha.ui.screens.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.ui.theme.EditorialSerifFontFamily
import com.princeniithompson.rapcha.ui.theme.OnboardingBorderStroke
import com.princeniithompson.rapcha.ui.theme.OnboardingCreamBackground
import com.princeniithompson.rapcha.ui.theme.OnboardingInkBlack
import com.princeniithompson.rapcha.ui.theme.OnboardingMutedText
import kotlinx.coroutines.delay

/**
 * Screens 12 & 13: Notification prompt ("Don't speak into the void") and final completion ("You're all set!").
 */
@Composable
fun OnboardingNotificationScreen(
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    isApiKeyReady: Boolean = true,
    isActivatingKey: Boolean = false,
    statusMessage: String = "",
    onRetryKeySetup: () -> Unit = {},
    onOpenGoogleBrowser: (() -> Unit)? = null,
    onContinueAnyway: (() -> Unit)? = null,
    activationTimeoutMs: Long = 22_000L,
    initialShowAllSet: Boolean = false
) {
    var showAllSet by rememberSaveable { mutableStateOf(initialShowAllSet) }
    var waitingForKeyToFinish by rememberSaveable { mutableStateOf(false) }
    var sawActivatingWhileWaiting by remember { mutableStateOf(false) }
    var timedOutWaiting by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(waitingForKeyToFinish, isApiKeyReady) {
        if (waitingForKeyToFinish && isApiKeyReady) {
            waitingForKeyToFinish = false
            sawActivatingWhileWaiting = false
            timedOutWaiting = false
            onFinish()
        }
    }

    // Clear stuck waiting state if key activation finishes without succeeding (e.g. failed or network error)
    LaunchedEffect(waitingForKeyToFinish, isActivatingKey, isApiKeyReady) {
        if (!waitingForKeyToFinish || isApiKeyReady) {
            sawActivatingWhileWaiting = false
            return@LaunchedEffect
        }
        if (isActivatingKey) {
            sawActivatingWhileWaiting = true
        } else if (sawActivatingWhileWaiting) {
            // Activation just transitioned true -> false without becoming ready: reveal real error & Retry!
            waitingForKeyToFinish = false
            sawActivatingWhileWaiting = false
        } else {
            // Give onRetryKeySetup() a short grace window to kick off async work; if nothing started, stop spinning.
            delay(1_200L)
            if (!isActivatingKey && !isApiKeyReady) {
                waitingForKeyToFinish = false
            }
        }
    }

    // Hard UI watchdog so no device (e.g. slow WebView or new Google prompt) can spin forever on "You're all set!"
    LaunchedEffect(showAllSet, isApiKeyReady, isActivatingKey, waitingForKeyToFinish) {
        if (!showAllSet || isApiKeyReady) {
            timedOutWaiting = false
            return@LaunchedEffect
        }
        if (isActivatingKey || waitingForKeyToFinish) {
            delay(activationTimeoutMs.coerceAtLeast(1_000L))
            if (!isApiKeyReady) {
                waitingForKeyToFinish = false
                timedOutWaiting = true
            }
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        showAllSet = true
    }

    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(OnboardingCreamBackground)
            .padding(horizontal = 24.dp)
            .testTag("onboarding_notification_screen")
    ) {
        val isShortWindow = maxHeight < 520.dp
        if (!showAllSet) {
            // Notification Screen: "Don't speak into the void" (Screenshot_20261010-025245)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isShortWindow) {
                            Modifier.verticalScroll(rememberScrollState())
                        } else {
                            Modifier
                        }
                    )
                    .padding(bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(if (isShortWindow) 14.dp else 28.dp))

                Text(
                    text = "Don't speak into the void",
                    fontFamily = EditorialSerifFontFamily,
                    fontSize = if (isShortWindow) 26.sp else 32.sp,
                    fontWeight = FontWeight.Normal,
                    color = OnboardingInkBlack,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Get notified instantly if anything interrupts your speech",
                    fontSize = 17.sp,
                    lineHeight = 24.sp,
                    color = OnboardingMutedText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                // Illustration in Center
                Box(
                    modifier = if (isShortWindow) {
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp)
                    } else {
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Card(
                            shape = CircleShape,
                            colors = CardDefaults.cardColors(containerColor = Color(0xFFFDE8E8)),
                            modifier = Modifier.size(if (isShortWindow) 112.dp else 160.dp)
                        ) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Notifications,
                                    contentDescription = "Notifications",
                                    tint = Color(0xFFE53935),
                                    modifier = Modifier.size(if (isShortWindow) 52.dp else 72.dp)
                                )
                            }
                        }
                    }
                }

                // Buttons
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            showAllSet = true
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.5.dp, OnboardingBorderStroke),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .testTag("btn_allow_notifications")
                ) {
                    Text("Allow notifications", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = { showAllSet = true },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.5.dp, OnboardingBorderStroke),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = OnboardingInkBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .testTag("btn_skip_notifications")
                ) {
                    Text("Skip", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = OnboardingInkBlack)
                }
            }
        } else {
            val activelySpinning = !isApiKeyReady && !timedOutWaiting && (isActivatingKey || waitingForKeyToFinish)
            val showRecoveryOptions = !isApiKeyReady && (!activelySpinning || timedOutWaiting)

            // Final Screen: "You're all set!"
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    text = "You're all set!",
                    fontFamily = EditorialSerifFontFamily,
                    fontSize = 34.sp,
                    color = OnboardingInkBlack,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Here's what to expect...",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = OnboardingMutedText,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(20.dp))

                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF3EDF7)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "1. You won't see the Lifesaver Bubble right away.",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OnboardingInkBlack
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "2. Tap it when any text box is open to dictate with Gemini voice.",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OnboardingInkBlack
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "3. Press and hold it over any message to Reply, Translate, or fix Grammar.",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OnboardingInkBlack
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_lifebuoy_ring),
                                contentDescription = "Ready Lifesaver",
                                modifier = Modifier.size(64.dp)
                            )
                        }

                        if (!isApiKeyReady) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("onboarding_key_activation_status"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                if (activelySpinning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = OnboardingInkBlack
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                }
                                Text(
                                    text = when {
                                        activelySpinning ->
                                            "Activating your Rapcha 30frst voice key..."
                                        statusMessage.isNotBlank() -> statusMessage
                                        timedOutWaiting ->
                                            "Taking longer than expected. Open Google Page to finish, retry, or continue to the app."
                                        else -> "Tap below to finish activating your voice key."
                                    },
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (activelySpinning) OnboardingInkBlack else Color(0xFFB3261E),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Button(
                    onClick = {
                        if (isApiKeyReady) {
                            onFinish()
                        } else {
                            timedOutWaiting = false
                            waitingForKeyToFinish = true
                            onRetryKeySetup()
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.5.dp, OnboardingBorderStroke),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .testTag("btn_onboarding_finish")
                ) {
                    val buttonText = when {
                        isApiKeyReady -> "Finish"
                        activelySpinning -> "Activating Voice Key..."
                        timedOutWaiting || statusMessage.isNotBlank() -> "Retry Voice Key"
                        else -> "Activate Voice Key & Finish"
                    }
                    Text(
                        buttonText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                if (showRecoveryOptions && (onOpenGoogleBrowser != null || onContinueAnyway != null)) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onOpenGoogleBrowser != null) {
                            OutlinedButton(
                                onClick = onOpenGoogleBrowser,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.2.dp, OnboardingBorderStroke),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_onboarding_open_google")
                            ) {
                                Text(
                                    text = "Open Google Page",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = OnboardingInkBlack,
                                    maxLines = 1
                                )
                            }
                        }
                        if (onContinueAnyway != null) {
                            TextButton(
                                onClick = onContinueAnyway,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_onboarding_continue_anyway")
                            ) {
                                Text(
                                    text = "Continue to App",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = OnboardingMutedText,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
