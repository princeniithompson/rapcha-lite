package com.princeniithompson.rapcha.service.floating

import android.graphics.Rect
import java.util.UUID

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

/** Width and limits of the one box on phones, foldables and tablets. */
internal object TelescopeOverlayLayoutMath {
    const val MAX_BAR_WIDTH_DP = 560f
    const val HORIZONTAL_MARGIN_DP = 12f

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
}

/**
 * The scan line of "Many": it goes from the top to the bottom one time. A message gets its thin line when
 * the scan line has passed it. Pure numbers, so a test can check them.
 */
internal object ScanMath {
    /** The first time, after "Many" was tapped. */
    const val FIRST_MS = 1_300L

    /** Again after scrolling, or after Restore. */
    const val AGAIN_MS = 850L

    /** How long the thin line around a message takes to appear. */
    const val LINE_IN_MS = 250L

    /** The soft light above the scan line. */
    const val TRAIL_DP = 110f

    /** How far the line has come, 0..1. Slow at the start and at the end. */
    fun progress(elapsedMs: Long, lengthMs: Long): Float {
        val t = (elapsedMs.toFloat() / lengthMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        return if (t < 0.5f) 2f * t * t else 1f - 2f * (1f - t) * (1f - t)
    }

    /** Where the line is. It starts at the top edge and leaves at the bottom. */
    fun lineY(elapsedMs: Long, lengthMs: Long, height: Float, trail: Float): Float =
        progress(elapsedMs, lengthMs) * (height + trail)

    /** When the line reaches [y]. */
    fun passesAt(y: Float, lengthMs: Long, height: Float, trail: Float): Long {
        val goal = (y / (height + trail).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val t = if (goal < 0.5f) {
            kotlin.math.sqrt(goal / 2f)
        } else {
            1f - kotlin.math.sqrt((1f - goal) / 2f)
        }
        return (t * lengthMs).toLong()
    }

    /** 0..1: how much of the thin line around a message at [y] is there. */
    fun outlineAlpha(elapsedMs: Long, y: Float, lengthMs: Long, height: Float, trail: Float): Float =
        ((elapsedMs - passesAt(y, lengthMs, height, trail)).toFloat() / LINE_IN_MS).coerceIn(0f, 1f)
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
     * - Drops nodes that sit strictly inside the status bar.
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

    /**
     * Begins with nothing picked. After "Restore" it begins with the messages that were picked before, in
     * the same order.
     */
    fun start(picked: List<SelectedMessageItem> = emptyList()) {
        reset()
        selected.addAll(picked)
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

    /** Undo: the same messages again, with the same numbers. */
    fun restoreSelection(items: List<SelectedMessageItem>, listOpen: Boolean) {
        selected.clear()
        selected.addAll(items)
        listExpanded = listOpen && selected.isNotEmpty()
    }

    fun picked(): List<SelectedMessageItem> = selected.toList()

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
