package com.princeniithompson.rapcha.ui.components.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlin.math.pow

/**
 * Draws the light. On Android 13 and newer the phone's graphics chip does it. On older phones a small
 * picture is made and drawn bigger, with the same numbers, so it looks the same.
 */
internal class VoiceLightRenderer {
    private var chip: Any? = null
    private var chipFailed = false

    private var small: Bitmap? = null
    private var pixels = IntArray(0)
    private var edgePower = FloatArray(0)
    private var fade = FloatArray(0)
    private var smallKey = 0L
    private val place = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun draw(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        density: Float,
        radiusDp: Float,
        frame: LightFrame,
        normal: LightColors,
        orange: LightColors
    ) {
        if (widthPx < 2f || heightPx < 2f) return
        val colors = VoiceLightMath.blend(normal, orange, frame.orange)
        if (!chipFailed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
            try {
                val light = chip as? ChipLight ?: ChipLight().also { chip = it }
                light.draw(canvas, widthPx, heightPx, density, radiusDp, frame, colors)
                return
            } catch (t: Throwable) {
                chipFailed = true
                chip = null
                Log.w("VoiceLight", "The fast light does not work here, using the small picture", t)
            }
        }
        drawSmall(canvas, widthPx, heightPx, density, radiusDp, frame, colors)
    }

    private fun drawSmall(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        density: Float,
        radiusDp: Float,
        frame: LightFrame,
        colors: LightColors
    ) {
        val width = widthPx / density
        val height = heightPx / density
        val w = (width / CELL_DP).toInt().coerceIn(8, 320)
        val h = (height / CELL_DP).toInt().coerceIn(8, 80)
        val key = (w.toLong() shl 40) or (h.toLong() shl 20) or (radiusDp * 8f).toLong()
        if (small == null || smallKey != key) {
            smallKey = key
            small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            pixels = IntArray(w * h)
            edgePower = FloatArray(w * h)
            fade = FloatArray(w * h)
            for (row in 0 until h) for (col in 0 until w) {
                val x = (col + 0.5f) / w * width
                val up = height - (row + 0.5f) / h * height
                edgePower[row * w + col] =
                    VoiceLightMath.depth(x, up, width, radiusDp).pow(VoiceLightMath.EDGE_POWER)
                fade[row * w + col] = VoiceLightMath.sideFade(x, up, width, radiusDp)
            }
        }
        val picture = small ?: return
        for (col in 0 until w) {
            val u = (col + 0.5f) / w
            val rise = VoiceLightMath.at(frame.rise, u)
            val cover = VoiceLightMath.at(frame.cover, u)
            val spot = if (frame.spot > 0.001f) VoiceLightMath.spotAt(u, frame) * frame.spot else 0f
            for (row in 0 until h) {
                val i = row * w + col
                val t = VoiceLightMath.mix(
                    edgePower = edgePower[i],
                    fade = fade[i],
                    up = height - (row + 0.5f) / h * height,
                    rise = rise,
                    cover = cover,
                    spot = spot,
                    frame = frame
                )
                pixels[i] = VoiceLightMath.color(t, colors)
            }
        }
        picture.setPixels(pixels, 0, w, 0, 0, w, h)
        place.set(0f, 0f, widthPx, heightPx)
        canvas.drawBitmap(picture, null, place, paint)
    }

    private companion object {
        const val CELL_DP = 2f
    }
}

