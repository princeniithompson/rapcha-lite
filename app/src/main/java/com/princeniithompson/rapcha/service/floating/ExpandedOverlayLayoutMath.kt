package com.princeniithompson.rapcha.service.floating

import com.princeniithompson.rapcha.service.ImeWindowState

/**
 * Pure integer screen rectangle in pixels (no Android framework dependency so unit tests
 * can validate every rotation, IME, edge-snap, and action-button geometry case deterministically).
 */
data class ScreenRectPx(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isValid: Boolean get() = right > left && bottom > top

    fun intersects(other: ScreenRectPx): Boolean {
        if (!isValid || !other.isValid) return false
        return left < other.right && right > other.left && top < other.bottom && bottom > other.top
    }
}

/**
 * Computed window placement for any expanded dictation overlay.
 */
data class ExpandedOverlayPlacement(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val useMatchParentWidth: Boolean = false,
    val useWrapContentHeight: Boolean = false,
    val compactLandscape: Boolean = false
) {
    val rect: ScreenRectPx
        get() = ScreenRectPx(
            left = x,
            top = y,
            right = x + width.coerceAtLeast(0),
            bottom = y + height.coerceAtLeast(0)
        )
}

/**
 * Result of releasing an expanded overlay after a drag gesture.
 */
data class ReleaseSnapTarget(
    val x: Int,
    val y: Int,
    val snappedRight: Boolean,
    val xRatio: Float,
    val yRatio: Float
)

/**
 * Pure, deterministic placement and edge-snap math for all three expanded overlay styles
 * ([BubbleChromeStyle.PIXEL_GLOW], [BubbleChromeStyle.ORIGINAL], [BubbleChromeStyle.COMPACT]).
 *
 * Guarantees:
 * - R1: Recomputes window width (and layout density where relevant) from the current screen bounds.
 * - R2: Entire overlay stays strictly inside `[0, screenWidthPx] x [topInsetPx, screenHeightPx - bottomInsetPx]`.
 * - R3/R4: Re-anchors cleanly above live IME bounds and never covers keyboard keys.
 * - R5: Compact (Mini) bubble avoids the focused field's action-button zone when not manually dragged.
 * - R6/Edge-Snap: Released drags always snap cleanly to the nearest horizontal edge (left or right)
 *   whenever horizontal room exists (Wispr Flow / Google Pixel Voice Bar feel), never resting in the middle.
 * - R7: Original bubble ALWAYS wraps full content height (`useWrapContentHeight = true`) so Cancel/Complete
 *   are never clipped off in landscape or on the Home screen.
 * - R8: Converges to the exact same placement regardless of prior orientation transitions.
 */
object ExpandedOverlayLayoutMath {

    private const val STALE_BOUNDS_TOLERANCE_PX = 64
    private const val HORIZONTAL_FLING_PROJECTION_SEC = 0.08f
    private const val VERTICAL_FLING_PROJECTION_SEC = 0.055f

    /**
     * Computes the spring-snap landing target when the user releases any expanded overlay drag.
     * Whenever horizontal travel exists (`maxX > minX`), snaps strictly to the left edge (`minX`)
     * or right edge (`maxX`) — taking flick velocity into account — so overlays never remain
     * stranded in the middle of the screen.
     */
    fun resolveReleaseSnapTarget(
        currentX: Int,
        currentY: Int,
        windowWidthPx: Int,
        windowHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        horizontalMarginPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int,
        velocityXPxPerSec: Float = 0f,
        velocityYPxPerSec: Float = 0f
    ): ReleaseSnapTarget {
        val safeW = screenWidthPx.coerceAtLeast(1)
        val safeH = screenHeightPx.coerceAtLeast(1)
        val safeWinW = windowWidthPx.coerceIn(1, safeW)
        val safeWinH = windowHeightPx.coerceIn(1, safeH)
        val safeMargin = horizontalMarginPx.coerceAtLeast(0)

        val rawMaxX = (safeW - safeWinW - safeMargin).coerceAtLeast(0)
        val minX = minOf(safeMargin, rawMaxX)
        val maxX = maxOf(minX, rawMaxX)

        val minY = topInsetPx.coerceIn(0, (safeH - 1).coerceAtLeast(0))
        val maxY = (safeH - safeWinH - bottomInsetPx.coerceAtLeast(0)).coerceAtLeast(minY)

        val projectedCenterX = currentX + (safeWinW / 2f) + (velocityXPxPerSec * HORIZONTAL_FLING_PROJECTION_SEC)
        val snapRight = projectedCenterX >= (safeW / 2f)
        val targetX = if (maxX <= minX) {
            minX
        } else if (snapRight) {
            maxX
        } else {
            minX
        }

        val projectedY = currentY + (velocityYPxPerSec * VERTICAL_FLING_PROJECTION_SEC).toInt()
        val targetY = projectedY.coerceIn(minY, maxY)

        val spanY = (maxY - minY).coerceAtLeast(0)
        val xRatio = if (maxX <= minX) 0.5f else if (snapRight) 1f else 0f
        val yRatio = if (spanY > 0) ((targetY - minY).toFloat() / spanY).coerceIn(0f, 1f) else 0f

        return ReleaseSnapTarget(
            x = targetX,
            y = targetY,
            snappedRight = snapRight,
            xRatio = xRatio,
            yRatio = yRatio
        )
    }

