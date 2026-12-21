package com.princeniithompson.rapcha.ui.screens.onboarding

import android.app.ActivityManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.filament.Engine
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.View
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.FilamentInstance
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.utils.Utils
import io.github.sceneview.Scene
import io.github.sceneview.SceneView
import io.github.sceneview.environment.Environment
import io.github.sceneview.loaders.EnvironmentLoader
import io.github.sceneview.loaders.MaterialLoader
import io.github.sceneview.loaders.ModelLoader
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.node.LightNode
import io.github.sceneview.node.ModelNode
import io.github.sceneview.rememberCameraNode
import io.github.sceneview.rememberRenderer
import io.github.sceneview.rememberScene
import io.github.sceneview.rememberView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TAG = "OnboardingFilament3D"
private const val ASSET_LIFESAVER_RING = "models/lifesaver_ring.glb"
private const val ASSET_APP_PUCK = "models/app_puck.glb"

/**
 * Detects Android emulators / cloud virtual devices so Filament selects driver-safe GL settings
 * (no risky MSAA 4x on translucent HDR FBOs or RGBA16F attachments that abort on SwiftShader).
 */
private fun readSystemProperty(name: String): String {
    return runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val get = cls.getMethod("get", String::class.java, String::class.java)
        (get.invoke(null, name, "") as? String).orEmpty()
    }.getOrDefault("")
}

