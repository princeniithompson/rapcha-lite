package com.princeniithompson.rapcha.ui.components.overlay

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The light in the three talking boxes (Mini, Words and Pixel Glow).
 *
 * It works like the light in Google's keyboard: soft and smooth, it hugs the bottom edge of the box
 * and rises where the voice is loud. No little squares and no rainbow. One colour family, taken from
 * the wallpaper. Without internet it turns orange.
 *
 * Do not change the numbers here. They are the approved look.
 */

/** Five colours, from the box behind (c0) to the brightest light (c4). */
internal data class LightColors(val c0: Int, val c1: Int, val c2: Int, val c3: Int, val c4: Int)

/** One picture of the light. Sizes are in dp, so it looks the same on every phone. */
internal class LightFrame {
    /** How high the light rises, at [VoiceLightMath.PLACES] places from left to right. */
    val rise = FloatArray(VoiceLightMath.PLACES) { 6f }

    /** How much of the light is there (0 = nothing), at the same places. */
    val cover = FloatArray(VoiceLightMath.PLACES) { 1f }

    /** How loud the voice is, 0..1. */
    var level = 0f

    /** A bright spot that travels from left to right. 0 = no spot. */
    var spot = 0f
    var spotX = 0.5f
    var spotWidth = 1f
    var spotRise = 14f

    /** 0 = the normal colours, 1 = orange. */
    var orange = 0f
}

/** The shape of the light. Pure numbers, so a test can check them. */
internal object VoiceLightMath {
    const val PLACES = 48

