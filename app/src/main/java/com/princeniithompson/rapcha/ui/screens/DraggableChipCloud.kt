package com.princeniithompson.rapcha.ui.screens

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.princeniithompson.rapcha.ui.expressive.ModuleTile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class CloudChipItem(
    val id: String,
    val label: String,
    val enabled: Boolean,
    val iconEmoji: String = "",
    val iconKey: String = "",
    val iconColorKey: String = ""
)

/**
 * Pure helper for live drag-to-reorder indexing:
 * - [swapPairFromStartOrder]: Direct 2-item slot swap relative to the drag-start order.
 * - [moveItem]: Sequential insertion helper preserved for compatibility.
 */
internal object ChipCloudReorderHelper {
    const val SWAP_SETTLE_DWELL_MS = 160L

    fun swapPairFromStartOrder(
        dragStartOrder: List<String>,
        draggedId: String,
        targetSlotIndex: Int
    ): List<String> {
        if (dragStartOrder.isEmpty() || targetSlotIndex !in dragStartOrder.indices) {
            return dragStartOrder
        }
        val startIndex = dragStartOrder.indexOf(draggedId)
        if (startIndex == -1 || startIndex == targetSlotIndex) {
            return dragStartOrder
        }
        val result = dragStartOrder.toMutableList()
        val displacedItem = result[targetSlotIndex]
        result[targetSlotIndex] = draggedId
        result[startIndex] = displacedItem
        return result
    }

    fun moveItem(ids: List<String>, fromIndex: Int, toIndex: Int): List<String> {
        if (fromIndex == toIndex || fromIndex !in ids.indices || toIndex !in ids.indices) {
            return ids
        }
        val mutable = ids.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }
}

/**
 * Page-scoped in-memory Undo / Redo history stack for chip reorder sessions.
 */
internal class ReorderHistoryStack(private val maxDepth: Int = 30) {
    private val undoStack = mutableStateListOf<List<String>>()
    private val redoStack = mutableStateListOf<List<String>>()

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    fun recordTransition(beforeOrder: List<String>, afterOrder: List<String>) {
        if (beforeOrder == afterOrder || beforeOrder.isEmpty()) return
        undoStack.add(beforeOrder)
        while (undoStack.size > maxDepth) {
            undoStack.removeAt(0)
        }
        redoStack.clear()
    }

    fun undo(currentOrder: List<String>): List<String>? {
        if (undoStack.isEmpty()) return null
        val target = undoStack.removeAt(undoStack.lastIndex)
        redoStack.add(currentOrder)
        return reconcile(target, currentOrder)
    }

    fun redo(currentOrder: List<String>): List<String>? {
        if (redoStack.isEmpty()) return null
        val target = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(currentOrder)
        return reconcile(target, currentOrder)
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    private fun reconcile(targetOrder: List<String>, liveOrder: List<String>): List<String> {
        val liveSet = liveOrder.toSet()
        val kept = targetOrder.filter { it in liveSet }
        val extras = liveOrder.filterNot { it in kept }
        return kept + extras
    }
}

/**
 * Left-aligned 4-per-row tile grid whose [MeasurePolicy] is explicitly keyed on [orderSignature]
 * so reordering `key(item.id)` children always triggers a fresh measure and placement pass.
 */
@Composable
private fun ModuleGridLayout(
    orderSignature: List<String>,
    modifier: Modifier = Modifier,
    columns: Int = 4,
    verticalSpacing: Dp = 14.dp,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val minColPx = with(density) { 74.dp.roundToPx() }
    val measurePolicy = remember(orderSignature, columns, verticalSpacing, minColPx) {
        MeasurePolicy { measurables, constraints ->
            val vSpacePx = verticalSpacing.roundToPx()
            val layoutWidth = if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                with(density) { 340.dp.roundToPx() }
            }
            val effectiveColumns = if (columns >= 4 && layoutWidth / 4 < minColPx) 3 else columns
            val colWidth = (layoutWidth / effectiveColumns).coerceAtLeast(1)
            val childConstraints = constraints.copy(
                minWidth = colWidth,
                maxWidth = colWidth,
                minHeight = 0
            )
            val placeables = measurables.map { it.measure(childConstraints) }

            val rows = placeables.chunked(effectiveColumns)
            val rowHeights = rows.map { row -> row.maxOfOrNull { it.height } ?: 0 }
            val totalHeight = if (rows.isEmpty()) {
                0
            } else {
                rowHeights.sum() + vSpacePx * (rows.size - 1)
            }
            val layoutHeight = totalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)

            layout(layoutWidth, layoutHeight) {
                var y = 0
                rows.forEachIndexed { rowIndex, row ->
                    val rowH = rowHeights[rowIndex]
                    row.forEachIndexed { colIndex, placeable ->
                        val x = colIndex * colWidth + (colWidth - placeable.width) / 2
                        placeable.placeRelative(x, y)
                    }
                    y += rowH + vSpacePx
                }
            }
        }
    }
    Layout(
        content = content,
        modifier = modifier,
        measurePolicy = measurePolicy
    )
}