private fun isLikelyEmulator(): Boolean {
    val fingerprint = Build.FINGERPRINT.orEmpty()
    val model = Build.MODEL.orEmpty()
    val hardware = Build.HARDWARE.orEmpty()
    val product = Build.PRODUCT.orEmpty()
    val device = Build.DEVICE.orEmpty()
    val board = Build.BOARD.orEmpty()
    val manufacturer = Build.MANUFACTURER.orEmpty()
    val brand = Build.BRAND.orEmpty()

    // Virtually all cloud virtual devices / AVDs run x86 or x86_64 ABIs; real phones use ARM/ARM64.
    val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
    if (primaryAbi.startsWith("x86", ignoreCase = true)) {
        return true
    }

    if (readSystemProperty("ro.boot.qemu") == "1" ||
        readSystemProperty("ro.kernel.qemu") == "1" ||
        readSystemProperty("ro.boot.virtual_device") == "1"
    ) {
        return true
    }

    val characteristics = readSystemProperty("ro.build.characteristics")
    if (characteristics.contains("emulator", ignoreCase = true)) {
        return true
    }

    val eglDriver = readSystemProperty("ro.hardware.egl")
    if (eglDriver.contains("swiftshader", ignoreCase = true) ||
        eglDriver.contains("emulation", ignoreCase = true) ||
        eglDriver.contains("angle", ignoreCase = true) ||
        eglDriver.contains("mesa", ignoreCase = true) ||
        eglDriver.contains("virgl", ignoreCase = true) ||
        eglDriver.contains("llvmpipe", ignoreCase = true) ||
        eglDriver.contains("lavapipe", ignoreCase = true)
    ) {
        return true
    }

    val vulkanDriver = readSystemProperty("ro.hardware.vulkan")
    if (vulkanDriver.contains("pastel", ignoreCase = true) ||
        vulkanDriver.contains("swiftshader", ignoreCase = true) ||
        vulkanDriver.contains("lavapipe", ignoreCase = true) ||
        vulkanDriver.contains("virtio", ignoreCase = true) ||
        vulkanDriver.contains("ranchu", ignoreCase = true) ||
        vulkanDriver.contains("goldfish", ignoreCase = true)
    ) {
        return true
    }

    val bootHardware = readSystemProperty("ro.boot.hardware")
    if (bootHardware.contains("cutf", ignoreCase = true) ||
        bootHardware.contains("ranchu", ignoreCase = true) ||
        bootHardware.contains("goldfish", ignoreCase = true) ||
        bootHardware.contains("virtio", ignoreCase = true) ||
        bootHardware.contains("crosvm", ignoreCase = true)
    ) {
        return true
    }

    return fingerprint.startsWith("generic", ignoreCase = true) ||
        fingerprint.startsWith("unknown", ignoreCase = true) ||
        fingerprint.contains("emulator", ignoreCase = true) ||
        fingerprint.contains("vsoc", ignoreCase = true) ||
        fingerprint.contains("cutf", ignoreCase = true) ||
        fingerprint.contains("cuttlefish", ignoreCase = true) ||
        fingerprint.contains("cf_x86", ignoreCase = true) ||
        fingerprint.contains("cf_arm", ignoreCase = true) ||
        fingerprint.contains("aosp_cf", ignoreCase = true) ||
        fingerprint.contains("sdk_gphone", ignoreCase = true) ||
        fingerprint.contains("redroid", ignoreCase = true) ||
        fingerprint.contains("waydroid", ignoreCase = true) ||
        model.contains("google_sdk", ignoreCase = true) ||
        model.contains("Emulator", ignoreCase = true) ||
        model.contains("Android SDK built for", ignoreCase = true) ||
        model.contains("sdk_gphone", ignoreCase = true) ||
        model.contains("Cuttlefish", ignoreCase = true) ||
        model.contains("redroid", ignoreCase = true) ||
        hardware.contains("goldfish", ignoreCase = true) ||
        hardware.contains("ranchu", ignoreCase = true) ||
        hardware.contains("cutf", ignoreCase = true) ||
        hardware.contains("vsoc", ignoreCase = true) ||
        hardware.contains("virtio", ignoreCase = true) ||
        hardware.contains("crosvm", ignoreCase = true) ||
        hardware.contains("vbox", ignoreCase = true) ||
        board.contains("goldfish", ignoreCase = true) ||
        board.contains("ranchu", ignoreCase = true) ||
        board.contains("cutf", ignoreCase = true) ||
        board.contains("vsoc", ignoreCase = true) ||
        board.contains("virtio", ignoreCase = true) ||
        device.contains("vsoc", ignoreCase = true) ||
        device.contains("emu", ignoreCase = true) ||
        device.contains("cutf", ignoreCase = true) ||
        device.contains("cf_", ignoreCase = true) ||
        device.contains("redroid", ignoreCase = true) ||
        device.startsWith("generic", ignoreCase = true) ||
        product.contains("sdk_gphone", ignoreCase = true) ||
        product.contains("sdk_x86", ignoreCase = true) ||
        product.contains("google_sdk", ignoreCase = true) ||
        product.contains("vbox86", ignoreCase = true) ||
        product.contains("emulator", ignoreCase = true) ||
        product.contains("simulator", ignoreCase = true) ||
        product.contains("vsoc", ignoreCase = true) ||
        product.contains("cf_x86", ignoreCase = true) ||
        product.contains("cf_arm", ignoreCase = true) ||
        product.contains("aosp_cf", ignoreCase = true) ||
        product.contains("cutf", ignoreCase = true) ||
        product.contains("redroid", ignoreCase = true) ||
        manufacturer.contains("Genymotion", ignoreCase = true) ||
        (brand.startsWith("generic", ignoreCase = true) && device.startsWith("generic", ignoreCase = true))
}

private fun supportsOpenGlEs3(context: Context): Boolean {
    return runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = am?.deviceConfigurationInfo ?: return false
        info.reqGlEsVersion >= 0x00030000
    }.getOrDefault(false)
}

/**
 * Shared Filament engine, studio lighting rig, cached .glb model buffers,
 * and 8 crisp anti-aliased app icon textures.
 *
 * Uses Filament's own isolated backend EGL context (`Engine.create()`) instead of binding
 * a shared context onto Android's UI main thread, avoiding Compose/HWUI EGL conflicts.
 * Created once after the first onboarding frame and destroyed cleanly when onboarding ends.
 */
