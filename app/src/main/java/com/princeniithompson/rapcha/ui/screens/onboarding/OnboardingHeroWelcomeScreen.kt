package com.princeniithompson.rapcha.ui.screens.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Standalone entry for the opening 3D pouch reveal stage.
 * Preserved for direct previews and adaptive screenshot tests.
 */
@Composable
fun OnboardingHeroWelcomeScreen(
    onGetStarted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val filamentResources = rememberOnboardingFilamentResources()
    PackageRevealStage(
        completedSteps = emptySet(),
        onOpened = onGetStarted,
        onClose = onGetStarted,
        modifier = modifier,
        filamentResources = filamentResources
    )
}
