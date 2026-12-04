package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-hdpi")
class TelescopeMultiSelectTest {

    private val screenW = 1080
    private val screenH = 2400

    private fun angularHueDiff(a: Double, b: Double): Double {
        val diff = abs(a - b) % 360.0
        return if (diff > 180.0) 360.0 - diff else diff
    }

    private fun resolveOutputDirs(): Pair<File, File> {
        val projectRoot = if (File("app/src").exists()) File(".") else File("..")
        val outDir = File(projectRoot, "app/build/outputs/shield_frames").apply { mkdirs() }
        val artifactDir = File(
            projectRoot,
            ".aistudio/artifacts/brain/755d7b1b-e838-45e3-8d8b-ff22d1607a2e/shield_frames"
        ).apply { mkdirs() }
        return outDir to artifactDir
    }

    /**
     * Draws a realistic dark app background (simulated dark chat screen) so additive Screen glow
     * and the one-time scan pass can be visually verified exactly as seen over dark apps.
     */
    private fun drawMockDarkAppBackground(canvas: Canvas, w: Float, h: Float, density: Float) {
        canvas.drawColor(Color.rgb(16, 18, 22))

        val incomingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 34, 42)
            style = Paint.Style.FILL
        }
        val outgoingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(36, 42, 52)
            style = Paint.Style.FILL
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(185, 192, 204)
            style = Paint.Style.FILL
        }
        val subLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(122, 130, 145)
            style = Paint.Style.FILL
        }

        val bubbles = listOf(
            Triple(RectF(20f * density, 140f * density, 260f * density, 212f * density), true, 0.78f),
            Triple(RectF(110f * density, 232f * density, 340f * density, 294f * density), false, 0.70f),
            Triple(RectF(20f * density, 314f * density, 290f * density, 396f * density), true, 0.84f),
            Triple(RectF(90f * density, 416f * density, 340f * density, 488f * density), false, 0.72f),
            Triple(RectF(20f * density, 508f * density, 268f * density, 582f * density), true, 0.80f),
            Triple(RectF(120f * density, 602f * density, 340f * density, 666f * density), false, 0.68f)
        )
        val r = 16f * density
        for ((rect, incoming, widthFrac) in bubbles) {
            canvas.drawRoundRect(rect, r, r, if (incoming) incomingPaint else outgoingPaint)
            val pad = 14f * density
            val line1 = RectF(
                rect.left + pad,
                rect.top + 18f * density,
                rect.left + pad + (rect.width() - pad * 2f) * widthFrac,
                rect.top + 27f * density
            )
            val line2 = RectF(
                rect.left + pad,
                rect.top + 36f * density,
                rect.left + pad + (rect.width() - pad * 2f) * (widthFrac * 0.62f),
                rect.top + 44f * density
            )
            canvas.drawRoundRect(line1, 4f * density, 4f * density, linePaint)
            canvas.drawRoundRect(line2, 4f * density, 4f * density, subLinePaint)
        }
    }

    private fun saveDarkAppContactStrip(
        view: TelescopeMultiSelectOverlay.MultiSelectCanvasView,
        w: Int,
        h: Int,
        density: Float,
        pixel7CornerPx: Float,
        timestamps: List<Pair<Long, String>>,
        filePrefix: String,
        stripFileName: String
    ) {
        val (outDir, artifactDir) = resolveOutputDirs()

        val thumbW = 280
        val thumbH = 622
        val gap = 22
        val labelH = 48
        val stripW = gap + timestamps.size * (thumbW + gap)
        val stripH = gap + thumbH + labelH
        val stripBmp = Bitmap.createBitmap(stripW, stripH, Bitmap.Config.ARGB_8888)
        val stripCanvas = Canvas(stripBmp)
        stripCanvas.drawColor(Color.rgb(8, 10, 14))

        val phoneBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(235, 238, 244)
            textSize = 24f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val additiveBlitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                blendMode = BlendMode.SCREEN
            }
        }
        val normalBlitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val rawBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rawCanvas = Canvas(rawBmp)

        val composedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val composedCanvas = Canvas(composedBmp)
        val phoneClipPath = Path().apply {
            addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), pixel7CornerPx, pixel7CornerPx, Path.Direction.CW)
        }

        timestamps.forEachIndexed { idx, (timeMs, label) ->
            rawBmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(rawCanvas, w, h, timeMs = timeMs)

            val rawFile = File(outDir, "raw_${filePrefix}_$label.png")
            FileOutputStream(rawFile).use { rawBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("Missing raw frame ${rawFile.name}", rawFile.exists() && rawFile.length() > 0L)

            // Composite additively over dark app surface to mirror live dark-mode appearance
            composedBmp.eraseColor(Color.TRANSPARENT)
            val sc = composedCanvas.save()
            composedCanvas.clipPath(phoneClipPath)
            drawMockDarkAppBackground(composedCanvas, w.toFloat(), h.toFloat(), density)
            composedCanvas.drawBitmap(rawBmp, 0f, 0f, additiveBlitPaint)
            composedCanvas.restoreToCount(sc)

            val previewFile = File(artifactDir, "${filePrefix}_$label.png")
            FileOutputStream(previewFile).use { composedBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("Missing preview frame ${previewFile.name}", previewFile.exists() && previewFile.length() > 0L)

            val buildPreviewFile = File(outDir, "${filePrefix}_$label.png")
            FileOutputStream(buildPreviewFile).use { composedBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

            val left = gap + idx * (thumbW + gap)
            val top = gap
            val dst = RectF(left.toFloat(), top.toFloat(), (left + thumbW).toFloat(), (top + thumbH).toFloat())
            val thumbCorner = (pixel7CornerPx * (thumbW.toFloat() / w)).coerceAtLeast(10f)
            val tc = stripCanvas.save()
            val clipThumb = Path().apply { addRoundRect(dst, thumbCorner, thumbCorner, Path.Direction.CW) }
            stripCanvas.clipPath(clipThumb)
            stripCanvas.drawBitmap(composedBmp, null, dst, normalBlitPaint)
            stripCanvas.restoreToCount(tc)
            stripCanvas.drawRoundRect(dst, thumbCorner, thumbCorner, phoneBorderPaint)
            stripCanvas.drawText("t = $label", dst.centerX(), top + thumbH + 34f, labelPaint)
        }

        val stripFile = File(artifactDir, stripFileName)
        FileOutputStream(stripFile).use { stripBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Missing contact strip $stripFileName", stripFile.exists() && stripFile.length() > 0L)

        val buildStripFile = File(outDir, stripFileName)
        FileOutputStream(buildStripFile).use { stripBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Missing build contact strip $stripFileName", buildStripFile.exists() && buildStripFile.length() > 0L)

        rawBmp.recycle()
        composedBmp.recycle()
        stripBmp.recycle()
    }

    // =========================================================================
    // EXISTING MULTI-SELECT CONTROLLER, POLICY, AND LAYOUT TESTS
    // =========================================================================

    @Test
    fun tapToSelectAndTapAgainToUnselect_keepsInitialPreselectedAndJoinsInOrder() {
        val msg1 = ScreenTextNode("I think u got me with this one", Rect(60, 1100, 920, 1260))
        val msg2 = ScreenTextNode("I felt it, you bad", Rect(60, 1300, 650, 1410))
        val msg3 = ScreenTextNode("Call me when you get home", Rect(60, 1450, 800, 1560))

        val controller = TelescopeMultiSelectController()
        val initialBoxes = controller.start(
            initialNode = msg1,
            screenNodes = listOf(msg1, msg2, msg3),
            screenWidth = screenW,
            screenHeight = screenH
        )

        assertEquals(3, initialBoxes.size)
        assertEquals(1, initialBoxes[0].selectionOrder)
        assertNull(initialBoxes[1].selectionOrder)
        assertNull(initialBoxes[2].selectionOrder)

        assertTrue(controller.toggleNode(msg2))
        assertTrue(controller.toggleNode(msg3))
        assertEquals(3, controller.snapshotUiState().selectedItems.size)
        assertEquals(
            "I think u got me with this one\nI felt it, you bad\nCall me when you get home",
            controller.combinedText()
        )

        assertFalse(controller.toggleNode(msg3))
        val updatedBoxes = controller.buildVisibleBoxes()
        assertEquals(1, updatedBoxes[0].selectionOrder)
        assertEquals(2, updatedBoxes[1].selectionOrder)
        assertNull(updatedBoxes[2].selectionOrder)
        assertEquals(
            "I think u got me with this one\nI felt it, you bad",
            controller.combinedText()
        )
    }

    @Test
    fun scrollAndOffScreenUnselect_restoresHighlightsWhenScrollingBack() {
        val bottom1 = ScreenTextNode("Are you free tonight?", Rect(60, 1400, 720, 1510))
        val bottom2 = ScreenTextNode("Richard asked about the keys", Rect(60, 1550, 880, 1660))
        val bottom3 = ScreenTextNode("Let me know before 7", Rect(60, 1700, 760, 1810))

        val top1 = ScreenTextNode("We talked yesterday about the car", Rect(60, 420, 900, 530))
        val top2 = ScreenTextNode("He said he left them with you", Rect(60, 570, 880, 680))

        val controller = TelescopeMultiSelectController()
        controller.start(
            initialNode = bottom1,
            screenNodes = listOf(bottom1, bottom2, bottom3),
            screenWidth = screenW,
            screenHeight = screenH
        )
        assertTrue(controller.toggleNode(bottom2))
        assertTrue(controller.toggleNode(bottom3))
        assertEquals(3, controller.snapshotUiState().selectedItems.size)

        controller.setListExpanded(true)
        assertTrue(controller.snapshotUiState().isListExpanded)
        controller.setScrollMode(true)
        assertTrue(controller.snapshotUiState().isScrollMode)
        assertFalse(controller.snapshotUiState().isListExpanded)

        val topBoxes = controller.updateVisibleNodes(
            screenNodes = listOf(top1, top2),
            screenWidth = screenW,
            screenHeight = screenH
        )
        controller.setScrollMode(false)
        assertTrue(topBoxes.all { it.selectionOrder == null })

        assertTrue(controller.toggleNode(top1))
        assertTrue(controller.toggleNode(top2))
        val fiveItems = controller.snapshotUiState().selectedItems
        assertEquals(5, fiveItems.size)

        val bottom2Id = fiveItems[1].id
        assertTrue(controller.removeSelectedById(bottom2Id))
        assertEquals(4, controller.snapshotUiState().selectedItems.size)

        val restoredBottomBoxes = controller.updateVisibleNodes(
            screenNodes = listOf(bottom1, bottom2, bottom3),
            screenWidth = screenW,
            screenHeight = screenH
        )
        assertEquals(1, restoredBottomBoxes[0].selectionOrder)
        assertNull(restoredBottomBoxes[1].selectionOrder)
        assertEquals(2, restoredBottomBoxes[2].selectionOrder)
        assertEquals(
            "Are you free tonight?\nLet me know before 7\nWe talked yesterday about the car\nHe said he left them with you",
            controller.combinedText()
        )
    }

    @Test
    fun duplicateIdenticalMessages_selectAndUnselectIndependently() {
        val firstOk = ScreenTextNode("Ok", Rect(60, 800, 260, 900))
        val secondOk = ScreenTextNode("Ok", Rect(60, 1100, 260, 1200))

        val controller = TelescopeMultiSelectController()
        controller.start(
            initialNode = null,
            screenNodes = listOf(firstOk, secondOk),
            screenWidth = screenW,
            screenHeight = screenH
        )

        assertTrue(controller.toggleNode(secondOk))
        val afterSecondSelected = controller.buildVisibleBoxes()
        assertNull(afterSecondSelected[0].selectionOrder)
        assertEquals(1, afterSecondSelected[1].selectionOrder)

        assertTrue(controller.toggleNode(firstOk))
        val bothSelected = controller.buildVisibleBoxes()
        assertEquals(2, bothSelected[0].selectionOrder)
        assertEquals(1, bothSelected[1].selectionOrder)

        assertFalse(controller.toggleNode(secondOk))
        val onlyFirstRemains = controller.buildVisibleBoxes()
        assertEquals(1, onlyFirstRemains[0].selectionOrder)
        assertNull(onlyFirstRemains[1].selectionOrder)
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
    fun overlayLayoutMath_capsWidthOnTabletsAndAnchorsVerticalGrowth() {
        val phonePlacement = TelescopeOverlayLayoutMath.computeHorizontalPlacement(
            screenWidthPx = 1080,
            density = 3.0f
        )
        assertEquals(1080 - 72, phonePlacement.widthPx)
        assertEquals(36, phonePlacement.xPx)

        val tabletPlacement = TelescopeOverlayLayoutMath.computeHorizontalPlacement(
            screenWidthPx = 2560,
            density = 2.0f
        )
        assertEquals(1120, tabletPlacement.widthPx)
        assertEquals((2560 - 1120) / 2, tabletPlacement.xPx)

        val lowerGrownY = TelescopeOverlayLayoutMath.compensateYForHeightChange(
            currentY = 1800,
            previousHeightPx = 180,
            newHeightPx = 480,
            screenHeightPx = 2400,
            topInsetPx = 100,
            bottomInsetPx = 120
        )
        assertEquals(1500, lowerGrownY)

        val upperGrownY = TelescopeOverlayLayoutMath.compensateYForHeightChange(
            currentY = 300,
            previousHeightPx = 180,
            newHeightPx = 480,
            screenHeightPx = 2400,
            topInsetPx = 100,
            bottomInsetPx = 120
        )
        assertEquals(300, upperGrownY)
    }

    @Test
    fun initialNodeShiftedAfterKeyboardDismiss_stillHighlightsAsNumberOne() {
        val beforeKeyboardClose = ScreenTextNode("I think u got me with this one", Rect(60, 620, 900, 740))
        val afterKeyboardClose = ScreenTextNode("I think u got me with this one", Rect(60, 1420, 900, 1540))
        val lowerMessage = ScreenTextNode("Babe he has sent it ok", Rect(60, 1600, 780, 1710))

        val controller = TelescopeMultiSelectController()
        val boxes = controller.start(
            initialNode = beforeKeyboardClose,
            screenNodes = listOf(afterKeyboardClose, lowerMessage),
            screenWidth = screenW,
            screenHeight = screenH
        )

        assertEquals(2, boxes.size)
        assertEquals(1, boxes[0].selectionOrder)
        assertNull(boxes[1].selectionOrder)
    }

    // =========================================================================
    // CORE TEST 1: Opening still matches the size table + settle eases 100%->85% +/- 5%
    // =========================================================================
    @Test
    fun coreTest1_openingMatchesSizeTableWithin4Percent_andSettleBreathes85PlusMinus5() {
        val expectedTable = listOf(
            Triple(0L, 0.26f, 0.13f),
            Triple(100L, 0.29f, 0.16f),
            Triple(200L, 0.38f, 0.26f),
            Triple(270L, 0.48f, 0.39f),
            Triple(400L, 0.64f, 0.58f),
            Triple(500L, 0.75f, 0.70f),
            Triple(700L, 0.89f, 0.87f),
            Triple(1000L, 0.98f, 0.95f),
            Triple(1200L, 1.00f, 1.00f)
        )

        val w = 1080f
        val h = 2400f
        val pixel7Corner = 72f

        for ((timeMs, expectedW, expectedH) in expectedTable) {
            val openP = timeMs.toFloat() / ScreenEdgeGlowMath.OPEN_DURATION_MS
            val geom = ScreenEdgeGlowMath.computeShapeGeometry(
                openProgress = openP,
                screenWidthPx = w,
                screenHeightPx = h,
                deviceTopLeftRadiusPx = pixel7Corner,
                deviceTopRightRadiusPx = pixel7Corner,
                deviceBottomRightRadiusPx = pixel7Corner,
                deviceBottomLeftRadiusPx = pixel7Corner
            )
            val actualW = (geom.right - geom.left) / w
            val actualH = (geom.bottom - geom.top) / h
            assertEquals("Width mismatch at t=${timeMs}ms", expectedW, actualW, 0.04f)
            assertEquals("Height mismatch at t=${timeMs}ms", expectedH, actualH, 0.04f)

            val centerX = (geom.left + geom.right) * 0.5f / w
            assertEquals("Center X drifted at t=${timeMs}ms", 0.50f, centerX, 0.005f)
        }

        // Strictly monotonic growth (no bounce)
        var prevW = 0f
        var prevH = 0f
        for (ms in 0..1200 step 16) {
            val p = ms.toFloat() / ScreenEdgeGlowMath.OPEN_DURATION_MS
            val curW = ScreenEdgeGlowMath.computeWidthFraction(p)
            val curH = ScreenEdgeGlowMath.computeHeightFraction(p)
            assertTrue("Width bounced backward at ${ms}ms", curW >= prevW - 1e-5f)
            assertTrue("Height bounced backward at ${ms}ms", curH >= prevH - 1e-5f)
            assertTrue("Width overshot 1.0 at ${ms}ms", curW <= 1.0001f)
            assertTrue("Height overshot 1.0 at ${ms}ms", curH <= 1.0001f)
            prevW = curW
            prevH = curH
        }

        // Center Y slides from 0.30 to 0.50 by t = 1.0s
        assertEquals(0.30f, ScreenEdgeGlowMath.computeCenterYFraction(0f), 0.001f)
        assertEquals(0.50f, ScreenEdgeGlowMath.computeCenterYFraction(1000f / 1200f), 0.001f)
        assertEquals(0.50f, ScreenEdgeGlowMath.computeCenterYFraction(1f), 0.001f)

        // Pixel 7 rounded corner landing & square display landing
        val settledPixel7 = ScreenEdgeGlowMath.computeShapeGeometry(
            openProgress = 1f,
            screenWidthPx = w,
            screenHeightPx = h,
            deviceTopLeftRadiusPx = pixel7Corner,
            deviceTopRightRadiusPx = pixel7Corner,
            deviceBottomRightRadiusPx = pixel7Corner,
            deviceBottomLeftRadiusPx = pixel7Corner
        )
        assertEquals(pixel7Corner, settledPixel7.topLeftRadius, 0.01f)
        assertEquals(pixel7Corner, settledPixel7.bottomRightRadius, 0.01f)

        val settledSquare = ScreenEdgeGlowMath.computeShapeGeometry(1f, w, h)
        assertEquals(0f, settledSquare.topLeftRadius, 0.01f)
        assertEquals(0f, settledSquare.bottomLeftRadius, 0.01f)

        // Settle: 1.2s = 100%, eases smoothly to 85% at 2.2s, then breathes 85% +/- 5% (5s period)
        assertEquals(1.00f, ScreenEdgeGlowMath.computeSettleAlpha(1200L), 0.002f)
        assertEquals(0.925f, ScreenEdgeGlowMath.computeSettleAlpha(1700L), 0.005f)
        assertEquals(0.85f, ScreenEdgeGlowMath.computeSettleAlpha(2200L), 0.002f)
        assertEquals(0.90f, ScreenEdgeGlowMath.computeSettleAlpha(2200L + 1250L), 0.003f)
        assertEquals(0.85f, ScreenEdgeGlowMath.computeSettleAlpha(2200L + 2500L), 0.003f)
        assertEquals(0.80f, ScreenEdgeGlowMath.computeSettleAlpha(2200L + 3750L), 0.003f)
        assertEquals(0.85f, ScreenEdgeGlowMath.computeSettleAlpha(2200L + 5000L), 0.003f)
    }

    // =========================================================================
    // CORE TEST 2: No particle, dot, ripple, or ellipse code exists
    // =========================================================================
    @Test
    fun coreTest2_noParticleDotRippleOrEllipseCodeExists() {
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

    // =========================================================================
    // CORE TEST 3: Center pixel tint < 3%
    // =========================================================================
    @Test
    fun coreTest3_centerPixelTintUnder3Percent() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
            setDynamicColorSeedOverride(0xFF0077C2.toInt())
        }

        // Keyframes across opening AND settled states (note: at t=2.0s the scan band intentionally passes center;
        // at t=2.2s scan has moved below center, and at t=6.0s scan is finished)
        val checkTimesMs = listOf(0L, 100L, 270L, 500L, 700L, 1000L, 1200L, 2200L, 3500L, 6000L)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = w / 2
        val cy = h / 2

        for (timeMs in checkTimesMs) {
            bmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(canvas, w, h, timeMs = timeMs)
            val centerPixel = bmp.getPixel(cx, cy)
            val alphaFrac = Color.alpha(centerPixel) / 255f
            assertTrue(
                "Screen center pixel alpha at t=${timeMs}ms was ${(alphaFrac * 100f)}% (must be < 3%)",
                alphaFrac < 0.03f
            )
        }

        // Shape interior center stays < 3% at every 100ms step throughout opening
        for (timeMs in 0L..1200L step 100L) {
            val laggedP = ScreenEdgeGlowMath.computeLaggedGlowProgress(timeMs)
            val geom = ScreenEdgeGlowMath.computeShapeGeometry(
                openProgress = laggedP,
                screenWidthPx = w.toFloat(),
                screenHeightPx = h.toFloat(),
                deviceTopLeftRadiusPx = pixel7CornerPx,
                deviceTopRightRadiusPx = pixel7CornerPx,
                deviceBottomRightRadiusPx = pixel7CornerPx,
                deviceBottomLeftRadiusPx = pixel7CornerPx
            )
            val shapeCx = ((geom.left + geom.right) * 0.5f).toInt().coerceIn(0, w - 1)
            val shapeCy = ((geom.top + geom.bottom) * 0.5f).toInt().coerceIn(0, h - 1)
            bmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(canvas, w, h, timeMs = timeMs)
            val midPixel = bmp.getPixel(shapeCx, shapeCy)
            val alphaFrac = Color.alpha(midPixel) / 255f
            assertTrue(
                "Shape interior center alpha at t=${timeMs}ms was ${(alphaFrac * 100f)}% (must be < 3%)",
                alphaFrac < 0.03f
            )
        }
        bmp.recycle()
    }

    // =========================================================================
    // CORE TEST 4: Rim hue within 6 degrees of dynamic color, no white added
    // =========================================================================
    @Test
    fun coreTest4_rimHueWithin6DegreesOfDynamicColorAndNoWhiteAdded() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
        }

        val testSeeds = listOf(
            "Blue" to 0xFF0077C2.toInt(),
            "Green" to 0xFF00895B.toInt(),
            "Red" to 0xFFD32F2F.toInt(),
            "Yellow" to 0xFFFFC107.toInt()
        )
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val observedHues = ArrayList<Double>()

        // Sample the 1.5dp top edge line, 6dp top inner glow, 1dp left edge line, and 5dp right inner glow
        val sampleCoords = listOf(
            "top-edge" to Pair(w / 2, (1f * density).toInt().coerceAtLeast(1)),
            "top-inner" to Pair(w / 2, (6f * density).toInt()),
            "left-edge" to Pair((1f * density).toInt().coerceAtLeast(1), h / 2),
            "right-inner" to Pair(w - (5f * density).toInt(), h / 2)
        )

        for ((name, seed) in testSeeds) {
            val expectedHue = Hct.fromInt(seed).hue
            val isYellow = expectedHue in 72.0..135.0
            view.setDynamicColorSeedOverride(seed)
            bmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(canvas, w, h, timeMs = 2200L)

            var seedHueSample = expectedHue
            for ((tag, coord) in sampleCoords) {
                val (x, y) = coord
                val px = bmp.getPixel(x, y)
                val alpha = Color.alpha(px)
                assertTrue("$name $tag expected visible glow at ($x, $y) but alpha=$alpha", alpha >= 40)

                val opaqueRgb = (0xFF shl 24) or (px and 0x00FFFFFF)
                val hct = Hct.fromInt(opaqueRgb)
                val hueDelta = angularHueDiff(expectedHue, hct.hue)
                assertTrue(
                    "$name $tag hue delta $hueDelta deg exceeded 6 deg (seed=$expectedHue, actual=${hct.hue})",
                    hueDelta <= 6.0
                )
                assertTrue(
                    "$name $tag chroma ${hct.chroma} too low (white added) at ($x, $y)",
                    hct.chroma >= 38.0
                )
                val maxTone = if (isYellow) 89.0 else 80.0
                assertTrue(
                    "$name $tag tone ${hct.tone} too close to white (max=$maxTone) at ($x, $y)",
                    hct.tone <= maxTone
                )
                if (tag == "top-inner") seedHueSample = hct.hue
            }
            observedHues.add(seedHueSample)
        }

        // Changing dynamic color re-tints cleanly into distinct hues
        for (i in observedHues.indices) {
            for (j in i + 1 until observedHues.size) {
                assertTrue(
                    "Expected distinct hues between ${testSeeds[i].first} and ${testSeeds[j].first}",
                    angularHueDiff(observedHues[i], observedHues[j]) > 25.0
                )
            }
        }
        bmp.recycle()
    }

    // =========================================================================
    // FIX TEST 1: Every tappable element has an outline when pick mode opens
    // =========================================================================
    @Test
    fun fixTest1_everyTappableElementHasAnOutlineWhenPickModeOpens() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density
        val seedBlue = 0xFF0077C2.toInt()
        val seedHue = Hct.fromInt(seedBlue).hue

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
            setDynamicColorSeedOverride(seedBlue)
        }

        val items = listOf(
            ScreenTextNode("November 28, 2026", Rect((118 * density).toInt(), (116 * density).toInt(), (242 * density).toInt(), (142 * density).toInt())),
            ScreenTextNode("You", Rect((38 * density).toInt(), (176 * density).toInt(), (92 * density).toInt(), (198 * density).toInt())),
            ScreenTextNode("Are we still meeting at 6?", Rect((38 * density).toInt(), (204 * density).toInt(), (256 * density).toInt(), (252 * density).toInt())),
            ScreenTextNode("Yes! Just leaving now", Rect((112 * density).toInt(), (278 * density).toInt(), (326 * density).toInt(), (336 * density).toInt())),
            ScreenTextNode("Voice message 0:15", Rect((38 * density).toInt(), (364 * density).toInt(), (250 * density).toInt(), (420 * density).toInt())),
            ScreenTextNode("11:42 AM, Read", Rect((220 * density).toInt(), (442 * density).toInt(), (326 * density).toInt(), (466 * density).toInt()))
        )

        view.setBoxes(items.map { VisibleMultiSelectBox(it, null, null) })
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        view.renderFrameAt(canvas, w, h, timeMs = 3500L)

        assertEquals("Every tappable element must be outlined", items.size, view.lastRenderedOutlineCount)
        assertEquals("No check badges when 0 selected", 0, view.lastRenderedSelectedBadgeCount)

        val pad = (3.5f * density).toInt()
        for (node in items) {
            val xMid = (node.bounds.left + node.bounds.right) / 2
            val yTopBorder = node.bounds.top - pad
            var maxAlpha = 0
            var bestPx = Color.TRANSPARENT
            for (dy in -3..3) {
                val px = bmp.getPixel(xMid, (yTopBorder + dy).coerceIn(0, h - 1))
                val a = Color.alpha(px)
                if (a > maxAlpha) {
                    maxAlpha = a
                    bestPx = px
                }
            }
            assertTrue("Element '${node.text}' missing outline (alpha=$maxAlpha)", maxAlpha in 100..175)
            val borderHue = Hct.fromInt((0xFF shl 24) or (bestPx and 0x00FFFFFF)).hue
            assertTrue(
                "Element '${node.text}' outline hue delta exceeded 6 deg (actual=$borderHue, seed=$seedHue)",
                angularHueDiff(seedHue, borderHue) <= 6.0
            )

            // Unselected items must have NO fill inside
            val interiorPx = bmp.getPixel(xMid, (node.bounds.top + node.bounds.bottom) / 2)
            assertEquals("Unselected element '${node.text}' must have no fill", 0, Color.alpha(interiorPx))
        }
        bmp.recycle()
    }

    // =========================================================================
    // FIX TEST 2: Tap toggles check on and off; counter matches
    // =========================================================================
    @Test
    fun fixTest2_tapTogglesCheckOnAndOffAndCounterMatches() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density

        val n1 = ScreenTextNode("Hey are you free?", Rect((36 * density).toInt(), (180 * density).toInt(), (260 * density).toInt(), (240 * density).toInt()))
        val n2 = ScreenTextNode("Yes, what time works?", Rect((100 * density).toInt(), (270 * density).toInt(), (324 * density).toInt(), (330 * density).toInt()))
        val n3 = ScreenTextNode("Around 7pm at the cafe", Rect((36 * density).toInt(), (360 * density).toInt(), (270 * density).toInt(), (420 * density).toInt()))
        val n4 = ScreenTextNode("Sounds great, see you!", Rect((100 * density).toInt(), (450 * density).toInt(), (324 * density).toInt(), (510 * density).toInt()))

        val controller = TelescopeMultiSelectController()
        controller.start(
            initialNode = null,
            screenNodes = listOf(n1, n2, n3, n4),
            screenWidth = w,
            screenHeight = h
        )

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
            setDynamicColorSeedOverride(0xFF0077C2.toInt())
        }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        fun renderAndVerify(expectedSelectedCount: Int) {
            assertEquals(expectedSelectedCount, controller.snapshotUiState().selectedItems.size)
            view.setBoxes(controller.buildVisibleBoxes())
            bmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(canvas, w, h, timeMs = 3500L)
            assertEquals(4, view.lastRenderedOutlineCount)
            assertEquals(expectedSelectedCount, view.lastRenderedSelectedBadgeCount)
        }

        // 0 selected
        renderAndVerify(0)

        // First tap on n1 selects -> check shows, fill tint ~20%, counter = 1
        assertTrue(controller.toggleNode(n1))
        renderAndVerify(1)
        val fillAlphaSelected = Color.alpha(bmp.getPixel((n1.bounds.left + n1.bounds.right) / 2, (n1.bounds.top + n1.bounds.bottom) / 2)) / 255f
        assertEquals("Selected item must have ~20% fill tint", 0.20f, fillAlphaSelected, 0.04f)

        // Select n2 and n3 -> counter = 3
        assertTrue(controller.toggleNode(n2))
        assertTrue(controller.toggleNode(n3))
        renderAndVerify(3)

        // Second tap on n2 unselects -> check disappears, fill returns to 0%, counter = 2
        assertFalse(controller.toggleNode(n2))
        renderAndVerify(2)
        val fillAlphaUnselected = Color.alpha(bmp.getPixel((n2.bounds.left + n2.bounds.right) / 2, (n2.bounds.top + n2.bounds.bottom) / 2))
        assertEquals("Unselected item fill must clear to 0", 0, fillAlphaUnselected)

        bmp.recycle()
    }

    // =========================================================================
    // FIX TEST 3 & 4: Pill alpha >= 0.95 (obscures text behind) + border >= 3:1 contrast on dark WhatsApp
    // =========================================================================
    private fun relativeLuminance(argb: Int): Double {
        fun channel(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(Color.red(argb)) +
            0.7152 * channel(Color.green(argb)) +
            0.0722 * channel(Color.blue(argb))
    }

    private fun compositeOver(fgArgb: Int, bgArgb: Int): Int {
        val a = Color.alpha(fgArgb) / 255.0
        val invA = 1.0 - a
        val r = (Color.red(fgArgb) * a + Color.red(bgArgb) * invA).toInt().coerceIn(0, 255)
        val g = (Color.green(fgArgb) * a + Color.green(bgArgb) * invA).toInt().coerceIn(0, 255)
        val b = (Color.blue(fgArgb) * a + Color.blue(bgArgb) * invA).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun contrastRatio(c1: Int, c2: Int): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun fixTest3_pillAlphaAtLeast95PercentAndObscuresTextBehind() {
        val seeds = listOf(
            "Blue" to 0xFF0077C2.toInt(),
            "Red" to 0xFFD32F2F.toInt(),
            "Green" to 0xFF00895B.toInt(),
            "Yellow" to 0xFFFFC107.toInt()
        )
        val whatsappDarkBg = Color.rgb(11, 20, 26) // #0B141A
        val brightBehindText = Color.WHITE

        for ((name, seed) in seeds) {
            val p = DynamicShieldPalette.fromSeedArgb(seed)
            val alphaFrac = Color.alpha(p.pillFillArgb) / 255f
            assertTrue("$name pill fill alpha $alphaFrac must be >= 0.95", alphaFrac >= 0.95f)

            // Composite pill over white text vs dark background: residual contrast must be unreadable (< 1.25:1)
            val overWhiteText = compositeOver(p.pillFillArgb, brightBehindText)
            val overDarkBg = compositeOver(p.pillFillArgb, whatsappDarkBg)
            val bleedContrast = contrastRatio(overWhiteText, overDarkBg)
            assertTrue(
                "$name text behind pill bled through with contrast $bleedContrast (must be unreadable < 1.25:1)",
                bleedContrast < 1.25
            )
        }
    }

    @Test
    fun fixTest4_pillBorderHasAtLeast3To1ContrastOnDarkWhatsApp() {
        val seeds = listOf(
            "Blue" to 0xFF0077C2.toInt(),
            "Red" to 0xFFD32F2F.toInt(),
            "Green" to 0xFF00895B.toInt(),
            "Yellow" to 0xFFFFC107.toInt()
        )
        val whatsappBackgrounds = listOf(
            "WhatsApp #0B141A" to Color.rgb(11, 20, 26),
            "WhatsApp #111B21" to Color.rgb(17, 27, 33)
        )

        for ((name, seed) in seeds) {
            val p = DynamicShieldPalette.fromSeedArgb(seed)
            for ((bgName, bg) in whatsappBackgrounds) {
                val visibleBorder = compositeOver(p.pillBorderArgb, bg)
                val ratio = contrastRatio(visibleBorder, bg)
                assertTrue(
                    "$name pill border contrast vs $bgName was $ratio (must be >= 3.0:1)",
                    ratio >= 3.0
                )
            }
        }
    }

    // =========================================================================
    // FIX TEST 5: Switch dynamic color to Red, Green, Yellow — outlines, pills,
    // and badge follow same hue with no white added except text and check
    // =========================================================================
    @Test
    fun fixTest5_redGreenYellowRecolorOutlinesPillsAndBadgeWithNoWhiteAdded() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
        }

        val selectedNode = ScreenTextNode("Selected msg", Rect((40 * density).toInt(), (220 * density).toInt(), (260 * density).toInt(), (280 * density).toInt()))
        val unselectedNode = ScreenTextNode("Unselected msg", Rect((40 * density).toInt(), (340 * density).toInt(), (260 * density).toInt(), (400 * density).toInt()))
        view.setBoxes(
            listOf(
                VisibleMultiSelectBox(selectedNode, "sel-1", 1),
                VisibleMultiSelectBox(unselectedNode, null, null)
            )
        )

        val testSeeds = listOf(
            "Red" to 0xFFD32F2F.toInt(),
            "Green" to 0xFF00895B.toInt(),
            "Yellow" to 0xFFFFC107.toInt()
        )
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        for ((name, seed) in testSeeds) {
            val expectedHue = Hct.fromInt(seed).hue
            val p = DynamicShieldPalette.fromSeedArgb(seed)

            // Verify every non-text / non-check palette token matches exact hue and is NOT gray or white
            val coloredTokens = listOf(
                "pillFill" to Triple(p.pillFillArgb, 18.0, 22.0),
                "pillChipFill" to Triple(p.pillChipFillArgb, 28.0, 28.0),
                "checkBadgeFill" to Triple(p.checkBadgeFillArgb, 55.0, 44.0),
                "unselectedOutline" to Triple(p.unselectedOutlineArgb, 62.0, 40.0),
                "pillBorder" to Triple(p.pillBorderArgb, 62.0, 40.0),
                "selectedOutline" to Triple(p.selectedOutlineArgb, 74.0, 32.0),
                "scanChipFill" to Triple(p.scanChipFillArgb, 82.0, 24.0)
            )
            for ((tokenName, spec) in coloredTokens) {
                val (argb, targetTone, minChroma) = spec
                val hct = Hct.fromInt((0xFF shl 24) or (argb and 0x00FFFFFF))
                assertTrue(
                    "$name $tokenName hue delta exceeded 6 deg (seed=$expectedHue, actual=${hct.hue})",
                    angularHueDiff(expectedHue, hct.hue) <= 6.0
                )
                assertTrue(
                    "$name $tokenName chroma ${hct.chroma} too low (gray/white detected, min=$minChroma)",
                    hct.chroma >= minChroma
                )
                assertEquals(
                    "$name $tokenName tone mismatch (expected=$targetTone, actual=${hct.tone})",
                    targetTone,
                    hct.tone,
                    4.0
                )
            }

            // Brightness hierarchy: pillFill(18) < pillChip(28) < badge(55) < outline62(62) < selectedOutline(74) < scanChip(82) < text(95)
            val tPill = Hct.fromInt((0xFF shl 24) or (p.pillFillArgb and 0x00FFFFFF)).tone
            val tChip = Hct.fromInt((0xFF shl 24) or (p.pillChipFillArgb and 0x00FFFFFF)).tone
            val tBadge = Hct.fromInt(p.checkBadgeFillArgb).tone
            val tUnselected = Hct.fromInt(p.unselectedOutlineArgb).tone
            val tSelected = Hct.fromInt(p.selectedOutlineArgb).tone
            val tScanChip = Hct.fromInt(p.scanChipFillArgb).tone
            val tText = Hct.fromInt(p.pillTextArgb).tone
            assertTrue(
                "$name brightness order violated: $tPill < $tChip < $tBadge < $tUnselected < $tSelected < $tScanChip < $tText",
                tPill < tChip && tChip < tBadge && tBadge < tUnselected && tUnselected < tSelected && tSelected < tScanChip && tScanChip < tText
            )

            // Verify rendered canvas outlines and check badge follow the dynamic color
            view.setDynamicColorSeedOverride(seed)
            bmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(canvas, w, h, timeMs = 3500L)

            val pad = (3.5f * density).toInt()
            val selTopPx = bmp.getPixel((selectedNode.bounds.left + selectedNode.bounds.right) / 2, selectedNode.bounds.top - pad)
            assertTrue("$name selected outline should be fully opaque", Color.alpha(selTopPx) >= 220)
            val selHue = Hct.fromInt((0xFF shl 24) or (selTopPx and 0x00FFFFFF)).hue
            assertTrue("$name rendered selected outline hue delta > 6 deg", angularHueDiff(expectedHue, selHue) <= 6.0)

            val unselTopPx = bmp.getPixel((unselectedNode.bounds.left + unselectedNode.bounds.right) / 2, unselectedNode.bounds.top - pad)
            assertTrue("$name unselected outline should be ~60% alpha", Color.alpha(unselTopPx) in 100..175)
            val unselHue = Hct.fromInt((0xFF shl 24) or (unselTopPx and 0x00FFFFFF)).hue
            assertTrue("$name rendered unselected outline hue delta > 6 deg", angularHueDiff(expectedHue, unselHue) <= 6.0)
        }
        bmp.recycle()
    }

    // =========================================================================
    // FIX TEST 7: Save PNG frames of pick mode with 0, 1, and 3 items selected
    // =========================================================================
    private fun drawMockDynamicTopAndBottomPills(
        canvas: Canvas,
        w: Float,
        h: Float,
        density: Float,
        palette: DynamicShieldPalette,
        selectedCount: Int
    ) {
        val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.pillFillArgb
            style = Paint.Style.FILL
        }
        val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.pillBorderArgb
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.pillChipFillArgb
            style = Paint.Style.FILL
        }
        val scanChipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.scanChipFillArgb
            style = Paint.Style.FILL
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.pillTextArgb
            textSize = 13f * density
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val darkIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.scanChipIconArgb
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
            strokeCap = Paint.Cap.ROUND
        }

        // Top pill (deep 18% fill @ 95% alpha, 1dp 62% border @ 85% alpha, 28% chips)
        val topRect = RectF(14f * density, 38f * density, w - 14f * density, 90f * density)
        val topCorner = 24f * density
        canvas.drawRoundRect(topRect, topCorner, topCorner, pillFillPaint)
        canvas.drawRoundRect(topRect, topCorner, topCorner, pillBorderPaint)

        // X chip
        val xCx = topRect.left + 26f * density
        val xCy = topRect.centerY()
        canvas.drawCircle(xCx, xCy, 18f * density, chipPaint)
        canvas.drawText("X", xCx, xCy + 4.5f * density, textPaint)

        // Count chip
        val countRect = RectF(topRect.centerX() - 34f * density, topRect.top + 8f * density, topRect.centerX() + 34f * density, topRect.bottom - 8f * density)
        canvas.drawRoundRect(countRect, 16f * density, 16f * density, chipPaint)
        canvas.drawText(selectedCount.toString(), countRect.centerX(), countRect.centerY() + 5f * density, textPaint)

        // Scroll chip
        val scrollRect = RectF(topRect.right - 84f * density, topRect.top + 8f * density, topRect.right - 8f * density, topRect.bottom - 8f * density)
        canvas.drawRoundRect(scrollRect, 16f * density, 16f * density, chipPaint)
        canvas.drawText("Scroll", scrollRect.centerX(), scrollRect.centerY() + 4.5f * density, textPaint)

        // Bottom pill (deep 18% fill @ 95% alpha, 1dp 62% border, 82% scan button + 28% module chips)
        val botRect = RectF(12f * density, h - 78f * density, w - 12f * density, h - 18f * density)
        canvas.drawRoundRect(botRect, topCorner, topCorner, pillFillPaint)
        canvas.drawRoundRect(botRect, topCorner, topCorner, pillBorderPaint)

        // First button: light 82% scan chip with dark 15% icon
        val scanRect = RectF(botRect.left + 10f * density, botRect.top + 11f * density, botRect.left + 52f * density, botRect.bottom - 11f * density)
        canvas.drawRoundRect(scanRect, 14f * density, 14f * density, scanChipPaint)
        val iconR = 7f * density
        canvas.drawRoundRect(
            RectF(scanRect.centerX() - iconR, scanRect.centerY() - iconR, scanRect.centerX() + iconR, scanRect.centerY() + iconR),
            3f * density,
            3f * density,
            darkIconPaint
        )

        // Module chips: Grammar, Translate, Reply
        val labels = listOf("Grammar", "Translate", "Reply")
        var curX = scanRect.right + 8f * density
        val chipWidths = listOf(84f, 88f, 68f)
        labels.forEachIndexed { idx, label ->
            val cw = chipWidths[idx] * density
            val cr = RectF(curX, botRect.top + 11f * density, (curX + cw).coerceAtMost(botRect.right - 8f * density), botRect.bottom - 11f * density)
            canvas.drawRoundRect(cr, 14f * density, 14f * density, chipPaint)
            canvas.drawText(label, cr.centerX(), cr.centerY() + 4.5f * density, textPaint)
            curX = cr.right + 7f * density
        }
    }

    @Test
    fun fixTest7_savePickModePngFramesWith0_1_and_3ItemsSelected() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density
        val seedBlue = 0xFF0077C2.toInt()
        val palette = DynamicShieldPalette.fromSeedArgb(seedBlue)

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
            setDynamicColorSeedOverride(seedBlue)
        }

        // Realistic WhatsApp-like tappable elements matching mock chat bubbles
        val nodes = listOf(
            ScreenTextNode("Nov 28, 2026", Rect((122 * density).toInt(), (108 * density).toInt(), (238 * density).toInt(), (132 * density).toInt())),
            ScreenTextNode("I think u got me with this one", Rect((22 * density).toInt(), (150 * density).toInt(), (262 * density).toInt(), (214 * density).toInt())),
            ScreenTextNode("You", Rect((118 * density).toInt(), (236 * density).toInt(), (166 * density).toInt(), (256 * density).toInt())),
            ScreenTextNode("Haha I felt it, let's meet at 6", Rect((114 * density).toInt(), (262 * density).toInt(), (338 * density).toInt(), (326 * density).toInt())),
            ScreenTextNode("Voice message 0:15", Rect((22 * density).toInt(), (350 * density).toInt(), (246 * density).toInt(), (412 * density).toInt())),
            ScreenTextNode("Sounds good, see you soon!", Rect((100 * density).toInt(), (436 * density).toInt(), (338 * density).toInt(), (500 * density).toInt())),
            ScreenTextNode("Bring the charger too please", Rect((22 * density).toInt(), (524 * density).toInt(), (276 * density).toInt(), (588 * density).toInt()))
        )

        val configs = listOf(
            Triple("0_selected", emptySet<Int>(), "0 selected"),
            Triple("1_selected", setOf(1), "1 selected"),
            Triple("3_selected", setOf(1, 3, 5), "3 selected")
        )

        val (outDir, artifactDir) = resolveOutputDirs()
        val thumbW = 280
        val thumbH = 622
        val gap = 22
        val labelH = 48
        val stripBmp = Bitmap.createBitmap(gap + configs.size * (thumbW + gap), gap + thumbH + labelH, Bitmap.Config.ARGB_8888)
        val stripCanvas = Canvas(stripBmp)
        stripCanvas.drawColor(Color.rgb(8, 10, 14))

        val rawBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rawCanvas = Canvas(rawBmp)
        val composedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val composedCanvas = Canvas(composedBmp)
        val phoneClipPath = Path().apply {
            addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), pixel7CornerPx, pixel7CornerPx, Path.Direction.CW)
        }
        val blitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val phoneBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(235, 238, 244)
            textSize = 24f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val bubbleInPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(31, 44, 52) }
        val bubbleOutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 92, 75) }
        val chipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 34, 41) }
        val msgTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(233, 237, 239)
            textSize = 13.5f * density
        }

        configs.forEachIndexed { idx, (fileKey, selectedIndices, caption) ->
            var order = 0
            val boxes = nodes.mapIndexed { nodeIdx, node ->
                if (nodeIdx in selectedIndices) {
                    order++
                    VisibleMultiSelectBox(node, "id-$nodeIdx", order)
                } else {
                    VisibleMultiSelectBox(node, null, null)
                }
            }
            view.setBoxes(boxes)
            rawBmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(rawCanvas, w, h, timeMs = 3500L)
            assertEquals(nodes.size, view.lastRenderedOutlineCount)
            assertEquals(selectedIndices.size, view.lastRenderedSelectedBadgeCount)

            composedBmp.eraseColor(Color.TRANSPARENT)
            val sc = composedCanvas.save()
            composedCanvas.clipPath(phoneClipPath)
            // Dark WhatsApp background (#0B141A) + chat bubbles
            composedCanvas.drawColor(Color.rgb(11, 20, 26))
            nodes.forEachIndexed { nodeIdx, node ->
                val rf = RectF(node.bounds)
                val bgPaint = when (nodeIdx) {
                    0, 2 -> chipBgPaint
                    3, 5 -> bubbleOutPaint
                    else -> bubbleInPaint
                }
                val cr = minOf(12f * density, rf.height() * 0.45f)
                composedCanvas.drawRoundRect(rf, cr, cr, bgPaint)
                composedCanvas.drawText(
                    node.text,
                    rf.left + 10f * density,
                    rf.centerY() + 4.5f * density,
                    msgTextPaint
                )
            }
            // Draw overlay (edge glow + all outlines + selected fills & check badges)
            composedCanvas.drawBitmap(rawBmp, 0f, 0f, blitPaint)
            // Draw top & bottom deep dynamic-color pills
            drawMockDynamicTopAndBottomPills(composedCanvas, w.toFloat(), h.toFloat(), density, palette, selectedIndices.size)
            composedCanvas.restoreToCount(sc)

            val fileName = "pick_$fileKey.png"
            FileOutputStream(File(outDir, fileName)).use { composedBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            FileOutputStream(File(artifactDir, fileName)).use { composedBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("Missing $fileName", File(outDir, fileName).exists())

            val left = gap + idx * (thumbW + gap)
            val top = gap
            val dst = RectF(left.toFloat(), top.toFloat(), (left + thumbW).toFloat(), (top + thumbH).toFloat())
            val thumbCorner = (pixel7CornerPx * (thumbW.toFloat() / w)).coerceAtLeast(10f)
            val tc = stripCanvas.save()
            val clipThumb = Path().apply { addRoundRect(dst, thumbCorner, thumbCorner, Path.Direction.CW) }
            stripCanvas.clipPath(clipThumb)
            stripCanvas.drawBitmap(composedBmp, null, dst, blitPaint)
            stripCanvas.restoreToCount(tc)
            stripCanvas.drawRoundRect(dst, thumbCorner, thumbCorner, phoneBorderPaint)
            stripCanvas.drawText(caption, dst.centerX(), top + thumbH + 34f, labelPaint)
        }

        val stripName = "pick_mode_0_1_3_strip.png"
        FileOutputStream(File(outDir, stripName)).use { stripBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        FileOutputStream(File(artifactDir, stripName)).use { stripBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Missing $stripName", File(outDir, stripName).exists())

        rawBmp.recycle()
        composedBmp.recycle()
        stripBmp.recycle()
    }

    // =========================================================================
    // CORE TEST 6: Save PNG frames at t = 1.0s, 2.2s, and 6.0s
    // =========================================================================
    @Test
    fun coreTest6_savePngFramesAt1_0s_2_2s_and_6_0s() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
            setDynamicColorSeedOverride(0xFF0077C2.toInt())
        }

        saveDarkAppContactStrip(
            view = view,
            w = w,
            h = h,
            density = density,
            pixel7CornerPx = pixel7CornerPx,
            timestamps = listOf(
                1000L to "1.0s",
                2200L to "2.2s",
                6000L to "6.0s"
            ),
            filePrefix = "frame_t",
            stripFileName = "settled_strip_3frames.png"
        )
    }

    // =========================================================================
    // SCAN TEST 1: Scan starts at 1.25s (+/- 0.05s) and ends at ~2.75s
    // =========================================================================
    @Test
    fun scanTest1_startsAt1_25sAndEndsAt2_75s() {
        assertFalse("Scan must be inactive at 1.20s", ScreenEdgeGlowMath.computeScanPass(1200L).isActive)
        assertFalse("Scan must be inactive at 1.24s", ScreenEdgeGlowMath.computeScanPass(1240L).isActive)

        // Active within 0.05s of 1.25s with fade-in envelope
        val early = ScreenEdgeGlowMath.computeScanPass(1280L)
        assertTrue("Scan must be active by 1.28s (within 0.05s of 1.25s)", early.isActive)
        assertTrue("Scan must fade in during first 8%", early.alphaFactor in 0.05f..0.85f)

        // Full visibility in middle and exact ease-in-out midpoint at 2.00s
        val mid = ScreenEdgeGlowMath.computeScanPass(2000L)
        assertTrue("Scan must be active at 2.00s", mid.isActive)
        assertEquals("Midpoint progress must be 0.50 at 2.00s", 0.50f, mid.progress, 0.005f)
        assertEquals("Midpoint alpha must be 1.00", 1.00f, mid.alphaFactor, 0.001f)

        // Verify slow-fast-slow ease-in-out speed profile
        val p1 = ScreenEdgeGlowMath.computeScanPass(1400L).progress // first 150ms
        val pMidA = ScreenEdgeGlowMath.computeScanPass(1925L).progress
        val pMidB = ScreenEdgeGlowMath.computeScanPass(2075L).progress // middle 150ms
        val pEndA = ScreenEdgeGlowMath.computeScanPass(2600L).progress // last 150ms
        val startSpeed = p1
        val midSpeed = pMidB - pMidA
        val endSpeed = 1f - pEndA
        assertTrue("Middle speed ($midSpeed) must be faster than start ($startSpeed)", midSpeed > startSpeed * 2.5f)
        assertTrue("Middle speed ($midSpeed) must be faster than end ($endSpeed)", midSpeed > endSpeed * 2.5f)

        // Fade-out in last 10% (2600ms..2750ms) and ended after 2.75s
        val late = ScreenEdgeGlowMath.computeScanPass(2690L)
        assertTrue("Scan should still be fading out at 2.69s", late.isActive && late.alphaFactor < 0.7f)
        assertFalse("Scan must be inactive after 2.75s", ScreenEdgeGlowMath.computeScanPass(2760L).isActive)
        assertFalse("Scan must be inactive at 2.80s", ScreenEdgeGlowMath.computeScanPass(2800L).isActive)
    }

    // =========================================================================
    // SCAN TEST 2: Only one pass happens per opening
    // =========================================================================
    @Test
    fun scanTest2_onlyOnePassHappensPerOpening() {
        var transitionsToActive = 0
        var wasActive = false
        for (t in 0L..30_000L step 25L) {
            val active = ScreenEdgeGlowMath.computeScanPass(t).isActive
            if (active && !wasActive) {
                transitionsToActive++
            }
            wasActive = active
            if (t >= 2775L) {
                assertFalse("Scan repeated unexpectedly at t=${t}ms", active)
            }
        }
        assertEquals("Exactly one scan pass must occur per opening", 1, transitionsToActive)
    }

    // =========================================================================
    // SCAN TEST 3: Scan band hue within 6 degrees of dynamic color, no white added
    // =========================================================================
    @Test
    fun scanTest3_bandHueWithin6DegreesOfDynamicColorAndNoWhiteAdded() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
        }

        val testSeeds = listOf(
            "Blue" to 0xFF0077C2.toInt(),
            "Green" to 0xFF00895B.toInt(),
            "Red" to 0xFFD32F2F.toInt(),
            "Yellow" to 0xFFFFC107.toInt()
        )
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val leadY = (h * 0.50f).toInt() // exact midpoint at t = 2.0s
        val leadSampleY = (leadY - (0.75f * density).toInt().coerceAtLeast(1)).coerceIn(0, h - 1)
        val trailSampleY = (leadY - (18f * density).toInt()).coerceIn(0, h - 1)

        for ((name, seed) in testSeeds) {
            val expectedHue = Hct.fromInt(seed).hue
            val isYellow = expectedHue in 72.0..135.0
            view.setDynamicColorSeedOverride(seed)
            bmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(canvas, w, h, timeMs = 2000L)

            // Check both the bright 1.5dp leading line AND the soft 110dp trail
            val samples = listOf("scan-lead" to leadSampleY, "scan-trail" to trailSampleY)
            for ((tag, y) in samples) {
                val px = bmp.getPixel(w / 2, y)
                val alpha = Color.alpha(px)
                val minAlpha = if (tag == "scan-lead") 200 else 30
                assertTrue("$name $tag expected visible scan pixel at y=$y but alpha=$alpha", alpha >= minAlpha)

                val opaqueRgb = (0xFF shl 24) or (px and 0x00FFFFFF)
                val hct = Hct.fromInt(opaqueRgb)
                val hueDelta = angularHueDiff(expectedHue, hct.hue)
                assertTrue(
                    "$name $tag hue delta $hueDelta deg exceeded 6 deg (seed=$expectedHue, actual=${hct.hue})",
                    hueDelta <= 6.0
                )
                assertTrue(
                    "$name $tag chroma ${hct.chroma} too low (white added)",
                    hct.chroma >= 38.0
                )
                val maxTone = if (isYellow) 89.0 else 80.0
                assertTrue(
                    "$name $tag tone ${hct.tone} too close to white (max=$maxTone)",
                    hct.tone <= maxTone
                )
            }
        }
        bmp.recycle()
    }

    // =========================================================================
    // SCAN TEST 4: Pixels outside the scan band keep tint < 3%
    // =========================================================================
    @Test
    fun scanTest4_pixelsOutsideBandKeepTintUnder3Percent() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
            setDynamicColorSeedOverride(0xFF0077C2.toInt())
        }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bandHeightPx = 110f * density
        val edgeMarginPx = (36f * density).toInt()
        val bandBufferPx = (8f * density).toInt()

        for (timeMs in listOf(1600L, 2000L, 2400L)) {
            bmp.eraseColor(Color.TRANSPARENT)
            view.renderFrameAt(canvas, w, h, timeMs = timeMs)

            val scan = ScreenEdgeGlowMath.computeScanPass(timeMs)
            assertTrue("Scan should be active at t=${timeMs}ms", scan.isActive)
            val leadY = scan.progress * h
            val trailTop = leadY - bandHeightPx

            var checkedPoints = 0
            // Sample interior vertical column safely away from screen edges and outside the 110dp scan band
            for (y in edgeMarginPx until (h - edgeMarginPx) step (24f * density).toInt()) {
                val insideBand = y >= (trailTop - bandBufferPx) && y <= (leadY + bandBufferPx)
                if (insideBand) continue
                val px = bmp.getPixel(w / 2, y)
                val alphaFrac = Color.alpha(px) / 255f
                assertTrue(
                    "Pixel outside scan band at t=${timeMs}ms, y=$y had alpha ${(alphaFrac * 100f)}% (must be < 3%)",
                    alphaFrac < 0.03f
                )
                checkedPoints++
            }
            assertTrue("Should verify at least 15 exterior interior points at t=${timeMs}ms", checkedPoints >= 15)
        }
        bmp.recycle()
    }

    // =========================================================================
    // SCAN TEST 5: Save PNG frames at t = 1.6s, 2.0s, and 2.4s
    // =========================================================================
    @Test
    fun scanTest5_saveScanPngFramesAt1_6s_2_0s_and_2_4s() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val density = ctx.resources.displayMetrics.density
        val w = (360f * density).toInt()
        val h = (800f * density).toInt()
        val pixel7CornerPx = 30f * density

        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        ).apply {
            setDeviceCornerRadiiForTest(pixel7CornerPx, pixel7CornerPx, pixel7CornerPx, pixel7CornerPx)
            setDynamicColorSeedOverride(0xFF0077C2.toInt())
        }

        saveDarkAppContactStrip(
            view = view,
            w = w,
            h = h,
            density = density,
            pixel7CornerPx = pixel7CornerPx,
            timestamps = listOf(
                1600L to "1.6s",
                2000L to "2.0s",
                2400L to "2.4s"
            ),
            filePrefix = "scan_t",
            stripFileName = "scan_strip_3frames.png"
        )
    }

    // =========================================================================
    // SMART BAR PLACEMENT, PULL-HINT NUDGE, ACCIDENTAL-TOUCH & AUTO-WAKE TESTS
    // =========================================================================
    @Test
    fun smartBarDock_defaultsToTopForMiddleAndBottom_flipsToBottomForTopHighlight() {
        val bottomHighlight = Rect(80, 1750, 960, 1920)
        val middleHighlight = Rect(80, 1080, 960, 1260)
        val topHighlight = Rect(80, 260, 960, 420)

        assertEquals(
            "Bottom highlight should dock bar at TOP",
            ActionBarDock.TOP,
            TelescopeOverlayLayoutMath.resolveSmartDock(bottomHighlight, screenH)
        )
        assertEquals(
            "Middle highlight should dock bar at TOP",
            ActionBarDock.TOP,
            TelescopeOverlayLayoutMath.resolveSmartDock(middleHighlight, screenH)
        )
        assertEquals(
            "Null highlight should default to TOP",
            ActionBarDock.TOP,
            TelescopeOverlayLayoutMath.resolveSmartDock(null, screenH)
        )
        assertEquals(
            "Top highlight should flip bar to BOTTOM",
            ActionBarDock.BOTTOM,
            TelescopeOverlayLayoutMath.resolveSmartDock(topHighlight, screenH)
        )

        val topInset = 110
        val bottomInset = 96
        val barH = 210
        val topPillClearance = 192

        val topDockedSingleY = TelescopeOverlayLayoutMath.computeSmartDockedY(
            dock = ActionBarDock.TOP,
            windowHeightPx = barH,
            screenHeightPx = screenH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            multiSelectTopClearancePx = 0
        )
        assertEquals(topInset, topDockedSingleY)

        val topDockedMultiY = TelescopeOverlayLayoutMath.computeSmartDockedY(
            dock = ActionBarDock.TOP,
            windowHeightPx = barH,
            screenHeightPx = screenH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            multiSelectTopClearancePx = topPillClearance
        )
        assertEquals(
            "In Multi-Select mode, TOP-docked action bar must sit cleanly below top pill",
            topInset + topPillClearance,
            topDockedMultiY
        )

        val bottomDockedY = TelescopeOverlayLayoutMath.computeSmartDockedY(
            dock = ActionBarDock.BOTTOM,
            windowHeightPx = barH,
            screenHeightPx = screenH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            multiSelectTopClearancePx = topPillClearance
        )
        assertEquals(screenH - bottomInset - barH, bottomDockedY)
    }

    @Test
    fun pullHintOffset_nudgesDownFromTopAndUpFromBottom() {
        val density = 3.0f
        val topNudge = TelescopeOverlayLayoutMath.computePullHintSignedOffsetPx(ActionBarDock.TOP, density)
        val bottomNudge = TelescopeOverlayLayoutMath.computePullHintSignedOffsetPx(ActionBarDock.BOTTOM, density)
        assertTrue("TOP dock should nudge downward (+)", topNudge > 0)
        assertTrue("BOTTOM dock should nudge upward (-)", bottomNudge < 0)
        assertEquals(topNudge, -bottomNudge)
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
    fun scrollResumeSkipOpening_startsAtScanPassWithoutReplayingOpeningGrow() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val view = TelescopeMultiSelectOverlay.MultiSelectCanvasView(
            context = ctx,
            onNodeTapped = {},
            onSwipeToScroll = {}
        )
        view.layout(0, 0, 1080, 2400)

        // Fresh launch starts at 0ms (full opening grow + scan)
        view.startOpeningAnimation(skipOpening = false)
        assertEquals(0L, view.currentElapsedMsForTest)
        view.launchPendingAnimationIfReadyForTest()
        assertTrue("Fresh launch should start near 0ms", view.currentElapsedMsForTest < 200L)

        // Returning after scroll starts directly at SCAN_START_MS and NEVER resets to 0ms
        view.startOpeningAnimation(skipOpening = true)
        assertEquals(ScreenEdgeGlowMath.SCAN_START_MS, view.currentElapsedMsForTest)
        view.launchPendingAnimationIfReadyForTest()
        assertTrue(
            "Scroll comeback must stay >= SCAN_START_MS (${ScreenEdgeGlowMath.SCAN_START_MS}) so opening grow never replays, got ${view.currentElapsedMsForTest}",
            view.currentElapsedMsForTest >= ScreenEdgeGlowMath.SCAN_START_MS
        )

        view.release()
    }
}
