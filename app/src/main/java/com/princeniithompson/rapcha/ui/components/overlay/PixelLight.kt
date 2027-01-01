package com.princeniithompson.rapcha.ui.components.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The light of Pixel Glow.
 *
 * It opens like two wings from the middle in Google's colours, then it takes the colour of the
 * wallpaper and follows the voice. At the end it gathers in the middle and runs out to the right.
 *
 * On top of the light stands a neat net of little diamonds. The net never moves. Only the diamonds grow
 * and shrink: silence = none, a soft voice = small ones, a loud voice = big ones.
 *
 * The owner chose this look from six. Do not change the numbers.
 */

/** The colours of the light. [box] is the box behind it. */
internal data class PixelLightColors(
    val box: Int,
    /** The wide, soft part. */
    val body: Int,
    /** The bright line along the bottom. */
    val edge: Int,
    /** The diamonds, high up and right at the bottom. */
    val small: Int,
    val bright: Int,
    /** How much white is in the bright line while the light has Google's colours. */
    val white: Float
)

/** One picture of the light. Everything is a part of the box: 0..1 from left to right, 0..1 from the bottom up. */
internal class PixelLightFrame {
    /** How high the light stands, at [PixelLightMath.POINTS] places from left to right. */
    val high = FloatArray(PixelLightMath.POINTS) { 0.6f }

    /** 0 = the colour of the wallpaper, 1 = Google's colours. */
    var google = 0f

    /** Where the wings are: their middle, and how wide they are open. */
    var middle = 0.5f
    var open = 1f
    var wingHeight = 0.5f

    /** 1 = the colours are pressed together between the wings. 0 = every colour stays in its place. */
    var pressed = 0f

    /** Moves the colours to the right, 0..1. */
    var shift = 0f

    /** How much of the light of the voice is there. */
    var own = 1f

    /** The bright line along the bottom. */
    var edge = 1f

    /** The diamonds: how clear they are and how big, 0..1. */
    var clear = 0f
    var size = 1f

    /** 0 = normal, 1 = orange (no internet). */
    var orange = 0f
}

/** The same numbers for the graphics chip, for old phones and for the tests. */
internal object PixelLightMath {
    const val POINTS = 16

    /** From one diamond to the next, in dp. */
    const val NET_DP = 5.4f

    const val QUIET_HEIGHT = 0.62f
    const val LOUD_HEIGHT = 1.34f

