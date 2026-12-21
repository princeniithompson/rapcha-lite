package com.princeniithompson.rapcha.ui.screens.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Exact 8 applications shown in the reference video orbiting around Rapcha's 3D lifesaver ring.
 */
internal enum class VideoOrbitApp(val label: String) {
    TINDER("Tinder"),
    YOUTUBE("YouTube"),
    INSTAGRAM("Instagram"),
    CHROME("Chrome"),
    DOCS("Docs"),
    WHATSAPP("WhatsApp"),
    GMAIL("Gmail"),
    TELEGRAM("Telegram")
}

// Clock-face order matching the reference video (evenly spaced every 45°), with Telegram replacing Maps
private val CLOCK_ORBIT_APPS = listOf(
    VideoOrbitApp.TINDER,     // 12:00 (-90°)
    VideoOrbitApp.YOUTUBE,    //  1:30 (-45°)
    VideoOrbitApp.INSTAGRAM,  //  3:00 (  0°)
    VideoOrbitApp.CHROME,     //  4:30 (+45°)
    VideoOrbitApp.DOCS,       //  6:00 (+90°)
    VideoOrbitApp.WHATSAPP,   //  7:30 (+135°)
    VideoOrbitApp.GMAIL,      //  9:00 (+180°)
    VideoOrbitApp.TELEGRAM    // 10:30 (+225°)
)

/**
 * Faithful recreation of the Joyride permissions stage orbital hero, adapted with Rapcha's
 * standalone 3D tubular lifesaver ring in the center:
 * - Clean, rock-steady flat clock-face ring of 8 evenly spaced (45°) chunky 3D rounded app tiles.
 * - Tiles NEVER collide, clump, fold sideways, or overlap the center lifesaver ring.
 * - Tiles smoothly orbit counter-clockwise at a calm, hypnotic pace (~17°/s); dragging the outer
 *   ring area spins the wheel clockwise/counter-clockwise around center with smooth inertia.
 * - Each tile renders as a thick, smooth 3D extruded rounded puck whose shaded side thickness
 *   naturally points away from the viewer's vanishing point at center (radial perspective).
 * - Center 3D lifesaver ring sits boldly & calmly facing the user at rest; dragging directly on
 *   the ring spins ONLY the ring freely in 360° — releasing smoothly springs it straight back
 *   to its crisp, upright hero pose ("once I leave it, it stays like this").
 * - Entrance shows the standalone ring alone briefly (~300ms), then bursts all 8 tiles outward
 *   along their exact 45° rays with staggered spring settle.
 */
