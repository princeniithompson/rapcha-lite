package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.net.ConnectivityManager
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

/** "Hide in landscape" and "Hide when internet is off". Never change a test to make it green. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RingRulesTest {

    private lateinit var app: Context
    private lateinit var bubble: FloatingOverlayWindowManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        reset()
        bubble = FloatingOverlayWindowManager(app)
        bubble.initOverlay(onRingClick = {}, onCancelClick = {}, onCompleteClick = {})
        letTimePass()
    }

    @After
    fun tearDown() {
        bubble.onDestroy()
        reset()
    }

    private fun reset() {
        FloatingBubbleManager.notifyKeyboardVisibility(false)
        FloatingBubbleManager.setAlwaysOnScreen(app, false)
        FloatingBubbleManager.setHideInLandscape(app, true)
        FloatingBubbleManager.setHideWhenOffline(app, true)
        FloatingBubbleManager.setInternetOff(false)
        FloatingBubbleManager.setSideways(false)
    }

    private fun letTimePass(ms: Long = 400L) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun keyboard(open: Boolean) {
        FloatingBubbleManager.notifyKeyboardVisibility(open)
        bubble.onKeyboardVisibilityChanged(isVisible = open, isSessionActive = false)
        letTimePass()
    }

    private fun internet(on: Boolean) {
        FloatingBubbleManager.setInternetOff(!on)
        if (on) bubble.onRingRulesChanged()
        letTimePass()
    }

    private fun turn(sideways: Boolean) {
        FloatingBubbleManager.setSideways(sideways)
        bubble.onRingRulesChanged()
        letTimePass()
    }

    private fun alwaysOn(on: Boolean) {
        FloatingBubbleManager.setAlwaysOnScreen(app, on)
        bubble.onRingRulesChanged()
        letTimePass()
    }

    private val ringIsHere get() = bubble.overlayView?.visibility == View.VISIBLE

    @Test
    fun withoutInternetTheRingDoesNotCome_andWithInternetItComesByItself() {
        internet(on = false)
        keyboard(open = true)
        assertFalse("No internet, no ring", ringIsHere)
        assertFalse("The watchdog must not bring it either", bubble.shouldBeVisible())
        internet(on = true)
        assertTrue("The keyboard is still open, so it comes by itself", ringIsHere)
    }

    @Test
    fun alwaysOnAlsoWaitsForInternet() {
        internet(on = false)
        alwaysOn(true)
        assertFalse(ringIsHere)
        bubble.updateOverlayVisibility(isSessionActive = false)
        bubble.restoreOverlayVisibility(isKeyboardOpen = false)
        letTimePass()
        assertFalse(ringIsHere)
        internet(on = true)
        assertTrue(ringIsHere)
    }

    @Test
    fun aRingThatIsHereStaysWhenTheInternetGoesOff() {
        keyboard(open = true)
        assertTrue(ringIsHere)
        internet(on = false)
        letTimePass(4_000L)
        assertTrue("It stays", ringIsHere)
        keyboard(open = false)
        assertFalse("The keyboard closed, so it goes as always", ringIsHere)
        keyboard(open = true)
        assertFalse("Now it waits for internet", ringIsHere)
    }

    @Test
    fun sidewaysOnlyTheKeyboardBringsTheRing() {
        alwaysOn(true)
        assertTrue(ringIsHere)
        turn(sideways = true)
        assertFalse("A game: no ring", ringIsHere)
        keyboard(open = true)
        assertTrue("The chat of the game: the ring comes", ringIsHere)
        keyboard(open = false)
        assertFalse(ringIsHere)
        turn(sideways = false)
        assertTrue("Upright again: Always on is back", ringIsHere)
    }

    @Test
    fun sidewaysWithoutInternetTheKeyboardDoesNotBringIt() {
        alwaysOn(true)
        turn(sideways = true)
        internet(on = false)
        keyboard(open = true)
        assertFalse(ringIsHere)
        internet(on = true)
        assertTrue(ringIsHere)
    }

    @Test
    fun aTalkIsNeverInterrupted() {
        alwaysOn(true)
        keyboard(open = true)
        bubble.overlayRecording.value = true
        bubble.expandPanel()
        letTimePass()
        internet(on = false)
        turn(sideways = true)
        FloatingBubbleManager.notifyKeyboardVisibility(false)
        bubble.onKeyboardVisibilityChanged(isVisible = false, isSessionActive = true)
        letTimePass()
        assertTrue(ringIsHere)
        assertTrue(bubble.overlayExpanded.value)

        // The talk ends. The phone is sideways and the keyboard is closed, so now the ring goes.
        bubble.overlayRecording.value = false
        bubble.collapsePanel()
        bubble.updateOverlayVisibility(isSessionActive = false)
        letTimePass()
        assertFalse(ringIsHere)
    }

    @Test
    fun withTheSwitchesOffEverythingIsLikeBefore() {
        FloatingBubbleManager.setHideWhenOffline(app, false)
        internet(on = false)
        keyboard(open = true)
        assertTrue(ringIsHere)
        keyboard(open = false)

        alwaysOn(true)
        FloatingBubbleManager.setHideInLandscape(app, false)
        turn(sideways = true)
        assertTrue(ringIsHere)
    }

    @Test
    fun alwaysOnTurnsOnHideInLandscape_butTheUserCanTurnItOff() {
        FloatingBubbleManager.setHideInLandscape(app, false)
        FloatingBubbleManager.setAlwaysOnScreen(app, true)
        assertTrue(FloatingBubbleManager.hideInLandscape.value)
        FloatingBubbleManager.setHideInLandscape(app, false)
        FloatingBubbleManager.setAlwaysOnScreen(app, true)
        assertFalse("It was on already, so the choice of the user stays", FloatingBubbleManager.hideInLandscape.value)
    }

    @Test
    fun theRingThatSaysFixMeStaysAwayFromGamesToo() {
        fun shows(sideways: Boolean, keyboard: Boolean = false) = RingRules.shouldShow(
            busy = false, keyboard = keyboard, alwaysOn = false, needsRepair = true, sideways = sideways, hideSideways = true,
            internetOff = false, hideWhenOff = true, isHere = false
        )
        assertTrue(shows(sideways = false))
        assertFalse(shows(sideways = true))
        assertTrue(shows(sideways = true, keyboard = true))
    }

    @Test
    fun lockingThePhoneClearsARingWithoutInternet_butNeverATalk() {
        assertTrue(RingRules.leavesWithTheScreen(internetOff = true, hideWhenOff = true, busy = false))
        assertFalse(RingRules.leavesWithTheScreen(internetOff = true, hideWhenOff = true, busy = true))
        assertFalse(RingRules.leavesWithTheScreen(internetOff = true, hideWhenOff = false, busy = false))
        assertFalse(RingRules.leavesWithTheScreen(internetOff = false, hideWhenOff = true, busy = false))
    }

    @Test
    fun theRingGoesBackToItsOldHeight() {
        val height = UprightHeight()
        assertNull(height.turned(sideways = true, savedY = 1500))
        assertEquals(1500, height.turned(sideways = false, savedY = 700))
        assertNull("Only one time", height.turned(sideways = false, savedY = 900))
    }

    @Test
    fun theWatchKnowsMobileDataAndWifi() {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val phone = shadowOf(manager)
        phone.clearAllNetworks()
        val before = phone.networkCallbacks.toSet()
        val told = ArrayList<Boolean>()
        val watch = InternetWatch(app) { off -> told += off }
        watch.start()
        assertTrue("Nothing is connected", watch.isOff)
        val callback = (phone.networkCallbacks - before).single()
        val mobile = ShadowNetwork.newInstance(1)
        val wifi = ShadowNetwork.newInstance(2)

        callback.onAvailable(mobile)
        letTimePass()
        assertEquals(listOf(false), told)
        callback.onAvailable(wifi)
        callback.onLost(mobile)
        letTimePass()
        assertFalse("Wi-Fi is still there", watch.isOff)
        callback.onLost(wifi)
        callback.onAvailable(mobile)
        letTimePass()
        assertEquals("A change from Wi-Fi to mobile data in one moment is not 'off'", listOf(false), told)
        callback.onLost(mobile)
        letTimePass()
        assertEquals(listOf(false, true), told)
        assertTrue(watch.isReallyOff())

        watch.stop()
        assertTrue(phone.networkCallbacks.none { it === callback })
    }
}
