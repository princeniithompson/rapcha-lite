package com.princeniithompson.rapcha.service.floating

import android.graphics.Rect
import com.materialkolor.hct.Hct
import java.util.UUID
import kotlin.math.abs

internal data class SelectedMessageItem(
    val id: String,
    val text: String,
    val normalizedKey: String,
    val occurrenceHint: Int = 0
)

internal data class VisibleMultiSelectBox(
    val node: ScreenTextNode,
    val selectedItemId: String?,
    val selectionOrder: Int? // 1-based badge number when selected, null when unselected
)

internal data class TelescopeMultiSelectUiState(
    val selectedItems: List<SelectedMessageItem> = emptyList(),
    val isScrollMode: Boolean = false,
    val isListExpanded: Boolean = false,
    val visibleCount: Int = 0
)

internal enum class ActionBarDock {
    TOP,
    BOTTOM
}

/**
 * Pure layout math for the draggable Telescope workspace bar/card across phones, foldables,
 * and tablets (keeps width capped and centered on wide screens, never clips off safe vertical bounds).
 */
internal object TelescopeOverlayLayoutMath {
    const val MAX_BAR_WIDTH_DP = 560f
    const val MAX_TOP_BAR_WIDTH_DP = 520f
    const val HORIZONTAL_MARGIN_DP = 12f
    const val MULTI_SELECT_TOP_BAR_CLEARANCE_DP = 64f
    const val TOP_HIGHLIGHT_CENTER_THRESHOLD_FRACTION = 0.36f
    const val TOP_HIGHLIGHT_EDGE_THRESHOLD_FRACTION = 0.24f
    const val PULL_HINT_DISTANCE_DP = 11f
    const val PULL_HINT_START_DELAY_MS = 180L
    const val PULL_HINT_OUT_DURATION_MS = 190L
    const val PULL_HINT_RETURN_DURATION_MS = 330L

    data class HorizontalPlacement(
        val widthPx: Int,
        val xPx: Int
    )

    fun computeHorizontalPlacement(
        screenWidthPx: Int,
        density: Float,
        maxWidthDp: Float = MAX_BAR_WIDTH_DP,
        horizontalMarginDp: Float = HORIZONTAL_MARGIN_DP
    ): HorizontalPlacement {
        val marginPx = (horizontalMarginDp * density).toInt().coerceAtLeast(0)
        val available = (screenWidthPx - marginPx * 2).coerceAtLeast(240)
        val maxPx = (maxWidthDp * density).toInt().coerceAtLeast(240)
        val widthPx = minOf(available, maxPx)
        val xPx = ((screenWidthPx - widthPx) / 2).coerceAtLeast(marginPx)
        return HorizontalPlacement(widthPx = widthPx, xPx = xPx)
    }

    /**
     * Resolves the smart resting dock for the Telescope action bar:
     * - TOP is the default (used for middle highlights, bottom highlights, or when no bounds exist).
     * - Flips to BOTTOM only when the highlighted target sits near the top of the screen so the
     *   bar never covers the message the user just picked.
     */
    fun resolveSmartDock(
        targetBounds: Rect?,
        screenHeightPx: Int
    ): ActionBarDock {
        if (targetBounds == null || screenHeightPx <= 0) return ActionBarDock.TOP
        val centerY = (targetBounds.top + targetBounds.bottom) * 0.5f
        val isNearTop = centerY < (screenHeightPx * TOP_HIGHLIGHT_CENTER_THRESHOLD_FRACTION) ||
            targetBounds.top < (screenHeightPx * TOP_HIGHLIGHT_EDGE_THRESHOLD_FRACTION)
        return if (isNearTop) ActionBarDock.BOTTOM else ActionBarDock.TOP
    }

    /**
     * Computes the exact safe vertical window Y for [dock], leaving [multiSelectTopClearancePx]
     * below the status/cutout inset when the Multi-Select top pill is visible.
     */
    fun computeSmartDockedY(
        dock: ActionBarDock,
        windowHeightPx: Int,
        screenHeightPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int,
        multiSelectTopClearancePx: Int = 0
    ): Int {
        val safeTop = topInsetPx + multiSelectTopClearancePx.coerceAtLeast(0)
        val desiredY = when (dock) {
            ActionBarDock.TOP -> safeTop
            ActionBarDock.BOTTOM -> screenHeightPx - bottomInsetPx - windowHeightPx
        }
        return clampVerticalY(
            desiredY = desiredY,
            windowHeightPx = windowHeightPx,
            screenHeightPx = screenHeightPx,
            topInsetPx = safeTop,
            bottomInsetPx = bottomInsetPx
        )
    }

    /**
     * Signed vertical distance (px) for the one-time pull-hint nudge:
     * - TOP dock nudges gently downward (+) and returns up.
     * - BOTTOM dock nudges gently upward (-) and returns down.
     */
    fun computePullHintSignedOffsetPx(dock: ActionBarDock, density: Float): Int {
        val distancePx = (PULL_HINT_DISTANCE_DP * density).toInt().coerceAtLeast(1)
        return when (dock) {
            ActionBarDock.TOP -> distancePx
            ActionBarDock.BOTTOM -> -distancePx
        }
    }

    fun clampVerticalY(
        desiredY: Int,
        windowHeightPx: Int,
        screenHeightPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int
    ): Int {
        val maxY = (screenHeightPx - bottomInsetPx - windowHeightPx).coerceAtLeast(topInsetPx)
        return desiredY.coerceIn(topInsetPx, maxY)
    }

