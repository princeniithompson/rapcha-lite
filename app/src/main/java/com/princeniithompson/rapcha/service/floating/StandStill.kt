package com.princeniithompson.rapcha.service.floating

import android.os.Build
import android.view.WindowManager

/**
 * Android slides a floating window to its new place by itself when its size changes. The talking box
 * then came in from the side, cut off and see-through, and the ring flew across the whole screen.
 * With this the window stands in its place at once, and only Rapcha's own movements are seen.
 *
 * Use it for every window that is added with the WindowManager.
 */
internal fun WindowManager.LayoutParams.standStill(): WindowManager.LayoutParams {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        setCanPlayMoveAnimation(false)
    } else {
        // The same switch. Before Android 14 it has no name of its own.
        try {
            val flags = WindowManager.LayoutParams::class.java.getField("privateFlags")
            flags.setInt(this, flags.getInt(this) or NO_MOVE_ANIMATION)
        } catch (_: Throwable) {
            // Then the window slides like before. Nothing else changes.
        }
    }
    return this
}

private const val NO_MOVE_ANIMATION = 0x40
