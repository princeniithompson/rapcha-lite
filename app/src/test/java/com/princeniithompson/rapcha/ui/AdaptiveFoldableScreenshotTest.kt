package com.princeniithompson.rapcha.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.screens.HomeScreen
import com.princeniithompson.rapcha.ui.screens.KeepAwakeScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingAccessibilityGuideScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingAppsShowcaseScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingGoogleHandoffScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingGoogleSignInScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingHeroWelcomeScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingHowItWorksScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingIntroScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingNotificationScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingOverlayPermissionScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingSandboxScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingStage
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingTelescopePracticeScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingTopBar
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import com.princeniithompson.rapcha.ui.theme.OnboardingCreamBackground
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Roborazzi adaptive layout screenshots for Home and every onboarding step across three
 * canonical window classes:
 * - Phone portrait (411 x 891 dp)
 * - Foldable 4:3 unfolded (841 x 701 dp)
 * - Square 1:1 unfolded (800 x 800 dp)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AdaptiveFoldableScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val outputDir = System.getProperty("rapcha.adaptive.shots.dir")
        ?: "src/test/snapshots/adaptive"

    private val sampleItems = listOf(
        RecentDictations.Item(1, "Running ten minutes late, start without me.", 1_700_000_000_000L),
        RecentDictations.Item(2, "Remember to send the invoice to Ama before Friday.", 1_699_999_940_000L)
    )

    private enum class ScreenTarget(val slug: String) {
        HOME("home"),
        WELCOME_HERO("onboarding_01_welcome_hero"),
        GOOGLE_SIGN_IN("onboarding_02_google_sign_in"),
        GOOGLE_AUTH_HANDOFF("onboarding_03_google_handoff"),
        INTRO("onboarding_04_intro"),
        HOW_IT_WORKS("onboarding_05_how_it_works"),
        APPS_SHOWCASE("onboarding_06_apps_showcase"),
        OVERLAY_PERMISSION("onboarding_07_overlay_permission"),
        KEEP_AWAKE("onboarding_08_keep_awake"),
        ACCESSIBILITY_GUIDE("onboarding_09_accessibility_guide"),
        SANDBOX("onboarding_10_sandbox"),
        TELESCOPE_PRACTICE("onboarding_11_telescope_practice"),
        NOTIFICATION_PERMISSION("onboarding_12_notification_permission"),
        ALL_SET("onboarding_13_all_set")
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
    fun capture_phone_portrait_411x891() {
        captureAllScreens(sizeTag = "phone_411x891")
    }

    @Test
    @Config(sdk = [36], qualifiers = "w841dp-h701dp-xhdpi")
    fun capture_foldable_4_3_unfolded_841x701() {
        captureAllScreens(sizeTag = "foldable_4_3_841x701")
    }

    @Test
    @Config(sdk = [36], qualifiers = "w800dp-h800dp-xhdpi")
    fun capture_square_1_1_unfolded_800x800() {
        captureAllScreens(sizeTag = "square_1_1_800x800")
    }

    private fun captureAllScreens(sizeTag: String) {
        var currentTarget by mutableStateOf(ScreenTarget.HOME)
        rule.mainClock.autoAdvance = false

        rule.setContent {
            MyApplicationTheme(darkTheme = false, dynamicColor = false) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    androidx.compose.runtime.key(currentTarget) {
                        RenderTarget(currentTarget)
                    }
                }
            }
        }

        for (target in ScreenTarget.entries) {
            rule.runOnIdle { currentTarget = target }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(320L)
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.onRoot().captureRoboImage("$outputDir/${sizeTag}_${target.slug}.png")
        }
    }

    @Composable
    private fun OnboardingStepChrome(
        stage: OnboardingStage,
        content: @Composable () -> Unit
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(OnboardingCreamBackground)
                .safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = AdaptiveContentMaxWidth)
                    .fillMaxSize()
            ) {
                OnboardingTopBar(
                    currentSegment = stage.progressIndex,
                    totalSegments = OnboardingStage.TOTAL_PROGRESS_SEGMENTS
                )
                content()
            }
        }
    }

    @Composable
    private fun RenderTarget(target: ScreenTarget) {
        when (target) {
            ScreenTarget.HOME -> {
                HomeScreen(
                    activeChrome = BubbleChromeStyle.ORIGINAL,
                    onChooseChrome = {},
                    totals = DictationStats.Totals(words = 1240, seconds = 600),
                    recentItems = sampleItems,
                    keepAwakeNeedsFix = false,
                    onOpenMenu = {},
                    onOpenKeepAwake = {},
                    autoScroll = false,
                    initialPage = 0
                )
            }
            ScreenTarget.WELCOME_HERO -> {
                OnboardingHeroWelcomeScreen(onGetStarted = {})
            }
            ScreenTarget.GOOGLE_SIGN_IN -> {
                OnboardingGoogleSignInScreen(onContinueWithGoogle = {})
            }
            ScreenTarget.GOOGLE_AUTH_HANDOFF -> {
                OnboardingGoogleHandoffScreen(
                    email = "alex@example.com",
                    onOpenRapcha = {},
                    onUseAnotherAccount = {}
                )
            }
            ScreenTarget.INTRO -> {
                OnboardingStepChrome(OnboardingStage.INTRO) {
                    OnboardingIntroScreen(onNext = {})
                }
            }
            ScreenTarget.HOW_IT_WORKS -> {
                OnboardingStepChrome(OnboardingStage.HOW_IT_WORKS) {
                    OnboardingHowItWorksScreen(onNext = {})
                }
            }
            ScreenTarget.APPS_SHOWCASE -> {
                OnboardingStepChrome(OnboardingStage.APPS_SHOWCASE) {
                    OnboardingAppsShowcaseScreen(onNext = {})
                }
            }
            ScreenTarget.OVERLAY_PERMISSION -> {
                OnboardingStepChrome(OnboardingStage.OVERLAY_PERMISSION) {
                    OnboardingOverlayPermissionScreen(
                        canDrawOverlays = false,
                        onNext = {}
                    )
                }
            }
            ScreenTarget.KEEP_AWAKE -> {
                OnboardingStepChrome(OnboardingStage.KEEP_AWAKE) {
                    KeepAwakeScreen(
                        isOnboarding = true,
                        onContinue = {}
                    )
                }
            }
            ScreenTarget.ACCESSIBILITY_GUIDE -> {
                OnboardingStepChrome(OnboardingStage.ACCESSIBILITY_GUIDE) {
                    OnboardingAccessibilityGuideScreen(
                        isAccessibilityConnected = false,
                        onNext = {}
                    )
                }
            }
            ScreenTarget.SANDBOX -> {
                OnboardingStepChrome(OnboardingStage.SANDBOX) {
                    OnboardingSandboxScreen(onComplete = {})
                }
            }
            ScreenTarget.TELESCOPE_PRACTICE -> {
                OnboardingStepChrome(OnboardingStage.TELESCOPE_PRACTICE) {
                    OnboardingTelescopePracticeScreen(
                        isApiKeyReady = true,
                        onComplete = {}
                    )
                }
            }
            ScreenTarget.NOTIFICATION_PERMISSION -> {
                OnboardingStepChrome(OnboardingStage.NOTIFICATION_PERMISSION) {
                    OnboardingNotificationScreen(
                        isApiKeyReady = true,
                        isActivatingKey = false,
                        statusMessage = "",
                        onRetryKeySetup = {},
                        onOpenGoogleBrowser = {},
                        onContinueAnyway = {},
                        onFinish = {},
                        initialShowAllSet = false
                    )
                }
            }
            ScreenTarget.ALL_SET -> {
                OnboardingStepChrome(OnboardingStage.ALL_SET) {
                    OnboardingNotificationScreen(
                        isApiKeyReady = true,
                        isActivatingKey = false,
                        statusMessage = "",
                        onRetryKeySetup = {},
                        onOpenGoogleBrowser = {},
                        onContinueAnyway = {},
                        onFinish = {},
                        initialShowAllSet = true
                    )
                }
            }
        }
    }
}