@Composable
internal fun OrbitingApps3DStage(
    stageSize: Dp,
    modifier: Modifier = Modifier,
    ringSize: Dp = 140.dp,
    filamentResources: OnboardingFilamentResources? = null
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val reduceMotion = rememberReduceMotionEnabled()
    val isLifecycleActive = rememberIsLifecycleActive()
    val scope = rememberCoroutineScope()

    // Standalone center lifesaver ring: calm upright rest pose, free 360° drag, smooth spring-back
    val restX = -8f
    val restY = 10f
    val ringController = rememberDrag3DController(
        initialRotX = restX,
        initialRotY = restY,
        maxTiltX = 360f,
        maxTiltY = 360f,
        springBackX = true,
        springBackY = true,
        restRotX = restX,
        restRotY = restY
    )

    // Clean clock-face orbital angle (degrees) + smooth user drag inertia
    var orbitAngleDeg by remember { mutableFloatStateOf(0f) }
    var angularVelocityDegPerSec by remember { mutableFloatStateOf(-17f) }
    var isDraggingOrbit by remember { mutableStateOf(false) }

    // Constant calm counter-clockwise orbit that pauses when screen is not visible
    LaunchedEffect(reduceMotion, isLifecycleActive) {
        if (reduceMotion || !isLifecycleActive) return@LaunchedEffect
        val cruiseVel = -17f
        var lastNanos = 0L
        while (true) {
            val dt = withFrameNanos { now ->
                val step = if (lastNanos == 0L) 0f else ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = now
                step
            }
            if (dt > 0f && !isDraggingOrbit) {
                orbitAngleDeg = (orbitAngleDeg + angularVelocityDegPerSec * dt) % 360f
                val blend = (dt * 2.2f).coerceIn(0f, 1f)
                angularVelocityDegPerSec += (cruiseVel - angularVelocityDegPerSec) * blend
            }
        }
    }

    // Ring-alone-first entrance: standalone ring renders immediately,
    // then after a short beat the 8 tiles spring smoothly outward along their exact 45° rays
    val tileReveals = remember {
        List(CLOCK_ORBIT_APPS.size) { Animatable(if (reduceMotion) 1f else 0f) }
    }
    val tilePopScales = remember { List(CLOCK_ORBIT_APPS.size) { Animatable(1f) } }
    val tileSpinNudges = remember { List(CLOCK_ORBIT_APPS.size) { Animatable(0f) } }

    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            tileReveals.forEach { it.snapTo(1f) }
        } else {
            delay(300L)
            tileReveals.forEachIndexed { idx, anim ->
                launch {
                    delay(idx * 36L)
                    anim.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = 0.70f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            }
        }
    }

    val handleTileTap: (Int) -> Unit = { idx ->
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            launch {
                tilePopScales[idx].animateTo(
                    targetValue = 1.22f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessHigh
                    )
                )
                tilePopScales[idx].animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.68f,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
            launch {
                tileSpinNudges[idx].animateTo(32f, spring(stiffness = Spring.StiffnessHigh))
                delay(70L)
                tileSpinNudges[idx].animateTo(0f, spring(dampingRatio = 0.64f, stiffness = Spring.StiffnessMediumLow))
            }
        }
    }

    val handleCenterTap: () -> Unit = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            ringController.rotY.animateTo(
                targetValue = restY + 34f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh)
            )
            ringController.rotY.animateTo(
                targetValue = restY,
                animationSpec = spring(dampingRatio = 0.64f, stiffness = Spring.StiffnessMediumLow)
            )
        }
    }

    BoxWithConstraints(
        modifier = modifier.size(stageSize),
        contentAlignment = Alignment.Center
    ) {
        val actualStageDp = min(maxWidth, maxHeight).coerceAtLeast(240.dp)
        val tileSizeDp = (actualStageDp * 0.178f).coerceIn(48.dp, 64.dp)
        val orbitRadiusDp = (actualStageDp * 0.365f)
        val effectiveRingDp = min(ringSize, actualStageDp * 0.415f)
        val orbitRadiusPx = with(density) { orbitRadiusDp.toPx() }
        val centerPx = with(density) { actualStageDp.toPx() * 0.5f }

        Box(
            modifier = Modifier
                .size(actualStageDp)
                .pointerInput(reduceMotion, centerPx) {
                    var lastAngleRad = 0f
                    var lastDeltaDeg = 0f
                    detectDragGestures(
                        onDragStart = { offset ->
                            isDraggingOrbit = true
                            lastAngleRad = atan2(offset.y - centerPx, offset.x - centerPx)
                            lastDeltaDeg = 0f
                        },
                        onDragEnd = {
                            isDraggingOrbit = false
                            if (!reduceMotion && abs(lastDeltaDeg) > 0.2f) {
                                angularVelocityDegPerSec = (lastDeltaDeg * 42f).coerceIn(-220f, 220f)
                            }
                        },
                        onDragCancel = {
                            isDraggingOrbit = false
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val currAngleRad = atan2(change.position.y - centerPx, change.position.x - centerPx)
                            var deltaRad = currAngleRad - lastAngleRad
                            while (deltaRad > PI) deltaRad -= (2.0 * PI).toFloat()
                            while (deltaRad < -PI) deltaRad += (2.0 * PI).toFloat()
                            val deltaDeg = Math.toDegrees(deltaRad.toDouble()).toFloat()
                            lastAngleRad = currAngleRad
                            lastDeltaDeg = deltaDeg
                            orbitAngleDeg = (orbitAngleDeg + deltaDeg) % 360f
                        }
                    )
                }
                .testTag("onboarding_3d_apps_orbit"),
            contentAlignment = Alignment.Center
        ) {
            if (filamentResources != null) {
                // Soft blurred contact shadow beneath the center 3D ring
                val radY = Math.toRadians(ringController.rotY.value.toDouble())
                val shadowShiftX = with(density) { (effectiveRingDp.toPx() * 0.05f * sin(radY)).toFloat() }
                val shadowWidthFactor = (0.46f + 0.44f * abs(cos(radY)).toFloat()).coerceIn(0.46f, 0.90f)
                SoftBlurredContactShadow(
                    widthDp = effectiveRingDp * shadowWidthFactor,
                    heightDp = (effectiveRingDp * 0.14f).coerceAtLeast(12.dp),
                    alpha = 0.72f,
                    modifier = Modifier.offset {
                        IntOffset(
                            x = shadowShiftX.roundToInt(),
                            y = with(density) { (effectiveRingDp * 0.50f).roundToPx() }
                        )
                    }
                )

                // Single shared Filament Scene: hardware Z-buffer sorts tiles passing behind/in front of the ring
                FilamentOrbitScene(
                    filamentResources = filamentResources,
                    orbitAngleDeg = orbitAngleDeg,
                    ringRotXDeg = ringController.rotX.value,
                    ringRotYDeg = ringController.rotY.value,
                    tileReveals = tileReveals.map { it.value },
                    tilePopScales = tilePopScales.map { it.value },
                    tileSpinNudges = tileSpinNudges.map { it.value },
                    isLifecycleActive = isLifecycleActive,
                    modifier = Modifier.fillMaxSize()
                )

                // Transparent semantic/tap targets synced to the exact projected 3D tile positions
                val camZ = 5.25f
                val halfWorld = 1.80f
                val worldOrbitR = 1.28f
                CLOCK_ORBIT_APPS.forEachIndexed { index, app ->
                    val reveal = tileReveals[index].value
                    if (reveal > 0.05f) {
                        val slotDeg = -90f + index * 45f + orbitAngleDeg
                        val slotRad = Math.toRadians(slotDeg.toDouble())
                        val cosA = cos(slotRad).toFloat()
                        val sinA = sin(slotRad).toFloat()
                        val worldX = cosA * worldOrbitR * reveal
                        val worldY = -sinA * worldOrbitR * reveal
                        val worldZ = sinA * 0.42f * reveal
                        val proj = camZ / (camZ - worldZ)
                        val xPx = (worldX * proj / halfWorld) * centerPx
                        val yPx = (-worldY * proj / halfWorld) * centerPx

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
                                .size(tileSizeDp.coerceAtLeast(48.dp))
                                .semantics { contentDescription = app.label }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { handleTileTap(index) }
                                )
                                .testTag("orbit_app_${app.name.lowercase()}")
                        )
                    }
                }
            } else {
                // Fallback Compose renderer (used only on headless JVM tests without Filament)
                CLOCK_ORBIT_APPS.forEachIndexed { index, app ->
                    val reveal = tileReveals[index].value
                    if (reveal > 0.02f) {
                        val slotDeg = -90f + index * 45f + orbitAngleDeg
                        val slotRad = Math.toRadians(slotDeg.toDouble())
                        val cosA = cos(slotRad).toFloat()
                        val sinA = sin(slotRad).toFloat()

                        val xPx = cosA * orbitRadiusPx * reveal
                        val yPx = sinA * orbitRadiusPx * reveal

                        ChunkyAppPuck3D(
                            app = app,
                            tileSize = tileSizeDp,
                            dirFromCenterX = cosA,
                            dirFromCenterY = sinA,
                            popScale = tilePopScales[index].value * reveal.coerceIn(0f, 1.12f),
                            spinNudgeY = tileSpinNudges[index].value,
                            revealAlpha = (reveal * 1.45f).coerceIn(0f, 1f),
                            onTap = { handleTileTap(index) },
                            modifier = Modifier.offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
                        )
                    }
                }

                ExtrudedLifesaverRing3D(
                    ringSize = effectiveRingDp,
                    rotationXDeg = ringController.rotX.value,
                    rotationYDeg = ringController.rotY.value,
                    showFloorShadow = false
                )
            }

            // Center 360° drag/tap hit box controlling ONLY the standalone lifesaver ring
            Box(
                modifier = Modifier
                    .size(effectiveRingDp + 18.dp)
                    .drag3DRotate(
                        controller = ringController,
                        reduceMotion = reduceMotion,
                        sensitivity = 0.72f
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = handleCenterTap
                    )
                    .semantics { contentDescription = "Rapcha lifesaver ring" }
                    .testTag("onboarding_standalone_3d_ring")
            )
        }
    }
}

