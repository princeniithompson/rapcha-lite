package com.princeniithompson.rapcha.ui.components.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import com.princeniithompson.rapcha.diagnostics.GlowHeartbeatLogEntry
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

private const val RENDERER_TAG = "PixelGlowRenderer"
private const val SQRT2 = 1.4142135f
private const val FIELD_BMP_W = 96
private const val FIELD_BMP_H = 32

/**
 * Pure `android.R.color.system_accent1_*` tones read fresh from the live application context
 * (never cached across wallpaper changes, never mixed with white/black).
 */
internal data class LiveAccent1Palette(
    val accent100: Int,
    val accent200: Int,
    val accent300: Int,
    val accent500: Int,
    val accent700: Int,
    val accent800: Int,
    val accent900: Int
)

internal fun withAlpha(argb: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (a shl 24) or (argb and 0x00FFFFFF)
}

internal fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * Fix A intensity formula:
 * `uNorm` = `(bottomY - y) / containerHeight` (0 at bottom, 1 at top).
 * `hx` = smoothed surface height as fraction of container.
 * `p = uNorm / hx`; if `p >= 1` -> `I = 0`, else `I = (1 - p)^1.5`.
 */
internal fun evalPixelGlowIntensity(uNorm: Float, hx: Float): Float {
    if (hx <= 0.001f) return 0f
    val p = (uNorm / hx)
    if (p >= 1f) return 0f
    val oneMinusP = (1f - p).coerceIn(0f, 1f)
    return oneMinusP * sqrt(oneMinusP)
}

/**
 * Fix B dot radius formula:
 * `radius = 0.5 * pitch * clamp((I - 0.03) / 0.8, 0, 1)`.
 * Starts smoothly at 0 at the glow edge and merges into solid color only where `I > 0.83`.
 */
internal fun evalPixelGlowDotRadius(intensity: Float, pitchPx: Float): Float {
    val tDot = ((intensity - 0.03f) / 0.80f).coerceIn(0f, 1f)
    return 0.5f * pitchPx * tDot
}

internal data class RainbowEnvelopeState(
    val rainbowAlpha: Float = 0f,
    val rainbowHeight: Float = 0.45f,
    val rainbowCenterX: Float = 0.50f,
    val rainbowWidth: Float = 1.0f,
    val startAccentFloor: Float = 0f,
    val accentSuppress: Float = 0f,
    val containerAlpha: Float = 1f,
    val rainbowColorPhase: Float = 0f
)

private fun easeOutCubic(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    val inv = 1f - c
    return 1f - inv * inv * inv
}

/**
 * Sequenced fixed-envelope START animation (1200 ms total) — completely independent of mic level or settled state:
 * - 0-180 ms: container opens and becomes 100% visible first with NO rainbow yet (dark calm pill while mic calibrates).
 * - 180-250 ms: brief 70 ms beat so the user clearly registers the open container before colors ignite.
 * - 250-580 ms: rainbow blooms from bottom center outward (`25% -> 100%` width, `34% -> 50%` height).
 * - 580-920 ms: full-width rainbow holds at 50% (`>= 45%`) height long enough to comfortably read the colors.
 * - 920-1200 ms: smooth crossfade into live voice-reactive accent glow, reaching full voice control right at 1200 ms.
 */
internal fun evalStartRainbowEnvelope(elapsedMs: Float): RainbowEnvelopeState {
    val t = elapsedMs.coerceAtLeast(0f)
    return when {
        t <= 180f -> RainbowEnvelopeState(
            rainbowAlpha = 0f,
            rainbowHeight = 0.34f,
            rainbowCenterX = 0.50f,
            rainbowWidth = 0.25f,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = smoothStep(0f, 180f, t)
        )
        t <= 250f -> RainbowEnvelopeState(
            rainbowAlpha = 0f,
            rainbowHeight = 0.34f,
            rainbowCenterX = 0.50f,
            rainbowWidth = 0.25f,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = 1f
        )
        t <= 580f -> {
            val u = ((t - 250f) / 330f).coerceIn(0f, 1f)
            val ease = easeOutCubic(u)
            RainbowEnvelopeState(
                rainbowAlpha = smoothStep(250f, 310f, t),
                rainbowHeight = 0.34f + 0.16f * ease,
                rainbowCenterX = 0.50f,
                rainbowWidth = 0.25f + 0.75f * ease,
                startAccentFloor = 0f,
                accentSuppress = 1f,
                containerAlpha = 1f
            )
        }
        t <= 920f -> {
            val prep = smoothStep(840f, 920f, t)
            RainbowEnvelopeState(
                rainbowAlpha = 1f,
                rainbowHeight = 0.50f,
                rainbowCenterX = 0.50f,
                rainbowWidth = 1.0f,
                startAccentFloor = 0.36f * prep,
                accentSuppress = 1f - prep,
                containerAlpha = 1f
            )
        }
        t <= 1200f -> {
            val u = ((t - 920f) / 280f).coerceIn(0f, 1f)
            RainbowEnvelopeState(
                rainbowAlpha = 1f - smoothStep(920f, 1200f, t),
                rainbowHeight = 0.50f - 0.05f * u,
                rainbowCenterX = 0.50f,
                rainbowWidth = 1.0f,
                startAccentFloor = 0.36f * (1f - smoothStep(960f, 1200f, t)),
                accentSuppress = 0f,
                containerAlpha = 1f
            )
        }
        else -> RainbowEnvelopeState(
            rainbowAlpha = 0f,
            rainbowHeight = 0.45f,
            rainbowCenterX = 0.50f,
            rainbowWidth = 1.0f,
            startAccentFloor = 0f,
            accentSuppress = 0f,
            containerAlpha = 1f
        )
    }
}