    /**
     * Extracts a valid live IME top Y for the CURRENT screen dimensions, rejecting stale
     * bounds left over from the previous orientation mid-rotation.
     */
    fun resolveValidImeTopPx(
        imeWindowState: ImeWindowState,
        imeTopPx: Int,
        lastKnownKeyboardTopPx: Int,
        isKeyboardVisible: Boolean,
        screenWidthPx: Int,
        screenHeightPx: Int,
        topInsetPx: Int,
        minFullImeHeightPx: Int
    ): Int {
        // 1. Prefer the atomic live IME window rect if it fits the current display orientation.
        if (imeWindowState.isVisible &&
            imeWindowState.topPx > topInsetPx &&
            imeWindowState.bottomPx > imeWindowState.topPx &&
            imeWindowState.rightPx <= screenWidthPx + STALE_BOUNDS_TOLERANCE_PX &&
            imeWindowState.bottomPx <= screenHeightPx + STALE_BOUNDS_TOLERANCE_PX &&
            imeWindowState.topPx < screenHeightPx
        ) {
            val looksLikeStaleLandscapeOnPortrait =
                screenHeightPx > screenWidthPx &&
                    imeWindowState.bottomPx < (screenHeightPx * 0.65f).toInt() &&
                    imeWindowState.heightPx >= minFullImeHeightPx
            if (!looksLikeStaleLandscapeOnPortrait && imeWindowState.heightPx >= minFullImeHeightPx) {
                return imeWindowState.topPx
            }
        }

        // 2. Fall back to live imeTopPx if it lies strictly inside the current screen height
        //    and looks plausible for a bottom-docked keyboard.
        if (imeTopPx > topInsetPx && imeTopPx < screenHeightPx) {
            val impliedHeight = screenHeightPx - imeTopPx
            if (impliedHeight >= minFullImeHeightPx) {
                return imeTopPx
            }
        }

        // 3. Only if keyboard is known visible and live bounds haven't arrived yet, use
        //    lastKnownKeyboardTopPx if it fits the current screen cleanly.
        if (isKeyboardVisible &&
            lastKnownKeyboardTopPx > topInsetPx &&
            lastKnownKeyboardTopPx < screenHeightPx
        ) {
            val impliedHeight = screenHeightPx - lastKnownKeyboardTopPx
            if (impliedHeight >= minFullImeHeightPx && impliedHeight <= (screenHeightPx * 0.72f).toInt()) {
                return lastKnownKeyboardTopPx
            }
        }

        return 0
    }

    /**
     * Rejects focused-field bounds that are clearly stale from the previous orientation.
     */
    fun sanitizeFocusedFieldBounds(
        focusedFieldBounds: ScreenRectPx?,
        screenWidthPx: Int,
        screenHeightPx: Int
    ): ScreenRectPx? {
        val raw = focusedFieldBounds ?: return null
        if (!raw.isValid) return null
        if (raw.left >= screenWidthPx || raw.top >= screenHeightPx) return null
        if (raw.right > screenWidthPx + STALE_BOUNDS_TOLERANCE_PX) return null
        if (raw.bottom > screenHeightPx + STALE_BOUNDS_TOLERANCE_PX) return null
        return ScreenRectPx(
            left = raw.left.coerceIn(0, screenWidthPx),
            top = raw.top.coerceIn(0, screenHeightPx),
            right = raw.right.coerceIn(0, screenWidthPx),
            bottom = raw.bottom.coerceIn(0, screenHeightPx)
        ).takeIf { it.isValid }
    }