/** The same numbers as [VoiceLightMath], written for the graphics chip. */
internal const val VOICE_LIGHT_AGSL = """
uniform float2 uSize;
uniform float uScale;
uniform float uRadius;
uniform float uLevel;
uniform float uTop;
uniform float4 uSpot;
uniform float uRise[48];
uniform float uCover[48];
layout(color) uniform half4 uC0;
layout(color) uniform half4 uC1;
layout(color) uniform half4 uC2;
layout(color) uniform half4 uC3;
layout(color) uniform half4 uC4;

half4 main(float2 p) {
    float x = p.x * uScale;
    float up = max(uSize.y - p.y * uScale, 0.0);
    if (up > uTop) {
        return half4(half3(uC0.rgb), 1.0);
    }
    float u = clamp(x / uSize.x, 0.0, 1.0);
    float pos = u * 47.0;
    float rise = 0.0;
    float cover = 0.0;
    for (int i = 0; i < 48; i++) {
        float w = max(0.0, 1.0 - abs(pos - float(i)));
        rise += uRise[i] * w;
        cover += uCover[i] * w;
    }

    float side = min(x, uSize.x - x);
    float d = up;
    if (up >= uRadius) {
        d = min(up, side);
    } else if (side < uRadius) {
        d = uRadius - length(float2(uRadius - side, uRadius - up));
    }
    d = max(d, 0.0);
    float atEdge = clamp(1.25 - up / (uRadius * 1.35), 0.0, 1.0);
    float fade = mix(atEdge, 1.0, clamp((side - uRadius) / uRadius, 0.0, 1.0));

    float edge = exp(-pow(d / (5.2 + 3.0 * uLevel), 1.2)) * fade;
    float hill = up / max(rise, 1.0);
    float own = clamp((edge * (0.74 + 0.3 * uLevel) + 0.46 * sqrt(uLevel) * exp(-hill * hill)) * cover, 0.0, 1.0);

    float there = 1.0;
    if (uSpot.z <= 0.999) {
        float reach = max(0.125, uSpot.z * 0.5);
        float soft = max(0.14, reach * 0.78);
        there = 1.0 - smoothstep(reach - soft, reach + soft * 0.45, abs(u - uSpot.y));
    }
    float spotHill = up / max(uSpot.w, 1.0);
    float moving = clamp((edge * 0.92 + 0.34 * exp(-spotHill * spotHill)) * there * uSpot.x, 0.0, 1.0);
    float t = 1.0 - (1.0 - own) * (1.0 - moving);

    float3 c = mix(float3(uC0.rgb), float3(uC1.rgb), clamp(t / 0.13, 0.0, 1.0));
    c = mix(c, float3(uC2.rgb), clamp((t - 0.13) / 0.29, 0.0, 1.0));
    c = mix(c, float3(uC3.rgb), clamp((t - 0.42) / 0.38, 0.0, 1.0));
    c = mix(c, float3(uC4.rgb), clamp((t - 0.8) / 0.2, 0.0, 1.0));
    float grain = fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715)))) - 0.5;
    c += grain * 1.6 / 255.0;
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ChipLight {
    private val shader = RuntimeShader(VOICE_LIGHT_AGSL)
    private val paint = Paint()

    fun draw(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        density: Float,
        radiusDp: Float,
        frame: LightFrame,
        c: LightColors
    ) {
        shader.setFloatUniform("uSize", widthPx / density, heightPx / density)
        shader.setFloatUniform("uScale", 1f / density)
        shader.setFloatUniform("uRadius", radiusDp)
        shader.setFloatUniform("uLevel", frame.level.coerceIn(0f, 1f))
        shader.setFloatUniform("uTop", VoiceLightMath.highestLight(radiusDp, frame))
        shader.setFloatUniform("uSpot", frame.spot.coerceIn(0f, 1f), frame.spotX, frame.spotWidth, frame.spotRise)
        shader.setFloatUniform("uRise", frame.rise)
        shader.setFloatUniform("uCover", frame.cover)
        shader.setColorUniform("uC0", c.c0)
        shader.setColorUniform("uC1", c.c1)
        shader.setColorUniform("uC2", c.c2)
        shader.setColorUniform("uC3", c.c3)
        shader.setColorUniform("uC4", c.c4)
        // Setting it again makes Android take the new numbers for this picture.
        paint.shader = null
        paint.shader = shader
        canvas.drawRect(0f, 0f, widthPx, heightPx, paint)
    }
}

/**
 * The light of the Mini and the Words box. It fills its place, so give it the size of the box and cut
 * it to the shape of the box.
 *
 * @param voice how loud the microphone is right now, 0..1
 * @param writing the talk is finished and the words are being written
 * @param moving false = a picture that stands still (the cards on Home)
 */
@Composable
internal fun VoiceLight(
    voice: Float,
    radius: Dp,
    colors: TalkColors,
    modifier: Modifier = Modifier,
    writing: Boolean = false,
    offline: Boolean = false,
    moving: Boolean = true,
    lowPower: Boolean = false
) {
    val density = LocalDensity.current.density
    val light = remember { LightMotion() }
    val renderer = remember { VoiceLightRenderer() }
    var picture by remember { mutableIntStateOf(0) }
    val voiceNow by rememberUpdatedState(voice)
    val writingNow by rememberUpdatedState(writing)
    val offlineNow by rememberUpdatedState(offline)

    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val pause = if (lowPower) 30_000_000L else 0L
        var last = withInfiniteAnimationFrameNanos { it }
        while (true) {
            val now = withInfiniteAnimationFrameNanos { it }
            if (now - last < pause) continue
            light.step((now - last) / 1_000_000_000f, voiceNow, writingNow, offlineNow)
            last = now
            picture++
        }
    }

    Spacer(
        modifier.drawBehind {
            // Reading it here draws the light again for every new picture, and nothing else.
            if (picture < 0) return@drawBehind
            light.heightDp = size.height / density
            if (!moving) light.still(offline)
            drawIntoCanvas {
                renderer.draw(
                    canvas = it.nativeCanvas,
                    widthPx = size.width,
                    heightPx = size.height,
                    density = density,
                    radiusDp = radius.value,
                    frame = light.frame,
                    normal = colors.light,
                    orange = colors.orange
                )
            }
        }
    )
}