@Stable
internal class OnboardingFilamentResources(
    val engine: Engine,
    val modelLoader: ModelLoader,
    val materialLoader: MaterialLoader,
    val environmentLoader: EnvironmentLoader,
    val indirectLight: IndirectLight,
    val environment: Environment,
    private val ringBuffer: ByteBuffer,
    private val puckBuffer: ByteBuffer,
    val appIconTextures: Map<VideoOrbitApp, Texture>,
    val iconSampler: TextureSampler
) {
    private var released = false

    /** Creates a fresh, independent lifesaver ring asset from the in-memory buffer. */
    fun createRingAsset(): FilamentAsset? {
        if (released) return null
        ringBuffer.rewind()
        return runCatching { modelLoader.createModel(ringBuffer) }.getOrNull()
    }

    /** Creates N independent app puck instances sharing one GPU mesh buffer, each with its own icon texture. */
    fun createPuckInstances(apps: List<VideoOrbitApp>): Pair<FilamentAsset, List<FilamentInstance>>? {
        if (released || apps.isEmpty()) return null
        puckBuffer.rewind()
        val instances = runCatching { modelLoader.createInstancedModel(puckBuffer, apps.size) }
            .getOrNull()
            ?.takeIf { it.size == apps.size }
            ?: return null
        instances.forEachIndexed { index, instance ->
            val texture = appIconTextures[apps[index]]
            if (texture != null) {
                applyFrontFaceIconTexture(instance, texture, iconSampler)
            }
        }
        return instances.first().asset to instances
    }

    fun destroyAssetSafely(asset: FilamentAsset?) {
        if (released || asset == null) return
        runCatching { modelLoader.destroyModel(asset) }
    }

    fun release() {
        if (released) return
        released = true
        runCatching { engine.flushAndWait() }
        runCatching { OnboardingAppIconTextures.destroyAll(engine, appIconTextures) }
        runCatching { engine.destroyIndirectLight(indirectLight) }
        runCatching { modelLoader.destroy() }
        runCatching { materialLoader.destroy() }
        runCatching { environmentLoader.destroy() }
        runCatching { engine.destroy() }
    }
}

/**
 * Applies each app's crisp 512x512 icon texture onto the FrontFace material instance of app_puck.glb.
 */
private fun applyFrontFaceIconTexture(
    instance: FilamentInstance,
    texture: Texture,
    sampler: TextureSampler
) {
    val materials = instance.materialInstances
    val target = materials.firstOrNull { mat ->
        val name = mat.name
        name.contains("front", ignoreCase = true) || name.contains("icon", ignoreCase = true)
    } ?: materials.lastOrNull()

    if (target != null && target.material.hasParameter("baseColorMap")) {
        target.setParameter("baseColorMap", texture, sampler)
    } else {
        materials.forEach { mat ->
            if (mat.material.hasParameter("baseColorMap")) {
                mat.setParameter("baseColorMap", texture, sampler)
                return
            }
        }
    }
}

/**
 * Initializes the shared Filament engine cleanly AFTER the first frame paints so app launch
 * is instantaneous and never blocks `onCreate` before the window exists.
 * Returns null gracefully when OpenGL ES 3.0 or native Filament libraries are unavailable.
 */
@Composable
internal fun rememberOnboardingFilamentResources(): OnboardingFilamentResources? {
    val context = LocalContext.current
    var resources by remember(context) { mutableStateOf<OnboardingFilamentResources?>(null) }

    LaunchedEffect(context) {
        if (resources == null) {
            resources = createOnboardingFilamentResourcesSafely(context)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            resources?.release()
            resources = null
        }
    }
    return resources
}

private fun readAssetToDirectBuffer(context: Context, path: String): ByteBuffer {
    val bytes = context.assets.open(path).use { it.readBytes() }
    return ByteBuffer.allocateDirect(bytes.size)
        .order(ByteOrder.LITTLE_ENDIAN)
        .apply {
            put(bytes)
            rewind()
        }
}