    fun step(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** A soft line through the [POINTS] places. */
    fun at(values: FloatArray, u: Float): Float {
        val pos = 1f + u.coerceIn(0f, 1f) * (POINTS - 3)
        var sum = 0f
        for (i in 0 until POINTS) {
            val a = abs(pos - i)
            val far = max(2f - a, 0f)
            val near = max(1f - a, 0f)
            sum += values[i] * (far * far * far - 4f * near * near * near) / 6f
        }
        return sum
    }

    /** How much of the wings is at [u]. */
    fun wings(u: Float, f: PixelLightFrame): Float {
        if (f.open > 0.998f) return 1f
        val half = max(0.125f, f.open * 0.5f)
        val soft = max(0.14f, half * 0.78f)
        return 1f - step(half - soft, half + soft * 0.45f, abs(u - f.middle))
    }

    /** How high the light stands at [u]. */
    fun height(u: Float, wings: Float, f: PixelLightFrame): Float {
        val voice = at(f.high, u)
        if (f.google <= 0.001f) return voice
        val flying = 0.28f + 0.72f * wings
        val wide = 0.86f + 0.14f * sin(u * PI)
        val wing = f.wingHeight * 1.5f * (flying + (wide - flying) * step(0.85f, 1f, f.open))
        return voice + (wing - voice) * f.google
    }

    fun cover(wings: Float, f: PixelLightFrame): Float =
        ((1f - f.google) * min(1f, f.own * 2f) + f.google * wings).coerceIn(0f, 1f)

    fun body(height: Float, v: Float): Float = 1f - step(min(0.12f, height * 0.3f), max(height, 0.03f), v)

    fun line(v: Float): Float = 1f - step(0.02f, 0.17f, v)

    /** Which of Google's colours is at [u]: 0 blue, 0.33 red, 0.5 yellow, 0.7 green, 1 blue. */
    fun colourPlace(u: Float, f: PixelLightFrame): Float {
        val half = max(0.18f, f.open * 0.5f)
        val between = ((u - f.middle) / (2f * half) + 0.5f).coerceIn(0f, 1f)
        val moved = u + (between - u) * f.pressed - f.shift
        return moved - kotlin.math.floor(moved)
    }

    fun google(t: Float): Int {
        var c = blend(BLUE, RED, step(0.19f, 0.33f, t))
        c = blend(c, YELLOW, step(0.35f, 0.47f, t))
        c = blend(c, GREEN, step(0.54f, 0.68f, t))
        return blend(c, BLUE, step(0.75f, 0.88f, t))
    }

    /** The light without the diamonds. */
    fun colour(u: Float, v: Float, f: PixelLightFrame, c: PixelLightColors): Int {
        val wings = wings(u, f)
        val cover = cover(wings, f)
        val google = if (f.google > 0.001f) google(colourPlace(u, f)) else c.body
        val body = blend(c.body, google, f.google)
        val edge = blend(c.edge, blend(google, WHITE, c.white), f.google)
        val base = blend(c.box, body, body(height(u, wings, f), v) * cover)
        return blend(base, edge, line(v) * cover * f.edge)
    }

    /** The side of one diamond as a part of the net, 0 = nothing, 1 = it touches the next one. */
    fun diamond(height: Float, cover: Float, v: Float, size: Float): Float {
        val light = max(1f - v / max(height, 0.03f), 0f).pow(1.3f) * cover
        return ((light - 0.03f) / 0.8f).coerceIn(0f, 1f) * size
    }

    /** How clear a diamond is at [v]. */
    fun clearAt(height: Float, cover: Float, v: Float): Float {
        val b = body(height * 1.18f + 0.12f, v)
        return ((b * b * 0.9f + 0.1f * (1f - 0.7f * v)) * (0.55f * cover * cover * (1f - cover) + cover)).coerceIn(0f, 1f)
    }

    /** Somebody talks: the diamonds come. Silence: they go. */
    fun clearFor(voice: Float): Float = 0.95f * step(0.05f, 0.24f, voice)

    /** A soft voice makes small diamonds, a loud voice makes big ones. */
    fun sizeFor(strength: Float): Float = SMALLEST + (1f - SMALLEST) * step(0f, 1f, strength)

    /** How strong the voice is, 0..1, compared with the noise of the room. Both in decibel. */
    fun strength(levelDb: Float, roomDb: Float): Float = ((levelDb - roomDb - 8f) / 19f).coerceIn(0f, 1f)

    /** [a] and [b] mixed. The result is always solid. */
    fun blend(a: Int, b: Int, t: Float): Int = VoiceLightMath.blend(a, b, t)

    fun colours(normal: PixelLightColors, orange: PixelLightColors, t: Float): PixelLightColors = when {
        t <= 0.002f -> normal
        t >= 0.998f -> orange
        else -> PixelLightColors(
            blend(normal.box, orange.box, t),
            blend(normal.body, orange.body, t),
            blend(normal.edge, orange.edge, t),
            blend(normal.small, orange.small, t),
            blend(normal.bright, orange.bright, t),
            normal.white
        )
    }

    private const val PI = 3.1415927f
    const val SMALLEST = 0.4f
    const val WHITE = 0xFFFFFAE6.toInt()
    const val BLUE = 0xFF2678EB.toInt()
    const val RED = 0xFFE3362B.toInt()
    const val YELLOW = 0xFFF2C203.toInt()
    const val GREEN = 0xFF0DA34F.toInt()
}

/** Follows the voice from picture to picture. */
internal class PixelLightMotion {
    val frame = PixelLightFrame()
    private var voice = 0f
    private var strong = 0f
    private var time = 0f