    fun step(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Above this there is no light at all. So the phone only has to work for the lower part of a high box. */
    fun highestLight(radius: Float, frame: LightFrame): Float {
        val spot = if (frame.spot > 0.001f) frame.spotRise else 0f
        return max(1.7f * radius, 3.2f * max(frame.rise.max(), spot))
    }

    /** The value between the two nearest of the [PLACES] places. */
    fun at(values: FloatArray, u: Float): Float {
        val pos = u.coerceIn(0f, 1f) * (PLACES - 1)
        val i = min(pos.toInt(), PLACES - 2)
        return values[i] + (values[i + 1] - values[i]) * (pos - i)
    }

    /** How far this point is from the bottom edge and from the round corners. [up] = height above the bottom. */
    fun depth(x: Float, up: Float, width: Float, radius: Float): Float {
        val side = min(x, width - x)
        return when {
            side < radius && up < radius -> max(0f, radius - hypot(radius - side, radius - up))
            up >= radius -> max(0f, min(up, side))
            else -> max(0f, up)
        }
    }

    /** The light also goes up along the left and right side and fades out there. */
    fun sideFade(x: Float, up: Float, width: Float, radius: Float): Float {
        val side = min(x, width - x)
        val atEdge = (1.25f - up / (radius * 1.35f)).coerceIn(0f, 1f)
        val inside = ((side - radius) / radius).coerceIn(0f, 1f)
        return atEdge + (1f - atEdge) * inside
    }

    /** How much of the travelling spot is at [u] (0 = left, 1 = right). */
    fun spotAt(u: Float, frame: LightFrame): Float {
        if (frame.spotWidth > 0.999f) return 1f
        val reach = max(0.125f, frame.spotWidth * 0.5f)
        val soft = max(0.14f, reach * 0.78f)
        return 1f - step(reach - soft, reach + soft * 0.45f, abs(u - frame.spotX))
    }

    /** Brightness 0..1 of one point of a box. */
    fun brightness(x: Float, up: Float, width: Float, radius: Float, frame: LightFrame): Float {
        val u = x / width
        return mix(
            edgePower = depth(x, up, width, radius).pow(EDGE_POWER),
            fade = sideFade(x, up, width, radius),
            up = up,
            rise = at(frame.rise, u),
            cover = at(frame.cover, u),
            spot = if (frame.spot > 0.001f) spotAt(u, frame) * frame.spot else 0f,
            frame = frame
        )
    }

    const val EDGE_POWER = 1.2f

    fun mix(
        edgePower: Float,
        fade: Float,
        up: Float,
        rise: Float,
        cover: Float,
        spot: Float,
        frame: LightFrame
    ): Float {
        val a = frame.level
        val edge = exp(-edgePower / (5.2f + 3f * a).pow(EDGE_POWER)) * fade
        val hill = up / max(rise, 1f)
        val own = ((edge * (0.74f + 0.3f * a) + 0.46f * sqrt(a) * exp(-hill * hill)) * cover).coerceIn(0f, 1f)
        if (spot <= 0f) return own
        val spotHill = up / max(frame.spotRise, 1f)
        val moving = ((edge * 0.92f + 0.34f * exp(-spotHill * spotHill)) * spot).coerceIn(0f, 1f)
        return 1f - (1f - own) * (1f - moving)
    }

    private val STOPS = floatArrayOf(0f, 0.13f, 0.42f, 0.8f, 1f)

    /** The colour for one brightness. */
    fun color(t: Float, c: LightColors): Int {
        val v = t.coerceIn(0f, 1f)
        return when {
            v < STOPS[1] -> blend(c.c0, c.c1, v / STOPS[1])
            v < STOPS[2] -> blend(c.c1, c.c2, (v - STOPS[1]) / (STOPS[2] - STOPS[1]))
            v < STOPS[3] -> blend(c.c2, c.c3, (v - STOPS[2]) / (STOPS[3] - STOPS[2]))
            else -> blend(c.c3, c.c4, (v - STOPS[3]) / (STOPS[4] - STOPS[3]))
        }
    }

    /** [a] and [b] mixed. The result is always solid. */
    fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun part(shift: Int): Int {
            val x = (a ushr shift) and 0xFF
            val y = (b ushr shift) and 0xFF
            return (x + (y - x) * k + 0.5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (part(16) shl 16) or (part(8) shl 8) or part(0)
    }

    fun blend(a: LightColors, b: LightColors, t: Float): LightColors = when {
        t <= 0.002f -> a
        t >= 0.998f -> b
        else -> LightColors(
            blend(a.c0, b.c0, t),
            blend(a.c1, b.c1, t),
            blend(a.c2, b.c2, t),
            blend(a.c3, b.c3, t),
            blend(a.c4, b.c4, t)
        )
    }
}

/**
 * Moves the light of the Mini and the Words box: it follows the voice, grows from the middle when the
 * box opens, and runs from left to right while the words are written.
 */
internal class LightMotion {
    val frame = LightFrame()
    var heightDp = 48f
    private var time = 0f
    private var open = 0f
    private var run = -1f

    fun step(seconds: Float, voice: Float, writing: Boolean, offline: Boolean) {
        val dt = seconds.coerceIn(0f, 0.06f)
        time += dt
        val want = if (writing) 0.45f else loudness(voice)
        frame.level += (want - frame.level) * min(1f, dt * if (want > frame.level) 11f else 4f)
        open = min(1f, open + dt / OPEN_SECONDS)
        run = if (!writing) -1f else if (run < 0f) 0f else (run + dt * 1.05f) % 1.3f
        frame.orange += ((if (offline) 1f else 0f) - frame.orange) * min(1f, dt * 6f)
        fill()
    }

    /** A calm picture that does not move, for the cards on Home. */
    fun still(offline: Boolean) {
        time = 2.2f
        open = 1f
        run = -1f
        frame.level = 0.6f
        frame.orange = if (offline) 1f else 0f
        fill()
    }

    private fun fill() {
        val a = frame.level
        val top = min(heightDp * 0.62f, 38f)
        for (i in 0 until VoiceLightMath.PLACES) {
            val u = i / (VoiceLightMath.PLACES - 1f)
            var hills = 0f
            for (q in 0..2) {
                val middle = 0.5f + 0.4f * sin(time * (0.55f + 0.2f * q) + q * 2.1f)
                val wide = 0.13f + 0.05f * q
                val x = u - middle
                hills += (0.65f + 0.35f * sin(time * (1.3f + 0.4f * q) + q)) * exp(-x * x / (2f * wide * wide))
            }
            frame.rise[i] = 6f + top * a * min(1.15f, hills)
            val grown = ((open * 1.3f - abs(u - 0.5f) * 2f) / 0.3f).coerceIn(0f, 1f)
            val running = if (run < 0f) 1f else 0.16f + 1.05f * exp(-((u - run) / 0.17f).pow(2))
            frame.cover[i] = grown * running
        }
    }

    companion object {
        const val OPEN_SECONDS = 0.9f

        /** The meter of the microphone as 0..1 for the light. A quiet room stays calm. */
        fun loudness(voice: Float): Float = ((voice - 0.06f) / 0.72f).coerceIn(0f, 1f)
    }
}