private fun createOnboardingFilamentResourcesSafely(context: Context): OnboardingFilamentResources? {
    if (!supportsOpenGlEs3(context)) {
        Log.w(TAG, "Device does not report OpenGL ES 3.0 support; using Compose 3D fallback")
        return null
    }
    // Cloud virtual devices (SwiftShader / software GLES) frequently crash natively (SIGABRT) inside
    // Filament's offscreen backend or EGL context init. Keep real phones on full Filament 3D.
    if (isLikelyEmulator()) {
        Log.i(TAG, "Virtual device detected; using safe Compose 3D fallback to prevent native GL crashes")
        return null
    }

    return try {
        val ringBuffer = readAssetToDirectBuffer(context, ASSET_LIFESAVER_RING)
        val puckBuffer = readAssetToDirectBuffer(context, ASSET_APP_PUCK)

        Gltfio.init()
        Filament.init()
        Utils.init()

        // Let Filament create its own dedicated EGL context on its backend worker thread
        val engine = Engine.create()
        val modelLoader = SceneView.createModelLoader(engine, context)
        val materialLoader = SceneView.createMaterialLoader(engine, context)
        val environmentLoader = SceneView.createEnvironmentLoader(engine, context)

        // Pure 3-band SH soft-box irradiance (no IBLPrefilter offscreen HDR cubemap shader passes)
        val (environment, indirectLight) = createSoftStudioEnvironment(engine)
        val appIconTextures = OnboardingAppIconTextures.createAll(engine)
        val iconSampler = TextureSampler(
            TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
            TextureSampler.MagFilter.LINEAR,
            TextureSampler.WrapMode.CLAMP_TO_EDGE
        )

        Log.i(TAG, "Filament 3D engine initialized cleanly")
        OnboardingFilamentResources(
            engine = engine,
            modelLoader = modelLoader,
            materialLoader = materialLoader,
            environmentLoader = environmentLoader,
            indirectLight = indirectLight,
            environment = environment,
            ringBuffer = ringBuffer,
            puckBuffer = puckBuffer,
            appIconTextures = appIconTextures,
            iconSampler = iconSampler
        )
    } catch (t: Throwable) {
        Log.w(TAG, "Filament 3D unavailable; falling back to Compose renderer", t)
        null
    }
}

/**
 * 3-band spherical harmonics soft-box photography studio environment:
 * bright warm overhead softbox + soft cool studio walls + gentle white floor bounce.
 * Runs in <0.01ms with zero offscreen FBOs or shader compiles.
 */
private fun createSoftStudioEnvironment(engine: Engine): Pair<Environment, IndirectLight> {
    val sh = floatArrayOf(
        // Band 0 (DC bright creamy ambient studio base)
        0.78f, 0.80f, 0.84f,
        // Band 1: L1,-1 (Y - overhead softbox brighter above, soft bounce below)
        0.28f, 0.29f, 0.30f,
        // Band 1: L1,0 (Z - gentle front fill facing viewer)
        0.24f, 0.25f, 0.27f,
        // Band 1: L1,1 (X - subtle key light warmth from upper-left)
        -0.12f, -0.11f, -0.10f,
        // Band 2 (soft studio shaping lobes)
        0.04f, 0.04f, 0.05f,
        0.05f, 0.05f, 0.06f,
        0.06f, 0.06f, 0.07f,
        -0.03f, -0.03f, -0.02f,
        0.02f, 0.02f, 0.03f
    )

    val indirectLight = IndirectLight.Builder()
        .irradiance(3, sh)
        .intensity(29_000f)
        .build(engine)

    return Environment(indirectLight = indirectLight, skybox = null) to indirectLight
}

/**
 * Configures every Filament View & Renderer for clean glossy studio quality:
 * - Translucent background (seamless over M3 light/dark surface)
 * - Hardware MSAA 4x anti-aliasing
 * - Full native screen density (dynamic resolution disabled)
 * - Medium HDR color buffer (R11F_G11F_B10F, universally supported across mobile GPUs)
 */
