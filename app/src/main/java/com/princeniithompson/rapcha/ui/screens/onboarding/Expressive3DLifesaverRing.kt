package com.princeniithompson.rapcha.ui.screens.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight Compose 3D drag/tilt controller with continuous optional auto-orbit,
 * smooth pointer tracking, flick momentum, and spring settle.
 */
@Stable
internal class Drag3DController(
    private val scope: CoroutineScope,
    initialRotX: Float = -14f,
    initialRotY: Float = 22f,
    private val maxTiltX: Float = 58f,
    private val maxTiltY: Float = 360f,
    private val springBackX: Boolean = false,
    private val springBackY: Boolean = false,
    private val restRotX: Float = initialRotX,
    private val restRotY: Float = initialRotY
) {
    val rotX = Animatable(initialRotX)
    val rotY = Animatable(initialRotY)
    var isDragging by mutableStateOf(false)
        private set
    var autoPauseUntilNanos by mutableFloatStateOf(0f)

    fun onDragStart() {
        isDragging = true
        scope.launch {
            rotX.stop()
            rotY.stop()
        }
    }

    fun dragBy(deltaX: Float, deltaY: Float, sensitivity: Float = 0.48f) {
        scope.launch {
            val nextY = rotY.value + deltaX * sensitivity
            val rawX = rotX.value - deltaY * sensitivity
            val nextX = if (maxTiltX >= 180f) rawX else rawX.coerceIn(-maxTiltX, maxTiltX)
            rotY.snapTo(if (maxTiltY >= 180f) nextY else nextY.coerceIn(-maxTiltY, maxTiltY))
            rotX.snapTo(nextX)
        }
    }

    fun release(velocityX: Float = 0f, velocityY: Float = 0f, reduceMotion: Boolean = false) {
        isDragging = false
        scope.launch {
            if (springBackX) {
                if (reduceMotion) {
                    rotX.snapTo(restRotX)
                } else {
                    val deltaX = (((rotX.value - restRotX) % 360f) + 540f) % 360f - 180f
                    rotX.snapTo(restRotX + deltaX)
                    rotX.animateTo(
                        targetValue = restRotX,
                        initialVelocity = (-velocityY * 0.04f).coerceIn(-40f, 40f),
                        animationSpec = spring(
                            dampingRatio = 0.68f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            }
        }
        scope.launch {
            if (springBackY) {
                if (reduceMotion) {
                    rotY.snapTo(restRotY)
                } else {
                    val deltaY = (((rotY.value - restRotY) % 360f) + 540f) % 360f - 180f
                    rotY.snapTo(restRotY + deltaY)
                    rotY.animateTo(
                        targetValue = restRotY,
                        initialVelocity = (velocityX * 0.04f).coerceIn(-40f, 40f),
                        animationSpec = spring(
                            dampingRatio = 0.68f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            } else if (!reduceMotion && abs(velocityX) > 90f) {
                val carry = (velocityX * 0.085f).coerceIn(-160f, 160f)
                rotY.animateTo(
                    targetValue = rotY.value + carry,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessLow
                    )
                )
            }
        }
    }

    suspend fun advanceAutoOrbit(deltaDegY: Float, wobbleTargetX: Float? = null) {
        if (isDragging || rotY.isRunning) return
        rotY.snapTo(rotY.value + deltaDegY)
        if (wobbleTargetX != null && !rotX.isRunning) {
            val blended = rotX.value * 0.94f + wobbleTargetX * 0.06f
            rotX.snapTo(blended)
        }
    }

    suspend fun settleTo(targetX: Float, targetY: Float, reduceMotion: Boolean = false) {
        isDragging = false
        if (reduceMotion) {
            rotX.snapTo(targetX)
            rotY.snapTo(targetY)
        } else {
            scope.launch {
                rotX.animateTo(
                    targetValue = targetX,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
            rotY.animateTo(
                targetValue = targetY,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }
}

@Composable
internal fun rememberDrag3DController(
    initialRotX: Float = -14f,
    initialRotY: Float = 22f,
    maxTiltX: Float = 58f,
    maxTiltY: Float = 360f,
    springBackX: Boolean = false,
    springBackY: Boolean = false,
    restRotX: Float = initialRotX,
    restRotY: Float = initialRotY
): Drag3DController {
    val scope = rememberCoroutineScope()
    return remember(scope, maxTiltX, maxTiltY, springBackX, springBackY, restRotX, restRotY) {
        Drag3DController(
            scope = scope,
            initialRotX = initialRotX,
            initialRotY = initialRotY,
            maxTiltX = maxTiltX,
            maxTiltY = maxTiltY,
            springBackX = springBackX,
            springBackY = springBackY,
            restRotX = restRotX,
            restRotY = restRotY
        )
    }
}

/**
 * Gently orbits a [Drag3DController] continuously when idle so 3D stages feel alive
 * on first launch while immediately yielding to user drag & flick input.
 */
@Composable
internal fun AutoOrbitDriver(
    controller: Drag3DController,
    reduceMotion: Boolean,
    degreesPerSecond: Float = 26f,
    wobbleAmplitudeX: Float = 10f,
    baseTiltX: Float = -14f
) {
    LaunchedEffect(controller, reduceMotion, degreesPerSecond, wobbleAmplitudeX, baseTiltX) {
        if (reduceMotion) return@LaunchedEffect
        var lastNanos = 0L
        var elapsedSec = 0f
        while (true) {
            val dt = withFrameNanos { now ->
                val step = if (lastNanos == 0L) 0f else ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = now
                step
            }
            if (dt > 0f && !controller.isDragging) {
                elapsedSec += dt
                val wobble = baseTiltX + sin(elapsedSec * 0.85f) * wobbleAmplitudeX
                controller.advanceAutoOrbit(deltaDegY = dt * degreesPerSecond, wobbleTargetX = wobble)
            }
        }
    }
}

/**
 * Adds tactile 3D drag-to-rotate pointer handling to any Compose container.
 */
internal fun Modifier.drag3DRotate(
    controller: Drag3DController,
    reduceMotion: Boolean,
    sensitivity: Float = 0.52f,
    enabled: Boolean = true
): Modifier {
    if (!enabled) return this
    return this.pointerInput(controller, reduceMotion, sensitivity) {
        var lastDx = 0f
        var lastDy = 0f
        detectDragGestures(
            onDragStart = {
                lastDx = 0f
                lastDy = 0f
                controller.onDragStart()
            },
            onDragEnd = {
                controller.release(
                    velocityX = lastDx * 38f,
                    velocityY = lastDy * 38f,
                    reduceMotion = reduceMotion
                )
                lastDx = 0f
                lastDy = 0f
            },
            onDragCancel = {
                controller.release(reduceMotion = reduceMotion)
                lastDx = 0f
                lastDy = 0f
            },
            onDrag = { change, dragAmount ->
                change.consume()
                lastDx = dragAmount.x
                lastDy = dragAmount.y
                controller.dragBy(dragAmount.x, dragAmount.y, sensitivity)
            }
        )
    }
}

/**
 * Renders the EXACT unmodified `R.drawable.ic_lifebuoy_ring` vector drawable as a smooth,
 * chunky, glassy 3D lifebuoy ring using hardware-accelerated `android.graphics.Camera`
 * perspective transforms and tightly stacked rounded thickness slices.
 *
 * - Zero boxy quads, zero facets, zero seam strokes.
 * - Front and back faces show the exact original un-tinted `ic_lifebuoy_ring` gradients
 *   (#9CBDCC, #FFFFFF, #8C8C8C, #FF4F01, #FF0101, #780000, #B40016, #C80000, #A0A0A0).
 * - Stays plump and solid even at 90° edge-on rotations with smooth 360° flipping.
 */
@Composable
internal fun ExtrudedLifesaverRing3D(
    ringSize: Dp,
    rotationXDeg: Float,
    rotationYDeg: Float,
    modifier: Modifier = Modifier,
    rotationZDeg: Float = 0f,
    showFloorShadow: Boolean = true,
    isLiveGlow: Boolean = false,
    liveGlowStrength: Float = 0f,
    @Suppress("UNUSED_PARAMETER") thicknessDp: Dp = 14.dp,
    @Suppress("UNUSED_PARAMETER") layerCount: Int = 6
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.luminance() < 0.5f
    val density = LocalDensity.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val clampedGlow = liveGlowStrength.coerceIn(0f, 1f)

    // Rasterize the EXACT original keyboard lifebuoy drawable once at crisp high density,
    // plus a shadow-stripped slice copy so stacking 24 inner depth layers never smears the faint drop shadow.
    val targetPx = with(density) { (ringSize.toPx() * 2f).roundToInt().coerceIn(256, 512) }
    val bitmaps = remember(context, targetPx) {
        runCatching {
            val drawable = androidx.core.content.ContextCompat.getDrawable(
                context,
                com.princeniithompson.rapcha.R.drawable.ic_lifebuoy_ring
            ) ?: return@runCatching null

            val heroBmp = android.graphics.Bitmap.createBitmap(
                targetPx,
                targetPx,
                android.graphics.Bitmap.Config.ARGB_8888
            )
            val canvas = android.graphics.Canvas(heroBmp)
            drawable.setBounds(0, 0, targetPx, targetPx)
            drawable.draw(canvas)

            // Strip only the faint built-in shadow (max alpha 0x35 = 53 in ic_lifebuoy_ring.xml)
            // while keeping smooth anti-aliased edges on the solid red/white ring body.
            val totalPixels = targetPx * targetPx
            val pixels = IntArray(totalPixels)
            heroBmp.getPixels(pixels, 0, targetPx, 0, 0, targetPx, targetPx)
            val shadowThreshold = 72
            val scaleDenom = 255 - shadowThreshold
            for (p in 0 until totalPixels) {
                val c = pixels[p]
                val a = (c ushr 24) and 0xFF
                if (a <= shadowThreshold) {
                    pixels[p] = 0
                } else if (a < 255) {
                    val newA = ((a - shadowThreshold) * 255) / scaleDenom
                    pixels[p] = (newA shl 24) or (c and 0x00FFFFFF)
                }
            }
            val sliceBmp = android.graphics.Bitmap.createBitmap(
                targetPx,
                targetPx,
                android.graphics.Bitmap.Config.ARGB_8888
            )
            sliceBmp.setPixels(pixels, 0, targetPx, 0, 0, targetPx, targetPx)
            heroBmp to sliceBmp
        }.getOrNull()
    }
    val ringBitmap = bitmaps?.first
    val sliceBitmap = bitmaps?.second

    // Reusable drawing tools (zero per-frame GC allocation)
    val camera = remember { android.graphics.Camera() }
    val matrix = remember { android.graphics.Matrix() }
    val slicePaint = remember {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val edgeFilters = remember {
        Array(6) { idx ->
            val factor = 0.78f + (idx / 5f) * 0.20f
            val cm = android.graphics.ColorMatrix(
                floatArrayOf(
                    factor, 0f, 0f, 0f, 0f,
                    0f, factor * 0.99f, 0f, 0f, 0f,
                    0f, 0f, (factor + 0.02f).coerceAtMost(1f), 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            android.graphics.ColorMatrixColorFilter(cm)
        }
    }

    // Shadow drifts gently with rotation angle
    val radYForShadow = Math.toRadians(rotationYDeg.toDouble())
    val shadowShiftX = with(density) { (ringSize.toPx() * 0.08f * sin(radYForShadow)).toFloat() }
    val shadowWidthFactor = (0.46f + 0.44f * abs(cos(radYForShadow)).toFloat()).coerceIn(0.46f, 0.90f)

    Box(
        modifier = modifier
            .size(ringSize + 24.dp)
            .semantics { contentDescription = "Rapcha lifesaver ring" },
        contentAlignment = Alignment.Center
    ) {
        if (isLiveGlow && clampedGlow > 0.01f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val r = size.minDimension * (0.42f + 0.12f * clampedGlow)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            colorScheme.primary.copy(alpha = 0.34f + 0.25f * clampedGlow),
                            colorScheme.primaryContainer.copy(alpha = 0.18f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = r
                    ),
                    radius = r,
                    center = center
                )
            }
        }

        if (showFloorShadow) {
            SoftBlurredContactShadow(
                widthDp = ringSize * shadowWidthFactor,
                heightDp = (ringSize * 0.16f).coerceAtLeast(14.dp),
                alpha = if (isDark) 0.95f else 0.90f,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset { IntOffset(x = shadowShiftX.roundToInt(), y = 0) }
            )
        }

        if (ringBitmap != null && sliceBitmap != null) {
            Canvas(modifier = Modifier.size(ringSize)) {
                val dim = size.minDimension
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val bmpSize = ringBitmap.width.toFloat()
                val baseScale = dim / bmpSize

                val radX = Math.toRadians(rotationXDeg.toDouble())
                val radY = Math.toRadians(rotationYDeg.toDouble())
                val frontFacing = cos(radX) * cos(radY) >= 0.0

                // Plump solid rim thickness proportional to ring diameter (stays chunky at 90° edge-on)
                val halfThickPx = dim * 0.115f
                // Tight slice spacing (<1dp) so zero stepping or gaps appear at any angle
                val sliceCount = 24
                val nativeCanvas = drawContext.canvas.nativeCanvas

                for (i in 0..sliceCount) {
                    val norm = (i.toFloat() / sliceCount.toFloat()) * 2f - 1f // -1..+1
                    // Draw strictly back-to-front relative to viewer
                    val t = if (frontFacing) norm else -norm
                    val zLocal = t * halfThickPx

                    // Gentle rounded tubular shoulder profile so edge-on view looks plump & curved
                    val curve = sqrt((1f - t * t).coerceAtLeast(0f))
                    val profileScale = 0.955f + 0.045f * curve
                    val isOuterHeroFace = (i == sliceCount)

                    // Smooth glossy depth tint on middle slices; un-tinted original drawable on front/back face
                    slicePaint.colorFilter = if (isOuterHeroFace) {
                        null
                    } else {
                        val depthProgress = (i.toFloat() / sliceCount.toFloat())
                        val filterIdx = (depthProgress * (edgeFilters.size - 1)).roundToInt()
                            .coerceIn(0, edgeFilters.lastIndex)
                        edgeFilters[filterIdx]
                    }

                    // Apply true 3D perspective camera transform per slice along its local Z depth
                    camera.save()
                    camera.setLocation(0f, 0f, -18f)
                    camera.rotateZ(-rotationZDeg)
                    camera.rotateX(rotationXDeg)
                    camera.rotateY(rotationYDeg)
                    camera.translate(0f, 0f, -zLocal)
                    camera.getMatrix(matrix)
                    camera.restore()

                    val totalScale = baseScale * profileScale
                    matrix.preTranslate(-bmpSize * 0.5f, -bmpSize * 0.5f)
                    matrix.preScale(totalScale, totalScale)
                    matrix.postTranslate(cx, cy)

                    val bmpToDraw = if (isOuterHeroFace) ringBitmap else sliceBitmap
                    nativeCanvas.save()
                    nativeCanvas.concat(matrix)
                    nativeCanvas.drawBitmap(bmpToDraw, 0f, 0f, slicePaint)
                    nativeCanvas.restore()
                }
            }
        }
    }
}

