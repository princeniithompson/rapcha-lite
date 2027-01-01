package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import com.materialkolor.hct.Hct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** "Many": picking more than one message. The rules, the thin lines, the numbers and the scan line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-hdpi")
class TelescopeMultiSelectTest {

    private val screenW = 1080
    private val screenH = 2400

    private fun TelescopeMultiSelectController.see(vararg nodes: ScreenTextNode) =
        updateVisibleNodes(screenNodes = nodes.toList(), screenWidth = screenW, screenHeight = screenH)

    // ───────────────────────────── picking ─────────────────────────────

    @Test
    fun nothingIsPickedAtTheStart_andTheNumbersFollowTheTaps() {
        val msg1 = ScreenTextNode("Good morning!", Rect(60, 1100, 920, 1260))
        val msg2 = ScreenTextNode("Did you buy the watermelon?", Rect(60, 1300, 650, 1410))
        val msg3 = ScreenTextNode("We eat the pineapple later", Rect(60, 1450, 800, 1560))

        val controller = TelescopeMultiSelectController()
        controller.start()
        val first = controller.see(msg1, msg2, msg3)
        assertEquals(3, first.size)
        assertTrue("Nothing may be picked at the start", first.all { it.selectionOrder == null })
        assertEquals("", controller.combinedText())

        // From the bottom to the top: the numbers and the text follow the taps, not the screen.
        assertTrue(controller.toggleNode(msg3))
        assertTrue(controller.toggleNode(msg1))
        assertTrue(controller.toggleNode(msg2))
        assertEquals(listOf(2, 3, 1), controller.buildVisibleBoxes().map { it.selectionOrder })
        assertEquals(
            "We eat the pineapple later\nGood morning!\nDid you buy the watermelon?",
            controller.combinedText()
        )

        // One less: the others move up.
        assertFalse(controller.toggleNode(msg1))
        assertEquals(listOf(null, 2, 1), controller.buildVisibleBoxes().map { it.selectionOrder })
        assertEquals("We eat the pineapple later\nDid you buy the watermelon?", controller.combinedText())
    }

    @Test
    fun restoreStartsWithTheSamePicks() {
        val controller = TelescopeMultiSelectController()
        controller.start()
        val a = ScreenTextNode("Good morning!", Rect(60, 1100, 920, 1260))
        val b = ScreenTextNode("Did you buy the watermelon?", Rect(60, 1300, 650, 1410))
        controller.see(a, b)
        controller.toggleNode(b)
        controller.toggleNode(a)
        val picks = controller.picked()

        val again = TelescopeMultiSelectController()
        again.start(picks)
        assertEquals(listOf(2, 1), again.see(a, b).map { it.selectionOrder })
    }

    @Test
    fun undoInTheListBringsBackTheSameNumbers() {
        val a = ScreenTextNode("one", Rect(60, 1100, 920, 1260))
        val b = ScreenTextNode("two", Rect(60, 1300, 650, 1410))
        val c = ScreenTextNode("three", Rect(60, 1450, 800, 1560))
        val controller = TelescopeMultiSelectController()
        controller.start()
        controller.see(a, b, c)
        controller.toggleNode(a)
        controller.toggleNode(b)
        controller.toggleNode(c)
        controller.setListExpanded(true)
        val before = controller.picked()
        assertTrue(controller.removeSelectedById(before[1].id))
        assertEquals(listOf(1, null, 2), controller.buildVisibleBoxes().map { it.selectionOrder })
        controller.restoreSelection(before, listOpen = true)
        assertEquals(listOf(1, 2, 3), controller.buildVisibleBoxes().map { it.selectionOrder })
        assertTrue(controller.snapshotUiState().isListExpanded)
    }

    @Test
    fun emptyListCanNotBeOpen() {
        val controller = TelescopeMultiSelectController()
        controller.start()
        controller.toggleListExpanded()
        assertFalse(controller.snapshotUiState().isListExpanded)
        val a = ScreenTextNode("one", Rect(60, 1100, 920, 1260))
        controller.see(a)
        controller.toggleNode(a)
        controller.toggleListExpanded()
        assertTrue(controller.snapshotUiState().isListExpanded)
        controller.clearAll()
        assertFalse(controller.snapshotUiState().isListExpanded)
    }