/**
 * Two-stage fixed-envelope FINISH animation — completely independent of mic level or settled state:
 * - Stage 1 (Finalizing / Waiting for text to land, `isFadeOutReady = false`):
 *   - 0-150 ms: glow turns into 40% Google rainbow along bottom with soft top edge.
 *   - 150 ms+: container stays 100% visible while the Google rainbow gently flows horizontally
 *     with a soft 34-42% breathing wave until text actually lands in the field.
 * - Stage 2 (Dismiss fade-out, `isFadeOutReady = true`):
 *   - Quick sessions (`elapsedMs < 600 ms`): smoothly relaxes right-of-center into a soft 33% lump.
 *   - Once `elapsedMs >= 600 ms` (`fadeOutElapsedMs` ticks `0..200 ms`): holds right-relaxed 33% lump
 *     (smoothly easing from the flowing loop on long sessions) and fades rainbow + dots + container
 *     out together over 200 ms without ever collapsing to a thin line.
 */
internal fun evalFinishRainbowEnvelope(
    elapsedMs: Float,
    isFadeOutReady: Boolean = true,
    fadeOutElapsedMs: Float = (elapsedMs - 600f).coerceAtLeast(0f)
): RainbowEnvelopeState {
    val t = elapsedMs.coerceAtLeast(0f)
    if (t <= 150f) {
        val u = (t / 150f).coerceIn(0f, 1f)
        val ease = easeOutCubic(u)
        return RainbowEnvelopeState(
            rainbowAlpha = ease,
            rainbowHeight = 0.40f,
            rainbowCenterX = 0.50f,
            rainbowWidth = 1.0f,
            startAccentFloor = 0f,
            accentSuppress = ease,
            containerAlpha = 1f,
            rainbowColorPhase = 0f
        )
    }

    if (!isFadeOutReady) {
        val loopSec = (t - 150f) / 1000f
        val breatheHeight = 0.38f + 0.04f * sin(loopSec * 2.8f)
        val driftCenterX = 0.50f + 0.06f * sin(loopSec * 1.9f)
        val flowPhase = (loopSec * 0.42f) % 1f
        return RainbowEnvelopeState(
            rainbowAlpha = 1f,
            rainbowHeight = breatheHeight,
            rainbowCenterX = driftCenterX,
            rainbowWidth = 1.0f,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = 1f,
            rainbowColorPhase = flowPhase
        )
    }

    if (t < 600f) {
        val relax = smoothStep(150f, 520f, t)
        return RainbowEnvelopeState(
            rainbowAlpha = 1f,
            rainbowHeight = 0.40f - 0.07f * relax,
            rainbowCenterX = 0.50f + 0.16f * relax,
            rainbowWidth = 1.0f - 0.40f * relax,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = 1f,
            rainbowColorPhase = 0f
        )
    }

    val fElapsed = fadeOutElapsedMs.coerceAtLeast(0f)
    val fadeOut = 1f - smoothStep(0f, 200f, fElapsed)
    val holdStartMs = (t - fElapsed).coerceAtLeast(0f)
    val fromProcessingLoop = holdStartMs > 620f
    return if (fromProcessingLoop) {
        val settleRight = smoothStep(0f, 120f, fElapsed)
        val loopSec = (t - 150f) / 1000f
        RainbowEnvelopeState(
            rainbowAlpha = fadeOut,
            rainbowHeight = 0.38f - 0.05f * settleRight,
            rainbowCenterX = 0.50f + 0.16f * settleRight,
            rainbowWidth = 1.0f - 0.40f * settleRight,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = fadeOut,
            rainbowColorPhase = (loopSec * 0.42f) % 1f
        )
    } else {
        RainbowEnvelopeState(
            rainbowAlpha = fadeOut,
            rainbowHeight = 0.33f,
            rainbowCenterX = 0.66f,
            rainbowWidth = 0.60f,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = fadeOut,
            rainbowColorPhase = 0f
        )
    }
}

/**
 * Fix A + Fix B single-surface AGSL RuntimeShader (Android 13+ / API 33+).
 *
 * - Relative-to-body intensity `I = (1 - u/h(x))^1.5` so taller flames stretch the rich
 *   saturated body (`accent1_700` -> `accent1_500`) upward and keep pale tones (`accent1_300`+)
 *   strictly at the bottom lip (< 30% max, ~15-20% average).
 * - Stationary 45-degree staggered diamond lattice with `radius = 0.5 * pitch * clamp((I - 0.03) / 0.8, 0, 1)`
 *   and 1px anti-aliased edge + sub-pixel coverage fade to 0 (no zig-zag edge, crisp visible dots
 *   everywhere between edge and lip, merging solidly only where `I > 0.83`).
 */