    /**
     * When the overlay's measured height changes (e.g. sub-chips or result card opens/closes),
     * keeps the bottom anchored if the user placed the bar in the lower half of the screen
     * (so the bar grows upward under their thumb), or keeps the top anchored if placed in the
     * upper half (so it grows downward), always clamped within safe vertical bounds.
     */
    fun compensateYForHeightChange(
        currentY: Int,
        previousHeightPx: Int,
        newHeightPx: Int,
        screenHeightPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int
    ): Int {
        if (previousHeightPx <= 0 || newHeightPx <= 0 || previousHeightPx == newHeightPx) {
            return clampVerticalY(currentY, newHeightPx.coerceAtLeast(0), screenHeightPx, topInsetPx, bottomInsetPx)
        }
        val prevCenterY = currentY + previousHeightPx / 2
        val inLowerHalf = prevCenterY > (screenHeightPx / 2)
        val adjustedY = if (inLowerHalf) {
            currentY - (newHeightPx - previousHeightPx)
        } else {
            currentY
        }
        return clampVerticalY(adjustedY, newHeightPx, screenHeightPx, topInsetPx, bottomInsetPx)
    }
}

/**
 * Pure touch-filtering thresholds for Multi-Select Pick mode so resting thumbs, jittery taps,
 * or diagonal micro-drags never trigger accidental scroll exits or misfired picks.
 */
internal object PickModeGesturePolicy {
    const val MIN_SWIPE_DISTANCE_DP = 36f
    const val SWIPE_TOUCH_SLOP_MULTIPLIER = 3.0f
    const val SWIPE_VERTICAL_BIAS = 1.6f
    const val TAP_SLOP_MULTIPLIER = 1.25f
    const val TAP_MIN_DURATION_MS = 15L
    const val TAP_MAX_DURATION_MS = 650L

    fun isDeliberateSwipeToScroll(
        dxPx: Float,
        dyPx: Float,
        touchSlopPx: Float,
        density: Float
    ): Boolean {
        val minVerticalPx = maxOf(touchSlopPx * SWIPE_TOUCH_SLOP_MULTIPLIER, MIN_SWIPE_DISTANCE_DP * density)
        return dyPx >= minVerticalPx && dyPx >= dxPx * SWIPE_VERTICAL_BIAS
    }

    fun isCleanTap(
        dxPx: Float,
        dyPx: Float,
        durationMs: Long,
        touchSlopPx: Float
    ): Boolean {
        if (durationMs !in TAP_MIN_DURATION_MS..TAP_MAX_DURATION_MS) return false
        val travelPx = kotlin.math.hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat()
        return travelPx <= touchSlopPx * TAP_SLOP_MULTIPLIER
    }
}

/**
 * Timing constants for automatically waking Multi-Select Pick mode once the user stops scrolling.
 */
internal object ScrollAutoWakePolicy {
    const val SCROLL_SETTLE_DELAY_MS = 800L
    const val SWIPE_FALLBACK_WAKE_DELAY_MS = 1_500L
}

/**
 * Pure filtering, hit-testing, and text-joining rules for Multi-Select mode.
 */
internal object TelescopeMultiSelectPolicy {
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun normalizeKey(raw: String): String =
        raw.trim().replace(WHITESPACE_REGEX, " ")

    /**
     * Prepares visible Accessibility text nodes for clean tap-to-highlight:
     * - Drops nodes sitting strictly inside the top Multi-Select control bar zone.
     * - Drops oversized parent wrapper nodes that enclose a tighter child node with matching text.
     * - Returns nodes sorted in natural reading order (top-to-bottom, left-to-right).
     */
    fun filterSelectableNodes(
        nodes: List<ScreenTextNode>,
        screenWidth: Int,
        screenHeight: Int,
        topExcludeBottomPx: Int = 0
    ): List<ScreenTextNode> {
        if (nodes.isEmpty()) return emptyList()
        val maxArea = if (screenWidth > 0 && screenHeight > 0) {
            (screenWidth.toLong() * screenHeight.toLong() * 55L) / 100L
        } else {
            Long.MAX_VALUE
        }

        val candidates = nodes.filter { node ->
            val clean = node.text.trim()
            clean.isNotEmpty() &&
                !ScreenTextSnapshot.isIgnoredTimestampOrBadge(clean) &&
                node.area <= maxArea &&
                node.bounds.bottom > topExcludeBottomPx
        }

        // Remove duplicate container nodes that strictly wrap a smaller node with the same text
        val kept = ArrayList<ScreenTextNode>(candidates.size)
        for (i in candidates.indices) {
            val a = candidates[i]
            val aKey = normalizeKey(a.text)
            var isRedundantWrapper = false
            for (j in candidates.indices) {
                if (i == j) continue
                val b = candidates[j]
                if (b.area < a.area && a.bounds.contains(b.bounds)) {
                    val bKey = normalizeKey(b.text)
                    if (aKey == bKey) {
                        isRedundantWrapper = true
                        break
                    }
                }
            }
            if (!isRedundantWrapper) {
                kept.add(a)
            }
        }

        kept.sortWith(compareBy<ScreenTextNode> { it.bounds.top }.thenBy { it.bounds.left })
        return kept
    }