    @Test
    fun scrollAndOffScreenUnselect_restoresHighlightsWhenScrollingBack() {
        val bottom1 = ScreenTextNode("Are you free tonight?", Rect(60, 1400, 720, 1510))
        val bottom2 = ScreenTextNode("Where are the keys?", Rect(60, 1550, 880, 1660))
        val bottom3 = ScreenTextNode("Let me know before 7", Rect(60, 1700, 760, 1810))
        val top1 = ScreenTextNode("We talked about the car", Rect(60, 420, 900, 530))
        val top2 = ScreenTextNode("He left them with you", Rect(60, 570, 880, 680))

        val controller = TelescopeMultiSelectController()
        controller.start()
        controller.see(bottom1, bottom2, bottom3)
        assertTrue(controller.toggleNode(bottom1))
        assertTrue(controller.toggleNode(bottom2))
        assertTrue(controller.toggleNode(bottom3))

        controller.setListExpanded(true)
        controller.setScrollMode(true)
        assertTrue(controller.snapshotUiState().isScrollMode)
        assertFalse("The list closes while scrolling", controller.snapshotUiState().isListExpanded)

        val topBoxes = controller.see(top1, top2)
        controller.setScrollMode(false)
        assertTrue(topBoxes.all { it.selectionOrder == null })
        assertTrue(controller.toggleNode(top1))
        assertTrue(controller.toggleNode(top2))
        assertEquals(5, controller.picked().size)

        // Taken away in the list while it is not on the screen.
        assertTrue(controller.removeSelectedById(controller.picked()[1].id))
        assertEquals(listOf(1, null, 2), controller.see(bottom1, bottom2, bottom3).map { it.selectionOrder })
        assertEquals(
            "Are you free tonight?\nLet me know before 7\nWe talked about the car\nHe left them with you",
            controller.combinedText()
        )
    }

    @Test
    fun theSameMessageAtAnotherPlaceKeepsItsNumber() {
        val controller = TelescopeMultiSelectController()
        controller.start()
        val before = ScreenTextNode("Did you buy the watermelon?", Rect(60, 620, 900, 740))
        controller.see(before)
        assertTrue(controller.toggleNode(before))
        // The chat moved down because the keyboard closed.
        val after = ScreenTextNode("Did you buy the watermelon?", Rect(60, 1420, 900, 1540))
        val other = ScreenTextNode("Yes, two", Rect(60, 1600, 780, 1710))
        assertEquals(listOf(1, null), controller.see(after, other).map { it.selectionOrder })
    }

    @Test
    fun duplicateIdenticalMessages_selectAndUnselectIndependently() {
        val firstOk = ScreenTextNode("Ok", Rect(60, 800, 260, 900))
        val secondOk = ScreenTextNode("Ok", Rect(60, 1100, 260, 1200))

        val controller = TelescopeMultiSelectController()
        controller.start()
        controller.see(firstOk, secondOk)
        assertTrue(controller.toggleNode(secondOk))
        assertEquals(listOf(null, 1), controller.buildVisibleBoxes().map { it.selectionOrder })
        assertTrue(controller.toggleNode(firstOk))
        assertEquals(listOf(2, 1), controller.buildVisibleBoxes().map { it.selectionOrder })
        assertFalse(controller.toggleNode(secondOk))
        assertEquals(listOf(1, null), controller.buildVisibleBoxes().map { it.selectionOrder })
    }

    @Test
    fun filterSelectableNodes_skipsTimestampsAndRedundantWrappers() {
        val timestamp = ScreenTextNode("11:33 AM", Rect(700, 1210, 880, 1250))
        val innerMsg = ScreenTextNode("See you soon", Rect(80, 1120, 620, 1200))
        val outerWrapper = ScreenTextNode("See you soon", Rect(40, 1100, 900, 1260))
        val topBarNode = ScreenTextNode("WhatsApp", Rect(100, 80, 420, 160))

        val filtered = TelescopeMultiSelectPolicy.filterSelectableNodes(
            nodes = listOf(timestamp, outerWrapper, innerMsg, topBarNode),
            screenWidth = screenW,
            screenHeight = screenH,
            topExcludeBottomPx = 200
        )

        assertEquals(1, filtered.size)
        assertEquals(innerMsg.bounds, filtered[0].bounds)
    }

