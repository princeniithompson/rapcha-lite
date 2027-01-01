package com.princeniithompson.rapcha.ui

import android.content.Context
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.data.OnboardingRepository
import com.princeniithompson.rapcha.service.floating.CollapsedBubbleBoundsMath
import com.princeniithompson.rapcha.service.floating.PixelGlowPositionMath
import com.princeniithompson.rapcha.service.floating.TelescopeOverlayLayoutMath
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * Verifies Tier 3 Adaptive Ready requirements:
 * 1. Activity recreation mid-onboarding preserves the current onboarding stage, typed text, and
 *    practice progress without restarting or duplicating active recording.
 * 2. Floating bubble, Pixel Glow, and Telescope overlay bounds math re-clamps safely across
 *    foldable unfold -> fold and portrait <-> landscape transitions.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class AdaptiveStateRecreationTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork
        if (activeNetwork != null) {
            val caps = ShadowNetworkCapabilities.newInstance()
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(cm).setNetworkCapabilities(activeNetwork, caps)
        }
        OnboardingRepository.init(context)
        OnboardingRepository.resetOnboarding()
    }

    @Test
    fun sandbox_step_and_typed_text_survive_activity_recreation_without_duplicating_recording() {
        OnboardingRepository.setSavedStageName(OnboardingStage.SANDBOX.name)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("onboarding_sandbox_screen").assertIsDisplayed()

            // Focus input and enter text before rotation / fold recreation
            composeRule.onNodeWithTag("sandbox_native_input").performClick()
            composeRule.waitForIdle()
            composeRule.onNode(hasSetTextAction()).performTextInput("Hello foldable world")
            composeRule.waitForIdle()
            composeRule.onNode(hasSetTextAction()).assertTextContains("Hello foldable world")

            // Recreate Activity (simulates rotation, fold/unfold, or window resize)
            scenario.recreate()
            composeRule.waitForIdle()

            // Onboarding step and typed text both survive; recording overlay does not auto-start
            composeRule.onNodeWithTag("onboarding_sandbox_screen").assertIsDisplayed()
            composeRule.onNode(hasSetTextAction()).assertTextContains("Hello foldable world")
            composeRule.onNodeWithTag("onboarding_floating_container").assertDoesNotExist()
        }
    }

    @Test
    fun telescope_practice_step_and_locked_progress_survive_activity_recreation() {
        OnboardingRepository.setSavedStageName(OnboardingStage.TELESCOPE_PRACTICE.name)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("onboarding_telescope_practice_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("btn_telescope_tap_try")
                .assertIsDisplayed()
                .assertTextContains("Preview highlight")
                .performClick()
            composeRule.waitForIdle()

            // Tapping "Preview highlight" locks the target message and flips label to "Highlighted"
            composeRule.onNodeWithTag("btn_telescope_tap_try").assertTextContains("Highlighted")

            // Recreate Activity
            scenario.recreate()
            composeRule.waitForIdle()

            // Step and locked practice state survive recreation
            composeRule.onNodeWithTag("onboarding_telescope_practice_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("btn_telescope_tap_try").assertTextContains("Highlighted")
        }
    }

    @Test
    fun collapsed_bubble_reclamps_across_unfold_fold_and_landscape() {
        val density = 3.0f
        val windowSizePx = (80 * density).toInt() // 240 px

        // Start unfolded (2208x1840), right-snapped near the bottom
        val unfoldedXRight = CollapsedBubbleBoundsMath.restingX(
            screenWidthPx = 2208,
            windowSizePx = windowSizePx,
            density = density,
            snappedToRight = true
        )
        assertTrue(unfoldedXRight > 1500)

        // Fold to narrow cover display (1080x2400): bubble must snap cleanly inside 1080px width
        val (foldedX, foldedY) = CollapsedBubbleBoundsMath.clampForDisplayChange(
            currentY = 1750,
            windowSizePx = windowSizePx,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            density = density,
            snappedToRight = true,
            halfTucked = false
        )
        assertTrue("Folded X ($foldedX) must be >= 0", foldedX >= 0)
        assertTrue("Folded right edge must stay within 1080px", foldedX + windowSizePx <= 1080)
        assertEquals(1750, foldedY)

        // Rotate to short landscape (2400x1080): Y=1750 must clamp strictly inside 1080px height
        val (landX, landY) = CollapsedBubbleBoundsMath.clampForDisplayChange(
            currentY = 1750,
            windowSizePx = windowSizePx,
            screenWidthPx = 2400,
            screenHeightPx = 1080,
            density = density,
            snappedToRight = false,
            halfTucked = false
        )
        val topMinY = (36 * density).toInt()
        val bottomMaxY = 1080 - windowSizePx - (16 * density).toInt()
        assertTrue(landX in 0..(2400 - windowSizePx))
        assertTrue("Landscape Y ($landY) must clamp into [$topMinY, $bottomMaxY]", landY in topMinY..bottomMaxY)

        // Half-tucked state on right edge when folding to 1080px keeps half the ring on screen
        val (tuckedRightX, _) = CollapsedBubbleBoundsMath.clampForDisplayChange(
            currentY = 600,
            windowSizePx = windowSizePx,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            density = density,
            snappedToRight = true,
            halfTucked = true
        )
        assertEquals(1080 - windowSizePx / 2, tuckedRightX)
    }

    @Test
    fun pixel_glow_and_telescope_reclamp_safely_on_foldable_resize() {
        val density = 3.0f
        val marginPx = (16 * density).toInt()
        val maxPillPx = (390 * density).toInt()

        // Pixel Glow unfolded (2208x1840) -> folded cover (1080x2400) -> split-screen (900x1100)
        val splitWidth = PixelGlowPositionMath.computeConstantPillWidthPx(
            screenWidthPx = 900,
            horizontalMarginPx = marginPx,
            maxPillWidthPx = maxPillPx
        )
        assertTrue("Pill width ($splitWidth) must fit inside 900px split-screen", splitWidth <= 900 - 2 * marginPx)

        val splitPlacement = PixelGlowPositionMath.resolvePlacementForIme(
            imeVisible = false,
            imeTopPx = 0,
            imeBottomPx = 0,
            screenWidthPx = 900,
            screenHeightPx = 1100,
            pillWidthPx = splitWidth,
            windowHeightPx = 140,
            gapAboveFullImePx = 24,
            compactImeGapPx = 18,
            fullKeyboardMinHeightPx = 360,
            compactImeMinHeightPx = 120,
            horizontalMarginPx = marginPx,
            topInsetPx = 100,
            bottomInsetPx = 80,
            hasCustomFloatPos = true,
            savedFloatXRatio = 1.0f,
            savedFloatYRatio = 1.0f
        )
        assertTrue(splitPlacement.x >= 0 && splitPlacement.x + splitPlacement.width <= 900)
        assertTrue(splitPlacement.y >= 100 && splitPlacement.y + splitPlacement.height <= 1100 - 80)

        // Telescope action bar: unfolded (2208px) caps width at MAX_BAR_WIDTH_DP and centers,
        // then folding to narrow (1080px) shrinks width to fit and clamps Y into new height.
        val unfoldedHoriz = TelescopeOverlayLayoutMath.computeHorizontalPlacement(
            screenWidthPx = 2208,
            density = density
        )
        assertEquals((TelescopeOverlayLayoutMath.MAX_BAR_WIDTH_DP * density).toInt(), unfoldedHoriz.widthPx)
        assertEquals((2208 - unfoldedHoriz.widthPx) / 2, unfoldedHoriz.xPx)

        val foldedHoriz = TelescopeOverlayLayoutMath.computeHorizontalPlacement(
            screenWidthPx = 1080,
            density = density
        )
        assertTrue(foldedHoriz.xPx >= 0 && foldedHoriz.xPx + foldedHoriz.widthPx <= 1080)

        val clampedLandY = TelescopeOverlayLayoutMath.clampVerticalY(
            desiredY = 1900,
            windowHeightPx = 220,
            screenHeightPx = 1080,
            topInsetPx = 100,
            bottomInsetPx = 60
        )
        assertTrue(clampedLandY in 100..(1080 - 220 - 60))

        // On the small side of a foldable the box still finds the side with room.
        val topTarget = Rect(40, 120, 600, 220)
        val spot = com.princeniithompson.rapcha.service.floating.OneBoxRules.spotNextTo(
            messageTop = topTarget.top,
            messageBottom = topTarget.bottom,
            top = 100,
            bottom = 1080 - 60,
            density = density
        )
        assertEquals(com.princeniithompson.rapcha.service.floating.OneBoxRules.Side.BELOW, spot.side)
    }
}