    /**
     * Hit-tests the tightest selectable box containing screen coordinates ([rawX], [rawY]),
     * allowing a small forgiving padding ([hitSlopPx]) so narrow 1-line messages are effortless to tap.
     */
    fun hitTestNode(
        nodes: List<ScreenTextNode>,
        rawX: Int,
        rawY: Int,
        hitSlopPx: Int = 0
    ): ScreenTextNode? {
        var bestExact: ScreenTextNode? = null
        var bestPadded: ScreenTextNode? = null

        for (node in nodes) {
            val r = node.bounds
            if (r.contains(rawX, rawY)) {
                if (bestExact == null || node.area < bestExact.area) {
                    bestExact = node
                }
            } else if (hitSlopPx > 0 &&
                rawX >= r.left - hitSlopPx &&
                rawX <= r.right + hitSlopPx &&
                rawY >= r.top - hitSlopPx &&
                rawY <= r.bottom + hitSlopPx
            ) {
                if (bestPadded == null || node.area < bestPadded.area) {
                    bestPadded = node
                }
            }
        }
        return bestExact ?: bestPadded
    }

    fun combineSelectedTexts(items: List<SelectedMessageItem>): String =
        items.joinToString("\n") { it.text.trim() }.trim()
}

/**
 * Stateful controller tracking multi-message selection across screen scrolls.
 *
 * - Keeps picked messages in order even when the user switches to Scroll mode and scrolls away.
 * - Re-matches saved picks 1-to-1 when scrolling back so previously selected rows light up again.
 * - Supports removing any off-screen item by ID from the quick count list.
 */
internal class TelescopeMultiSelectController {
    private val selected = ArrayList<SelectedMessageItem>()
    private var visibleNodes: List<ScreenTextNode> = emptyList()
    private var scrollMode: Boolean = false
    private var listExpanded: Boolean = false

    fun reset() {
        selected.clear()
        visibleNodes = emptyList()
        scrollMode = false
        listExpanded = false
    }

    fun start(
        initialNode: ScreenTextNode?,
        screenNodes: List<ScreenTextNode>,
        screenWidth: Int,
        screenHeight: Int,
        topExcludeBottomPx: Int = 0
    ): List<VisibleMultiSelectBox> {
        selected.clear()
        scrollMode = false
        listExpanded = false
        visibleNodes = TelescopeMultiSelectPolicy.filterSelectableNodes(
            nodes = screenNodes,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            topExcludeBottomPx = topExcludeBottomPx
        )
        if (initialNode != null && initialNode.text.isNotBlank()) {
            // Prefer exact overlap first, then fallback to matching normalized text (since
            // auto-closing the keyboard shifts message bounds vertically before scanning).
            val targetKey = TelescopeMultiSelectPolicy.normalizeKey(initialNode.text)
            val matchedVisible = visibleNodes.firstOrNull {
                TelescopeMultiSelectPolicy.normalizeKey(it.text) == targetKey &&
                    Rect.intersects(it.bounds, initialNode.bounds)
            } ?: visibleNodes.firstOrNull {
                TelescopeMultiSelectPolicy.normalizeKey(it.text) == targetKey
            } ?: initialNode
            toggleNode(matchedVisible)
        }
        return buildVisibleBoxes()
    }

    fun updateVisibleNodes(
        screenNodes: List<ScreenTextNode>,
        screenWidth: Int,
        screenHeight: Int,
        topExcludeBottomPx: Int = 0
    ): List<VisibleMultiSelectBox> {
        visibleNodes = TelescopeMultiSelectPolicy.filterSelectableNodes(
            nodes = screenNodes,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            topExcludeBottomPx = topExcludeBottomPx
        )
        return buildVisibleBoxes()
    }

    fun setScrollMode(enabled: Boolean) {
        scrollMode = enabled
        if (enabled) {
            listExpanded = false
        }
    }

    fun setListExpanded(expanded: Boolean) {
        listExpanded = expanded && selected.isNotEmpty()
    }

    fun toggleListExpanded() {
        listExpanded = if (selected.isEmpty()) false else !listExpanded
    }

    /**
     * Toggles [node] on screen: selects if unselected, unselects if already selected.
     * Returns `true` if the node is now selected, `false` if unselected.
     */
    fun toggleNode(node: ScreenTextNode): Boolean {
        val cleanText = node.text.trim()
        if (cleanText.isEmpty()) return false
        val key = TelescopeMultiSelectPolicy.normalizeKey(cleanText)

        // Check if this exact visible slot is currently matched to a selected item
        val boxes = buildVisibleBoxes()
        val matchedBox = boxes.firstOrNull { it.node === node }
            ?: boxes.firstOrNull { it.node.bounds == node.bounds && TelescopeMultiSelectPolicy.normalizeKey(it.node.text) == key }

        if (matchedBox?.selectedItemId != null) {
            selected.removeAll { it.id == matchedBox.selectedItemId }
            if (selected.isEmpty()) listExpanded = false
            return false
        }

        // Compute occurrence hint among visible nodes with identical normalized text
        val occurrence = visibleNodes
            .filter { TelescopeMultiSelectPolicy.normalizeKey(it.text) == key }
            .indexOfFirst { it === node || it.bounds == node.bounds }
            .coerceAtLeast(0)

        selected.add(
            SelectedMessageItem(
                id = UUID.randomUUID().toString().take(8),
                text = cleanText,
                normalizedKey = key,
                occurrenceHint = occurrence
            )
        )
        return true
    }

    fun removeSelectedById(id: String): Boolean {
        val removed = selected.removeAll { it.id == id }
        if (selected.isEmpty()) listExpanded = false
        return removed
    }

    fun clearAll() {
        selected.clear()
        listExpanded = false
    }

    fun getVisibleNodes(): List<ScreenTextNode> = visibleNodes

    fun combinedText(): String = TelescopeMultiSelectPolicy.combineSelectedTexts(selected)