    @Test
    fun hitTestNode_prefersExactTightestNodeAndSupportsHitSlop() {
        val smallInner = ScreenTextNode("Hi", Rect(100, 500, 260, 580))
        val largerOuter = ScreenTextNode("Hi there", Rect(80, 480, 600, 620))

        val exactHit = TelescopeMultiSelectPolicy.hitTestNode(
            nodes = listOf(largerOuter, smallInner),
            rawX = 150,
            rawY = 540,
            hitSlopPx = 20
        )
        assertEquals(smallInner, exactHit)

        val isolated = ScreenTextNode("One line", Rect(100, 900, 400, 950))
        val slopHit = TelescopeMultiSelectPolicy.hitTestNode(
            nodes = listOf(isolated),
            rawX = 200,
            rawY = 965,
            hitSlopPx = 24
        )
        assertEquals(isolated, slopHit)
    }

    @Test
    fun theBoxKeepsItsWidthOnPhonesAndTablets() {
        val phone = TelescopeOverlayLayoutMath.computeHorizontalPlacement(screenWidthPx = 1080, density = 3.0f)
        assertEquals(1080 - 72, phone.widthPx)
        assertEquals(36, phone.xPx)
        val tablet = TelescopeOverlayLayoutMath.computeHorizontalPlacement(screenWidthPx = 2560, density = 2.0f)
        assertEquals(1120, tablet.widthPx)
        assertEquals((2560 - 1120) / 2, tablet.xPx)
    }

    @Test
    fun pickModeGesturePolicy_blocksAccidentalTouchesAndAcceptsDeliberateGestures() {
        val touchSlop = 24f
        val density = 3.0f

        // Jittery small move or diagonal drag must NOT exit Pick mode into Scroll mode
        assertFalse(PickModeGesturePolicy.isDeliberateSwipeToScroll(dxPx = 8f, dyPx = 40f, touchSlopPx = touchSlop, density = density))
        assertFalse(PickModeGesturePolicy.isDeliberateSwipeToScroll(dxPx = 90f, dyPx = 120f, touchSlopPx = touchSlop, density = density))

        // Deliberate vertical swipe MUST enter Scroll mode
        assertTrue(PickModeGesturePolicy.isDeliberateSwipeToScroll(dxPx = 14f, dyPx = 120f, touchSlopPx = touchSlop, density = density))

        // Clean tap accepted; resting thumb (> 650ms) and drifted drag rejected
        assertTrue(PickModeGesturePolicy.isCleanTap(dxPx = 5f, dyPx = 6f, durationMs = 110L, touchSlopPx = touchSlop))
        assertFalse(PickModeGesturePolicy.isCleanTap(dxPx = 3f, dyPx = 3f, durationMs = 900L, touchSlopPx = touchSlop))
        assertFalse(PickModeGesturePolicy.isCleanTap(dxPx = 45f, dyPx = 10f, durationMs = 120L, touchSlopPx = touchSlop))

        // Auto-wake settle timing sanity (calmer breathing room before scan-only comeback)
        assertTrue(ScrollAutoWakePolicy.SCROLL_SETTLE_DELAY_MS in 700L..900L)
        assertTrue(ScrollAutoWakePolicy.SWIPE_FALLBACK_WAKE_DELAY_MS in 1_200L..1_800L)
        assertTrue(ScrollAutoWakePolicy.SWIPE_FALLBACK_WAKE_DELAY_MS > ScrollAutoWakePolicy.SCROLL_SETTLE_DELAY_MS)
    }