    /** The height of the voice at one place, 0..1. [u] goes from 0 on the left to 1 on the right. */
    fun interface Hills {
        fun at(u: Float): Float
    }

    /**
     * Some time went by.
     * @param loud how much the light moves with the voice right now, 0..1
     * @param strength how strong the voice really is, see [PixelLightMath.strength]
     */
    fun step(seconds: Float, loud: Float, strength: Float, offline: Boolean) {
        val dt = seconds.coerceIn(0f, 0.06f)
        time = (time + dt) % 1000f
        // Up fast, down slowly. So the diamonds breathe and never flicker.
        voice += (loud.coerceIn(0f, 1f) - voice) * min(1f, dt * if (loud > voice) 13f else 4.5f)
        strong += (strength.coerceIn(0f, 1f) - strong) * min(1f, dt * if (strength > strong) 11f else 2.6f)
        frame.orange += ((if (offline) 1f else 0f) - frame.orange) * min(1f, dt * 6f)
    }

    /** A picture that stands still, for the card on Home. */
    fun still(offline: Boolean) {
        time = 2.2f
        voice = 0.62f
        strong = 0.7f
        frame.orange = if (offline) 1f else 0f
        look({ u -> 0.34f + 0.30f * sin(u * 9.5f + 0.6f) + 0.12f * sin(u * 17f) }, RainbowEnvelopeState())
    }

    /** Makes the picture for right now. [wings] is where the opening or the finishing step is. */
    fun look(hills: Hills, wings: RainbowEnvelopeState) {
        val f = frame
        val m = PixelLightMath
        for (i in 0 until m.POINTS) {
            val u = ((i - 1f) / (m.POINTS - 3f)).coerceIn(0f, 1f)
            val breath = 0.035f * sin(u * 7f + time * 1.1f) + 0.025f * sin(u * 13f - time * 0.8f)
            f.high[i] = m.QUIET_HEIGHT + breath + (m.LOUD_HEIGHT - m.QUIET_HEIGHT) * hills.at(u).coerceIn(0f, 1f)
        }
        f.google = wings.rainbowAlpha.coerceIn(0f, 1f)
        f.middle = wings.rainbowCenterX
        f.open = wings.rainbowWidth
        f.wingHeight = wings.rainbowHeight
        f.pressed = wings.coloursFollow
        f.shift = wings.rainbowColorPhase
        f.own = (1f - wings.accentSuppress).coerceIn(0f, 1f)
        f.edge = 1f + (0.25f + 0.1f * f.pressed - 1f) * f.google
        // While the wings fly all diamonds are there. After that the voice decides.
        f.clear = max(m.clearFor(voice), 0.95f * f.google)
        f.size = max(m.sizeFor(strong), f.google)
    }
}

/**
 * Draws the light. On Android 13 and newer the graphics chip does all the work in one step. On older
 * phones a small soft picture is made bigger, and the diamonds are drawn as points, which every phone
 * can do fast. Nothing new is created from picture to picture.
 */
internal class PixelLightRenderer {
    private var chip: Any? = null
    private var chipFailed = false
    private var old: OldPhoneLight? = null