/**
 * Real Filament Scene containing Rapcha's smooth 128x64 lifesaver ring AND all 8 puffy 3D app pucks.
 * Uses MSAA 4x, full screen density, identical studio lighting, and true hardware Z-ordering.
 */
@Composable
private fun FilamentOrbitScene(
    filamentResources: OnboardingFilamentResources,
    orbitAngleDeg: Float,
    ringRotXDeg: Float,
    ringRotYDeg: Float,
    tileReveals: List<Float>,
    tilePopScales: List<Float>,
    tileSpinNudges: List<Float>,
    isLifecycleActive: Boolean,
    modifier: Modifier = Modifier
) {
    val view = io.github.sceneview.rememberView(filamentResources.engine)
    val renderer = io.github.sceneview.rememberRenderer(filamentResources.engine)
    remember(view, renderer) {
        configureStudioFilamentView(view, renderer)
        true
    }
    val filamentScene = io.github.sceneview.rememberScene(filamentResources.engine)
    val cameraNode = io.github.sceneview.rememberCameraNode(filamentResources.engine) {
        position = io.github.sceneview.math.Position(0f, 0f, 5.25f)
        lookAt(io.github.sceneview.math.Position(0f, 0f, 0f))
        focalLength = 35.0
    }

    val mainLightNode = remember(filamentResources) { createStudioKeyLight(filamentResources.engine) }
    val fillLightNode = remember(filamentResources) { createStudioFillLight(filamentResources.engine) }
    val rimLightNode = remember(filamentResources) { createStudioRimLight(filamentResources.engine) }

    val ringPair = remember(filamentResources) {
        val asset = filamentResources.createRingAsset() ?: return@remember null
        val node = io.github.sceneview.node.ModelNode(
            modelInstance = asset.instance,
            autoAnimate = false,
            scaleToUnits = null
        ).apply {
            scale = io.github.sceneview.math.Scale(0.88f, 0.88f, 0.88f)
            position = io.github.sceneview.math.Position(0f, 0f, 0f)
        }
        asset to node
    }

    val puckBundle = remember(filamentResources) {
        val (asset, instances) = filamentResources.createPuckInstances(CLOCK_ORBIT_APPS)
            ?: return@remember null
        val nodes = instances.map { instance ->
            io.github.sceneview.node.ModelNode(
                modelInstance = instance,
                autoAnimate = false,
                scaleToUnits = null
            )
        }
        asset to nodes
    }

    val ringNode = ringPair?.second
    val puckNodes = puckBundle?.second ?: emptyList()

    androidx.compose.runtime.DisposableEffect(
        filamentResources, mainLightNode, fillLightNode, rimLightNode, ringPair, puckBundle
    ) {
        onDispose {
            runCatching { ringPair?.second?.destroy() }
            filamentResources.destroyAssetSafely(ringPair?.first)
            puckBundle?.second?.forEach { node -> runCatching { node.destroy() } }
            filamentResources.destroyAssetSafely(puckBundle?.first)
            runCatching { mainLightNode.destroy() }
            runCatching { fillLightNode.destroy() }
            runCatching { rimLightNode.destroy() }
        }
    }

    val worldOrbitR = 1.28f
    val basePuckScale = 0.62f

    // Sync live 3D transforms for center ring & all 8 puffy app pucks
    val applyTransforms: () -> Unit = {
        ringNode?.rotation = io.github.sceneview.math.Rotation(
            x = -ringRotXDeg,
            y = ringRotYDeg,
            z = 0f
        )
        puckNodes.forEachIndexed { index, node ->
            val reveal = tileReveals.getOrElse(index) { 1f }
            val pop = tilePopScales.getOrElse(index) { 1f }
            val spinNudge = tileSpinNudges.getOrElse(index) { 0f }

            val slotDeg = -90f + index * 45f + orbitAngleDeg
            val slotRad = Math.toRadians(slotDeg.toDouble())
            val cosA = cos(slotRad).toFloat()
            val sinA = sin(slotRad).toFloat()

            // Slight depth weave so lower tiles float softly forward and upper tiles tuck behind
            node.position = io.github.sceneview.math.Position(
                x = cosA * worldOrbitR * reveal,
                y = -sinA * worldOrbitR * reveal,
                z = sinA * 0.42f * reveal
            )
            // Gentle radial face tilt toward viewer at center + interactive tap spin nudge
            node.rotation = io.github.sceneview.math.Rotation(
                x = -sinA * 12f,
                y = -cosA * 18f + spinNudge,
                z = 0f
            )
            val s = (basePuckScale * pop * reveal.coerceIn(0f, 1.12f)).coerceAtLeast(0.001f)
            node.scale = io.github.sceneview.math.Scale(s, s, s)
            node.isVisible = reveal > 0.02f
        }
    }

    applyTransforms()

    val childNodes = remember(fillLightNode, rimLightNode, ringNode, puckNodes) {
        buildList {
            add(fillLightNode)
            add(rimLightNode)
            if (ringNode != null) add(ringNode)
            addAll(puckNodes)
        }
    }

    io.github.sceneview.Scene(
        modifier = modifier,
        engine = filamentResources.engine,
        view = view,
        renderer = renderer,
        scene = filamentScene,
        modelLoader = filamentResources.modelLoader,
        materialLoader = filamentResources.materialLoader,
        environmentLoader = filamentResources.environmentLoader,
        mainLightNode = mainLightNode,
        environment = filamentResources.environment,
        cameraNode = cameraNode,
        childNodes = childNodes,
        isOpaque = false,
        onViewCreated = {
            configureTranslucentSceneViewSurface(this)
        },
        onFrame = {
            if (isLifecycleActive) {
                applyTransforms()
            }
        }
    )
}