    @Test
    fun onlyTheScanLineMoves_noOtherEffectsInTheCode() {
        val candidates = listOf(
            File("src/main/java/com/princeniithompson/rapcha/service/floating/TelescopeMultiSelectOverlay.kt"),
            File("app/src/main/java/com/princeniithompson/rapcha/service/floating/TelescopeMultiSelectOverlay.kt")
        )
        val overlayFile = candidates.firstOrNull { it.exists() }
        assertTrue("Could not locate TelescopeMultiSelectOverlay.kt", overlayFile != null)

        val stateFile = File(overlayFile!!.parentFile, "TelescopeMultiSelectState.kt")
        assertTrue("Could not locate TelescopeMultiSelectState.kt", stateFile.exists())

        val combined = overlayFile.readText() + "\n" + stateFile.readText()
        val forbiddenWordRegex = Regex(
            """\b(particle|particles|dot|dots|ripple|ripples|ellipse|ellipses|drawOval|drawArc|scrim|jiggle|wave|water|wiggle|liquid)\b""",
            RegexOption.IGNORE_CASE
        )
        val match = forbiddenWordRegex.find(combined)
        assertNull(
            "Forbidden token '${match?.value}' found in TelescopeMultiSelect source code!",
            match
        )
    }

    // ───────────────────────────── the picking layer ─────────────────────────────

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val density: Float get() = context.resources.displayMetrics.density
    private val ink = ManyInk.of(0xFF7ED9A9.toInt(), dark = true)

    private fun dp(v: Int) = (v * density).toInt()

    private fun messages() = listOf(
        ScreenTextNode("Good morning!", Rect(dp(36), dp(180), dp(260), dp(240))),
        ScreenTextNode("Did you buy the watermelon?", Rect(dp(100), dp(270), dp(324), dp(330))),
        ScreenTextNode("Yes, two", Rect(dp(36), dp(360), dp(270), dp(420))),
        ScreenTextNode("We eat the pineapple later", Rect(dp(100), dp(450), dp(324), dp(510)))
    )

    private class Shot(val view: TelescopeMultiSelectOverlay.MultiSelectCanvasView, val bitmap: Bitmap, val canvas: Canvas) {
        fun at(ms: Long) {
            bitmap.eraseColor(Color.TRANSPARENT)
            view.renderAt(canvas, bitmap.width, bitmap.height, ms)
        }
    }

    private fun layer(onTap: (ScreenTextNode) -> Unit = {}): Shot {
        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(context, onTap, {}).apply { useColors(ink) }
        val bitmap = Bitmap.createBitmap(dp(360), dp(800), Bitmap.Config.ARGB_8888)
        return Shot(view, bitmap, Canvas(bitmap))
    }

    /** Long after everything has arrived. */
    private val late = 60_000L + android.os.SystemClock.uptimeMillis()

    @Test
    fun everyMessageGetsAThinLineAndNothingIsFilled() {
        val shot = layer()
        val items = messages()
        shot.view.setBoxes(items.map { VisibleMultiSelectBox(it, null, null) })
        shot.at(late)
        assertEquals("Every message needs its line", items.size, shot.view.lastRenderedOutlineCount)
        assertEquals("No numbers while nothing is picked", 0, shot.view.lastRenderedNumberCount)
        for (node in items) {
            val x = (node.bounds.left + node.bounds.right) / 2
            val line = (-dp(6)..0).maxOf { Color.alpha(shot.bitmap.getPixel(x, node.bounds.top + it)) }
            assertTrue("'${node.text}' has no line ($line)", line in 90..190)
            val inside = shot.bitmap.getPixel(x, (node.bounds.top + node.bounds.bottom) / 2)
            assertEquals("'${node.text}' must not be filled", 0, Color.alpha(inside))
        }
        shot.bitmap.recycle()
    }

    @Test
    fun pickedMessagesAreBlueWithANumber_andClearAgain() {
        val controller = TelescopeMultiSelectController()
        controller.start()
        val items = messages()
        controller.updateVisibleNodes(items, dp(360), dp(800))
        val shot = layer()

        fun check(count: Int) {
            shot.view.setBoxes(controller.buildVisibleBoxes())
            shot.at(late)
            assertEquals(4, shot.view.lastRenderedOutlineCount)
            assertEquals(count, shot.view.lastRenderedNumberCount)
        }
        fun middle(i: Int) = shot.bitmap.getPixel(
            (items[i].bounds.left + items[i].bounds.right) / 2,
            (items[i].bounds.top + items[i].bounds.bottom) / 2
        )

        check(0)
        controller.toggleNode(items[0])
        check(1)
        assertEquals("A picked message has a soft blue fill", 0.20f, Color.alpha(middle(0)) / 255f, 0.04f)
        controller.toggleNode(items[1])
        controller.toggleNode(items[2])
        check(3)
        controller.toggleNode(items[1])
        check(2)
        assertEquals("After taking away nothing is left", 0, Color.alpha(middle(1)))

        // The number stands in a blue square at the upper right corner.
        val corner = shot.bitmap.getPixel(items[0].bounds.right - dp(6), items[0].bounds.top + dp(1))
        assertEquals(ink.on and 0xFFFFFF, corner and 0xFFFFFF)
        shot.bitmap.recycle()
    }