internal fun configureStudioFilamentView(view: View, renderer: Renderer) {
    view.blendMode = View.BlendMode.TRANSLUCENT
    view.multiSampleAntiAliasingOptions = View.MultiSampleAntiAliasingOptions().apply {
        enabled = true
        sampleCount = 4
    }
    view.dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
        enabled = false
    }
    view.antiAliasing = View.AntiAliasing.NONE
    view.renderQuality = View.RenderQuality().apply {
        hdrColorBuffer = View.QualityLevel.MEDIUM
    }
    renderer.clearOptions = Renderer.ClearOptions().apply {
        clear = true
        clearColor = floatArrayOf(0f, 0f, 0f, 0f)
    }
}

/**
 * Makes a translucent SceneView float cleanly over Compose background & soft blurred shadows.
 */
internal fun configureTranslucentSceneViewSurface(sceneView: SceneView) {
    runCatching {
        if (!sceneView.isAttachedToWindow) {
            sceneView.setZOrderOnTop(true)
            sceneView.holder.setFormat(PixelFormat.TRANSLUCENT)
        }
    }
}

/**
 * Consistent studio lighting rig shared by the lifesaver ring AND the 8 orbiting app pucks:
 * 1. Warm-white key light (upper-front-left) — strong glossy plastic catchlight
 * 2. Cool-white fill light (lower-front-right) — lifts underside shading
 * 3. Soft rim light (upper-rear) — outlines silhouette during 360° spin
 */
internal fun createStudioKeyLight(engine: Engine): LightNode {
    return LightNode(
        engine = engine,
        type = LightManager.Type.DIRECTIONAL,
        apply = {
            color(1.0f, 0.99f, 0.97f)
            intensity(70_000f)
            direction(-0.36f, -0.58f, -0.73f)
            castShadows(false)
        }
    )
}

internal fun createStudioFillLight(engine: Engine): LightNode {
    return LightNode(
        engine = engine,
        type = LightManager.Type.DIRECTIONAL,
        apply = {
            color(0.91f, 0.96f, 1.0f)
            intensity(32_000f)
            direction(0.50f, 0.34f, -0.80f)
            castShadows(false)
        }
    )
}

internal fun createStudioRimLight(engine: Engine): LightNode {
    return LightNode(
        engine = engine,
        type = LightManager.Type.DIRECTIONAL,
        apply = {
            color(0.95f, 0.98f, 1.0f)
            intensity(24_000f)
            direction(0.24f, -0.55f, 0.80f)
            castShadows(false)
        }
    )
}

/**
 * Tracks whether the host Lifecycle is currently resumed so 3D rendering pauses when hidden.
 */
@Composable
internal fun rememberIsLifecycleActive(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isActive by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            isActive = when (event) {
                Lifecycle.Event.ON_RESUME -> true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> false
                else -> lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return isActive
}

/**
 * Soft blurred radial contact shadow ellipse for underneath the 3D lifesaver ring.
 */
@Composable
internal fun SoftBlurredContactShadow(
    widthDp: Dp,
    heightDp: Dp,
    alpha: Float,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.luminance() < 0.5f
    val peakAlpha = (if (isDark) 0.46f else 0.18f) * alpha.coerceIn(0f, 1f)
    val baseColor = if (isDark) Color.Black else colorScheme.onSurface

    Canvas(modifier = modifier.size(width = widthDp, height = heightDp)) {
        val radiusX = size.width * 0.5f
        val radiusY = size.height * 0.5f
        if (radiusX <= 0f || radiusY <= 0f || peakAlpha <= 0.002f) return@Canvas
        val scaleY = radiusY / radiusX
        scale(scaleX = 1f, scaleY = scaleY, pivot = Offset(radiusX, radiusY)) {
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to baseColor.copy(alpha = peakAlpha),
                        0.38f to baseColor.copy(alpha = peakAlpha * 0.62f),
                        0.72f to baseColor.copy(alpha = peakAlpha * 0.20f),
                        1.0f to Color.Transparent
                    ),
                    center = Offset(radiusX, radiusY),
                    radius = radiusX
                ),
                radius = radiusX,
                center = Offset(radiusX, radiusY)
            )
        }
    }
}