private const val PIXEL_GLOW_SURFACE_AGSL_SOURCE = """
uniform float2 uResolution;
uniform float uPitchPx;
uniform float uTime;
uniform float uGlowReveal;
uniform float uRainbowAlpha;
uniform float uRainbowHeight;
uniform float uRainbowCenterX;
uniform float uRainbowWidth;
uniform float uRainbowPhase;
uniform float uStartAccentFloor;
uniform float uAccentSuppress;
uniform float uSettledScale;
uniform float uVoiceEnvelope;
uniform float uHeights[48];
layout(color) uniform half4 uColor800;
layout(color) uniform half4 uColor700;
layout(color) uniform half4 uColor500;
layout(color) uniform half4 uColor300;
layout(color) uniform half4 uColor200;

float sampleHeight(float nx) {
    float pos = clamp(nx, 0.0, 1.0) * 47.0;
    float sum = 0.0;
    for (int i = 0; i < 48; i++) {
        float w = max(0.0, 1.0 - abs(pos - float(i)));
        sum += uHeights[i] * w;
    }
    return sum;
}

float evalIntensity(float xPx, float yPx) {
    float w = max(uResolution.x, 1.0);
    float h = max(uResolution.y, 1.0);
    float nx = clamp(xPx / w, 0.0, 1.0);

    float voiceH = sampleHeight(nx) * uSettledScale * smoothstep(0.0, 0.25, uGlowReveal);
    float hx = max(voiceH, uStartAccentFloor);
    float uNorm = clamp((h - yPx) / h, 0.0, 1.0);
    float safeH = max(hx, 0.001);
    float p = clamp(uNorm / safeH, 0.0, 1.0);
    float oneMinusP = max(1.0 - p, 0.0);
    float activeMask = step(0.001, hx);
    return activeMask * oneMinusP * sqrt(oneMinusP) * clamp(1.0 - uAccentSuppress, 0.0, 1.0);
}

float evalRainbowIntensity(float xPx, float yPx) {
    if (uRainbowAlpha <= 0.001) return 0.0;
    float w = max(uResolution.x, 1.0);
    float h = max(uResolution.y, 1.0);
    float nx = clamp(xPx / w, 0.0, 1.0);
    float uNorm = clamp((h - yPx) / h, 0.0, 1.0);

    float hEnv = 1.0;
    if (uRainbowWidth < 0.999) {
        float halfW = max(0.125, uRainbowWidth * 0.5);
        float feather = max(0.14, halfW * 0.78);
        float dx = abs(nx - uRainbowCenterX);
        hEnv = 1.0 - smoothstep(halfW - feather, halfW + feather * 0.45, dx);
    }

    float baseH = max(0.30, uRainbowHeight);
    float arch = 0.86 + 0.14 * sin(nx * 3.14159265);
    float localTop = (uRainbowWidth < 0.999) ? baseH * (0.28 + 0.72 * hEnv) : (baseH * arch);
    // Soft top edge spanning at least 28% (> 25%) of the container height, never a sharp line
    float softSpan = max(0.28, localTop * 0.85);
    float t = clamp((localTop - uNorm) / softSpan, 0.0, 1.0);
    float verticalI = t * pow(t, 0.25);
    return clamp(verticalI * hEnv, 0.0, 1.0);
}

float evalRainbowColorCoord(float nx) {
    float halfSpan = max(0.18, uRainbowWidth * 0.50);
    return clamp((nx - (uRainbowCenterX - halfSpan)) / (2.0 * halfSpan), 0.0, 1.0);
}

float3 evalToneRamp(float intensity, float3 c800, float3 c700, float3 c500, float3 c300, float3 c200) {
    float3 col = mix(c800, c700, clamp(intensity / 0.14, 0.0, 1.0));
    col = mix(col, c500, clamp((intensity - 0.14) / 0.28, 0.0, 1.0));
    col = mix(col, c300, clamp((intensity - 0.42) / 0.36, 0.0, 1.0));
    col = mix(col, c200, clamp((intensity - 0.78) / 0.16, 0.0, 1.0));
    return col;
}

// Left-to-right Google rainbow: #4285F4 -> #EA4335 -> #FBBC04 (center) -> #34A853 -> #4285F4
float3 evalRainbowColor(float nx, float phase) {
    float t = fract(clamp(nx, 0.0, 1.0) - phase);
    float3 cBlue = float3(0.2588, 0.5216, 0.9569);
    float3 cRed = float3(0.9176, 0.2627, 0.2078);
    float3 cYellow = float3(0.9843, 0.7373, 0.0157);
    float3 cGreen = float3(0.2039, 0.6588, 0.3255);
    float3 a = mix(cBlue, cRed, smoothstep(0.02, 0.25, t));
    a = mix(a, cYellow, smoothstep(0.25, 0.50, t));
    a = mix(a, cGreen, smoothstep(0.50, 0.75, t));
    a = mix(a, cBlue, smoothstep(0.75, 0.98, t));
    return a;
}

half4 main(float2 fragCoord) {
    float w = max(uResolution.x, 1.0);
    float nx = clamp(fragCoord.x / w, 0.0, 1.0);

    float3 c800 = float3(uColor800.rgb);
    float3 c700 = float3(uColor700.rgb);
    float3 c500 = float3(uColor500.rgb);
    float3 c300 = float3(uColor300.rgb);
    float3 c200 = float3(uColor200.rgb);

    float intensity = evalIntensity(fragCoord.x, fragCoord.y);
    float activeGlow = max(smoothstep(0.03, 0.35, uVoiceEnvelope), smoothstep(0.05, 0.35, uStartAccentFloor));
    float envIntensity = intensity * mix(0.84, 1.0, activeGlow);

    float3 fillCol = evalToneRamp(envIntensity, c800, c700, c500, c300, c200);

    float rainbowI = evalRainbowIntensity(fragCoord.x, fragCoord.y);
    float rainbowMix = clamp(uRainbowAlpha * rainbowI, 0.0, 1.0);
    float3 rainbowCol = evalRainbowColor(evalRainbowColorCoord(nx), uRainbowPhase);
    // Soften pale bottom lip slightly inside the bloom while preserving saturated rainbow colors
    float3 rainbowLit = mix(rainbowCol, mix(rainbowCol, float3(1.0), 0.16), smoothstep(0.72, 1.0, rainbowI));
    fillCol = mix(fillCol, rainbowLit, rainbowMix);

    // FIX B: Stationary 45-degree staggered diamond grid across whole container
    float pitch = max(uPitchPx, 4.0);
    float invSqrt2 = 0.70710678;
    float uRot = (fragCoord.x + fragCoord.y) * invSqrt2;
    float vRot = (fragCoord.y - fragCoord.x) * invSqrt2;
    float cu = (floor(uRot / pitch) + 0.5) * pitch;
    float cv = (floor(vRot / pitch) + 0.5) * pitch;
    float cx = (cu - cv) * invSqrt2;
    float cy = (cu + cv) * invSqrt2;

    float cellI = evalIntensity(cx, cy);
    float cellRainbowI = evalRainbowIntensity(cx, cy);
    float combinedCellI = max(cellI, cellRainbowI * uRainbowAlpha);

    float tDot = clamp((combinedCellI - 0.03) / 0.80, 0.0, 1.0);
    float lipOverlap = 0.55 * smoothstep(0.81, 0.88, combinedCellI);
    float dotRadius = 0.5 * pitch * tDot + lipOverlap;

    float d = max(abs(uRot - cu), abs(vRot - cv));
    float coverage = clamp(dotRadius, 0.0, 1.0);
    float dotMask = (1.0 - smoothstep(dotRadius - 0.5, dotRadius + 0.5, d)) * coverage;

    float3 accentDotCol = evalToneRamp(clamp(cellI + 0.40, 0.0, 1.0), c800, c700, c500, c300, c200);
    float3 cellRainbowCol = evalRainbowColor(evalRainbowColorCoord(clamp(cx / w, 0.0, 1.0)), uRainbowPhase);
    float3 rainbowDotCol = mix(cellRainbowCol, float3(1.0), 0.34);
    float3 dotCol = mix(accentDotCol, rainbowDotCol, clamp(uRainbowAlpha * smoothstep(0.03, 0.25, cellRainbowI), 0.0, 1.0));

    float dotScale = max(mix(0.06, 0.92, activeGlow), 0.90 * uRainbowAlpha);
    float dotAlpha = dotMask * smoothstep(0.03, 0.18, combinedCellI) * dotScale;
    float3 finalCol = mix(fillCol, dotCol, dotAlpha);
    return half4(half3(finalCol), half(1.0));
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class PixelGlowAgslRenderer {
    private val shader = RuntimeShader(PIXEL_GLOW_SURFACE_AGSL_SOURCE)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun updateUniformsAndDraw(
        canvas: Canvas,
        w: Float,
        h: Float,
        pitchPx: Float,
        reveal: Float,
        rainbow: RainbowEnvelopeState,
        settledScale: Float,
        engine: PixelGlowAnimationEngine,
        palette: LiveAccent1Palette
    ) {
        val baseArgb = withAlpha(palette.accent800, 1f)
        shader.setFloatUniform("uResolution", w, h)
        shader.setFloatUniform("uPitchPx", pitchPx)
        shader.setFloatUniform("uTime", engine.flowTimeSec)
        shader.setFloatUniform("uGlowReveal", reveal)
        shader.setFloatUniform("uRainbowAlpha", rainbow.rainbowAlpha.coerceIn(0f, 1f))
        shader.setFloatUniform("uRainbowHeight", rainbow.rainbowHeight.coerceIn(0.30f, 0.95f))
        shader.setFloatUniform("uRainbowCenterX", rainbow.rainbowCenterX.coerceIn(-0.6f, 1.6f))
        shader.setFloatUniform("uRainbowWidth", rainbow.rainbowWidth.coerceIn(0.20f, 1f))
        shader.setFloatUniform("uRainbowPhase", rainbow.rainbowColorPhase)
        shader.setFloatUniform("uStartAccentFloor", rainbow.startAccentFloor.coerceIn(0f, 0.95f))
        shader.setFloatUniform("uAccentSuppress", rainbow.accentSuppress.coerceIn(0f, 1f))
        shader.setFloatUniform("uSettledScale", settledScale)
        shader.setFloatUniform("uVoiceEnvelope", engine.energy.coerceIn(0f, 1f))
        shader.setFloatUniform("uHeights", engine.smoothedSurfaceHeights)
        shader.setColorUniform("uColor800", baseArgb)
        shader.setColorUniform("uColor700", withAlpha(palette.accent700, 1f))
        shader.setColorUniform("uColor500", withAlpha(palette.accent500, 1f))
        shader.setColorUniform("uColor300", withAlpha(palette.accent300, 1f))
        shader.setColorUniform("uColor200", withAlpha(palette.accent200, 1f))

        paint.color = baseArgb
        paint.shader = null
        paint.shader = shader
        canvas.drawRect(0f, 0f, w, h, paint)
    }
}

/**
 * Zero-allocation renderer cache supporting:
 * 1. Android 13+ hardware-accelerated Canvas: single-draw AGSL `RuntimeShader` with per-frame Paint re-bind.
 * 2. Android 7–12 / low-end devices / software Canvas / Robolectric: exact-same-math Fix A + Fix B
 *    Canvas fallback (96x24 bilinear field bitmap + batched anti-aliased 45-degree diamond paths).
 */
internal class PixelGlowRenderCache {
    private var agslRenderer: Any? = null
    private var agslFailed: Boolean = false

    // Lazy pre-allocated fallback buffers (only created if fallback path executes)
    private var fieldBitmap: Bitmap? = null
    private var fieldPixels: IntArray? = null
    val colHeights = FloatArray(FIELD_BMP_W)
    val fieldDestRect = RectF()
    val fieldPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    val dotPathEdge = Path()
    val dotPathMid = Path()
    val dotPathBright = Path()
    val dotPathLip = Path()

    val dotPaintEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val dotPaintMid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val dotPaintBright = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val dotPaintLip = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun getOrCreateAgsl(): PixelGlowAgslRenderer? {
        if (agslFailed) return null
        val existing = agslRenderer as? PixelGlowAgslRenderer
        if (existing != null) return existing
        return try {
            val created = PixelGlowAgslRenderer()
            agslRenderer = created
            created
        } catch (t: Throwable) {
            agslFailed = true
            Log.w(RENDERER_TAG, "AGSL RuntimeShader unavailable; using Canvas fallback", t)
            null
        }
    }

    fun markAgslFailed(t: Throwable) {
        if (!agslFailed) {
            agslFailed = true
            agslRenderer = null
            Log.w(RENDERER_TAG, "AGSL draw failure; switching to Canvas fallback", t)
        }
    }

    fun ensureFallbackBuffers(): Pair<Bitmap, IntArray> {
        val existingBmp = fieldBitmap
        val existingPx = fieldPixels
        if (existingBmp != null && existingPx != null) {
            return existingBmp to existingPx
        }
        val bmp = Bitmap.createBitmap(FIELD_BMP_W, FIELD_BMP_H, Bitmap.Config.ARGB_8888)
        val px = IntArray(FIELD_BMP_W * FIELD_BMP_H)
        fieldBitmap = bmp
        fieldPixels = px
        return bmp to px
    }
}

/**
 * Native Android [View] driven by [Choreographer.FrameCallback] so every vsync frame
 * reliably advances physics, updates AGSL shader uniforms, logs 1 Hz Diagnostics + FROZEN
 * detection, and calls [invalidate] directly without Compose `ShaderBrush` caching stalls.
 */
internal class PixelGlowSurfaceView(context: Context) : View(context) {
    private val cache = PixelGlowRenderCache()
    private val diagnosticsTracker = GlowHeightSpanTracker()
    private val frameRateController = AdaptiveGlowFrameRateController()
    private val clipPath = Path()
    private val clipRect = RectF()

    private var engine: PixelGlowAnimationEngine? = null
    private var palette: LiveAccent1Palette? = null
    private var lowPower: Boolean = false
    private var shouldAnimate: Boolean = false
    private var isRecording: Boolean = false
    private var isPendingFinalizing: Boolean = false

    private var audioAmplitudeProvider: () -> Float = { 0f }
    private var speechBandDbProvider: () -> Float? = { null }
    private var glowRevealProvider: () -> Float = { 1f }
    private var rainbowEnvelopeProvider: () -> RainbowEnvelopeState = { RainbowEnvelopeState() }
    private var onHeartbeat: ((GlowHeartbeatLogEntry) -> Unit)? = null

    private var frameCallbackPosted: Boolean = false
    private var trackingLoopActive: Boolean = false
    private var lastVsyncNanos: Long = 0L
    private var lastDrawnFrameNanos: Long = 0L
    private var frameCount: Long = 0L

    private fun resolveDisplayRefreshRateHz(): Float {
        val viewRate = try {
            display?.refreshRate ?: 0f
        } catch (_: Throwable) {
            0f
        }
        if (viewRate.isFinite() && viewRate >= 24f) return viewRate
        val wmRate = try {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.refreshRate ?: 0f
        } catch (_: Throwable) {
            0f
        }
        return if (wmRate.isFinite() && wmRate >= 24f) wmRate else 60f
    }

    private fun resetFrameRateGovernor() {
        frameRateController.reset(
            nativeRefreshHzFloat = resolveDisplayRefreshRateHz(),
            lowPower = lowPower
        )
        lastVsyncNanos = 0L
        lastDrawnFrameNanos = 0L
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameCallbackPosted = false
            if (!shouldAnimate || !isAttachedToWindow) {
                if (trackingLoopActive) {
                    trackingLoopActive = false
                    PixelGlowAnimationTracker.onLoopStopped()
                }
                return
            }

            // Re-post immediately for the next vsync frame so the animation loop never stalls
            postNextFrame()

            if (lastVsyncNanos == 0L) {
                lastVsyncNanos = frameTimeNanos
                lastDrawnFrameNanos = frameTimeNanos
                invalidate()
                return
            }

            val vsyncDeltaNanos = frameTimeNanos - lastVsyncNanos
            if (vsyncDeltaNanos <= 0L) return
            lastVsyncNanos = frameTimeNanos

            val wasCapped = frameRateController.isCappedTo60
            val shouldDraw = frameRateController.onVsyncTick(vsyncDeltaNanos)
            if (!wasCapped && frameRateController.isCappedTo60) {
                Log.i(
                    RENDERER_TAG,
                    "Glow stepped down from ${frameRateController.nativeRefreshHz}Hz to 60fps cap " +
                        "(late=${frameRateController.lateFrames}/${frameRateController.measuredFrames})"
                )
            }
            if (!shouldDraw) return

            val drawElapsedNanos = (frameTimeNanos - lastDrawnFrameNanos).coerceAtLeast(1L)
            val dtSec = (drawElapsedNanos / 1_000_000_000f).coerceIn(0f, 1f / 30f)
            lastDrawnFrameNanos = frameTimeNanos

            val eng = engine ?: return
            val micActive = isRecording && !isPendingFinalizing
            if (micActive) {
                val bandDb = speechBandDbProvider()
                if (bandDb != null) {
                    eng.stepDb(dtSec, bandDb)
                } else {
                    val amp = audioAmplitudeProvider()
                    if (amp > 0.0001f) {
                        eng.stepMeter(dtSec, amp)
                    } else {
                        // Avoid poisoning the adaptive noise floor with fake -80 dBFS before AudioRecord delivers its first frame
                        eng.stepIdleWaitingForMic(dtSec)
                    }
                }
            } else {
                eng.stepDb(dtSec, PixelGlowAnimationEngine.MIN_FLOOR_DB)
            }

            frameCount++
            val heartbeat = diagnosticsTracker.recordFrame(
                dtSec = dtSec,
                heights = eng.smoothedSurfaceHeights,
                heightScale = 1f,
                micActive = micActive,
                state = eng.state.name,
                level = eng.currentX,
                noiseFloorDb = eng.floorDb,
                energy = eng.energy,
                frameCount = frameCount,
                levelDb = eng.latestLevelDb,
                timeSinceStartSec = eng.timeSinceSessionStartSec,
                firstReactionLatencyMs = eng.firstReactionLatencyMs,
                fpsMode = frameRateController.fpsDiagnosticLabel
            )
            if (heartbeat != null) {
                onHeartbeat?.invoke(heartbeat)
            }

            invalidate()
        }
    }

    fun bind(
        engine: PixelGlowAnimationEngine,
        palette: LiveAccent1Palette,
        lowPower: Boolean,
        shouldAnimate: Boolean,
        isRecording: Boolean,
        isPendingFinalizing: Boolean,
        audioAmplitudeProvider: () -> Float,
        speechBandDbProvider: () -> Float? = { null },
        glowRevealProvider: () -> Float,
        rainbowEnvelopeProvider: () -> RainbowEnvelopeState,
        onHeartbeat: ((GlowHeartbeatLogEntry) -> Unit)? = this.onHeartbeat
    ) {
        val wasAnimating = this.shouldAnimate
        val paletteChanged = this.palette != palette

        this.engine = engine
        this.palette = palette
        this.lowPower = lowPower
        this.shouldAnimate = shouldAnimate
        this.isRecording = isRecording
        this.isPendingFinalizing = isPendingFinalizing
        this.audioAmplitudeProvider = audioAmplitudeProvider
        this.speechBandDbProvider = speechBandDbProvider
        this.glowRevealProvider = glowRevealProvider
        this.rainbowEnvelopeProvider = rainbowEnvelopeProvider
        this.onHeartbeat = onHeartbeat

        if (shouldAnimate && !wasAnimating) {
            resetFrameRateGovernor()
            diagnosticsTracker.reset()
            if (isAttachedToWindow) {
                postNextFrame()
            }
            invalidate()
        } else if (!shouldAnimate && wasAnimating) {
            stopLoop()
            invalidate()
        } else if (!shouldAnimate || paletteChanged) {
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resetFrameRateGovernor()
        if (shouldAnimate) {
            postNextFrame()
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clipPath.reset()
        if (w > 0 && h > 0) {
            clipRect.set(0f, 0f, w.toFloat(), h.toFloat())
            val radius = h * 0.5f
            clipPath.addRoundRect(clipRect, radius, radius, Path.Direction.CW)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val eng = engine ?: return
        val pal = palette ?: return
        val reveal = glowRevealProvider().coerceIn(0f, 1f)
        val rainbow = rainbowEnvelopeProvider()
        val density = resources.displayMetrics.density
        val pitchDp = if (lowPower) 5.0f else 4.4f
        val pitchPx = max(7.0f, pitchDp * density)
        val settledScale = 1f

        val saveCount = canvas.save()
        if (!clipPath.isEmpty) {
            canvas.clipPath(clipPath)
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
                val agsl = cache.getOrCreateAgsl()
                if (agsl != null) {
                    try {
                        agsl.updateUniformsAndDraw(
                            canvas = canvas,
                            w = w,
                            h = h,
                            pitchPx = pitchPx,
                            reveal = reveal,
                            rainbow = rainbow,
                            settledScale = settledScale,
                            engine = eng,
                            palette = pal
                        )
                        return
                    } catch (t: Throwable) {
                        cache.markAgslFailed(t)
                    }
                }
            }

            drawPixelGlowCanvasFallback(
                nc = canvas,
                w = w,
                h = h,
                pitchPx = pitchPx,
                reveal = reveal,
                rainbow = rainbow,
                settledScale = settledScale,
                engine = eng,
                palette = pal,
                cache = cache
            )
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    private fun postNextFrame() {
        if (frameCallbackPosted) return
        frameCallbackPosted = true
        if (!trackingLoopActive) {
            trackingLoopActive = true
            PixelGlowAnimationTracker.onLoopStarted()
        }
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        if (frameCallbackPosted) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            frameCallbackPosted = false
        }
        if (trackingLoopActive) {
            trackingLoopActive = false
            PixelGlowAnimationTracker.onLoopStopped()
        }
    }
}

/** Read-only tracker of whether any PixelGlow Choreographer frame loop is currently running. */
internal object PixelGlowAnimationTracker {
    private val activeLoops = java.util.concurrent.atomic.AtomicInteger(0)

    val isRunning: Boolean
        get() = activeLoops.get() > 0

    fun onLoopStarted() {
        activeLoops.incrementAndGet()
    }

    fun onLoopStopped() {
        activeLoops.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    internal fun resetForTest() {
        activeLoops.set(0)
    }
}

private fun Path.addDiamond(cx: Float, cy: Float, vertexRadius: Float) {
    moveTo(cx, cy - vertexRadius)
    lineTo(cx + vertexRadius, cy)
    lineTo(cx, cy + vertexRadius)
    lineTo(cx - vertexRadius, cy)
    close()
}

private fun lerpChannel(a: Int, b: Int, t: Float): Int {
    return (a + ((b - a) * t) + 0.5f).toInt().coerceIn(0, 255)
}

private fun mixArgb(c0: Int, c1: Int, t: Float): Int {
    val clamped = t.coerceIn(0f, 1f)
    if (clamped <= 0f) return c0 or (0xFF shl 24)
    if (clamped >= 1f) return c1 or (0xFF shl 24)
    val r = lerpChannel((c0 ushr 16) and 0xFF, (c1 ushr 16) and 0xFF, clamped)
    val g = lerpChannel((c0 ushr 8) and 0xFF, (c1 ushr 8) and 0xFF, clamped)
    val b = lerpChannel(c0 and 0xFF, c1 and 0xFF, clamped)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private fun evalToneRampArgb(
    intensity: Float,
    c800: Int,
    c700: Int,
    c500: Int,
    c300: Int,
    c200: Int
): Int {
    var argb = mixArgb(c800, c700, (intensity / 0.14f).coerceIn(0f, 1f))
    argb = mixArgb(argb, c500, ((intensity - 0.14f) / 0.28f).coerceIn(0f, 1f))
    argb = mixArgb(argb, c300, ((intensity - 0.42f) / 0.36f).coerceIn(0f, 1f))
    argb = mixArgb(argb, c200, ((intensity - 0.78f) / 0.16f).coerceIn(0f, 1f))
    return argb
}

// Left-to-right Google rainbow: #4285F4 -> #EA4335 -> #FBBC04 (center) -> #34A853 -> #4285F4
private fun evalRainbowArgb(nx: Float, phase: Float = 0f): Int {
    val shifted = (nx.coerceIn(0f, 1f) - phase) % 1f
    val t = if (shifted < 0f) shifted + 1f else shifted
    val cBlue = 0xFF4285F4.toInt()
    val cRed = 0xFFEA4335.toInt()
    val cYellow = 0xFFFBBC04.toInt()
    val cGreen = 0xFF34A853.toInt()
    var col = mixArgb(cBlue, cRed, smoothStep(0.02f, 0.25f, t))
    col = mixArgb(col, cYellow, smoothStep(0.25f, 0.50f, t))
    col = mixArgb(col, cGreen, smoothStep(0.50f, 0.75f, t))
    col = mixArgb(col, cBlue, smoothStep(0.75f, 0.98f, t))
    return col
}

private fun evalRainbowIntensity(
    nx: Float,
    uNorm: Float,
    rainbow: RainbowEnvelopeState
): Float {
    if (rainbow.rainbowAlpha <= 0.001f) return 0f
    val hEnv = if (rainbow.rainbowWidth < 0.999f) {
        val halfW = max(0.125f, rainbow.rainbowWidth * 0.5f)
        val feather = max(0.14f, halfW * 0.78f)
        val dx = abs(nx - rainbow.rainbowCenterX)
        1f - smoothStep(halfW - feather, halfW + feather * 0.45f, dx)
    } else {
        1f
    }
    val baseH = max(0.30f, rainbow.rainbowHeight)
    val arch = 0.86f + 0.14f * sin(nx.coerceIn(0f, 1f) * 3.1415927f)
    val localTop = if (rainbow.rainbowWidth < 0.999f) baseH * (0.28f + 0.72f * hEnv) else baseH * arch
    val softSpan = max(0.28f, localTop * 0.85f)
    val t = ((localTop - uNorm) / softSpan).coerceIn(0f, 1f)
    val verticalI = t * kotlin.math.sqrt(kotlin.math.sqrt(t))
    return (verticalI * hEnv).coerceIn(0f, 1f)
}

private fun evalRainbowColorCoord(nx: Float, rainbow: RainbowEnvelopeState): Float {
    val halfSpan = max(0.18f, rainbow.rainbowWidth * 0.50f)
    return ((nx - (rainbow.rainbowCenterX - halfSpan)) / (2f * halfSpan)).coerceIn(0f, 1f)
}

private fun evalSurfaceHeightNorm(
    nx: Float,
    reveal: Float,
    settledScale: Float,
    rainbow: RainbowEnvelopeState,
    engine: PixelGlowAnimationEngine
): Float {
    val revealEnv = smoothStep(0f, 0.25f, reveal)
    val voiceH = engine.surfaceHeightAtNormalizedX(nx) * settledScale * revealEnv
    return max(voiceH, rainbow.startAccentFloor)
}

/**
 * Fix D exact-same-math Canvas fallback (Android 7–12 / low-end devices / software Canvas / Robolectric).
 */
private fun drawPixelGlowCanvasFallback(
    nc: Canvas,
    w: Float,
    h: Float,
    pitchPx: Float,
    reveal: Float,
    rainbow: RainbowEnvelopeState,
    settledScale: Float,
    engine: PixelGlowAnimationEngine,
    palette: LiveAccent1Palette,
    cache: PixelGlowRenderCache
) {
    val (bmp, pixels) = cache.ensureFallbackBuffers()
    val colH = cache.colHeights
    val c800 = withAlpha(palette.accent800, 1f)
    val c700 = withAlpha(palette.accent700, 1f)
    val c500 = withAlpha(palette.accent500, 1f)
    val c300 = withAlpha(palette.accent300, 1f)
    val c200 = withAlpha(palette.accent200, 1f)
    val rainbowAlpha = rainbow.rainbowAlpha.coerceIn(0f, 1f)
    val hasRainbow = rainbowAlpha > 0.001f
    val accentScale = (1f - rainbow.accentSuppress).coerceIn(0f, 1f)

    // 1. Precompute smoothed surface height h(x) per bitmap column
    for (bx in 0 until FIELD_BMP_W) {
        val nx = (bx + 0.5f) / FIELD_BMP_W
        colH[bx] = evalSurfaceHeightNorm(nx, reveal, settledScale, rainbow, engine)
    }

    val activeGlow = max(
        smoothStep(0.03f, 0.35f, engine.energy.coerceIn(0f, 1f)),
        smoothStep(0.05f, 0.35f, rainbow.startAccentFloor)
    )
    val envIntensityScale = 0.84f + 0.16f * activeGlow

    // 2. Fill 96x32 continuous body gradient + rainbow bloom
    for (by in 0 until FIELD_BMP_H) {
        val uNorm = 1f - ((by + 0.5f) / FIELD_BMP_H)
        val rowOffset = by * FIELD_BMP_W
        for (bx in 0 until FIELD_BMP_W) {
            val intensity = evalPixelGlowIntensity(uNorm, colH[bx]) * accentScale
            var argb = evalToneRampArgb(intensity * envIntensityScale, c800, c700, c500, c300, c200)
            if (hasRainbow) {
                val nx = (bx + 0.5f) / FIELD_BMP_W
                val rI = evalRainbowIntensity(nx, uNorm, rainbow)
                val rMix = (rainbowAlpha * rI).coerceIn(0f, 1f)
                if (rMix > 0.002f) {
                    val rCol = evalRainbowArgb(evalRainbowColorCoord(nx, rainbow), rainbow.rainbowColorPhase)
                    val rLit = mixArgb(rCol, mixArgb(rCol, 0xFFFFFFFF.toInt(), 0.16f), smoothStep(0.72f, 1.0f, rI))
                    argb = mixArgb(argb, rLit, rMix)
                }
            }
            pixels[rowOffset + bx] = argb
        }
    }

    bmp.setPixels(pixels, 0, FIELD_BMP_W, 0, 0, FIELD_BMP_W, FIELD_BMP_H)
    cache.fieldDestRect.set(0f, 0f, w, h)
    nc.drawBitmap(bmp, null, cache.fieldDestRect, cache.fieldPaint)

    // 3. Stationary 45-degree staggered diamond lattice (dots stay visible through rainbow!)
    val pathEdge = cache.dotPathEdge
    val pathMid = cache.dotPathMid
    val pathBright = cache.dotPathBright
    val pathLip = cache.dotPathLip
    pathEdge.reset()
    pathMid.reset()
    pathBright.reset()
    pathLip.reset()

    val dx = pitchPx * SQRT2
    val dy = dx * 0.5f
    val maxRows = ceil(h / dy).toInt() + 1
    val maxCols = ceil(w / dx).toInt() + 1

    for (row in 0..maxRows) {
        val cy = row * dy
        val uNorm = ((h - cy) / h).coerceIn(0f, 1f)
        val xOffset = if ((row and 1) == 1) dx * 0.5f else 0f

        for (col in -1..maxCols) {
            val cx = col * dx + xOffset
            if (cx < -dx || cx > w + dx) continue

            val nx = (cx / w).coerceIn(0f, 1f)
            val hx = evalSurfaceHeightNorm(nx, reveal, settledScale, rainbow, engine)
            val cellI = evalPixelGlowIntensity(uNorm, hx) * accentScale
            val cellRainbowI = if (hasRainbow) evalRainbowIntensity(nx, uNorm, rainbow) * rainbowAlpha else 0f
            val combinedCellI = max(cellI, cellRainbowI)
            if (combinedCellI <= 0.03f) continue

            val dotRadius = evalPixelGlowDotRadius(combinedCellI, pitchPx)
            if (dotRadius <= 0.12f) continue

            val vertexR = dotRadius * SQRT2
            when {
                combinedCellI > 0.83f -> pathLip.addDiamond(cx, cy, vertexR)
                combinedCellI >= 0.52f -> pathBright.addDiamond(cx, cy, vertexR)
                combinedCellI >= 0.24f -> pathMid.addDiamond(cx, cy, vertexR)
                else -> pathEdge.addDiamond(cx, cy, vertexR)
            }
        }
    }

    val dotEnvScale = max(0.08f + 0.92f * activeGlow, 0.90f * rainbowAlpha)
    val rTint = if (hasRainbow) rainbowAlpha else 0f
    if (!pathEdge.isEmpty) {
        cache.dotPaintEdge.color = withAlpha(mixArgb(c700, 0xFFFFFFFF.toInt(), 0.28f * rTint), 0.55f * dotEnvScale)
        nc.drawPath(pathEdge, cache.dotPaintEdge)
    }
    if (!pathMid.isEmpty) {
        cache.dotPaintMid.color = withAlpha(mixArgb(c500, 0xFFFFFFFF.toInt(), 0.34f * rTint), 0.78f * dotEnvScale)
        nc.drawPath(pathMid, cache.dotPaintMid)
    }
    if (!pathBright.isEmpty) {
        cache.dotPaintBright.color = withAlpha(mixArgb(c300, 0xFFFFFFFF.toInt(), 0.38f * rTint), 0.86f * dotEnvScale)
        nc.drawPath(pathBright, cache.dotPaintBright)
    }
    if (!pathLip.isEmpty) {
        cache.dotPaintLip.color = withAlpha(mixArgb(c200, 0xFFFFFFFF.toInt(), 0.42f * rTint), 0.90f * dotEnvScale)
        nc.drawPath(pathLip, cache.dotPaintLip)
    }
}