    @Test
    fun theLinesComeWhenTheScanLinePasses() {
        val shot = layer()
        val items = messages()
        val start = android.os.SystemClock.uptimeMillis()
        shot.view.layout(0, 0, dp(360), dp(800))
        shot.view.setBoxes(items.map { VisibleMultiSelectBox(it, null, null) })
        shot.view.startScan(ScanMath.FIRST_MS)
        shot.at(start)
        assertEquals("No line before the scan line came", 0, shot.view.lastRenderedOutlineCount)
        var before = 0
        for (ms in 0..ScanMath.FIRST_MS + ScanMath.LINE_IN_MS step 50) {
            shot.at(start + ms)
            val now = shot.view.lastRenderedOutlineCount
            assertTrue("A line went away again at $ms", now >= before)
            before = now
        }
        assertEquals(items.size, before)
        shot.view.stop()
        shot.bitmap.recycle()
    }

    @Test
    fun savePicturesOfThePickingLayer() {
        val dir = File(if (File("app/src").exists()) "app/build/outputs/outside" else "build/outputs/outside").apply { mkdirs() }
        val controller = TelescopeMultiSelectController()
        controller.start()
        val items = messages()
        controller.updateVisibleNodes(items, dp(360), dp(800))
        val shot = layer()
        fun save(name: String) {
            val picture = Bitmap.createBitmap(shot.bitmap.width, shot.bitmap.height, Bitmap.Config.ARGB_8888)
            Canvas(picture).apply {
                drawColor(Color.rgb(15, 19, 23))
                drawBitmap(shot.bitmap, 0f, 0f, null)
            }
            val file = File(dir, "$name.png")
            FileOutputStream(file).use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(file.length() > 0L)
            picture.recycle()
        }
        val start = android.os.SystemClock.uptimeMillis()
        shot.view.layout(0, 0, dp(360), dp(800))
        shot.view.setBoxes(controller.buildVisibleBoxes())
        shot.view.startScan(ScanMath.FIRST_MS)
        shot.at(start + 600)
        save("many_scan")
        controller.toggleNode(items[2])
        controller.toggleNode(items[0])
        controller.toggleNode(items[3])
        shot.view.setBoxes(controller.buildVisibleBoxes())
        shot.at(late)
        save("many_picked")
        shot.view.stop()
        shot.bitmap.recycle()
    }

    // ───────────────────────────── the blue ─────────────────────────────

    private fun light(argb: Int): Double {
        fun part(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * part(Color.red(argb)) + 0.7152 * part(Color.green(argb)) + 0.0722 * part(Color.blue(argb))
    }

    private fun contrast(a: Int, b: Int): Double = (max(light(a), light(b)) + 0.05) / (min(light(a), light(b)) + 0.05)

    @Test
    fun theColourOfManyIsNeverVioletAndNeverTheColourOfTheApp() {
        for (hue in 0 until 360 step 10) for (dark in listOf(true, false)) {
            val primary = Hct.from(hue.toDouble(), 40.0, if (dark) 80.0 else 35.0).toInt()
            val many = ManyInk.of(primary, dark)
            for (colour in listOf(many.rest, many.on)) {
                val own = Hct.fromInt(colour).hue
                assertFalse("violet for $hue dark=$dark: $own", own in 282.0..352.0)
            }
            val apart = abs(Hct.fromInt(many.on).hue - Hct.fromInt(primary).hue) % 360.0
            assertTrue("too close to the app colour $hue", min(apart, 360.0 - apart) > 30.0)
            assertTrue("number can not be read", contrast(many.on, many.onOn) >= 4.5)
            assertTrue("icon can not be seen", contrast(many.rest, many.onRest) >= 3.0)
        }
    }
}
