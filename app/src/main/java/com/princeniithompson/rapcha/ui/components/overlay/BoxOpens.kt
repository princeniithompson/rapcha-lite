package com.princeniithompson.rapcha.ui.components.overlay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.min

/**
 * How a talking box comes out of the ring. The window of the box stands in its place from the first
 * moment and never slides. Only what you see inside it grows.
 */
internal const val BOX_OPENS_MS = 210L

/** A part of a pill that starts as a round spot where the ring was and grows to the whole pill. */
internal class GrowingPill(private val grown: Float, private val fromRight: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val wide = widthFor(size.width, size.height, grown)
        val left = if (fromRight) size.width - wide else 0f
        return Outline.Rounded(
            RoundRect(left, 0f, left + wide, size.height, CornerRadius(size.height / 2f, size.height / 2f))
        )
    }

    companion object {
        fun widthFor(width: Float, height: Float, grown: Float): Float {
            val spot = min(width, height)
            return spot + (width - spot) * grown.coerceIn(0f, 1f)
        }
    }
}

/** For the Mini and the Words box: a short, soft step out of the ring. The size stays the same. */
@Composable
internal fun Modifier.comesFromRing(fromRight: Boolean): Modifier {
    val here = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        animateWallClockProgress(durationMs = BOX_OPENS_MS, easing = BoxEase) { here.floatValue = it }
    }
    return graphicsLayer {
        val t = here.floatValue
        alpha = min(1f, t * 1.6f)
        val scale = 0.9f + 0.1f * t
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin(if (fromRight) 0.94f else 0.06f, 0.2f)
    }
}

internal val BoxEase = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0f, 0f, 1f)