/**
 * Thick, smooth, genuinely 3D rounded-square app puck matching the tactile ceramic-block aesthetic
 * of the reference video:
 * - Soft ambient drop shadow anchored behind the extruded side.
 * - Multi-step shaded 3D side extrusion pointing radially outward from center (subtle wide-angle lens feel).
 * - Crisp top beveled rim highlight + bold full-bleed vector app emblem centered on the face.
 */
@Composable
private fun ChunkyAppPuck3D(
    app: VideoOrbitApp,
    tileSize: Dp,
    dirFromCenterX: Float,
    dirFromCenterY: Float,
    popScale: Float,
    spinNudgeY: Float,
    revealAlpha: Float,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.luminance() < 0.5f
    val density = LocalDensity.current

    // Pure white glossy puck face in light mode; lifted clean tonal surface in dark mode
    val faceColor = if (isDark) colorScheme.surfaceContainerHighest else Color.White
    val sideLight = if (isDark) Color(0xFF3E4552) else Color(0xFFE7EBF0)
    val sideDark = if (isDark) Color(0xFF232832) else Color(0xFFC2CAD6)
    val borderColor = if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.06f)
    val shadowBase = if (isDark) Color.Black.copy(alpha = 0.50f) else Color(0xFF102A43).copy(alpha = 0.16f)

    // Subtle radial 3D perspective tilt: tiles naturally angle softly toward the viewer at center
    val tiltY = (-dirFromCenterX * 13f) + spinNudgeY
    val tiltX = (dirFromCenterY * 11f)
    val extrudeDp = tileSize * 0.14f
    val canvasPadDp = extrudeDp + 10.dp
    val cameraDist = 11f * density.density

    Box(
        modifier = modifier
            .size(tileSize + 6.dp)
            .graphicsLayer {
                scaleX = popScale
                scaleY = popScale
                alpha = revealAlpha
                rotationX = tiltX
                rotationY = tiltY
                cameraDistance = cameraDist
            }
            .semantics { contentDescription = app.label }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onTap
            )
            .testTag("orbit_app_${app.name.lowercase()}"),
        contentAlignment = Alignment.Center
    ) {
        // Single requiredSize Canvas so parent Box never coerces dimensions and icon stays 100% dead-center on the face
        Canvas(modifier = Modifier.requiredSize(tileSize + canvasPadDp * 2)) {
            val tilePx = tileSize.toPx()
            val faceCorner = tilePx * 0.28f
            val depthPx = extrudeDp.toPx()

            // Extrusion shifts slightly outward away from screen center + downward light bias
            val extX = dirFromCenterX * depthPx * 0.85f
            val extY = dirFromCenterY * depthPx * 0.72f + depthPx * 0.36f

            val faceTopLeft = Offset(
                x = (size.width - tilePx) * 0.5f - extX * 0.28f,
                y = (size.height - tilePx) * 0.5f - extY * 0.28f
            )
            val puckSize = Size(tilePx, tilePx)
            val cr = CornerRadius(faceCorner, faceCorner)

            // 1. Soft ambient floating shadow underneath/behind the puck
            val shadowTopLeft = Offset(faceTopLeft.x + extX * 1.15f, faceTopLeft.y + extY * 1.15f + depthPx * 0.45f)
            drawRoundRect(
                color = shadowBase.copy(alpha = shadowBase.alpha * 0.55f),
                topLeft = shadowTopLeft - Offset(depthPx * 0.2f, depthPx * 0.1f),
                size = Size(tilePx + depthPx * 0.4f, tilePx + depthPx * 0.4f),
                cornerRadius = CornerRadius(faceCorner * 1.12f, faceCorner * 1.12f)
            )
            drawRoundRect(
                color = shadowBase,
                topLeft = shadowTopLeft,
                size = puckSize,
                cornerRadius = cr
            )

            // 2. Smooth 10-layer solid 3D extruded rounded-square block side (zero jagged steps!)
            val layers = 10
            for (i in layers downTo 1) {
                val t = i.toFloat() / layers.toFloat()
                val shadeColor = lerpColor(sideLight, sideDark, t)
                drawRoundRect(
                    color = shadeColor,
                    topLeft = Offset(faceTopLeft.x + extX * t, faceTopLeft.y + extY * t),
                    size = puckSize,
                    cornerRadius = cr
                )
            }

            // 3. Crisp bright front face of the rounded 3D puck
            drawRoundRect(
                color = faceColor,
                topLeft = faceTopLeft,
                size = puckSize,
                cornerRadius = cr
            )

            // Subtle upper-left specular bevel highlight along the face rim
            drawRoundRect(
                color = borderColor,
                topLeft = faceTopLeft,
                size = puckSize,
                cornerRadius = cr,
                style = Stroke(width = 1.dp.toPx())
            )

            // 4. Crisp vector app emblem drawn strictly centered inside the EXACT faceTopLeft/tilePx bounds
            val iconSizePx = tilePx * 0.64f
            val iconLeft = faceTopLeft.x + (tilePx - iconSizePx) * 0.5f
            val iconTop = faceTopLeft.y + (tilePx - iconSizePx) * 0.5f
            translate(left = iconLeft, top = iconTop) {
                drawVideoAppIcon(app, iconSizePx)
            }
        }
    }
}