    fun snapshotUiState(): TelescopeMultiSelectUiState = TelescopeMultiSelectUiState(
        selectedItems = selected.toList(),
        isScrollMode = scrollMode,
        isListExpanded = listExpanded && selected.isNotEmpty(),
        visibleCount = visibleNodes.size
    )

    /**
     * Maps current [visibleNodes] to their 1-based selection order (or null if unselected).
     * Uses 1-to-1 matching by normalizedKey + occurrenceHint so duplicate messages (e.g. two "Ok"s)
     * never double-highlight and scrolling back to earlier messages restores their highlights cleanly.
     */
    fun buildVisibleBoxes(): List<VisibleMultiSelectBox> {
        if (visibleNodes.isEmpty()) return emptyList()

        // Track remaining unselected-on-screen selected items by key (index = 0-based order in `selected`)
        val usedSelectedIndices = BooleanArray(selected.size)
        val assignedSelectedIdx = IntArray(visibleNodes.size) { -1 }

        // Group visible node indices by normalizedKey
        val visibleByKey = LinkedHashMap<String, MutableList<Int>>()
        visibleNodes.forEachIndexed { idx, node ->
            val key = TelescopeMultiSelectPolicy.normalizeKey(node.text)
            visibleByKey.getOrPut(key) { ArrayList(2) }.add(idx)
        }

        // Pass 1: exact occurrenceHint match (handles duplicate identical texts on the same screen)
        selected.forEachIndexed { selIdx, item ->
            val slots = visibleByKey[item.normalizedKey] ?: return@forEachIndexed
            val targetSlot = slots.getOrNull(item.occurrenceHint)
            if (targetSlot != null && assignedSelectedIdx[targetSlot] == -1) {
                assignedSelectedIdx[targetSlot] = selIdx
                usedSelectedIndices[selIdx] = true
            }
        }

        // Pass 2: fallback first-available visible slot for same normalizedKey (after scrolling shifted occurrence)
        selected.forEachIndexed { selIdx, item ->
            if (usedSelectedIndices[selIdx]) return@forEachIndexed
            val slots = visibleByKey[item.normalizedKey] ?: return@forEachIndexed
            val freeSlot = slots.firstOrNull { assignedSelectedIdx[it] == -1 }
            if (freeSlot != null) {
                assignedSelectedIdx[freeSlot] = selIdx
                usedSelectedIndices[selIdx] = true
            }
        }

        return visibleNodes.mapIndexed { idx, node ->
            val selIdx = assignedSelectedIdx[idx]
            if (selIdx >= 0) {
                VisibleMultiSelectBox(
                    node = node,
                    selectedItemId = selected[selIdx].id,
                    selectionOrder = selIdx + 1
                )
            } else {
                VisibleMultiSelectBox(
                    node = node,
                    selectedItemId = null,
                    selectionOrder = null
                )
            }
        }
    }
}

/**
 * Single-hue Dynamic Color palette derived via MaterialKolor HCT from the user's live wallpaper
 * primary accent. Strictly preserves one hue everywhere (never white except text/check, no gray pills).
 *
 * Brightness order (so nothing competes):
 * - Edge glow line: brightest (`lighterEdgeArgb`, ~68–70% tone, thin 1.5dp) — UNCHANGED
 * - Outlines: middle (`unselectedOutlineArgb` 62% @ 0.60 alpha, `selectedOutlineArgb` 74% @ 1.00 alpha)
 * - Check badge: `checkBadgeFillArgb` 55% with pure white check
 * - Toolbar pills: deepest solid shade (`pillFillArgb` 18% @ 0.95 alpha) with bright 62% border (@ 0.85 alpha),
 *   inner chips at 28%, text/icons at 95%, and scan button at 82% with dark 15% icon.
 */
