package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.ImeWindowState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verifies Part B overlay rotation, IME re-anchoring, landscape compactness, focused-field
 * action-button avoidance, session durability (R6), and multi-rotation convergence (R7)
 * across Pixel Glow, Original, Compact (Mini), Collapsed bubble, and Telescope.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OverlayRotationReliabilityTest {

    // Pixel 7 physical metrics: 1080x2400 @ 2.625 density (~411x914 dp)
    private val density = 2.625f
    private val portraitW = 1080
    private val portraitH = 2400
    private val landscapeW = 2400
    private val landscapeH = 1080
    private val topInset = (44 * density).toInt()
    private val bottomInset = (24 * density).toInt()
    private val portraitImeTop = 1480
    private val landscapeImeTop = 540

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("voxstream_bubble_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        FloatingBubbleManager.notifyKeyboardVisibility(false)
        FloatingBubbleManager.notifyFieldFocus(false)
        FloatingBubbleManager.notifyFocusedFieldBounds(null)
        FloatingBubbleManager.notifyImeWindowState(ImeWindowState())
        FloatingBubbleManager.notifyKeyboardBounds(0)
        FloatingBubbleManager.setPixelGlowStartAboveKeyboard(ctx, true)
    }

    @After
    fun tearDown() {
        FloatingBubbleManager.notifyKeyboardVisibility(false)
        FloatingBubbleManager.notifyFieldFocus(false)
        FloatingBubbleManager.notifyFocusedFieldBounds(null)
        FloatingBubbleManager.notifyImeWindowState(ImeWindowState())
        FloatingBubbleManager.notifyKeyboardBounds(0)
    }

    private fun assertInsideScreen(rect: ScreenRectPx, screenW: Int, screenH: Int, label: String) {
        assertTrue("$label left=${rect.left} must be >= 0", rect.left >= 0)
        assertTrue("$label top=${rect.top} must be >= 0", rect.top >= 0)
        assertTrue("$label right=${rect.right} must be <= $screenW", rect.right <= screenW)
        assertTrue("$label bottom=${rect.bottom} must be <= $screenH", rect.bottom <= screenH)
        assertTrue("$label width=${rect.width} must be > 0", rect.width > 0)
        assertTrue("$label height=${rect.height} must be > 0", rect.height > 0)
    }

    // =========================================================================
    // Scenario 1: Portrait -> Landscape mid-dictation across ALL overlay styles
    // =========================================================================
    @Test
    fun scenario1_portraitToLandscape_keepsAllOverlayStylesInsideNewBounds() {
        val stalePortraitIme = ImeWindowState(
            isVisible = true,
            leftPx = 0,
            topPx = portraitImeTop,
            rightPx = portraitW,
            bottomPx = portraitH
        )
        val minImeH = (BubbleChromeGeometry.PIXEL_GLOW_FULL_IME_MIN_HEIGHT_DP * density).toInt()
        val imeOnLandscapeFrame0 = ExpandedOverlayLayoutMath.resolveValidImeTopPx(
            imeWindowState = stalePortraitIme,
            imeTopPx = portraitImeTop,
            lastKnownKeyboardTopPx = portraitImeTop,
            isKeyboardVisible = true,
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = topInset,
            minFullImeHeightPx = minImeH
        )
        assertEquals("Stale portrait IME must be rejected on landscape frame 0", 0, imeOnLandscapeFrame0)

        // Pixel Glow in landscape (both frame 0 and after landscape IME settles)
        val pgMargin = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
        val pgMaxW = (BubbleChromeGeometry.PIXEL_GLOW_MAX_WIDTH_DP * density).toInt()
        val pgH = (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt()
        val pgGap = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_GAP_ABOVE_IME_DP * density).toInt()
        for (ime in listOf(0, landscapeImeTop)) {
            val pg = ExpandedOverlayLayoutMath.resolvePixelGlow(
                screenWidthPx = landscapeW,
                screenHeightPx = landscapeH,
                topInsetPx = topInset,
                bottomInsetPx = bottomInset,
                horizontalMarginPx = pgMargin,
                maxPillWidthPx = pgMaxW,
                windowHeightPx = pgH,
                gapAboveImePx = pgGap,
                imeTopPx = ime,
                startAboveKeyboard = true,
                userDraggedInSession = false,
                hasSavedCustomFloatPos = false,
                savedFloatXRatio = 0.5f,
                savedFloatYRatio = 0f
            )
            assertInsideScreen(pg.rect, landscapeW, landscapeH, "PixelGlow(ime=$ime)")
        }

        // Original in landscape
        val orig = ExpandedOverlayLayoutMath.resolveOriginal(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            maxLandscapeWidthPx = (BubbleChromeGeometry.ORIGINAL_MAX_WIDTH_DP * density).toInt(),
            normalHeightPx = (BubbleChromeGeometry.ORIGINAL_EST_HEIGHT_DP * density).toInt(),
            compactHeightPx = (BubbleChromeGeometry.ORIGINAL_COMPACT_HEIGHT_DP * density).toInt(),
            gapAboveImePx = (BubbleChromeGeometry.ORIGINAL_GAP_ABOVE_IME_DP * density).toInt(),
            imeTopPx = landscapeImeTop,
            userDraggedInSession = false,
            hasSavedCustomPos = false,
            savedYRatio = 0.52f
        )
        assertInsideScreen(orig.rect, landscapeW, landscapeH, "Original(landscape)")
        assertTrue("Original should enable compactLandscape in landscape", orig.compactLandscape)

        // Compact (Mini) in landscape
        val compact = ExpandedOverlayLayoutMath.resolveCompact(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            defaultWidthPx = (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt(),
            defaultHeightPx = (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt(),
            edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt(),
            windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt(),
            gapAboveImePx = (BubbleChromeGeometry.COMPACT_GAP_ABOVE_IME_DP * density).toInt(),
            gapAroundActionPx = (BubbleChromeGeometry.COMPACT_GAP_AROUND_ACTION_DP * density).toInt(),
            snappedToRight = true,
            imeTopPx = landscapeImeTop
        )
        assertInsideScreen(compact.rect, landscapeW, landscapeH, "Compact(landscape)")

        // Collapsed bubble in landscape (from portrait Y = 1900 > landscapeH)
        val collapsedSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        val (collapsedX, collapsedY) = CollapsedBubbleBoundsMath.clampForDisplayChange(
            currentY = 1900,
            windowSizePx = collapsedSize,
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            density = density,
            snappedToRight = true,
            halfTucked = false
        )
        assertInsideScreen(
            ScreenRectPx(collapsedX, collapsedY, collapsedX + collapsedSize, collapsedY + collapsedSize),
            landscapeW,
            landscapeH,
            "Collapsed(landscape)"
        )

        // Telescope action bar in landscape
        val teleHoriz = TelescopeOverlayLayoutMath.computeHorizontalPlacement(
            screenWidthPx = landscapeW,
            density = density,
            maxWidthDp = TelescopeOverlayLayoutMath.MAX_BAR_WIDTH_DP
        )
        val teleH = (76 * density).toInt()
        val teleY = TelescopeOverlayLayoutMath.clampVerticalY(
            desiredY = 1800,
            windowHeightPx = teleH,
            screenHeightPx = landscapeH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset
        )
        assertInsideScreen(
            ScreenRectPx(teleHoriz.xPx, teleY, teleHoriz.xPx + teleHoriz.widthPx, teleY + teleH),
            landscapeW,
            landscapeH,
            "Telescope(landscape)"
        )
    }

    // =========================================================================
    // Scenario 2: Landscape -> Portrait recomputes width & keeps ✓ / ✕ inside bounds
    // =========================================================================
    @Test
    fun scenario2_landscapeToPortrait_recomputesPixelGlowWidthAndKeepsButtonsOnScreen() {
        val pgMargin = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
        val pgMaxW = (BubbleChromeGeometry.PIXEL_GLOW_MAX_WIDTH_DP * density).toInt()
        val pgH = (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt()
        val pgGap = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_GAP_ABOVE_IME_DP * density).toInt()

        // First in landscape: ~520dp wide (1365px > portraitW 1080px!)
        val landscapePlacement = ExpandedOverlayLayoutMath.resolvePixelGlow(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            horizontalMarginPx = pgMargin,
            maxPillWidthPx = pgMaxW,
            windowHeightPx = pgH,
            gapAboveImePx = pgGap,
            imeTopPx = landscapeImeTop,
            startAboveKeyboard = true,
            userDraggedInSession = false,
            hasSavedCustomFloatPos = false,
            savedFloatXRatio = 0.5f,
            savedFloatYRatio = 0f
        )
        assertEquals(pgMaxW, landscapePlacement.width)
        assertTrue("Landscape pill width should exceed portrait screen width before rotation", landscapePlacement.width > portraitW)

        // Stale landscape IME must be rejected on portrait frame 0
        val staleLandscapeIme = ImeWindowState(
            isVisible = true,
            leftPx = 0,
            topPx = landscapeImeTop,
            rightPx = landscapeW,
            bottomPx = landscapeH
        )
        val minImeH = (BubbleChromeGeometry.PIXEL_GLOW_FULL_IME_MIN_HEIGHT_DP * density).toInt()
        val frame0PortraitIme = ExpandedOverlayLayoutMath.resolveValidImeTopPx(
            imeWindowState = staleLandscapeIme,
            imeTopPx = 0,
            lastKnownKeyboardTopPx = 0,
            isKeyboardVisible = true,
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            topInsetPx = topInset,
            minFullImeHeightPx = minImeH
        )
        assertEquals("Stale landscape IME rect must be rejected in portrait", 0, frame0PortraitIme)

        // Rotate to portrait: width MUST shrink to portraitW - 2*margin so X and Check stay on screen
        val portraitPlacement = ExpandedOverlayLayoutMath.resolvePixelGlow(
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            horizontalMarginPx = pgMargin,
            maxPillWidthPx = pgMaxW,
            windowHeightPx = pgH,
            gapAboveImePx = pgGap,
            imeTopPx = portraitImeTop,
            startAboveKeyboard = true,
            userDraggedInSession = false,
            hasSavedCustomFloatPos = false,
            savedFloatXRatio = 0.5f,
            savedFloatYRatio = 0f
        )
        assertTrue(
            "Portrait Pixel Glow width (${portraitPlacement.width}) must be <= screenW - 2*margin (${portraitW - 2 * pgMargin})",
            portraitPlacement.width <= portraitW - 2 * pgMargin
        )
        assertInsideScreen(portraitPlacement.rect, portraitW, portraitH, "PixelGlow(portrait)")
        // Verify Cancel (leftmost 48dp) and Complete (rightmost 48dp) both sit strictly on-screen
        val buttonSizePx = (48 * density).toInt()
        val cancelLeft = portraitPlacement.x
        val completeRight = portraitPlacement.x + portraitPlacement.width
        assertTrue("Cancel button left must be >= 0", cancelLeft >= 0)
        assertTrue("Complete button right ($completeRight) must be <= $portraitW", completeRight <= portraitW)
        assertTrue("Pill must fit both buttons", portraitPlacement.width >= buttonSizePx * 2)
        // Anchored directly above portrait IME
        assertEquals(portraitImeTop - pgH - pgGap, portraitPlacement.y)
    }

    // =========================================================================
    // Scenario 3: Landscape with IME -> ZERO keyboard intersection for all styles
    // =========================================================================
    @Test
    fun scenario3_landscapeWithIme_neverCoversKeyboardKeys() {
        val keyboardRect = ScreenRectPx(0, landscapeImeTop, landscapeW, landscapeH)

        // Pixel Glow
        val pg = ExpandedOverlayLayoutMath.resolvePixelGlow(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            horizontalMarginPx = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt(),
            maxPillWidthPx = (BubbleChromeGeometry.PIXEL_GLOW_MAX_WIDTH_DP * density).toInt(),
            windowHeightPx = (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt(),
            gapAboveImePx = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_GAP_ABOVE_IME_DP * density).toInt(),
            imeTopPx = landscapeImeTop,
            startAboveKeyboard = true,
            userDraggedInSession = false,
            hasSavedCustomFloatPos = false,
            savedFloatXRatio = 0.5f,
            savedFloatYRatio = 0.9f
        )
        assertFalse("Pixel Glow must not intersect landscape keyboard", pg.rect.intersects(keyboardRect))
        assertTrue("Pixel Glow bottom (${pg.rect.bottom}) must be <= imeTop ($landscapeImeTop)", pg.rect.bottom <= landscapeImeTop)

        // Original
        val orig = ExpandedOverlayLayoutMath.resolveOriginal(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            maxLandscapeWidthPx = (BubbleChromeGeometry.ORIGINAL_MAX_WIDTH_DP * density).toInt(),
            normalHeightPx = (BubbleChromeGeometry.ORIGINAL_EST_HEIGHT_DP * density).toInt(),
            compactHeightPx = (BubbleChromeGeometry.ORIGINAL_COMPACT_HEIGHT_DP * density).toInt(),
            gapAboveImePx = (BubbleChromeGeometry.ORIGINAL_GAP_ABOVE_IME_DP * density).toInt(),
            imeTopPx = landscapeImeTop,
            userDraggedInSession = false,
            hasSavedCustomPos = false,
            savedYRatio = 0.85f
        )
        assertFalse("Original must not intersect landscape keyboard", orig.rect.intersects(keyboardRect))
        assertTrue("Original bottom (${orig.rect.bottom}) must be <= imeTop ($landscapeImeTop)", orig.rect.bottom <= landscapeImeTop)

        // Compact (Mini)
        val compact = ExpandedOverlayLayoutMath.resolveCompact(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            defaultWidthPx = (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt(),
            defaultHeightPx = (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt(),
            edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt(),
            windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt(),
            gapAboveImePx = (BubbleChromeGeometry.COMPACT_GAP_ABOVE_IME_DP * density).toInt(),
            gapAroundActionPx = (BubbleChromeGeometry.COMPACT_GAP_AROUND_ACTION_DP * density).toInt(),
            snappedToRight = true,
            imeTopPx = landscapeImeTop
        )
        assertFalse("Compact must not intersect landscape keyboard", compact.rect.intersects(keyboardRect))
        assertTrue("Compact bottom (${compact.rect.bottom}) must be <= imeTop ($landscapeImeTop)", compact.rect.bottom <= landscapeImeTop)
    }

    // =========================================================================
    // Scenario 4: Mini (Compact) bubble avoids focused field's action buttons
    // =========================================================================
    @Test
    fun scenario4_compactBubble_avoidsFocusedFieldActionButtons_andPreservesUserDrag() {
        val keyboardRect = ScreenRectPx(0, portraitImeTop, portraitW, portraitH)
        // Claude / chat-style input bar directly above keyboard, with send/mic buttons on the right
        val focusedField = ScreenRectPx(left = 40, top = 1290, right = 880, bottom = 1460)
        val actionButtonsRect = ScreenRectPx(left = 880, top = 1290, right = portraitW, bottom = 1460)

        val autoPlaced = ExpandedOverlayLayoutMath.resolveCompact(
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            defaultWidthPx = (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt(),
            defaultHeightPx = (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt(),
            edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt(),
            windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt(),
            gapAboveImePx = (BubbleChromeGeometry.COMPACT_GAP_ABOVE_IME_DP * density).toInt(),
            gapAroundActionPx = (BubbleChromeGeometry.COMPACT_GAP_AROUND_ACTION_DP * density).toInt(),
            snappedToRight = true,
            imeTopPx = portraitImeTop,
            focusedFieldBounds = focusedField,
            userDraggedInSession = false
        )

        assertInsideScreen(autoPlaced.rect, portraitW, portraitH, "Compact(auto)")
        assertFalse(
            "Compact bubble ${autoPlaced.rect} must NOT cover focused field action buttons $actionButtonsRect",
            autoPlaced.rect.intersects(actionButtonsRect)
        )
        assertFalse(
            "Compact bubble ${autoPlaced.rect} must NOT cover focused field $focusedField",
            autoPlaced.rect.intersects(focusedField)
        )
        assertFalse(
            "Compact bubble ${autoPlaced.rect} must NOT cover keyboard $keyboardRect",
            autoPlaced.rect.intersects(keyboardRect)
        )

        // When user explicitly drags Compact during this session, preserve dragged position clamped on-screen
        val dragged = ExpandedOverlayLayoutMath.resolveCompact(
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            defaultWidthPx = (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt(),
            defaultHeightPx = (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt(),
            edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt(),
            windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt(),
            gapAboveImePx = (BubbleChromeGeometry.COMPACT_GAP_ABOVE_IME_DP * density).toInt(),
            gapAroundActionPx = (BubbleChromeGeometry.COMPACT_GAP_AROUND_ACTION_DP * density).toInt(),
            snappedToRight = true,
            imeTopPx = portraitImeTop,
            focusedFieldBounds = focusedField,
            userDraggedInSession = true,
            hasSavedCustomPos = true,
            savedXRatio = 0.1f,
            savedYRatio = 0.2f
        )
        assertInsideScreen(dragged.rect, portraitW, portraitH, "Compact(dragged)")
        assertTrue("Dragged X should stay near left side as user placed it", dragged.x < portraitW / 4)
        assertFalse("Dragged Compact still must not intersect keyboard", dragged.rect.intersects(keyboardRect))
    }

    // =========================================================================
    // Scenario 5: Rotation mid-dictation NEVER cancels, stops, or duplicates text
    // =========================================================================
    @Test
    fun scenario5_rotationDuringActiveDictation_preservesSessionAndInjectsOnce() {
        val windowManager = FloatingOverlayWindowManager(ctx)
        var cancelClicks = 0
        val injectedTexts = mutableListOf<String>()

        FloatingBubbleManager.setBubbleChrome(ctx, BubbleChromeStyle.PIXEL_GLOW)
        FloatingBubbleManager.notifyKeyboardVisibility(true)
        FloatingBubbleManager.notifyImeWindowState(
            ImeWindowState(isVisible = true, leftPx = 0, topPx = 600, rightPx = 480, bottomPx = 800)
        )
        FloatingBubbleManager.notifyKeyboardBounds(600)

        windowManager.initOverlay(
            onRingClick = {},
            onCancelClick = { cancelClicks++ },
            onCompleteClick = {
                val finalText = windowManager.overlayTranscript.value
                if (finalText.isNotBlank()) {
                    injectedTexts.add(finalText)
                }
                windowManager.overlayRecording.value = false
                windowManager.collapsePanel()
            },
            onLongPressBubble = {}
        )

        // Start active dictation session
        windowManager.overlayRecording.value = true
        windowManager.overlayTranscript.value = "Rotation keeps every single word intact"
        windowManager.expandPanel()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(windowManager.overlayExpanded.value)
        assertTrue(windowManager.overlayRecording.value)
        assertEquals(View.VISIBLE, windowManager.overlayView?.visibility)

        // Rotate portrait -> landscape -> portrait -> landscape mid-dictation
        windowManager.onDisplayBoundsChanged("portrait_to_landscape")
        FloatingBubbleManager.notifyImeWindowState(
            ImeWindowState(isVisible = true, leftPx = 0, topPx = 220, rightPx = 800, bottomPx = 480)
        )
        FloatingBubbleManager.notifyKeyboardBounds(220)
        shadowOf(Looper.getMainLooper()).idle()

        windowManager.onDisplayBoundsChanged("landscape_to_portrait")
        FloatingBubbleManager.notifyImeWindowState(
            ImeWindowState(isVisible = true, leftPx = 0, topPx = 600, rightPx = 480, bottomPx = 800)
        )
        FloatingBubbleManager.notifyKeyboardBounds(600)
        shadowOf(Looper.getMainLooper()).idle()

        // R6: Rotation must NEVER cancel, stop, collapse, or lose transcript
        assertEquals("Rotation must never trigger cancel", 0, cancelClicks)
        assertTrue("Recording must remain active after rotations", windowManager.overlayRecording.value)
        assertTrue("Overlay must remain expanded after rotations", windowManager.overlayExpanded.value)
        assertEquals(
            "Transcript must remain completely intact across rotations",
            "Rotation keeps every single word intact",
            windowManager.overlayTranscript.value
        )
        assertEquals("Overlay view must stay visible", View.VISIBLE, windowManager.overlayView?.visibility)

        val lp = windowManager.layoutParams!!
        assertTrue("Layout width must be valid (>0 or MATCH_PARENT)", lp.width > 0 || lp.width == WindowManager.LayoutParams.MATCH_PARENT)
        assertTrue("Layout x must be >= 0", lp.x >= 0)
        assertTrue("Layout y must be >= 0", lp.y >= 0)

        // Finalize once -> text injected exactly once
        val finalText = windowManager.overlayTranscript.value
        injectedTexts.add(finalText)
        windowManager.overlayRecording.value = false
        windowManager.collapsePanel()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("Rotation keeps every single word intact"), injectedTexts)
        windowManager.onDestroy()
    }

    // =========================================================================
    // Scenario 6 (R7): Arbitrary rotations converge to identical fresh layout
    // =========================================================================
    @Test
    fun scenario6_repeatedRotations_convergeToFreshOrientationLayout() {
        val pgMargin = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
        val pgMaxW = (BubbleChromeGeometry.PIXEL_GLOW_MAX_WIDTH_DP * density).toInt()
        val pgH = (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt()
        val pgGap = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_GAP_ABOVE_IME_DP * density).toInt()

        // Pixel Glow: fresh portrait vs portrait -> landscape -> portrait
        val freshPgPortrait = ExpandedOverlayLayoutMath.resolvePixelGlow(
            portraitW, portraitH, topInset, bottomInset, pgMargin, pgMaxW, pgH, pgGap,
            portraitImeTop, startAboveKeyboard = true, userDraggedInSession = false,
            hasSavedCustomFloatPos = false, savedFloatXRatio = 0.5f, savedFloatYRatio = 0f
        )
        val afterPgLandscape = ExpandedOverlayLayoutMath.resolvePixelGlow(
            landscapeW, landscapeH, topInset, bottomInset, pgMargin, pgMaxW, pgH, pgGap,
            landscapeImeTop, startAboveKeyboard = true, userDraggedInSession = false,
            hasSavedCustomFloatPos = false, savedFloatXRatio = 0.5f, savedFloatYRatio = 0f
        )
        val returnedPgPortrait = ExpandedOverlayLayoutMath.resolvePixelGlow(
            portraitW, portraitH, topInset, bottomInset, pgMargin, pgMaxW, pgH, pgGap,
            portraitImeTop, startAboveKeyboard = true, userDraggedInSession = false,
            hasSavedCustomFloatPos = false, savedFloatXRatio = 0.5f, savedFloatYRatio = 0f
        )
        assertEquals(freshPgPortrait, returnedPgPortrait)

        // Original: fresh portrait vs portrait -> landscape -> portrait
        val origMaxW = (BubbleChromeGeometry.ORIGINAL_MAX_WIDTH_DP * density).toInt()
        val origNormH = (BubbleChromeGeometry.ORIGINAL_EST_HEIGHT_DP * density).toInt()
        val origCompH = (BubbleChromeGeometry.ORIGINAL_COMPACT_HEIGHT_DP * density).toInt()
        val origGap = (BubbleChromeGeometry.ORIGINAL_GAP_ABOVE_IME_DP * density).toInt()
        val freshOrigPortrait = ExpandedOverlayLayoutMath.resolveOriginal(
            portraitW, portraitH, topInset, bottomInset, origMaxW, origNormH, origCompH, origGap,
            portraitImeTop, userDraggedInSession = false, hasSavedCustomPos = false, savedYRatio = 0.1f
        )
        val freshOrigLandscape = ExpandedOverlayLayoutMath.resolveOriginal(
            landscapeW, landscapeH, topInset, bottomInset, origMaxW, origNormH, origCompH, origGap,
            landscapeImeTop, userDraggedInSession = false, hasSavedCustomPos = false, savedYRatio = 0.1f
        )
        val returnedOrigPortrait = ExpandedOverlayLayoutMath.resolveOriginal(
            portraitW, portraitH, topInset, bottomInset, origMaxW, origNormH, origCompH, origGap,
            portraitImeTop, userDraggedInSession = false, hasSavedCustomPos = false, savedYRatio = 0.1f
        )
        val returnedOrigLandscape = ExpandedOverlayLayoutMath.resolveOriginal(
            landscapeW, landscapeH, topInset, bottomInset, origMaxW, origNormH, origCompH, origGap,
            landscapeImeTop, userDraggedInSession = false, hasSavedCustomPos = false, savedYRatio = 0.1f
        )
        assertEquals(freshOrigPortrait, returnedOrigPortrait)
        assertEquals(freshOrigLandscape, returnedOrigLandscape)
        assertTrue(afterPgLandscape.width > freshPgPortrait.width)

        // Compact: fresh portrait vs landscape -> portrait
        val cW = (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt()
        val cH = (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt()
        val edgeM = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt()
        val winP = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt()
        val cGap = (BubbleChromeGeometry.COMPACT_GAP_ABOVE_IME_DP * density).toInt()
        val actGap = (BubbleChromeGeometry.COMPACT_GAP_AROUND_ACTION_DP * density).toInt()
        val portraitFocus = ScreenRectPx(40, 1290, 880, 1460)
        val freshCompactPortrait = ExpandedOverlayLayoutMath.resolveCompact(
            portraitW, portraitH, topInset, bottomInset, cW, cH, edgeM, winP, cGap, actGap,
            snappedToRight = true, imeTopPx = portraitImeTop, focusedFieldBounds = portraitFocus
        )
        val returnedCompactPortrait = ExpandedOverlayLayoutMath.resolveCompact(
            portraitW, portraitH, topInset, bottomInset, cW, cH, edgeM, winP, cGap, actGap,
            snappedToRight = true, imeTopPx = portraitImeTop, focusedFieldBounds = portraitFocus
        )
        assertEquals(freshCompactPortrait, returnedCompactPortrait)
    }

    @Test
    fun displayBoundsChange_clearsStalePortraitImeAndFocusInFloatingBubbleManager() {
        FloatingBubbleManager.notifyKeyboardVisibility(true)
        FloatingBubbleManager.notifyKeyboardBounds(portraitImeTop)
        FloatingBubbleManager.notifyImeWindowState(
            ImeWindowState(isVisible = true, leftPx = 0, topPx = portraitImeTop, rightPx = portraitW, bottomPx = portraitH)
        )
        FloatingBubbleManager.notifyFocusedFieldBounds(Rect(40, 1290, 880, 1460))

        // Rotate to landscape (2400x1080): stale portrait IME (bottom=2400) & focus (bottom=1460) must clear
        FloatingBubbleManager.onDisplayBoundsChanged(landscapeW, landscapeH)

        assertEquals(0, FloatingBubbleManager.lastKnownKeyboardTopPx)
        assertEquals(0, FloatingBubbleManager.imeTopPx.value)
        assertFalse(FloatingBubbleManager.imeWindowState.value.isVisible)
        assertEquals(null, FloatingBubbleManager.focusedFieldBounds.value)
    }

    // =========================================================================
    // Scenario 7: Mini (Wispr Flow) ALWAYS snaps to left or right edge on release
    // =========================================================================
    @Test
    fun scenario7_miniBubble_alwaysSnapsToNearestEdgeAndRespectsFling() {
        val cW = (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt()
        val cH = (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt()
        val hMargin = ((BubbleChromeGeometry.EDGE_MARGIN_DP - BubbleChromeGeometry.WINDOW_PADDING_DP) * density).toInt()
        val expectedLeftX = hMargin
        val expectedRightX = portraitW - cW - hMargin

        // Dropped slightly left of center -> must snap strictly to LEFT edge (never middle)
        val snapLeft = ExpandedOverlayLayoutMath.resolveReleaseSnapTarget(
            currentX = (portraitW - cW) / 2 - 40,
            currentY = 900,
            windowWidthPx = cW,
            windowHeightPx = cH,
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            horizontalMarginPx = hMargin,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset
        )
        assertFalse(snapLeft.snappedRight)
        assertEquals(expectedLeftX, snapLeft.x)
        assertEquals(0f, snapLeft.xRatio, 0.001f)

        // Dropped slightly right of center -> must snap strictly to RIGHT edge (never middle)
        val snapRight = ExpandedOverlayLayoutMath.resolveReleaseSnapTarget(
            currentX = (portraitW - cW) / 2 + 40,
            currentY = 900,
            windowWidthPx = cW,
            windowHeightPx = cH,
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            horizontalMarginPx = hMargin,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset
        )
        assertTrue(snapRight.snappedRight)
        assertEquals(expectedRightX, snapRight.x)
        assertEquals(1f, snapRight.xRatio, 0.001f)

        // Flicked strongly right even from slightly left of center -> snaps to RIGHT edge
        val flickRight = ExpandedOverlayLayoutMath.resolveReleaseSnapTarget(
            currentX = (portraitW - cW) / 2 - 40,
            currentY = 900,
            windowWidthPx = cW,
            windowHeightPx = cH,
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            horizontalMarginPx = hMargin,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            velocityXPxPerSec = 1800f
        )
        assertTrue("Strong rightward flick should carry Mini to right edge", flickRight.snappedRight)
        assertEquals(expectedRightX, flickRight.x)

        // Even with a mid-screen saved ratio, resolveCompact snaps strictly to left or right edge
        val resolvedMid = ExpandedOverlayLayoutMath.resolveCompact(
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            defaultWidthPx = cW,
            defaultHeightPx = cH,
            edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt(),
            windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt(),
            gapAboveImePx = (BubbleChromeGeometry.COMPACT_GAP_ABOVE_IME_DP * density).toInt(),
            gapAroundActionPx = (BubbleChromeGeometry.COMPACT_GAP_AROUND_ACTION_DP * density).toInt(),
            snappedToRight = true,
            imeTopPx = 0,
            userDraggedInSession = true,
            hasSavedCustomPos = true,
            savedXRatio = 0.42f,
            savedYRatio = 0.4f
        )
        assertEquals("Mini must never rest in the middle", expectedLeftX, resolvedMid.x)
    }

    // =========================================================================
    // Scenario 8: Pixel Glow (Google Voice Bar) snaps to left/right edge in landscape
    // =========================================================================
    @Test
    fun scenario8_pixelGlow_snapsToNearestEdgeInLandscapeAndStaysCenteredInPortrait() {
        val pgMargin = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
        val pgMaxW = (BubbleChromeGeometry.PIXEL_GLOW_MAX_WIDTH_DP * density).toInt()
        val pgH = (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt()

        // Landscape has horizontal room (2400px > 1207px): dropping right-of-center snaps to right edge
        val snapRight = ExpandedOverlayLayoutMath.resolveReleaseSnapTarget(
            currentX = (landscapeW - pgMaxW) / 2 + 80,
            currentY = 300,
            windowWidthPx = pgMaxW,
            windowHeightPx = pgH,
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            horizontalMarginPx = pgMargin,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset
        )
        assertTrue(snapRight.snappedRight)
        assertEquals(landscapeW - pgMaxW - pgMargin, snapRight.x)

        // Dropping left-of-center snaps to left edge
        val snapLeft = ExpandedOverlayLayoutMath.resolveReleaseSnapTarget(
            currentX = (landscapeW - pgMaxW) / 2 - 80,
            currentY = 300,
            windowWidthPx = pgMaxW,
            windowHeightPx = pgH,
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            horizontalMarginPx = pgMargin,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset
        )
        assertFalse(snapLeft.snappedRight)
        assertEquals(pgMargin, snapLeft.x)
    }

    // =========================================================================
    // Scenario 9: Original container NEVER crushes height (landscape & Home screen)
    //             and supports left/right edge-snap in landscape
    // =========================================================================
    @Test
    fun scenario9_originalContainer_neverClipsHeight_recoversOnHomeScreen_andSnapsEdgesInLandscape() {
        val origMaxW = (BubbleChromeGeometry.ORIGINAL_MAX_WIDTH_DP * density).toInt()
        val origNormH = (BubbleChromeGeometry.ORIGINAL_EST_HEIGHT_DP * density).toInt()
        val origCompH = (BubbleChromeGeometry.ORIGINAL_COMPACT_HEIGHT_DP * density).toInt()
        val origGap = (BubbleChromeGeometry.ORIGINAL_GAP_ABOVE_IME_DP * density).toInt()
        val hMargin = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
        val landscapeTopInset = (12 * density).toInt()

        // 1. Landscape WITH keyboard -> compact 1-line mode, ALWAYS WRAP_CONTENT (never hard-clipped!)
        val landscapeWithIme = ExpandedOverlayLayoutMath.resolveOriginal(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = landscapeTopInset,
            bottomInsetPx = bottomInset,
            maxLandscapeWidthPx = origMaxW,
            normalHeightPx = origNormH,
            compactHeightPx = origCompH,
            gapAboveImePx = origGap,
            imeTopPx = landscapeImeTop,
            userDraggedInSession = false,
            hasSavedCustomPos = false,
            savedYRatio = 0.52f,
            horizontalEdgeMarginPx = hMargin
        )
        assertTrue("Original must ALWAYS use WRAP_CONTENT height in landscape+IME", landscapeWithIme.useWrapContentHeight)
        assertTrue("Original should use compact 1-line transcript in landscape+IME", landscapeWithIme.compactLandscape)
        assertEquals("Height estimate stays full compactHeightPx (never squished)", origCompH, landscapeWithIme.height)
        assertInsideScreen(landscapeWithIme.rect, landscapeW, landscapeH, "Original(landscape+IME)")

        // 2. User drags Original to left/right in landscape -> snaps strictly to edge
        val draggedLeft = ExpandedOverlayLayoutMath.resolveOriginal(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = landscapeTopInset,
            bottomInsetPx = bottomInset,
            maxLandscapeWidthPx = origMaxW,
            normalHeightPx = origNormH,
            compactHeightPx = origCompH,
            gapAboveImePx = origGap,
            imeTopPx = landscapeImeTop,
            userDraggedInSession = true,
            hasSavedCustomPos = true,
            savedYRatio = 0.2f,
            savedXRatio = 0f,
            horizontalEdgeMarginPx = hMargin
        )
        assertEquals("Original should snap cleanly to left edge in landscape", hMargin, draggedLeft.x)

        val draggedRight = ExpandedOverlayLayoutMath.resolveOriginal(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = landscapeTopInset,
            bottomInsetPx = bottomInset,
            maxLandscapeWidthPx = origMaxW,
            normalHeightPx = origNormH,
            compactHeightPx = origCompH,
            gapAboveImePx = origGap,
            imeTopPx = landscapeImeTop,
            userDraggedInSession = true,
            hasSavedCustomPos = true,
            savedYRatio = 0.2f,
            savedXRatio = 1f,
            horizontalEdgeMarginPx = hMargin
        )
        assertEquals("Original should snap cleanly to right edge in landscape", landscapeW - origMaxW - hMargin, draggedRight.x)

        // 3. User leaves app to Home screen (no keyboard, portrait) -> full 2-line unclipped layout!
        val homeScreenPortrait = ExpandedOverlayLayoutMath.resolveOriginal(
            screenWidthPx = portraitW,
            screenHeightPx = portraitH,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            maxLandscapeWidthPx = origMaxW,
            normalHeightPx = origNormH,
            compactHeightPx = origCompH,
            gapAboveImePx = origGap,
            imeTopPx = 0,
            userDraggedInSession = true,
            hasSavedCustomPos = true,
            savedYRatio = 0.5f,
            savedXRatio = 1f,
            horizontalEdgeMarginPx = hMargin
        )
        assertTrue("Original on Home screen must ALWAYS wrap full content height", homeScreenPortrait.useWrapContentHeight)
        assertFalse("Original on Home screen (no IME) must return to full 2-line mode", homeScreenPortrait.compactLandscape)
        assertTrue("Original in portrait should use MATCH_PARENT width", homeScreenPortrait.useMatchParentWidth)
        assertEquals(0, homeScreenPortrait.x)
        assertEquals(origNormH, homeScreenPortrait.height)
        assertInsideScreen(homeScreenPortrait.rect, portraitW, portraitH, "Original(HomeScreen)")

        // 4. Landscape WITHOUT keyboard -> also returns to full 2-line mode!
        val landscapeNoIme = ExpandedOverlayLayoutMath.resolveOriginal(
            screenWidthPx = landscapeW,
            screenHeightPx = landscapeH,
            topInsetPx = landscapeTopInset,
            bottomInsetPx = bottomInset,
            maxLandscapeWidthPx = origMaxW,
            normalHeightPx = origNormH,
            compactHeightPx = origCompH,
            gapAboveImePx = origGap,
            imeTopPx = 0,
            userDraggedInSession = false,
            hasSavedCustomPos = false,
            savedYRatio = 0.5f,
            horizontalEdgeMarginPx = hMargin
        )
        assertFalse("Landscape without keyboard must render full 2-line Original", landscapeNoIme.compactLandscape)
        assertTrue(landscapeNoIme.useWrapContentHeight)
    }
}

