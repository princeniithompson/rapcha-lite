package com.princeniithompson.rapcha.ui

import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.service.floating.ScanMath
import com.princeniithompson.rapcha.service.floating.ScreenTextNode
import com.princeniithompson.rapcha.service.floating.TelescopeMultiSelectOverlay
import com.princeniithompson.rapcha.service.floating.VisibleMultiSelectBox
import com.princeniithompson.rapcha.ui.components.HamburgerMenuButton
import com.princeniithompson.rapcha.ui.components.alertBadge
import com.princeniithompson.rapcha.ui.components.overlay.wallClockLerp
import com.princeniithompson.rapcha.ui.components.overlay.wallClockRestartFraction
import com.princeniithompson.rapcha.ui.components.overlay.wallClockReverseFraction
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import org.junit.After
import org.junit.Assert.assertEquals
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
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
    }

    @After
    fun tearDown() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
    }

    @Test
    fun alertBadge_showsShortNumbers() {
        assertEquals("", alertBadge(0))
        assertEquals("", alertBadge(-2))
        assertEquals("1", alertBadge(1))
        assertEquals("99", alertBadge(99))
        assertEquals("99+", alertBadge(100))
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
    fun manyScanLine_runsToItsEndEvenWhenAnimatorScaleIsZero() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)

        val layer = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = context,
            onNodeTapped = {},
            onSwipeToScroll = {}
        )
        layer.layout(0, 0, 1080, 2400)
        val message = ScreenTextNode("Did you buy the watermelon?", android.graphics.Rect(60, 2000, 900, 2100))
        layer.setBoxes(listOf(VisibleMultiSelectBox(message, null, null)))
        layer.startScan(ScanMath.FIRST_MS)
        val canvas = android.graphics.Canvas(
            android.graphics.Bitmap.createBitmap(1080, 2400, android.graphics.Bitmap.Config.ARGB_8888)
        )
        layer.renderAt(canvas, 1080, 2400, android.os.SystemClock.uptimeMillis())
        assertEquals("The line around the message waits for the scan line", 0, layer.lastRenderedOutlineCount)

        shadowOf(Looper.getMainLooper())
            .idleFor(ScanMath.FIRST_MS + ScanMath.LINE_IN_MS + 50L, TimeUnit.MILLISECONDS)
        layer.renderAt(canvas, 1080, 2400, android.os.SystemClock.uptimeMillis())
        assertEquals("The message must have its line in the end", 1, layer.lastRenderedOutlineCount)
        layer.release()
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
}