internal data class DynamicShieldPalette(
    val baseArgb: Int,              // Main vibrant Dynamic Color (10dp inner glow, 14dp top lift, scan trail, 20% selected tint)
    val lighterEdgeArgb: Int,       // Lighter shade of the exact same hue (1.5dp edge glow, 1.5dp scan lead)
    val badgeInkArgb: Int,          // High-contrast ink (kept for backwards compatibility)
    val unselectedOutlineArgb: Int, // 62% lightness, same hue (drawn at alpha 0.60, 1.5dp, no fill)
    val selectedOutlineArgb: Int,   // 74% lightness, same hue (drawn at alpha 1.00, 2.0dp)
    val selectedFillArgb: Int,      // Same hue fill tint at alpha 0.20 (51/255)
    val checkBadgeFillArgb: Int,    // 55% lightness, same hue (16dp circle behind white check)
    val pillFillArgb: Int,          // 18% lightness, saturated deep shade, alpha 0.95 (0xF3)
    val pillBorderArgb: Int,        // 62% lightness, same hue, alpha 0.85 (0xD9)
    val pillChipFillArgb: Int,      // 28% lightness, same hue (chips inside top & bottom pills)
    val pillChipActiveFillArgb: Int,// 38% lightness, same hue (active/selected chip inside pills)
    val pillTextArgb: Int,          // 95% lightness, near-white with hint of hue
    val pillMutedTextArgb: Int,     // 76% lightness, same hue (secondary icons/labels inside pills)
    val pillDividerArgb: Int,       // 62% lightness, same hue, alpha 0.28
    val scanChipFillArgb: Int,      // 82% lightness, same hue (first button on bottom pill)
    val scanChipIconArgb: Int       // 15% lightness, same hue (dark icon on scan button)
) {
    companion object {
        const val PILL_FILL_ALPHA = 0.95f
        const val PILL_BORDER_ALPHA = 0.85f
        const val UNSELECTED_OUTLINE_ALPHA = 0.60f
        const val SELECTED_FILL_ALPHA = 0.20f

        private fun wrapHue(deg: Double): Double {
            var h = deg % 360.0
            if (h < 0.0) h += 360.0
            return h
        }

        fun fromSeedArgb(seedArgb: Int): DynamicShieldPalette {
            val hct = Hct.fromInt(seedArgb)
            val hue = wrapHue(hct.hue)
            val chroma = hct.chroma

            // Monochrome / grayscale wallpaper fallback
            if (chroma < 12.0) {
                val base = Hct.from(hue, 5.0, 56.0).toInt()
                val outline62 = Hct.from(hue, 5.0, 62.0).toInt()
                val pillFillRgb = Hct.from(hue, 6.0, 18.0).toInt()
                return DynamicShieldPalette(
                    baseArgb = base,
                    lighterEdgeArgb = Hct.from(hue, 4.0, 72.0).toInt(),
                    badgeInkArgb = 0xFF0E141B.toInt(),
                    unselectedOutlineArgb = outline62,
                    selectedOutlineArgb = Hct.from(hue, 5.0, 74.0).toInt(),
                    selectedFillArgb = withAlpha(base, (SELECTED_FILL_ALPHA * 255f).toInt()),
                    checkBadgeFillArgb = Hct.from(hue, 6.0, 55.0).toInt(),
                    pillFillArgb = withAlpha(pillFillRgb, 0xF3),
                    pillBorderArgb = withAlpha(outline62, 0xD9),
                    pillChipFillArgb = Hct.from(hue, 6.0, 28.0).toInt(),
                    pillChipActiveFillArgb = Hct.from(hue, 6.0, 38.0).toInt(),
                    pillTextArgb = Hct.from(hue, 4.0, 95.0).toInt(),
                    pillMutedTextArgb = Hct.from(hue, 5.0, 76.0).toInt(),
                    pillDividerArgb = withAlpha(outline62, 0x47),
                    scanChipFillArgb = Hct.from(hue, 5.0, 82.0).toInt(),
                    scanChipIconArgb = Hct.from(hue, 6.0, 15.0).toInt()
                )
            }

            // Preserve exact single hue at vivid chroma (never washed to white, never gray)
            val targetChroma = maxOf(chroma, 74.0).coerceAtMost(96.0)
            val isBrightYellowBand = hue in 72.0..135.0
            val baseTone = if (isBrightYellowBand) 70.0 else 54.0
            val lighterTone = if (isBrightYellowBand) 82.0 else 68.0
            val lighterChroma = maxOf(targetChroma * 0.92, 62.0)

            val base = Hct.from(hue, targetChroma, baseTone).toInt()
            val lighterEdge = Hct.from(hue, lighterChroma, lighterTone).toInt()
            val badgeInk = if (isBrightYellowBand) 0xFF141208.toInt() else 0xFFFFFFFF.toInt()

            // Pick-mode outlines & badge: exact single hue at 62%, 74%, and 55% lightness
            val outline62Rgb = Hct.from(hue, maxOf(targetChroma * 0.90, 62.0), 62.0).toInt()
            val outline74Rgb = Hct.from(hue, maxOf(targetChroma * 0.92, 64.0), 74.0).toInt()
            val badge55Rgb = Hct.from(hue, maxOf(targetChroma * 0.95, 68.0), 55.0).toInt()

            // Deep dynamic-color toolbar pills: 18% solid deep fill (~70% saturation), 62% bright border,
            // 28% inner chips, 95% tinted near-white text, 82% scan button with 15% dark icon
            val pillFillRgb = Hct.from(hue, maxOf(targetChroma * 0.70, 34.0), 18.0).toInt()
            val pillChipRgb = Hct.from(hue, maxOf(targetChroma * 0.74, 42.0), 28.0).toInt()
            val pillChipActiveRgb = Hct.from(hue, maxOf(targetChroma * 0.80, 48.0), 38.0).toInt()
            val pillTextRgb = Hct.from(hue, 12.0, 95.0).toInt()
            val pillMutedTextRgb = Hct.from(hue, 24.0, 76.0).toInt()
            val scanChipFillRgb = Hct.from(hue, maxOf(targetChroma * 0.85, 52.0), 82.0).toInt()
            val scanChipIconRgb = Hct.from(hue, maxOf(targetChroma * 0.70, 32.0), 15.0).toInt()

            return DynamicShieldPalette(
                baseArgb = base,
                lighterEdgeArgb = lighterEdge,
                badgeInkArgb = badgeInk,
                unselectedOutlineArgb = outline62Rgb,
                selectedOutlineArgb = outline74Rgb,
                selectedFillArgb = withAlpha(base, (SELECTED_FILL_ALPHA * 255f).toInt()),
                checkBadgeFillArgb = badge55Rgb,
                pillFillArgb = withAlpha(pillFillRgb, 0xF3),     // 243/255 = 0.953 >= 0.95
                pillBorderArgb = withAlpha(outline62Rgb, 0xD9),  // 217/255 = 0.851
                pillChipFillArgb = pillChipRgb,
                pillChipActiveFillArgb = pillChipActiveRgb,
                pillTextArgb = pillTextRgb,
                pillMutedTextArgb = pillMutedTextRgb,
                pillDividerArgb = withAlpha(outline62Rgb, 0x47), // ~0.28 alpha
                scanChipFillArgb = scanChipFillRgb,
                scanChipIconArgb = scanChipIconRgb
            )
        }

        fun withAlpha(rgb: Int, alpha: Int): Int =
            (alpha.coerceIn(0, 255) shl 24) or (rgb and 0x00FFFFFF)
    }
}

