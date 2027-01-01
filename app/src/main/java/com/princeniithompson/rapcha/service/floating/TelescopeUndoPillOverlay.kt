package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shortTap
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme

/**
 * The little pill with Undo, Redo or Restore. It always comes at the same place: on the left, just above
 * the text field. For a message that was taken away in the list it sits just above the one box.
 *
 * It slides in from the left, and leaves by itself after [AUTO_DISMISS_MS] ([PICKS_MS] for the list).
 * It never takes the focus, so the text field and the keyboard stay open.
 */
internal class TelescopeUndoPillOverlay(
    private val context: Context,
    private val onUndoClicked: (snapshotId: String) -> Unit,
    private val onDismissedWithoutUndo: (snapshotId: String) -> Unit = {}
) {

    companion object {
        private const val TAG = "TelescopeUndoPill"
        const val AUTO_DISMISS_MS = 5_000L
        const val PICKS_MS = 8_000L
        private const val LEAVE_MS = 220L
        private const val HEIGHT_DP = 48f
        private const val LEFT_DP = 12

        /** Between the pill and the text field. Together with the free space there it is 12 dp. */
        private const val ABOVE_FIELD_DP = 4f
    }

    private class Shown(
        val root: FrameLayout,
        val compose: ComposeView,
        val owner: FloatingOverlayLifecycleOwner,
        val params: WindowManager.LayoutParams,
        val kind: TelescopeReplaceUndoManager.UndoKind,
        val leaves: MutableState<Boolean>
    )

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var shown: Shown? = null
    private var activeSnapshotId: String? = null
    private var timeout: Runnable? = null

    val isShowing: Boolean
        get() = shown != null

    /**
     * @param boxTopPx for [TelescopeReplaceUndoManager.UndoKind.PICKS]: the top of the one box. The pill
     * goes along with it ([moveWithBox]).
     */
    fun show(snapshot: TelescopeReplaceUndoManager.UndoSnapshot, boxTopPx: Int? = null) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { show(snapshot, boxTopPx) }
            return
        }
        dismissInternal(animate = false, notifyDismissed = false)
        val wm = windowManager ?: return
        ThemeRepository.init(context)
        val leaves = mutableStateOf(false)

        val owner = FloatingOverlayLifecycleOwner().apply {
            onCreate()
            onStart()
            onResume()
        }
        val safeContext = plainFontContext(context)
        val root = FrameLayout(safeContext).apply {
            clipChildren = false
            clipToPadding = false
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        owner.attachToView(root)
        val compose = ComposeView(safeContext).apply {
            owner.attachToView(this)
            isFocusable = false
            isFocusableInTouchMode = false
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner))
            setContent {
                val dark by ThemeRepository.isDarkTheme.collectAsState()
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
                    MyApplicationTheme(darkTheme = dark, dynamicColor = true) {
                        SlidingPill(snapshot.kind, leaves.value) { tapped(snapshot.id) }
                    }
                }
            }
        }
        root.addView(
            compose,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        @Suppress("DEPRECATION")
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = if (boxTopPx != null) aboveBox(boxTopPx) else aboveField()
            windowAnimations = 0
            standStill()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val now = Shown(root, compose, owner, params, snapshot.kind, leaves)
        try {
            wm.addView(root, params)
        } catch (t: Throwable) {
            Log.w(TAG, "The pill could not be shown: ${t.javaClass.simpleName}")
            takeDown(now)
            return
        }
        shown = now
        activeSnapshotId = snapshot.id
        stay()
    }

    /** Starts the time again: there is more to bring back. */
    fun stay() {
        val now = shown ?: return
        timeout?.let { mainHandler.removeCallbacks(it) }
        val end = Runnable { dismissInternal(animate = true, notifyDismissed = true) }
        timeout = end
        mainHandler.postDelayed(
            end,
            if (now.kind == TelescopeReplaceUndoManager.UndoKind.PICKS) PICKS_MS else AUTO_DISMISS_MS
        )
    }

    /** The one box moves: the pill stays just above it. */
    fun moveWithBox(boxTopPx: Int) {
        val now = shown ?: return
        val y = aboveBox(boxTopPx)
        if (now.params.y == y) return
        now.params.y = y
        if (now.root.isAttachedToWindow) {
            try {
                windowManager?.updateViewLayout(now.root, now.params)
            } catch (_: Throwable) {
            }
        }
    }

    fun dismiss(animate: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dismiss(animate) }
            return
        }
        dismissInternal(animate = animate, notifyDismissed = false)
    }

    private fun tapped(id: String) {
        if (activeSnapshotId != id) return
        // In the list there may be more steps back, so there the pill waits for the next tap.
        if (shown?.kind != TelescopeReplaceUndoManager.UndoKind.PICKS) {
            dismissInternal(animate = true, notifyDismissed = false)
        }
        onUndoClicked(id)
    }

    private fun aboveField(): Int {
        val density = context.resources.displayMetrics.density
        val free = FreeScreen(context).space(picked = null)
        return (free.bottom - ((HEIGHT_DP + ABOVE_FIELD_DP) * density).toInt()).coerceAtLeast(free.top)
    }

    private fun aboveBox(boxTopPx: Int): Int {
        val density = context.resources.displayMetrics.density
        val top = FreeScreen(context).space(picked = null).top
        return (boxTopPx - (OneBoxRules.PILL_ABOVE_BOX_DP * density).toInt()).coerceAtLeast(top)
    }

    private fun dismissInternal(animate: Boolean, notifyDismissed: Boolean) {
        timeout?.let { mainHandler.removeCallbacks(it) }
        timeout = null
        val id = activeSnapshotId
        activeSnapshotId = null
        val old = shown ?: return
        shown = null
        if (notifyDismissed && id != null) onDismissedWithoutUndo(id)
        if (!animate || !old.root.isAttachedToWindow) {
            takeDown(old)
            return
        }
        // It slides out to the left again. It can not be tapped any more.
        old.leaves.value = true
        old.params.flags = old.params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager?.updateViewLayout(old.root, old.params) }
        mainHandler.postDelayed({ takeDown(old) }, LEAVE_MS + 40L)
    }

    private fun takeDown(old: Shown) {
        try {
            old.compose.disposeComposition()
        } catch (_: Throwable) {
        }
        try {
            windowManager?.removeViewImmediate(old.root)
        } catch (_: Throwable) {
            try {
                windowManager?.removeView(old.root)
            } catch (_: Throwable) {
            }
        }
        try {
            old.owner.onPause()
            old.owner.onStop()
            old.owner.onDestroy()
        } catch (_: Throwable) {
        }
    }

    private fun plainFontContext(base: Context): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return base
        return try {
            val config = Configuration(base.resources.configuration)
            config.fontWeightAdjustment = 0
            base.createConfigurationContext(config)
        } catch (_: Throwable) {
            base
        }
    }

    @Composable
    private fun SlidingPill(kind: TelescopeReplaceUndoManager.UndoKind, leaves: Boolean, onTap: () -> Unit) {
        val come = remember { Animatable(0f) }
        LaunchedEffect(leaves) {
            come.animateTo(if (leaves) 0f else 1f, RapchaMotion.smooth(if (leaves) LEAVE_MS.toInt() else 350))
        }
        UndoPill(
            kind = kind,
            onTap = onTap,
            modifier = Modifier
                .padding(start = LEFT_DP.dp)
                .graphicsLayer {
                    alpha = come.value
                    translationX = (come.value - 1f) * 24.dp.toPx()
                }
        )
    }
}