    fun draw(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        density: Float,
        frame: PixelLightFrame,
        normal: PixelLightColors,
        orange: PixelLightColors
    ) {
        if (widthPx < 2f || heightPx < 2f) return
        val colours = PixelLightMath.colours(normal, orange, frame.orange)
        if (!chipFailed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
            try {
                val light = chip as? ChipPixelLight ?: ChipPixelLight().also { chip = it }
                light.draw(canvas, widthPx, heightPx, density, frame, colours)
                return
            } catch (t: Throwable) {
                chipFailed = true
                chip = null
                Log.w("PixelLight", "The fast light does not work here, using points", t)
            }
        }
        val light = old ?: OldPhoneLight().also { old = it }
        light.draw(canvas, widthPx, heightPx, density, frame, colours)
    }
}

/** The same numbers as [PixelLightMath], written for the graphics chip. */
internal const val PIXEL_LIGHT_AGSL = """
uniform float2 uSize;
uniform float uScale;
uniform float uNet;
uniform float uHigh[16];
uniform float4 uWings;
uniform float4 uLook;
uniform float4 uDots;
layout(color) uniform half4 uBox;
layout(color) uniform half4 uBody;
layout(color) uniform half4 uEdge;
layout(color) uniform half4 uSmall;
layout(color) uniform half4 uBright;

float3 google(float t) {
    float3 blue = float3(0.149, 0.471, 0.922);
    float3 c = mix(blue, float3(0.890, 0.212, 0.169), smoothstep(0.19, 0.33, t));
    c = mix(c, float3(0.949, 0.761, 0.012), smoothstep(0.35, 0.47, t));
    c = mix(c, float3(0.051, 0.639, 0.310), smoothstep(0.54, 0.68, t));
    return mix(c, blue, smoothstep(0.75, 0.88, t));
}

float body(float high, float v) {
    return 1.0 - smoothstep(min(0.12, high * 0.3), max(high, 0.03), v);
}

half4 main(float2 px) {
    float2 p = float2(px.x * uScale, max(uSize.y - px.y * uScale, 0.0));
    float u = clamp(p.x / uSize.x, 0.0, 1.0);
    float v = p.y / uSize.y;
    float goo = uWings.x;

    float pos = 1.0 + u * 13.0;
    float high = 0.0;
    for (int i = 0; i < 16; i++) {
        float a = abs(pos - float(i));
        float far = max(2.0 - a, 0.0);
        float near = max(1.0 - a, 0.0);
        high += uHigh[i] * (far * far * far - 4.0 * near * near * near);
    }
    high /= 6.0;

    float there = 1.0;
    if (uWings.z < 0.998) {
        float halfWide = max(0.125, uWings.z * 0.5);
        float soft = max(0.14, halfWide * 0.78);
        there = 1.0 - smoothstep(halfWide - soft, halfWide + soft * 0.45, abs(u - uWings.y));
    }
    float flying = 0.28 + 0.72 * there;
    float wide = 0.86 + 0.14 * sin(u * 3.1415927);
    float wing = uWings.w * 1.5 * mix(flying, wide, smoothstep(0.85, 1.0, uWings.z));
    high = mix(high, wing, goo);
    float cover = clamp((1.0 - goo) * min(1.0, uLook.z * 2.0) + goo * there, 0.0, 1.0);

    float3 body3 = float3(uBody.rgb);
    float3 edge3 = float3(uEdge.rgb);
    float3 colour = body3;
    if (goo > 0.001) {
        float between = clamp((u - uWings.y) / (2.0 * max(0.18, uWings.z * 0.5)) + 0.5, 0.0, 1.0);
        colour = google(fract(mix(u, between, uLook.x) - uLook.y));
        body3 = mix(body3, colour, goo);
        edge3 = mix(edge3, mix(colour, float3(1.0, 0.98, 0.902), uLook.w), goo);
    }
    float3 c = mix(float3(uBox.rgb), body3, body(high, v) * cover);
    c = mix(c, edge3, (1.0 - smoothstep(0.02, 0.17, v)) * cover * uDots.z);

    if (uDots.x > 0.003) {
        float2 turned = float2(p.x + p.y, p.y - p.x) * 0.70710678 / uNet;
        float2 cell = floor(turned) + 0.5;
        float cellUp = (cell.x + cell.y) * 0.70710678 * uNet / uSize.y;
        float light = pow(max(1.0 - max(cellUp, 0.0) / max(high, 0.03), 0.0), 1.3) * cover;
        float halfSide = 0.5 * clamp((light - 0.03) / 0.8, 0.0, 1.0) * uDots.y;
        float2 off = abs(turned - cell);
        float soft = 0.55 * uScale / uNet;
        float in1 = (1.0 - smoothstep(halfSide - soft, halfSide + soft, max(off.x, off.y))) * smoothstep(0.02, 0.08, halfSide);
        float b = body(high * 1.18 + 0.12, v);
        float clear = (b * b * 0.9 + 0.1 * (1.0 - 0.7 * v)) * (0.55 * cover * cover * (1.0 - cover) + cover);
        float3 dot3 = mix(float3(uSmall.rgb), float3(uBright.rgb), (1.0 - smoothstep(0.0, 0.3, v)) * cover);
        dot3 = mix(dot3, mix(colour, float3(1.0), 0.42), goo);
        c = mix(c, dot3, in1 * clamp(clear, 0.0, 1.0) * uDots.x);
    }
    float grain = fract(52.9829189 * fract(dot(px, float2(0.06711056, 0.00583715)))) - 0.5;
    c += grain * 1.6 / 255.0;
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ChipPixelLight {
    private val shader = RuntimeShader(PIXEL_LIGHT_AGSL)
    private val paint = Paint()

    fun draw(canvas: Canvas, widthPx: Float, heightPx: Float, density: Float, f: PixelLightFrame, c: PixelLightColors) {
        shader.setFloatUniform("uSize", widthPx / density, heightPx / density)
        shader.setFloatUniform("uScale", 1f / density)
        shader.setFloatUniform("uNet", PixelLightMath.NET_DP)
        shader.setFloatUniform("uHigh", f.high)
        shader.setFloatUniform("uWings", f.google, f.middle, f.open, f.wingHeight)
        shader.setFloatUniform("uLook", f.pressed, f.shift, f.own, c.white)
        shader.setFloatUniform("uDots", f.clear, f.size, f.edge, 0f)
        shader.setColorUniform("uBox", c.box)
        shader.setColorUniform("uBody", c.body)
        shader.setColorUniform("uEdge", c.edge)
        shader.setColorUniform("uSmall", c.small)
        shader.setColorUniform("uBright", c.bright)
        // Setting it again makes Android take the new numbers for this picture.
        paint.shader = null
        paint.shader = shader
        canvas.drawRect(0f, 0f, widthPx, heightPx, paint)
    }
}

/** Android 7 to 12. */
private class OldPhoneLight {
    private val soft = Bitmap.createBitmap(COLS, ROWS, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(COLS * ROWS)
    private val place = RectF()
    private val softPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
    }

    // The net. It is made once for every size of the box.
    private var key = 0L
    private var count = 0
    private var cellX = FloatArray(0)
    private var cellY = FloatArray(0)
    private var cellU = FloatArray(0)
    private var cellV = FloatArray(0)
    private var bucket = IntArray(0)
    private var points = FloatArray(0)
    private val starts = IntArray(SIZES * CLEARS + 1)
    private val next = IntArray(SIZES * CLEARS)

    fun draw(canvas: Canvas, w: Float, h: Float, density: Float, f: PixelLightFrame, c: PixelLightColors) {
        for (col in 0 until COLS) {
            val u = (col + 0.5f) / COLS
            for (row in 0 until ROWS) {
                pixels[row * COLS + col] = PixelLightMath.colour(u, 1f - (row + 0.5f) / ROWS, f, c)
            }
        }
        soft.setPixels(pixels, 0, COLS, 0, 0, COLS, ROWS)
        place.set(0f, 0f, w, h)
        canvas.drawBitmap(soft, null, place, softPaint)
        if (f.clear > 0.003f) drawNet(canvas, w, h, density, f, c)
    }

    private fun drawNet(canvas: Canvas, w: Float, h: Float, density: Float, f: PixelLightFrame, c: PixelLightColors) {
        val net = PixelLightMath.NET_DP * density
        makeNet(w, h, net)
        val m = PixelLightMath
        starts.fill(0)
        for (i in 0 until count) {
            val wings = m.wings(cellU[i], f)
            val cover = m.cover(wings, f)
            val high = m.height(cellU[i], wings, f)
            val side = m.diamond(high, cover, cellV[i], f.size)
            val clear = m.clearAt(high, cover, cellV[i])
            bucket[i] = if (side < 0.05f || clear < 0.04f) {
                -1
            } else {
                val s = ceil(side * SIZES).toInt().coerceIn(1, SIZES) - 1
                val k = ceil(clear * CLEARS).toInt().coerceIn(1, CLEARS) - 1
                (s * CLEARS + k).also { starts[it + 1]++ }
            }
        }
        for (b in 0 until SIZES * CLEARS) {
            starts[b + 1] += starts[b]
            next[b] = starts[b]
        }
        for (i in 0 until count) {
            val b = bucket[i]
            if (b < 0) continue
            val at = next[b]++ * 2
            points[at] = cellX[i]
            points[at + 1] = cellY[i]
        }
        canvas.save()
        canvas.rotate(-45f)
        for (b in 0 until SIZES * CLEARS) {
            val from = starts[b] * 2
            val many = starts[b + 1] * 2 - from
            if (many == 0) continue
            val clear = (b % CLEARS + 0.5f) / CLEARS
            pointPaint.strokeWidth = net * (b / CLEARS + 0.5f) / SIZES
            val own = (1f - f.google) * clear * f.clear
            if (own > 0.01f) {
                pointPaint.color = alpha(m.blend(c.small, c.bright, (clear - 0.45f) * 1.8f), own)
                canvas.drawPoints(points, from, many, pointPaint)
            }
            val white = f.google * clear * f.clear * 0.42f
            if (white > 0.01f) {
                pointPaint.color = alpha(-1, white)
                canvas.drawPoints(points, from, many, pointPaint)
            }
        }
        canvas.restore()
    }

    /** The middle of every diamond, turned by 45 degrees, the same places as on the graphics chip. */
    private fun makeNet(w: Float, h: Float, net: Float) {
        val want = (w.toLong() shl 32) or (h.toLong() shl 12) or (net * 16f).toLong()
        if (key == want) return
        key = want
        val root = sqrt(0.5f)
        val most = ((w / net + 3f) * (h / net + 3f)).toInt() + 64
        cellX = FloatArray(most)
        cellY = FloatArray(most)
        cellU = FloatArray(most)
        cellV = FloatArray(most)
        bucket = IntArray(most)
        points = FloatArray(most * 2)
        count = 0
        // a = (x + up) / net, b = (up - x) / net, both turned.
        val lastA = ((w + h) * root / net).toInt() + 1
        val firstB = -(w * root / net).toInt() - 2
        val lastB = (h * root / net).toInt() + 1
        for (a in 0..lastA) for (b in firstB..lastB) {
            val ca = (a + 0.5f) * net
            val cb = (b + 0.5f) * net
            val x = (ca - cb) * root
            val up = (ca + cb) * root
            if (x < -net || x > w + net || up < -net || up > h + net || count >= most) continue
            // Canvas: y goes down and the canvas is turned by -45 degrees.
            val y = h - up
            cellX[count] = (x - y) * root
            cellY[count] = (x + y) * root
            cellU[count] = (x / w).coerceIn(0f, 1f)
            cellV[count] = max(up / h, 0f)
            count++
        }
    }

    private fun alpha(colour: Int, a: Float): Int =
        ((a.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24) or (colour and 0xFFFFFF)

    private companion object {
        const val COLS = 72
        const val ROWS = 22
        const val SIZES = 7
        const val CLEARS = 5
    }
}