/**
 * Exact bounds and hardware-matched per-corner radii of the growing screen-edge glow shape.
 */
internal data class GlowShapeGeometry(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val topLeftRadius: Float,
    val topRightRadius: Float,
    val bottomRightRadius: Float,
    val bottomLeftRadius: Float,
    val widthFraction: Float,
    val heightFraction: Float,
    val openProgress: Float
)

/**
 * Snapshot of the one-time top-to-bottom scan band after the opening settles.
 */
internal data class ScanPassState(
    val isActive: Boolean,
    val progress: Float,     // 0..1 eased vertical position of the leading edge
    val alphaFactor: Float   // 0..1 fade-in (first 8%) and fade-out (last 10%) envelope
)

/**
 * Pure, unit-testable math for the growing screen-edge glow, calm settle, and one-time scan pass:
 * - Opening (`0..1200ms`): Unchanged. Grows monotonically from 26%/13% to 100%/100% (no bounce),
 *   Center X = 50%, Center Y slides 30% -> 50% by t = 1.0s, landing on physical screen corners.
 * - Settle (`t > 1.2s`): Eases smoothly from 100% down to 85% over 1.0s (`1.2s..2.2s`), then
 *   breathes slowly at `85% +/- 5%` (`0.80..0.90`) with one cycle every `5.0s`. Nothing else moves.
 * - One-time Scan (`1.25s..2.75s`): Single top-to-bottom ease-in-out pass (`1.5s`), fading in
 *   during the first 8% and out during the last 10%. Never repeats until the overlay opens again.
 * - Close (`350ms` ease-in): Shrinks back toward origin while fading out.
 */
internal object ScreenEdgeGlowMath {
    const val OPEN_DURATION_MS = 1200L
    const val CLOSE_DURATION_MS = 350L
    const val GLOW_LAG_MS = 60L
    const val GLOW_FADE_IN_MS = 300L

    // Settle timing: 100% -> 85% over 1s after opening, then 85% +/- 5% every 5s
    const val SETTLE_EASE_DURATION_MS = 1000L
    const val SETTLE_BASE_ALPHA = 0.85f
    const val SETTLE_BREATHE_AMPLITUDE = 0.05f
    const val BREATHE_PERIOD_MS = 5000L

    // One-time post-opening scan pass: starts at 1.25s, duration 1.5s (ends at 2.75s)
    const val SCAN_START_MS = 1250L
    const val SCAN_DURATION_MS = 1500L
    const val SCAN_END_MS = SCAN_START_MS + SCAN_DURATION_MS // 2750ms
    const val SCAN_FADE_IN_FRACTION = 0.08f
    const val SCAN_FADE_OUT_FRACTION = 0.10f

    const val DEFAULT_ORIGIN_Y_FRACTION = 0.30f

    private const val TWO_PI = (Math.PI * 2.0).toFloat()

    // Measured reference keyframes (seconds -> width% / height% of screen)
    private val keyTimesSec = floatArrayOf(0.00f, 0.10f, 0.20f, 0.27f, 0.40f, 0.50f, 0.70f, 1.00f, 1.20f)
    private val keyWidths = floatArrayOf(0.26f, 0.29f, 0.38f, 0.48f, 0.64f, 0.75f, 0.89f, 0.98f, 1.00f)
    private val keyHeights = floatArrayOf(0.13f, 0.16f, 0.26f, 0.39f, 0.58f, 0.70f, 0.87f, 0.95f, 1.00f)

    // Precomputed monotonic Fritsch-Carlson Hermite tangents (strictly monotonic, zero bounce)
    private val widthTangents = computeMonotonicTangents(keyTimesSec, keyWidths)
    private val heightTangents = computeMonotonicTangents(keyTimesSec, keyHeights)

    private fun computeMonotonicTangents(xs: FloatArray, ys: FloatArray): FloatArray {
        val n = xs.size
        val deltas = FloatArray(n - 1)
        for (i in 0 until n - 1) {
            deltas[i] = (ys[i + 1] - ys[i]) / (xs[i + 1] - xs[i])
        }
        val m = FloatArray(n)
        m[0] = deltas[0]
        m[n - 1] = deltas[n - 2]
        for (i in 1 until n - 1) {
            m[i] = if (deltas[i - 1] * deltas[i] <= 0f) {
                0f
            } else {
                (deltas[i - 1] + deltas[i]) * 0.5f
            }
        }
        for (i in 0 until n - 1) {
            val d = deltas[i]
            if (abs(d) < 1e-6f) {
                m[i] = 0f
                m[i + 1] = 0f
            } else {
                val a = m[i] / d
                val b = m[i + 1] / d
                val h = kotlin.math.hypot(a.toDouble(), b.toDouble()).toFloat()
                if (h > 3f) {
                    val scale = 3f / h
                    m[i] = scale * a * d
                    m[i + 1] = scale * b * d
                }
            }
        }
        return m
    }

    private fun evalHermite(xs: FloatArray, ys: FloatArray, ms: FloatArray, x: Float): Float {
        if (x <= xs.first()) return ys.first()
        if (x >= xs.last()) return ys.last()
        var seg = 0
        while (seg < xs.size - 2 && x > xs[seg + 1]) {
            seg++
        }
        val h = xs[seg + 1] - xs[seg]
        val t = ((x - xs[seg]) / h).coerceIn(0f, 1f)
        val t2 = t * t
        val t3 = t2 * t
        val h00 = 2f * t3 - 3f * t2 + 1f
        val h10 = t3 - 2f * t2 + t
        val h01 = -2f * t3 + 3f * t2
        val h11 = t3 - t2
        return h00 * ys[seg] + h10 * h * ms[seg] + h01 * ys[seg + 1] + h11 * h * ms[seg + 1]
    }