/**
 * Real Filament 3D lifesaver ring composable used identically on every onboarding stage.
 * Renders the smooth 128x64 torus with soft glossy plastic PBR material, MSAA 4x, full density,
 * soft studio lighting, and a soft blurred contact shadow underneath.
 * Falls back transparently to [ExtrudedLifesaverRing3D] if Filament is unavailable.
 */
@Composable
internal fun RapchaLifesaverRing3D(
    ringSize: Dp,
    rotationXDeg: Float,
    rotationYDeg: Float,
    filamentResources: OnboardingFilamentResources?,
    modifier: Modifier = Modifier,
    rotationZDeg: Float = 0f,
    showFloorShadow: Boolean = true
) {
    if (filamentResources == null) {
        ExtrudedLifesaverRing3D(
            ringSize = ringSize,
            rotationXDeg = rotationXDeg,
            rotationYDeg = rotationYDeg,
            rotationZDeg = rotationZDeg,
            showFloorShadow = showFloorShadow,
            modifier = modifier
        )
        return
    }

    val density = LocalDensity.current
    val isLifecycleActive = rememberIsLifecycleActive()
    val viewportSize = ringSize + 24.dp

    val view = rememberView(filamentResources.engine)
    val renderer = rememberRenderer(filamentResources.engine)
    remember(view, renderer) {
        configureStudioFilamentView(view, renderer)
        true
    }
    val filamentScene = rememberScene(filamentResources.engine)
    val cameraNode = rememberCameraNode(filamentResources.engine) {
        position = Position(0f, 0f, 3.25f)
        lookAt(Position(0f, 0f, 0f))
        focalLength = 35.0
    }

    val mainLightNode = remember(filamentResources) { createStudioKeyLight(filamentResources.engine) }
    val fillLightNode = remember(filamentResources) { createStudioFillLight(filamentResources.engine) }
    val rimLightNode = remember(filamentResources) { createStudioRimLight(filamentResources.engine) }

    val ringPair = remember(filamentResources) {
        val asset = filamentResources.createRingAsset() ?: return@remember null
        val node = ModelNode(
            modelInstance = asset.instance,
            autoAnimate = false,
            scaleToUnits = null
        ).apply {
            scale = Scale(1.0f, 1.0f, 1.0f)
            position = Position(0f, 0f, 0f)
        }
        asset to node
    }

    DisposableEffect(filamentResources, mainLightNode, fillLightNode, rimLightNode, ringPair) {
        onDispose {
            runCatching { ringPair?.second?.destroy() }
            filamentResources.destroyAssetSafely(ringPair?.first)
            runCatching { mainLightNode.destroy() }
            runCatching { fillLightNode.destroy() }
            runCatching { rimLightNode.destroy() }
        }
    }

    val ringNode = ringPair?.second
    ringNode?.rotation = Rotation(x = -rotationXDeg, y = rotationYDeg, z = rotationZDeg)

    val radY = Math.toRadians(rotationYDeg.toDouble())
    val shadowShiftX = with(density) { (ringSize.toPx() * 0.06f * sin(radY)).toFloat() }
    val shadowWidthFactor = (0.46f + 0.44f * abs(cos(radY)).toFloat()).coerceIn(0.46f, 0.90f)

    Box(
        modifier = modifier
            .size(viewportSize)
            .semantics { contentDescription = "Rapcha lifesaver ring" },
        contentAlignment = Alignment.Center
    ) {
        if (showFloorShadow) {
            SoftBlurredContactShadow(
                widthDp = ringSize * shadowWidthFactor,
                heightDp = (ringSize * 0.16f).coerceAtLeast(14.dp),
                alpha = 0.95f,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset { IntOffset(x = shadowShiftX.roundToInt(), y = 0) }
            )
        }

        if (ringNode != null) {
            val childNodes = remember(fillLightNode, rimLightNode, ringNode) {
                listOf(fillLightNode, rimLightNode, ringNode)
            }
            Scene(
                modifier = Modifier.fillMaxSize(),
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
                        ringNode.rotation = Rotation(x = -rotationXDeg, y = rotationYDeg, z = rotationZDeg)
                    }
                }
            )
        }
    }
}