/** Undo, Redo or Restore: an icon in its square and one word. */
@Composable
internal fun UndoPill(
    kind: TelescopeReplaceUndoManager.UndoKind,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = rememberOneBoxColors()
    val tap = rememberShortTap()
    val scale by animateFloatAsState(if (tap.down) 0.95f else 1f, RapchaMotion.bounce(350), label = "undo_scale")
    val corner by animateDpAsState(if (tap.down) 14.dp else 24.dp, RapchaMotion.bounce(350), label = "undo_corner")
    val shape = RoundedCornerShape(corner)
    val (word, icon) = lookOf(kind)
    Row(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = 48.dp)
            .background(c.box, shape)
            .border(1.dp, c.edge, shape)
            .shortTap(tap, after = 0L, label = word, onClick = onTap)
            .padding(start = 6.dp, end = 20.dp)
            .testTag("undo_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        CookieIcon(icon = icon, size = 36.dp, iconSize = 20.dp, container = c.tray, content = c.onTray, tilt = tap.down)
        Text(word, style = RapchaType.Button, color = c.text, maxLines = 1, softWrap = false)
    }
}

private fun lookOf(kind: TelescopeReplaceUndoManager.UndoKind): Pair<String, ImageVector> = when (kind) {
    TelescopeReplaceUndoManager.UndoKind.FIELD_REPLACE,
    TelescopeReplaceUndoManager.UndoKind.PICKS -> "Undo" to Icons.AutoMirrored.Rounded.Undo
    TelescopeReplaceUndoManager.UndoKind.REDO -> "Redo" to Icons.AutoMirrored.Rounded.Redo
    TelescopeReplaceUndoManager.UndoKind.RESTORE_CARD -> "Restore" to Icons.Rounded.History
}
