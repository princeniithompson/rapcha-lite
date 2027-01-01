package com.princeniithompson.rapcha.ui.motion

import android.animation.TimeInterpolator
import android.view.Choreographer
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer

/**
 * Rapcha's animations are standalone: they always run, on every phone.
 *
 * Samsung ("Reduce animations"), Xiaomi, Pixel ("Remove animations"), battery savers and the developer
 * options can turn animations off for the whole phone. Without this file every screen and every
 * floating box would then jump, and the light would stand still.
 *
 * One rule for all new code: never ask the phone if animations are allowed, and never use
 * ValueAnimator, ObjectAnimator or View.animate(). They stop when the phone says so.
 * - Compose: use the normal animations. [start] gives every window full speed.
 * - Plain Android windows and views: use [SteadyMove].
 */
object AlwaysMoves {
    private object FullSpeed : MotionDurationScale {
        override val scaleFactor: Float = 1f
    }

    /**
     * Call it once when the app starts, before the first screen or box. It changes only the speed
     * factor. Everything else about a window (stops when hidden, cleans up when closed) stays as it is.
     */
    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    fun start() {
        WindowRecomposerPolicy.setFactory { root -> root.createLifecycleAwareWindowRecomposer(FullSpeed) }
    }
}

/**
 * One movement from 0 to 1 that always takes its full time. It gets its pictures straight from the
 * screen ([Choreographer]), so it is as smooth as the phone can be. Main thread only.
 *
 * [cancel] stops it where it is and does not call [onEnd].
 */
class SteadyMove(
    private val ms: Long,
    private val shape: TimeInterpolator? = null,
    private val onEnd: () -> Unit = {},
    private val step: (Float) -> Unit
) : Choreographer.FrameCallback {

    var isRunning = false
        private set
    private var startNanos = 0L

    fun start(): SteadyMove {
        if (isRunning) return this
        isRunning = true
        startNanos = 0L
        Choreographer.getInstance().postFrameCallback(this)
        return this
    }

    fun cancel() {
        if (!isRunning) return
        isRunning = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!isRunning) return
        if (startNanos == 0L) startNanos = frameTimeNanos
        val t = progress(frameTimeNanos - startNanos, ms)
        step(shape?.getInterpolation(t) ?: t)
        // The step itself may have stopped it.
        if (!isRunning) return
        if (t >= 1f) {
            isRunning = false
            onEnd()
        } else {
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    companion object {
        /** How far a move of [ms] milliseconds is after [nanos]. */
        fun progress(nanos: Long, ms: Long): Float =
            if (ms <= 0L) 1f else (nanos / 1_000_000f / ms).coerceIn(0f, 1f)
    }
}
