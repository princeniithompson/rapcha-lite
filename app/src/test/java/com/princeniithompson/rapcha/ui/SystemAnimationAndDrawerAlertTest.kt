package com.princeniithompson.rapcha.ui

import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.service.floating.ScreenEdgeGlowMath
import com.princeniithompson.rapcha.service.floating.TelescopeMultiSelectOverlay
import com.princeniithompson.rapcha.ui.components.HamburgerMenuButton
import com.princeniithompson.rapcha.ui.components.overlay.wallClockLerp
import com.princeniithompson.rapcha.ui.components.overlay.wallClockRestartFraction
import com.princeniithompson.rapcha.ui.components.overlay.wallClockReverseFraction
import com.princeniithompson.rapcha.ui.protection.SystemAnimationStatus
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemAnimationAndDrawerAlertTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SystemAnimationStatus.overrideForTest = null
        SystemAnimationStatus.manufacturerOverrideForTest = null
        SystemAnimationStatus.activityStarterForTest = null
        SystemAnimationStatus.toastPresenterForTest = null
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
    }

    @After
    fun tearDown() {
        SystemAnimationStatus.overrideForTest = null
        SystemAnimationStatus.manufacturerOverrideForTest = null
        SystemAnimationStatus.activityStarterForTest = null
        SystemAnimationStatus.toastPresenterForTest = null
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
    }

    @Test
    fun systemAnimationStatus_detectsZeroScaleAndFormatsBadgeCounts() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        assertFalse(SystemAnimationStatus.isSystemAnimationsDisabled(context))

        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0.5f)
        assertFalse(SystemAnimationStatus.isSystemAnimationsDisabled(context))

        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        assertTrue(SystemAnimationStatus.isSystemAnimationsDisabled(context))

        assertEquals("", SystemAnimationStatus.formatBadgeCount(0))
        assertEquals("", SystemAnimationStatus.formatBadgeCount(-2))
        assertEquals("1", SystemAnimationStatus.formatBadgeCount(1))
        assertEquals("8", SystemAnimationStatus.formatBadgeCount(8))
        assertEquals("99", SystemAnimationStatus.formatBadgeCount(99))
        assertEquals("99+", SystemAnimationStatus.formatBadgeCount(100))
    }

    @Test
    fun openReduceAnimationsSettings_opensColorAndMotionDirectlyOnPixel_andFallsBackWithOemGuideOnSamsungAndXiaomi() {
        // Simulate Accessibility "Remove animations" (all 3 scales = 0)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, 0f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 0f)

        // 1. Pixel / AOSP: directly launches ACCESSIBILITY_COLOR_MOTION_SETTINGS with toggle highlight
        SystemAnimationStatus.manufacturerOverrideForTest = "Google"
        val pixelIntents = mutableListOf<android.content.Intent>()
        var shownToast: String? = null
        SystemAnimationStatus.activityStarterForTest = { intent ->
            pixelIntents += intent
            true
        }
        SystemAnimationStatus.toastPresenterForTest = { shownToast = it }

        SystemAnimationStatus.openReduceAnimationsSettings(context)
        assertEquals(1, pixelIntents.size)
        assertEquals(SystemAnimationStatus.ACTION_COLOR_AND_MOTION_SETTINGS, pixelIntents[0].action)
        assertEquals(
            "toggle_disable_animations",
            pixelIntents[0].getStringExtra(SystemAnimationStatus.EXTRA_FRAGMENT_ARG_KEY)
        )
        assertEquals(null, shownToast)

        // 2. Samsung fallback when direct Color & motion isn't exported: opens Accessibility with Samsung key + Vision enhancements guide
        SystemAnimationStatus.manufacturerOverrideForTest = "samsung"
        val samsungIntents = mutableListOf<android.content.Intent>()
        shownToast = null
        SystemAnimationStatus.activityStarterForTest = { intent ->
            samsungIntents += intent
            intent.action == Settings.ACTION_ACCESSIBILITY_SETTINGS
        }
        SystemAnimationStatus.openReduceAnimationsSettings(context)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, samsungIntents.last().action)
        assertEquals(
            "visibility_enhancement_preference",
            samsungIntents.last().getStringExtra(SystemAnimationStatus.EXTRA_FRAGMENT_ARG_KEY)
        )
        assertTrue(shownToast?.contains("Vision enhancements") == true)

        // 3. Xiaomi / Redmi fallback: opens Accessibility with Vision guide
        SystemAnimationStatus.manufacturerOverrideForTest = "Xiaomi"
        shownToast = null
        SystemAnimationStatus.openReduceAnimationsSettings(context)
        assertTrue(shownToast?.contains("Vision") == true)

        // 4. Developer-options-only disable (window scale still 1f): opens Developer options directly
        Settings.Global.putFloat(context.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f)
        val devIntents = mutableListOf<android.content.Intent>()
        SystemAnimationStatus.activityStarterForTest = { intent ->
            devIntents += intent
            true
        }
        SystemAnimationStatus.openReduceAnimationsSettings(context)
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, devIntents.first().action)
        assertEquals(
            "animator_duration_scale",
            devIntents.first().getStringExtra(SystemAnimationStatus.EXTRA_FRAGMENT_ARG_KEY)
        )
    }

    @Test
    fun wallClockMath_advancesMonotonicallyAndWrapsCleanly() {
        assertEquals(0f, wallClockRestartFraction(0L, 1000L), 0.001f)
        assertEquals(0.5f, wallClockRestartFraction(500L, 1000L), 0.001f)
        assertEquals(0.25f, wallClockRestartFraction(1250L, 1000L), 0.001f)

        val peak = wallClockReverseFraction(500L, 500L)
        val start = wallClockReverseFraction(0L, 500L)
        val end = wallClockReverseFraction(1000L, 500L)
        assertEquals(0f, start, 0.001f)
        assertEquals(1f, peak, 0.001f)
        assertEquals(0f, end, 0.001f)

        assertEquals(15f, wallClockLerp(10f, 20f, 0.5f), 0.001f)
    }

    @Test
    fun telescopeMultiSelectCanvas_animatesOpeningScanAndCloseEvenWhenAnimatorScaleIsZero() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)

        val canvasView = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = context,
            onNodeTapped = {},
            onSwipeToScroll = {},
            onPaletteChanged = {}
        )
        canvasView.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(2400, android.view.View.MeasureSpec.EXACTLY)
        )
        canvasView.layout(0, 0, 1080, 2400)

        canvasView.startOpeningAnimation(skipOpening = false)
        canvasView.launchPendingAnimationIfReadyForTest()
        shadowOf(Looper.getMainLooper()).idleFor(1_500L, TimeUnit.MILLISECONDS)

        assertTrue(
            "Opening + laser scan clock must advance past SCAN_START_MS even at 0x scale, got ${canvasView.currentElapsedMsForTest}",
            canvasView.currentElapsedMsForTest >= ScreenEdgeGlowMath.SCAN_START_MS
        )

        var closeCompleted = false
        canvasView.playCloseAnimation { closeCompleted = true }
        shadowOf(Looper.getMainLooper()).idleFor(ScreenEdgeGlowMath.CLOSE_DURATION_MS + 100L, TimeUnit.MILLISECONDS)
        assertTrue("Close animation must complete via Choreographer even at 0x scale", closeCompleted)
        canvasView.release()
    }

    @Test
    fun hamburgerMenuButton_showsRedBadgeOnlyWhenAlertCountPositive() {
        var clicked = false
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                HamburgerMenuButton(
                    alertCount = 1,
                    onClick = { clicked = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hamburger_alert_badge", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("hamburger_menu_button").performClick()
        composeTestRule.mainClock.advanceTimeBy(700L)
        composeTestRule.waitForIdle()
        assertTrue(clicked)
    }

    @Test
    fun hamburgerMenuButton_hidesBadgeWhenAlertCountIsZero() {
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                HamburgerMenuButton(
                    alertCount = 0,
                    onClick = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hamburger_alert_badge", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun drawerAlertCard_onlyAppearsWhenAnimationsOffAndTriggersCallback() {
        var openedSettings = false
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                SettingsContent(
                    apiKey = "test-key",
                    apiKeyConfigured = true,
                    signedInEmail = "prince@example.com",
                    isProvisioning = false,
                    vocabularyCount = 0,
                    dictionarySelected = false,
                    keepAwakeNeedsFix = false,
                    isBubbleEnabled = true,
                    hasOverlayPermission = true,
                    isAccessibilityConnected = true,
                    onSaveApiKey = {},
                    onAutoGetWithGoogle = {},
                    onOpenWelcomeTour = {},
                    onOpenDictionary = {},
                    onOpenKeepAwake = {},
                    onBubbleToggle = {},
                    onGrantOverlay = {},
                    onTurnOnAccessibility = {},
                    systemAnimationsDisabled = true,
                    onOpenAnimationSettings = { openedSettings = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_animations_off_alert").assertIsDisplayed()
        composeTestRule.onNodeWithText("Animations off").assertIsDisplayed()
        composeTestRule.onNodeWithText("Tap to turn phone animations on.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_animations_off_alert").performClick()
        assertTrue(openedSettings)
    }

    @Test
    fun drawerAlertCard_isHiddenWhenPhoneAnimationsAreOn() {
        composeTestRule.setContent {
            MyApplicationTheme(dynamicColor = false) {
                SettingsContent(
                    apiKey = "test-key",
                    apiKeyConfigured = true,
                    signedInEmail = "prince@example.com",
                    isProvisioning = false,
                    vocabularyCount = 0,
                    dictionarySelected = false,
                    keepAwakeNeedsFix = false,
                    isBubbleEnabled = true,
                    hasOverlayPermission = true,
                    isAccessibilityConnected = true,
                    onSaveApiKey = {},
                    onAutoGetWithGoogle = {},
                    onOpenWelcomeTour = {},
                    onOpenDictionary = {},
                    onOpenKeepAwake = {},
                    onBubbleToggle = {},
                    onGrantOverlay = {},
                    onTurnOnAccessibility = {},
                    systemAnimationsDisabled = false
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_animations_off_alert").assertDoesNotExist()
    }
}