    private fun smoothstep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /**
     * Exact cubic-bezier(0.2, 0.9, 0.2, 1.0) ease-out (fast start, slow soft landing, no bounce).
     */
    fun evalEaseOutBezier(x: Float): Float {
        val targetX = x.coerceIn(0f, 1f)
        if (targetX <= 0f) return 0f
        if (targetX >= 1f) return 1f
        var lo = 0f
        var hi = 1f
        var u = targetX
        for (iter in 0 until 8) {
            val inv = 1f - u
            val bx = 3f * inv * inv * u * 0.2f + 3f * inv * u * u * 0.2f + u * u * u
            val err = bx - targetX
            if (abs(err) < 1e-4f) break
            if (err < 0f) lo = u else hi = u
            u = (lo + hi) * 0.5f
        }
        val inv = 1f - u
        return (3f * inv * inv * u * 0.9f + 3f * inv * u * u * 1.0f + u * u * u).coerceIn(0f, 1f)
    }

    /** Normalized shape width fraction [0.26 .. 1.00] for openProgress [0 .. 1]. */
    fun computeWidthFraction(openProgress: Float): Float {
        val tSec = openProgress.coerceIn(0f, 1f) * (OPEN_DURATION_MS / 1000f)
        return evalHermite(keyTimesSec, keyWidths, widthTangents, tSec).coerceIn(0.26f, 1f)
    }

    /** Normalized shape height fraction [0.13 .. 1.00] for openProgress [0 .. 1]. */
    fun computeHeightFraction(openProgress: Float): Float {
        val tSec = openProgress.coerceIn(0f, 1f) * (OPEN_DURATION_MS / 1000f)
        return evalHermite(keyTimesSec, keyHeights, heightTangents, tSec).coerceIn(0.13f, 1f)
    }

    /**
     * Center Y fraction: starts at [originYFraction] (default 0.30) and slides smoothly to 0.50
     * by t = 1.0s (openProgress = 1000/1200 = 0.8333), holding 0.50 afterward.
     */
    fun computeCenterYFraction(
        openProgress: Float,
        originYFraction: Float = DEFAULT_ORIGIN_Y_FRACTION
    ): Float {
        val tSec = openProgress.coerceIn(0f, 1f) * (OPEN_DURATION_MS / 1000f)
        val slideT = (tSec / 1.0f).coerceIn(0f, 1f)
        val eased = evalEaseOutBezier(slideT)
        return originYFraction + (0.50f - originYFraction) * eased
    }

    /**
     * Computes exact bounds and per-corner radii at a given [openProgress] in [0..1].
     * Starts as a full pill, stays round while growing, and lands smoothly on the phone's
     * real hardware corner radii at openProgress = 1.
     */
    fun computeShapeGeometry(
        openProgress: Float,
        screenWidthPx: Float,
        screenHeightPx: Float,
        originYFraction: Float = DEFAULT_ORIGIN_Y_FRACTION,
        deviceTopLeftRadiusPx: Float = 0f,
        deviceTopRightRadiusPx: Float = 0f,
        deviceBottomRightRadiusPx: Float = 0f,
        deviceBottomLeftRadiusPx: Float = 0f
    ): GlowShapeGeometry {
        val p = openProgress.coerceIn(0f, 1f)
        val wFrac = computeWidthFraction(p)
        val hFrac = computeHeightFraction(p)
        val w = screenWidthPx * wFrac
        val h = screenHeightPx * hFrac

        val cx = screenWidthPx * 0.5f
        val cy = screenHeightPx * computeCenterYFraction(p, originYFraction)

        var left = cx - w * 0.5f
        var right = cx + w * 0.5f
        var top = cy - h * 0.5f
        var bottom = cy + h * 0.5f

        if (top < 0f) {
            bottom -= top
            top = 0f
        }
        if (bottom > screenHeightPx) {
            top -= (bottom - screenHeightPx)
            bottom = screenHeightPx
        }
        left = left.coerceIn(0f, screenWidthPx)
        right = right.coerceIn(left, screenWidthPx)
        top = top.coerceIn(0f, screenHeightPx)
        bottom = bottom.coerceIn(top, screenHeightPx)

        val pillRadius = minOf(right - left, bottom - top) * 0.5f
        val cornerMorph = (p * p * kotlin.math.sqrt(p.toDouble()).toFloat()).coerceIn(0f, 1f)
        fun lerpCorner(deviceR: Float): Float {
            val target = deviceR.coerceAtLeast(0f)
            return pillRadius * (1f - cornerMorph) + target * cornerMorph
        }

        return GlowShapeGeometry(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            topLeftRadius = lerpCorner(deviceTopLeftRadiusPx),
            topRightRadius = lerpCorner(deviceTopRightRadiusPx),
            bottomRightRadius = lerpCorner(deviceBottomRightRadiusPx),
            bottomLeftRadius = lerpCorner(deviceBottomLeftRadiusPx),
            widthFraction = wFrac,
            heightFraction = hFrac,
            openProgress = p
        )
    }