    fun resolvePixelGlow(
        screenWidthPx: Int,
        screenHeightPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int,
        horizontalMarginPx: Int,
        maxPillWidthPx: Int,
        windowHeightPx: Int,
        gapAboveImePx: Int,
        imeTopPx: Int,
        startAboveKeyboard: Boolean,
        userDraggedInSession: Boolean,
        hasSavedCustomFloatPos: Boolean,
        savedFloatXRatio: Float,
        savedFloatYRatio: Float,
        /** The user put the keyboard away while talking: the box goes down to where the keyboard was. */
        keyboardAway: Boolean = false
    ): ExpandedOverlayPlacement {
        val safeW = screenWidthPx.coerceAtLeast(1)
        val safeH = screenHeightPx.coerceAtLeast(1)
        val safeTop = topInsetPx.coerceIn(0, (safeH - 1).coerceAtLeast(0))
        val safeBottom = bottomInsetPx.coerceAtLeast(0)
        val safeGap = gapAboveImePx.coerceAtLeast(0)

        val width = PixelGlowPositionMath.computeConstantPillWidthPx(
            screenWidthPx = safeW,
            horizontalMarginPx = horizontalMarginPx,
            maxPillWidthPx = maxPillWidthPx
        )
        val maxAvailH = (safeH - safeTop - safeBottom).coerceAtLeast(1)
        val height = minOf(windowHeightPx.coerceAtLeast(1), maxAvailH)

        val fullBounds = PixelGlowPositionMath.computeFloatBounds(
            screenWidthPx = safeW,
            screenHeightPx = safeH,
            floatWidthPx = width,
            windowHeightPx = height,
            horizontalMarginPx = horizontalMarginPx,
            topInsetPx = safeTop,
            bottomInsetPx = safeBottom
        )
        val validImeTop = if (!keyboardAway && imeTopPx in (safeTop + 1) until safeH) imeTopPx else 0
        val maxYAboveIme = if (validImeTop > 0) {
            minOf(fullBounds.maxY, (validImeTop - safeGap - height).coerceAtLeast(fullBounds.minY))
        } else {
            fullBounds.maxY
        }
        val centerX = ((safeW - width) / 2).coerceIn(fullBounds.minX, fullBounds.maxX)

        fun snappedEdgeX(ratio: Float): Int {
            if (fullBounds.maxX <= fullBounds.minX) return fullBounds.minX
            return if (ratio >= 0.5f) fullBounds.maxX else fullBounds.minX
        }

        val (x, y) = when {
            userDraggedInSession -> {
                val spanY = (fullBounds.maxY - fullBounds.minY).coerceAtLeast(0)
                val rx = snappedEdgeX(savedFloatXRatio)
                val ry = (fullBounds.minY + (savedFloatYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt())
                    .coerceIn(fullBounds.minY, maxYAboveIme)
                rx to ry
            }
            startAboveKeyboard -> {
                val targetY = if (keyboardAway) {
                    fullBounds.maxY
                } else if (validImeTop > 0) {
                    (validImeTop - height - safeGap).coerceIn(fullBounds.minY, maxYAboveIme)
                } else {
                    (safeH * 0.56f).toInt().coerceIn(fullBounds.minY, maxYAboveIme)
                }
                centerX to targetY
            }
            hasSavedCustomFloatPos -> {
                val spanY = (fullBounds.maxY - fullBounds.minY).coerceAtLeast(0)
                val rx = snappedEdgeX(savedFloatXRatio)
                val ry = (fullBounds.minY + (savedFloatYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt())
                    .coerceIn(fullBounds.minY, maxYAboveIme)
                rx to ry
            }
            else -> {
                val targetY = if (keyboardAway) {
                    fullBounds.maxY
                } else if (validImeTop > 0) {
                    (validImeTop - height - safeGap).coerceIn(fullBounds.minY, maxYAboveIme)
                } else {
                    fullBounds.minY
                }
                centerX to targetY
            }
        }

        return ExpandedOverlayPlacement(
            x = x.coerceIn(0, (safeW - width).coerceAtLeast(0)),
            y = y.coerceIn(fullBounds.minY, maxYAboveIme),
            width = width,
            height = height,
            useMatchParentWidth = false,
            useWrapContentHeight = false,
            compactLandscape = safeW > safeH
        )
    }

    fun resolveOriginal(
        screenWidthPx: Int,
        screenHeightPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int,
        maxLandscapeWidthPx: Int,
        normalHeightPx: Int,
        compactHeightPx: Int,
        gapAboveImePx: Int,
        imeTopPx: Int,
        userDraggedInSession: Boolean,
        hasSavedCustomPos: Boolean,
        savedYRatio: Float,
        savedXRatio: Float = 0.5f,
        horizontalEdgeMarginPx: Int = 0
    ): ExpandedOverlayPlacement {
        val safeW = screenWidthPx.coerceAtLeast(1)
        val safeH = screenHeightPx.coerceAtLeast(1)
        val safeTop = topInsetPx.coerceIn(0, (safeH - 1).coerceAtLeast(0))
        val safeBottom = bottomInsetPx.coerceAtLeast(0)
        val safeGap = gapAboveImePx.coerceAtLeast(0)
        val isLandscape = safeW > safeH

        val validImeTop = if (imeTopPx in (safeTop + 1) until safeH) imeTopPx else 0
        val effectiveBottom = if (validImeTop > 0) {
            minOf(safeH - safeBottom, validImeTop - safeGap)
        } else {
            safeH - safeBottom
        }.coerceAtLeast(safeTop + 1)

        // Compact 1-line transcript ONLY when in landscape with the keyboard actually up
        // (or extremely tight vertical room above IME). On portrait or Home screen (no keyboard),
        // always render full 2-line layout and ALWAYS wrap content height so Cancel/Complete are never clipped.
        val availableHeight = (effectiveBottom - safeTop).coerceAtLeast(1)
        val compactLandscape = (isLandscape && validImeTop > 0) ||
            (validImeTop > 0 && availableHeight < (normalHeightPx + safeGap))

        val useMatchParent = !isLandscape && safeW <= maxLandscapeWidthPx
        val width = if (useMatchParent) safeW else minOf(safeW, maxLandscapeWidthPx.coerceAtLeast(1))

        val safeMargin = horizontalEdgeMarginPx.coerceAtLeast(0)
        val rawMaxX = (safeW - width - safeMargin).coerceAtLeast(0)
        val minX = minOf(safeMargin, rawMaxX)
        val maxX = maxOf(minX, rawMaxX)

        val x = when {
            useMatchParent || maxX <= minX -> if (useMatchParent) 0 else minX
            userDraggedInSession -> if (savedXRatio >= 0.5f) maxX else minX
            else -> ((safeW - width) / 2).coerceIn(minX, maxX)
        }

        // Estimated natural content height (NEVER hard-clipped below content height — window always uses WRAP_CONTENT!)
        val contentHeight = if (compactLandscape) {
            compactHeightPx.coerceAtLeast(1)
        } else {
            normalHeightPx.coerceAtLeast(1)
        }

        val minY = safeTop
        val maxY = (effectiveBottom - contentHeight).coerceAtLeast(minY)
        val fullScreenMaxY = (safeH - contentHeight - safeBottom).coerceAtLeast(minY)

        val y = when {
            userDraggedInSession -> {
                val spanY = (fullScreenMaxY - minY).coerceAtLeast(0)
                (minY + (savedYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt()).coerceIn(minY, maxY)
            }
            validImeTop > 0 -> {
                maxY
            }
            hasSavedCustomPos -> {
                val spanY = (fullScreenMaxY - minY).coerceAtLeast(0)
                (minY + (savedYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt()).coerceIn(minY, maxY)
            }
            else -> {
                (safeH * 0.52f).toInt().coerceIn(minY, maxY)
            }
        }

        return ExpandedOverlayPlacement(
            x = x,
            y = y,
            width = width,
            height = contentHeight,
            useMatchParentWidth = useMatchParent,
            useWrapContentHeight = true, // NEVER hard-clip Original height — Cancel/Complete must always show!
            compactLandscape = compactLandscape
        )
    }

    fun resolveCompact(
        screenWidthPx: Int,
        screenHeightPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int,
        defaultWidthPx: Int,
        defaultHeightPx: Int,
        edgeMarginPx: Int,
        windowPaddingPx: Int,
        gapAboveImePx: Int,
        gapAroundActionPx: Int,
        snappedToRight: Boolean,
        imeTopPx: Int,
        focusedFieldBounds: ScreenRectPx? = null,
        avoidActionRect: ScreenRectPx? = null,
        userDraggedInSession: Boolean = false,
        hasSavedCustomPos: Boolean = false,
        savedXRatio: Float = 1f,
        savedYRatio: Float = 0.52f
    ): ExpandedOverlayPlacement {
        val safeW = screenWidthPx.coerceAtLeast(1)
        val safeH = screenHeightPx.coerceAtLeast(1)
        val safeTop = topInsetPx.coerceIn(0, (safeH - 1).coerceAtLeast(0))
        val safeBottom = bottomInsetPx.coerceAtLeast(0)
        val safeImeGap = gapAboveImePx.coerceAtLeast(0)
        val safeActionGap = gapAroundActionPx.coerceAtLeast(0)

        val width = minOf(defaultWidthPx.coerceAtLeast(1), safeW)
        val maxAvailH = (safeH - safeTop - safeBottom).coerceAtLeast(1)
        val height = minOf(defaultHeightPx.coerceAtLeast(1), maxAvailH)

        val minX = 0
        val maxX = (safeW - width).coerceAtLeast(0)
        val leftEdgeX = (edgeMarginPx - windowPaddingPx).coerceIn(minX, maxX)
        val rightEdgeX = (safeW - width - edgeMarginPx + windowPaddingPx).coerceIn(minX, maxX)

        val minY = safeTop
        val screenMaxY = (safeH - height - safeBottom).coerceAtLeast(minY)
        val validImeTop = if (imeTopPx in (safeTop + 1) until safeH) imeTopPx else 0
        val maxY = if (validImeTop > 0) {
            minOf(screenMaxY, (validImeTop - safeImeGap - height).coerceAtLeast(minY))
        } else {
            screenMaxY
        }

        // Wispr Flow behavior: user's dragged side (left or right edge) and height are preserved,
        // NEVER parked in the middle of the screen, and clamped strictly inside bounds / above IME.
        if (userDraggedInSession) {
            val spanY = (screenMaxY - minY).coerceAtLeast(0)
            val rx = if (savedXRatio >= 0.5f) rightEdgeX else leftEdgeX
            val ry = (minY + (savedYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt()).coerceIn(minY, maxY)
            return ExpandedOverlayPlacement(
                x = rx,
                y = ry,
                width = width,
                height = height,
                useMatchParentWidth = false,
                useWrapContentHeight = false,
                compactLandscape = safeW > safeH
            )
        }

        val edgeX = if (snappedToRight) rightEdgeX else leftEdgeX

        var candX = edgeX
        var candY = when {
            validImeTop > 0 -> maxY
            hasSavedCustomPos -> {
                val spanY = (screenMaxY - minY).coerceAtLeast(0)
                candX = if (savedXRatio >= 0.5f) rightEdgeX else leftEdgeX
                (minY + (savedYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt()).coerceIn(minY, maxY)
            }
            else -> (safeH * 0.52f).toInt().coerceIn(minY, maxY)
        }

        // Avoid the focused input field's action buttons (send / mic icons along the input bar).
        val cleanFocus = sanitizeFocusedFieldBounds(focusedFieldBounds, safeW, safeH)
        val exclusionRect = when {
            avoidActionRect != null && avoidActionRect.isValid -> avoidActionRect
            cleanFocus != null -> ScreenRectPx(
                left = cleanFocus.left,
                top = cleanFocus.top,
                right = safeW,
                bottom = cleanFocus.bottom
            )
            else -> null
        }

        if (exclusionRect != null && exclusionRect.isValid) {
            val candidate = ScreenRectPx(candX, candY, candX + width, candY + height)
            if (candidate.intersects(exclusionRect)) {
                val aboveY = exclusionRect.top - safeActionGap - height
                val aboveRect = ScreenRectPx(candX, aboveY, candX + width, aboveY + height)
                val leftX = exclusionRect.left - safeActionGap - width
                val leftRect = ScreenRectPx(leftX, candY, leftX + width, candY + height)
                val rightX = exclusionRect.right + safeActionGap
                val rightRect = ScreenRectPx(rightX, candY, rightX + width, candY + height)

                when {
                    aboveY in minY..maxY && !aboveRect.intersects(exclusionRect) -> {
                        candY = aboveY
                    }
                    leftX in minX..maxX && !leftRect.intersects(exclusionRect) -> {
                        candX = leftX
                    }
                    rightX in minX..maxX && !rightRect.intersects(exclusionRect) -> {
                        candX = rightX
                    }
                    else -> {
                        candY = minY
                    }
                }
            }
        }

        return ExpandedOverlayPlacement(
            x = candX.coerceIn(minX, maxX),
            y = candY.coerceIn(minY, maxY),
            width = width,
            height = height,
            useMatchParentWidth = false,
            useWrapContentHeight = false,
            compactLandscape = safeW > safeH
        )
    }
}