@Composable
fun DraggableChipCloud(
    items: List<CloudChipItem>,
    selectedId: String?,
    onChipClick: (String) -> Unit,
    onReorder: (List<String>) -> Unit,
    onDragFinished: (List<String>) -> Unit = onReorder,
    onDragStarted: (List<String>) -> Unit = {},
    modifier: Modifier = Modifier,
    testTagPrefix: String = "chip",
    customGlyph: (@Composable (item: CloudChipItem, ink: Color) -> Unit)? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val currentItems by rememberUpdatedState(items)
    val currentSelectedId by rememberUpdatedState(selectedId)
    val currentOnChipClick by rememberUpdatedState(onChipClick)
    val currentOnReorder by rememberUpdatedState(onReorder)
    val currentOnDragStarted by rememberUpdatedState(onDragStarted)
    val currentOnDragFinished by rememberUpdatedState(onDragFinished)

    val chipBounds = remember { mutableStateMapOf<String, Rect>() }
    val slotBoundsAtDragStart = remember { mutableStateMapOf<Int, Rect>() }
    val previousTopLeft = remember { mutableMapOf<String, Offset>() }
    val pendingSnapOffset = remember { mutableStateMapOf<String, Offset>() }
    val placementAnimatables = remember { mutableMapOf<String, Animatable<Offset, AnimationVector2D>>() }

    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragStartOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    var dragStartSlotIndex by remember { mutableIntStateOf(-1) }
    var dragFingerInParent by remember { mutableStateOf(Offset.Zero) }
    var grabOffsetFromChipCenter by remember { mutableStateOf(Offset.Zero) }
    var hoveredSlotIndex by remember { mutableIntStateOf(-1) }
    var activeSwappedSlotIndex by remember { mutableIntStateOf(-1) }

    // Dwell timer: when the dragged tile rests over a target slot for ~160ms while finger is still down,
    // animate the target tile into the dragged tile's starting slot without mutating layout mid-drag.
    LaunchedEffect(draggingId, hoveredSlotIndex) {
        val activeId = draggingId ?: return@LaunchedEffect
        val startSlot = dragStartSlotIndex
        val targetSlot = hoveredSlotIndex
        if (startSlot < 0 || targetSlot < 0 || targetSlot == activeSwappedSlotIndex) return@LaunchedEffect

        delay(ChipCloudReorderHelper.SWAP_SETTLE_DWELL_MS)

        if (draggingId == activeId && hoveredSlotIndex == targetSlot) {
            val baseOrder = dragStartOrder
            val startRect = slotBoundsAtDragStart[startSlot]
            if (targetSlot in baseOrder.indices && startRect != null) {
                val previousSwappedSlot = activeSwappedSlotIndex
                activeSwappedSlotIndex = targetSlot
                HapticFeedbackHelper.triggerSwapTick(context, view)

                if (previousSwappedSlot in baseOrder.indices && previousSwappedSlot != startSlot && previousSwappedSlot != targetSlot) {
                    val prevChipId = baseOrder[previousSwappedSlot]
                    pendingSnapOffset.remove(prevChipId)
                    placementAnimatables[prevChipId]?.let { anim ->
                        scope.launch {
                            anim.animateTo(
                                targetValue = Offset.Zero,
                                animationSpec = spring(
                                    dampingRatio = 0.80f,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    }
                }

                if (targetSlot != startSlot) {
                    val targetChipId = baseOrder[targetSlot]
                    val targetRect = slotBoundsAtDragStart[targetSlot]
                    val anim = placementAnimatables[targetChipId]
                    if (targetRect != null && anim != null) {
                        val deltaToStartSlot = Offset(
                            x = startRect.center.x - targetRect.center.x,
                            y = startRect.center.y - targetRect.center.y
                        )
                        pendingSnapOffset.remove(targetChipId)
                        scope.launch {
                            anim.animateTo(
                                targetValue = deltaToStartSlot,
                                animationSpec = spring(
                                    dampingRatio = 0.80f,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    ModuleGridLayout(
        orderSignature = items.map { it.id },
        modifier = modifier.fillMaxWidth(),
        columns = 4,
        verticalSpacing = 14.dp
    ) {
        items.forEach { item ->
            key(item.id) {
                val isSelected = selectedId == item.id
                val isDragging = draggingId == item.id
                val placementAnim = remember(item.id) {
                    placementAnimatables.getOrPut(item.id) {
                        Animatable(Offset.Zero, Offset.VectorConverter)
                    }
                }

                // Outer Box = pure layout slot inside ModuleGridLayout (never has graphicsLayer!)
                Box(
                    modifier = Modifier
                        .zIndex(if (isDragging) 10f else 0f)
                        .onGloballyPositioned { coords ->
                            val rect = coords.boundsInParent()
                            chipBounds[item.id] = rect
                            val prev = previousTopLeft[item.id]
                            if (prev != null && (prev - rect.topLeft).getDistanceSquared() > 0.5f && draggingId == null) {
                                val currentVisualOffset = pendingSnapOffset[item.id] ?: placementAnim.value
                                val prevVisualTopLeft = prev + currentVisualOffset
                                val startOffset = prevVisualTopLeft - rect.topLeft
                                previousTopLeft[item.id] = rect.topLeft
                                pendingSnapOffset[item.id] = startOffset
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    placementAnim.snapTo(startOffset)
                                    pendingSnapOffset.remove(item.id)
                                    placementAnim.animateTo(
                                        targetValue = Offset.Zero,
                                        animationSpec = spring(
                                            dampingRatio = 0.82f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                }
                            } else {
                                previousTopLeft[item.id] = rect.topLeft
                            }
                        }
                        .pointerInput(item.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val wasSelectedAtTouchDown = currentSelectedId == item.id
                                val longPress = awaitLongPressOrCancellation(down.id)
                                if (longPress == null) {
                                    val upChange = currentEvent.changes.firstOrNull { it.id == down.id }
                                    if (upChange != null && upChange.changedToUpIgnoreConsumed()) {
                                        currentEvent.changes.forEach { it.consume() }
                                        if (!wasSelectedAtTouchDown || currentSelectedId == item.id) {
                                            currentOnChipClick(item.id)
                                        }
                                    }
                                    return@awaitEachGesture
                                }

                                longPress.consume()
                                currentEvent.changes.forEach { it.consume() }

                                HapticFeedbackHelper.triggerPickup(context, view)
                                val startList = currentItems.map { it.id }
                                dragStartOrder = startList
                                currentOnDragStarted(startList)

                                slotBoundsAtDragStart.clear()
                                startList.forEachIndexed { idx, id ->
                                    chipBounds[id]?.let { slotBoundsAtDragStart[idx] = it }
                                }

                                pendingSnapOffset.remove(item.id)
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    placementAnimatables[item.id]?.snapTo(Offset.Zero)
                                }

                                val initialRect = chipBounds[item.id] ?: Rect.Zero
                                val startInParent = initialRect.topLeft + longPress.position
                                dragFingerInParent = startInParent
                                grabOffsetFromChipCenter = startInParent - initialRect.center
                                val startSlotIdx = startList.indexOf(item.id)
                                dragStartSlotIndex = startSlotIdx
                                hoveredSlotIndex = startSlotIdx
                                activeSwappedSlotIndex = startSlotIdx
                                draggingId = item.id

                                try {
                                    drag(longPress.id) { change ->
                                        change.consume()
                                        dragFingerInParent = initialRect.topLeft + change.position
                                        val draggedCenter = dragFingerInParent - grabOffsetFromChipCenter

                                        val hitSlot = slotBoundsAtDragStart.entries.firstOrNull { (_, slotRect) ->
                                            slotRect.inflate(6f).contains(draggedCenter)
                                        }?.key

                                        if (hitSlot != null && hitSlot != hoveredSlotIndex) {
                                            hoveredSlotIndex = hitSlot
                                        }
                                    }
                                } finally {
                                    val droppedId = draggingId
                                    val baseOrder = dragStartOrder
                                    val startSlot = dragStartSlotIndex
                                    val settledSlot = activeSwappedSlotIndex
                                    val finalOrder = if (
                                        droppedId != null &&
                                        startSlot in baseOrder.indices &&
                                        settledSlot in baseOrder.indices &&
                                        settledSlot != startSlot
                                    ) {
                                        ChipCloudReorderHelper.swapPairFromStartOrder(
                                            dragStartOrder = baseOrder,
                                            draggedId = droppedId,
                                            targetSlotIndex = settledSlot
                                        )
                                    } else {
                                        baseOrder.ifEmpty { currentItems.map { it.id } }
                                    }

                                    if (droppedId != null) {
                                        val currentRect = chipBounds[droppedId]
                                        val anim = placementAnimatables[droppedId]
                                        if (currentRect != null && anim != null) {
                                            val fingerOffsetFromOldSlot = Offset(
                                                x = (dragFingerInParent.x - grabOffsetFromChipCenter.x) - currentRect.center.x,
                                                y = (dragFingerInParent.y - grabOffsetFromChipCenter.y) - currentRect.center.y
                                            )
                                            pendingSnapOffset[droppedId] = fingerOffsetFromOldSlot
                                            if (finalOrder == baseOrder) {
                                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                    anim.snapTo(fingerOffsetFromOldSlot)
                                                    pendingSnapOffset.remove(droppedId)
                                                    anim.animateTo(
                                                        targetValue = Offset.Zero,
                                                        animationSpec = spring(
                                                            dampingRatio = 0.82f,
                                                            stiffness = Spring.StiffnessMediumLow
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (finalOrder == baseOrder) {
                                        baseOrder.forEach { id ->
                                            if (id != droppedId) {
                                                val anim = placementAnimatables[id]
                                                if (anim != null && anim.value != Offset.Zero) {
                                                    pendingSnapOffset.remove(id)
                                                    scope.launch {
                                                        anim.animateTo(
                                                            targetValue = Offset.Zero,
                                                            animationSpec = spring(
                                                                dampingRatio = 0.82f,
                                                                stiffness = Spring.StiffnessMediumLow
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    draggingId = null
                                    dragStartSlotIndex = -1
                                    hoveredSlotIndex = -1
                                    activeSwappedSlotIndex = -1

                                    if (finalOrder != baseOrder) {
                                        currentOnReorder(finalOrder)
                                    }
                                    currentOnDragFinished(finalOrder)
                                }
                            }
                        }
                ) {
                    ModuleTile(
                        name = item.label,
                        on = item.enabled,
                        pressed = isSelected,
                        lifted = isDragging,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                if (isDragging) {
                                    val currentRect = chipBounds[item.id]
                                    if (currentRect != null) {
                                        translationX = (dragFingerInParent.x - grabOffsetFromChipCenter.x) - currentRect.center.x
                                        translationY = (dragFingerInParent.y - grabOffsetFromChipCenter.y) - currentRect.center.y
                                    }
                                } else {
                                    val offset = pendingSnapOffset[item.id] ?: placementAnim.value
                                    translationX = offset.x
                                    translationY = offset.y
                                }
                            }
                            .semantics {
                                contentDescription = if (item.enabled) item.label else "${item.label}, off"
                            }
                            .testTag("${testTagPrefix}_${item.id}")
                    ) { ink ->
                        if (customGlyph != null) {
                            customGlyph(item, ink)
                        } else if (item.iconEmoji.isNotBlank() || item.iconKey.isNotBlank()) {
                            ItemBadgeGlyph(
                                iconEmoji = item.iconEmoji,
                                iconKey = item.iconKey,
                                iconColorKey = item.iconColorKey,
                                defaultTint = ink,
                                iconSize = 28.dp,
                                emojiSize = 30.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dual-path haptic helper (View haptics with FLAG_IGNORE_GLOBAL_SETTING + direct hardware Vibrator)
 * so long-press pickup and slot swaps always produce crisp physical feedback.
 */
internal object HapticFeedbackHelper {
    fun triggerPickup(context: Context, view: View?) {
        try {
            @Suppress("DEPRECATION")
            view?.performHapticFeedback(
                HapticFeedbackConstants.LONG_PRESS,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        } catch (_: Throwable) {
        }
        vibrateOneShot(context, durationMs = 38L, amplitude = 180)
    }

    fun triggerSwapTick(context: Context, view: View?) {
        try {
            @Suppress("DEPRECATION")
            view?.performHapticFeedback(
                HapticFeedbackConstants.CLOCK_TICK,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        } catch (_: Throwable) {
        }
        vibrateOneShot(context, durationMs = 20L, amplitude = 130)
    }

    private fun vibrateOneShot(context: Context, durationMs: Long, amplitude: Int) {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(durationMs)
                }
            }
        } catch (_: Throwable) {
        }
    }
}