    /**
     * Close animation (350ms ease-in): shrinks cleanly back toward the origin while fading out.
     */
    fun computeCloseGeometry(
        closeProgress: Float,
        screenWidthPx: Float,
        screenHeightPx: Float,
        originYFraction: Float = DEFAULT_ORIGIN_Y_FRACTION,
        deviceTopLeftRadiusPx: Float = 0f,
        deviceTopRightRadiusPx: Float = 0f,
        deviceBottomRightRadiusPx: Float = 0f,
        deviceBottomLeftRadiusPx: Float = 0f
    ): GlowShapeGeometry {
        val c = closeProgress.coerceIn(0f, 1f)
        val easeIn = c * c * c
        val effectiveOpen = (1f - easeIn).coerceIn(0f, 1f)
        return computeShapeGeometry(
            openProgress = effectiveOpen,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            originYFraction = originYFraction,
            deviceTopLeftRadiusPx = deviceTopLeftRadiusPx,
            deviceTopRightRadiusPx = deviceTopRightRadiusPx,
            deviceBottomRightRadiusPx = deviceBottomRightRadiusPx,
            deviceBottomLeftRadiusPx = deviceBottomLeftRadiusPx
        )
    }

    /** Glow openProgress lagging ~60ms behind the shape. */
    fun computeLaggedGlowProgress(elapsedMs: Long): Float {
        val laggedMs = (elapsedMs - GLOW_LAG_MS).coerceAtLeast(0L)
        return (laggedMs.toFloat() / OPEN_DURATION_MS).coerceIn(0f, 1f)
    }

    /** Glow fade-in [0..1] during t = 0..0.3s. */
    fun computeGlowFadeIn(elapsedMs: Long): Float {
        if (elapsedMs <= 0L) return 0f
        return smoothstep(elapsedMs.toFloat() / GLOW_FADE_IN_MS)
    }

    /**
     * Settle and slow-breath multiplier after opening (`t > 1.2s`):
     * - `0 .. 1.2s`: 1.00 (100%)
     * - `1.2s .. 2.2s`: eases smoothly from 1.00 -> 0.85 over 1.0s
     * - `t > 2.2s`: breathes slowly between 0.80 and 0.90 (`85% +/- 5%`), 5.0s per cycle.
     */
    fun computeSettleAlpha(elapsedMs: Long): Float {
        if (elapsedMs <= OPEN_DURATION_MS) return 1f
        val afterOpenMs = elapsedMs - OPEN_DURATION_MS
        if (afterOpenMs < SETTLE_EASE_DURATION_MS) {
            val u = afterOpenMs.toFloat() / SETTLE_EASE_DURATION_MS
            return 1f - (1f - SETTLE_BASE_ALPHA) * smoothstep(u)
        }
        val breathMs = (afterOpenMs - SETTLE_EASE_DURATION_MS).toFloat()
        val phase = (breathMs / BREATHE_PERIOD_MS) * TWO_PI
        return (SETTLE_BASE_ALPHA + SETTLE_BREATHE_AMPLITUDE * kotlin.math.sin(phase.toDouble()).toFloat())
            .coerceIn(SETTLE_BASE_ALPHA - SETTLE_BREATHE_AMPLITUDE, SETTLE_BASE_ALPHA + SETTLE_BREATHE_AMPLITUDE)
    }

    /**
     * One-time top-to-bottom scan pass (`t = 1.25s .. 2.75s`, ease-in-out slow-fast-slow):
     * - Fades in during the first 8% (`0..0.08`)
     * - Fades out during the last 10% (`0.90..1.00`)
     * - Inactive before 1.25s and forever after 2.75s until the overlay opens again.
     */
    fun computeScanPass(elapsedMs: Long): ScanPassState {
        if (elapsedMs < SCAN_START_MS || elapsedMs > SCAN_END_MS) {
            return ScanPassState(isActive = false, progress = 0f, alphaFactor = 0f)
        }
        val raw = ((elapsedMs - SCAN_START_MS).toFloat() / SCAN_DURATION_MS).coerceIn(0f, 1f)
        val easedPos = smoothstep(raw) // slow, fast, slow ease-in-out
        val fadeIn = if (raw < SCAN_FADE_IN_FRACTION) {
            smoothstep(raw / SCAN_FADE_IN_FRACTION)
        } else {
            1f
        }
        val fadeOut = if (raw > 1f - SCAN_FADE_OUT_FRACTION) {
            smoothstep((1f - raw) / SCAN_FADE_OUT_FRACTION)
        } else {
            1f
        }
        val alpha = (fadeIn * fadeOut).coerceIn(0f, 1f)
        return ScanPassState(
            isActive = alpha > 0.002f,
            progress = easedPos,
            alphaFactor = alpha
        )
    }

    /**
     * Reveals the selected message outline smoothly as the growing shape covers it.
     */
    fun computeBoxReveal(
        boxCenterX: Float,
        boxCenterY: Float,
        shapeGeom: GlowShapeGeometry
    ): Float {
        if (shapeGeom.openProgress >= 0.96f) return 1f
        val insideX = boxCenterX >= shapeGeom.left && boxCenterX <= shapeGeom.right
        val insideY = boxCenterY >= shapeGeom.top && boxCenterY <= shapeGeom.bottom
        if (!insideX || !insideY) return 0f
        val distFromEdge = minOf(
            boxCenterX - shapeGeom.left,
            shapeGeom.right - boxCenterX,
            boxCenterY - shapeGeom.top,
            shapeGeom.bottom - boxCenterY
        )
        val feather = maxOf(minOf(shapeGeom.right - shapeGeom.left, shapeGeom.bottom - shapeGeom.top) * 0.14f, 1f)
        return smoothstep(distFromEdge / feather)
    }
}