private fun lerpColor(start: Color, stop: Color, fraction: Float): Color {
    val t = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (stop.red - start.red) * t,
        green = start.green + (stop.green - start.green) * t,
        blue = start.blue + (stop.blue - start.blue) * t,
        alpha = start.alpha + (stop.alpha - start.alpha) * t
    )
}

/**
 * Crisp native vector brand emblems for all 8 orbiting apps,
 * optically centered inside the exact [0..s, 0..s] square bounds.
 */
private fun DrawScope.drawVideoAppIcon(app: VideoOrbitApp, s: Float) {
    val cx = s * 0.5f
    val cy = s * 0.5f

    when (app) {
        VideoOrbitApp.WHATSAPP -> {
            val green = Color(0xFF25D366)
            val r = s * 0.42f
            drawCircle(color = green, radius = r, center = Offset(cx, s * 0.49f))
            val tail = Path().apply {
                moveTo(s * 0.21f, s * 0.72f)
                lineTo(s * 0.11f, s * 0.91f)
                lineTo(s * 0.34f, s * 0.84f)
                close()
            }
            drawPath(tail, color = green)
            // Symmetrical handset centered cleanly inside the WhatsApp circle
            val handset = Path().apply {
                moveTo(s * 0.35f, s * 0.33f)
                quadraticTo(s * 0.31f, s * 0.50f, s * 0.48f, s * 0.63f)
                quadraticTo(s * 0.59f, s * 0.70f, s * 0.67f, s * 0.62f)
            }
            drawPath(
                handset,
                color = Color.White,
                style = Stroke(width = s * 0.135f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        VideoOrbitApp.INSTAGRAM -> {
            val sunset = Brush.linearGradient(
                colors = listOf(Color(0xFFF58529), Color(0xFFE1306C), Color(0xFFFCBF49)),
                start = Offset(s * 0.08f, s * 0.92f),
                end = Offset(s * 0.92f, s * 0.08f)
            )
            drawRoundRect(
                brush = sunset,
                topLeft = Offset(s * 0.06f, s * 0.06f),
                size = Size(s * 0.88f, s * 0.88f),
                cornerRadius = CornerRadius(s * 0.26f)
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(s * 0.23f, s * 0.23f),
                size = Size(s * 0.54f, s * 0.54f),
                cornerRadius = CornerRadius(s * 0.15f),
                style = Stroke(width = s * 0.078f)
            )
            drawCircle(
                color = Color.White,
                radius = s * 0.135f,
                center = Offset(cx, cy),
                style = Stroke(width = s * 0.078f)
            )
            drawCircle(
                color = Color.White,
                radius = s * 0.044f,
                center = Offset(s * 0.65f, s * 0.35f)
            )
        }

        VideoOrbitApp.YOUTUBE -> {
            drawRoundRect(
                color = Color(0xFFFF0000),
                topLeft = Offset(s * 0.04f, s * 0.18f),
                size = Size(s * 0.92f, s * 0.64f),
                cornerRadius = CornerRadius(s * 0.20f)
            )
            // Optically balanced white play triangle
            val play = Path().apply {
                moveTo(s * 0.405f, s * 0.355f)
                lineTo(s * 0.665f, cy)
                lineTo(s * 0.405f, s * 0.645f)
                close()
            }
            drawPath(play, color = Color.White)
        }

        VideoOrbitApp.CHROME -> {
            val r = s * 0.44f
            drawArc(
                color = Color(0xFFEA4335),
                startAngle = -150f,
                sweepAngle = 120f,
                useCenter = true,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f)
            )
            drawArc(
                color = Color(0xFFFBBC05),
                startAngle = -30f,
                sweepAngle = 120f,
                useCenter = true,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f)
            )
            drawArc(
                color = Color(0xFF34A853),
                startAngle = 90f,
                sweepAngle = 120f,
                useCenter = true,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f)
            )
            drawCircle(color = Color.White, radius = r * 0.50f, center = Offset(cx, cy))
            drawCircle(color = Color(0xFF4285F4), radius = r * 0.37f, center = Offset(cx, cy))
        }

        VideoOrbitApp.GMAIL -> {
            val stroke = s * 0.16f
            val leftX = s * 0.15f
            val rightX = s * 0.85f
            val topY = s * 0.27f
            val bottomY = s * 0.73f
            drawLine(
                color = Color(0xFF4285F4),
                start = Offset(leftX, bottomY),
                end = Offset(leftX, topY),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color(0xFF34A853),
                start = Offset(rightX, bottomY),
                end = Offset(rightX, topY),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            val mPath = Path().apply {
                moveTo(leftX, topY + s * 0.02f)
                lineTo(cx, s * 0.56f)
                lineTo(rightX, topY + s * 0.02f)
            }
            drawPath(
                mPath,
                color = Color(0xFFEA4335),
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawLine(
                color = Color(0xFFFBBC05),
                start = Offset(rightX, topY),
                end = Offset(rightX, topY + s * 0.12f),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }

        VideoOrbitApp.DOCS -> {
            // Exact horizontal center: 0.19..0.81 (mid = 0.50), vertical center: 0.08..0.92 (mid = 0.50)
            val docPath = Path().apply {
                moveTo(s * 0.19f, s * 0.08f)
                lineTo(s * 0.61f, s * 0.08f)
                lineTo(s * 0.81f, s * 0.28f)
                lineTo(s * 0.81f, s * 0.92f)
                lineTo(s * 0.19f, s * 0.92f)
                close()
            }
            drawPath(docPath, color = Color(0xFF4285F4))
            val fold = Path().apply {
                moveTo(s * 0.61f, s * 0.08f)
                lineTo(s * 0.61f, s * 0.28f)
                lineTo(s * 0.81f, s * 0.28f)
                close()
            }
            drawPath(fold, color = Color(0xFFAECBFB))
            listOf(0.46f to 0.69f, 0.60f to 0.69f, 0.74f to 0.55f).forEach { (yFrac, endX) ->
                drawLine(
                    color = Color.White,
                    start = Offset(s * 0.31f, s * yFrac),
                    end = Offset(s * endX, s * yFrac),
                    strokeWidth = s * 0.07f,
                    cap = StrokeCap.Round
                )
            }
        }

        VideoOrbitApp.TELEGRAM -> {
            // Classic crisp Telegram sky-blue circle with optically centered white paper airplane
            val tgGrad = Brush.verticalGradient(
                colors = listOf(Color(0xFF37AEE2), Color(0xFF1E96C8)),
                startY = s * 0.06f,
                endY = s * 0.94f
            )
            drawCircle(brush = tgGrad, radius = s * 0.44f, center = Offset(cx, cy))

            // Main bright white plane wing body
            val planeBody = Path().apply {
                moveTo(s * 0.71f, s * 0.31f)
                lineTo(s * 0.22f, s * 0.50f)
                lineTo(s * 0.40f, s * 0.56f)
                lineTo(s * 0.63f, s * 0.39f)
                lineTo(s * 0.46f, s * 0.59f)
                lineTo(s * 0.61f, s * 0.70f)
                close()
            }
            drawPath(planeBody, color = Color.White)

            // Subtle crisp lower wing fold shadow for real depth
            val wingFold = Path().apply {
                moveTo(s * 0.40f, s * 0.56f)
                lineTo(s * 0.43f, s * 0.69f)
                lineTo(s * 0.49f, s * 0.62f)
                close()
            }
            drawPath(wingFold, color = Color(0xFFD0E8F5))
        }

        VideoOrbitApp.TINDER -> {
            val flameGrad = Brush.verticalGradient(
                colors = listOf(Color(0xFFFF7854), Color(0xFFFD297B)),
                startY = s * 0.09f,
                endY = s * 0.91f
            )
            // Balanced flame centered cleanly on (0.50, 0.50)
            val flame = Path().apply {
                moveTo(cx, s * 0.91f)
                cubicTo(s * 0.16f, s * 0.87f, s * 0.16f, s * 0.48f, s * 0.37f, s * 0.30f)
                quadraticTo(s * 0.36f, s * 0.45f, s * 0.46f, s * 0.48f)
                cubicTo(s * 0.51f, s * 0.31f, s * 0.48f, s * 0.16f, s * 0.51f, s * 0.09f)
                cubicTo(s * 0.81f, s * 0.28f, s * 0.84f, s * 0.82f, cx, s * 0.91f)
                close()
            }
            drawPath(flame, brush = flameGrad)
        }
    }
}
