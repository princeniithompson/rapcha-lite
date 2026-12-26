package com.princeniithompson.rapcha.ui.screens.onboarding

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.princeniithompson.rapcha.data.ThemeRepository
import java.io.ByteArrayInputStream
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.json.JSONObject

private const val TAG = "RapchaOnboardingWeb"

internal const val ONBOARDING_ASSET_HOST = "appassets.androidplatform.net"
internal const val ONBOARDING_ASSET_PATH = "onboarding/rapcha_onboarding.html"
internal const val ONBOARDING_ASSET_URL_PATH = "/assets/$ONBOARDING_ASSET_PATH"
internal const val ONBOARDING_ASSET_URL = "https://$ONBOARDING_ASSET_HOST$ONBOARDING_ASSET_URL_PATH"
internal const val RAPCHA_BRIDGE_NAME = "RapchaBridge"
internal const val ONBOARDING_WEB_STEP_MIN = 0
internal const val ONBOARDING_WEB_STEP_MAX = 2

internal fun isOnboardingAssetUri(uri: Uri?): Boolean =
    uri != null &&
        uri.scheme.equals("https", ignoreCase = true) &&
        uri.host.equals(ONBOARDING_ASSET_HOST, ignoreCase = true) &&
        uri.path == ONBOARDING_ASSET_URL_PATH

internal fun interceptOnboardingAssetRequest(
    context: Context,
    uri: Uri?
): WebResourceResponse? {
    if (uri == null || !uri.host.equals(ONBOARDING_ASSET_HOST, ignoreCase = true)) {
        return null
    }
    if (uri.path == ONBOARDING_ASSET_URL_PATH) {
        return runCatching {
            val stream = context.applicationContext.assets.open(ONBOARDING_ASSET_PATH)
            WebResourceResponse(
                "text/html",
                "utf-8",
                200,
                "OK",
                mapOf("Cache-Control" to "no-store"),
                stream
            )
        }.onFailure { err ->
            Log.e(TAG, "Failed to open onboarding asset: $ONBOARDING_ASSET_PATH", err)
        }.getOrNull()
    }
    if (uri.path == "/favicon.ico") {
        return WebResourceResponse(
            "image/x-icon",
            null,
            204,
            "No Content",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )
    }
    return null
}

internal fun Color.toHexRgb(): String = String.format(Locale.US, "#%06X", 0xFFFFFF and toArgb())

internal data class OnboardingThemePayload(
    val theme: String,
    val background: String,
    val surface: String,
    val surfaceLow: String,
    val surfaceHigh: String,
    val onSurface: String,
    val onSurfaceVariant: String,
    val primary: String,
    val onPrimary: String,
    val primaryContainer: String,
    val onPrimaryContainer: String
) {
    fun toSetThemeJs(): String = "window.rapcha && window.rapcha.setTheme('$theme')"

    fun toSetColorsJs(): String =
        "window.rapcha && window.rapcha.setColors({" +
            "background:'$background'," +
            "surface:'$surface'," +
            "surfaceLow:'$surfaceLow'," +
            "surfaceHigh:'$surfaceHigh'," +
            "onSurface:'$onSurface'," +
            "onSurfaceVariant:'$onSurfaceVariant'," +
            "primary:'$primary'," +
            "onPrimary:'$onPrimary'," +
            "primaryContainer:'$primaryContainer'," +
            "onPrimaryContainer:'$onPrimaryContainer'" +
            "})"

    companion object {
        fun fromColorScheme(
            colorScheme: ColorScheme,
            isDarkTheme: Boolean
        ): OnboardingThemePayload = OnboardingThemePayload(
            theme = if (isDarkTheme) "dark" else "light",
            background = colorScheme.background.toHexRgb(),
            surface = colorScheme.surface.toHexRgb(),
            surfaceLow = colorScheme.surfaceContainerLow.toHexRgb(),
            surfaceHigh = colorScheme.surfaceContainerHigh.toHexRgb(),
            onSurface = colorScheme.onSurface.toHexRgb(),
            onSurfaceVariant = colorScheme.onSurfaceVariant.toHexRgb(),
            primary = colorScheme.primary.toHexRgb(),
            onPrimary = colorScheme.onPrimary.toHexRgb(),
            primaryContainer = colorScheme.primaryContainer.toHexRgb(),
            onPrimaryContainer = colorScheme.onPrimaryContainer.toHexRgb()
        )
    }
}

/**
 * The page address with the app's own colours, bar heights and step in it.
 * The page reads them BEFORE its first paint, so it never shows a wrong colour or jumps.
 */
internal fun buildOnboardingUrl(
    payload: OnboardingThemePayload,
    topDp: Int,
    bottomDp: Int,
    step: Int
): String {
    fun hex(color: String) = color.removePrefix("#")
    return ONBOARDING_ASSET_URL +
        "?theme=${payload.theme}" +
        "&background=${hex(payload.background)}" +
        "&surface=${hex(payload.surface)}" +
        "&surfaceLow=${hex(payload.surfaceLow)}" +
        "&surfaceHigh=${hex(payload.surfaceHigh)}" +
        "&onSurface=${hex(payload.onSurface)}" +
        "&onSurfaceVariant=${hex(payload.onSurfaceVariant)}" +
        "&primary=${hex(payload.primary)}" +
        "&onPrimary=${hex(payload.onPrimary)}" +
        "&primaryContainer=${hex(payload.primaryContainer)}" +
        "&onPrimaryContainer=${hex(payload.onPrimaryContainer)}" +
        "&top=${topDp.coerceAtLeast(0)}" +
        "&bottom=${bottomDp.coerceAtLeast(0)}" +
        "&step=${step.coerceIn(ONBOARDING_WEB_STEP_MIN, ONBOARDING_WEB_STEP_MAX)}"
}

/**
 * The picture of the closed wrapper. It is stored inside the page file, so there is only one picture to keep.
 * Compose shows it in the very first frame, while the WebView is still starting.
 */
internal object OnboardingPoster {
    private const val START = "<img id=\"poster\" src=\"data:image/webp;base64,"

    @Volatile
    private var picture: ImageBitmap? = null

    /** Call on a background thread a little earlier (app start, Settings page) to save some milliseconds. */
    fun warm(context: Context) {
        get(context)
    }

    @Synchronized
    fun get(context: Context): ImageBitmap? {
        picture?.let { return it }
        return runCatching {
            val page = context.applicationContext.assets.open(ONBOARDING_ASSET_PATH)
                .use { String(it.readBytes(), Charsets.ISO_8859_1) }
            val from = page.indexOf(START) + START.length
            require(from >= START.length) { "no poster in the page" }
            val bytes = Base64.decode(page.substring(from, page.indexOf('"', from)), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.onFailure { Log.w(TAG, "No onboarding poster", it) }.getOrNull().also { picture = it }
    }

    fun clear() {
        picture = null
    }
}

/** Same place and size as #poster in the page: 78.804 % of the width, centred at 42 % of the 3D stage. */
@Composable
private fun OnboardingPosterPicture(picture: ImageBitmap, topInsetDp: Int) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val stageTop = maxOf(14, topInsetDp + 8).dp + 48.dp
        val side = maxWidth * 0.78804f
        if (maxWidth / maxHeight < 9f / 16f) {
            Image(
                bitmap = picture,
                contentDescription = null,
                modifier = Modifier
                    .absoluteOffset(
                        x = (maxWidth - side) / 2,
                        y = stageTop + (maxHeight - stageTop) * 0.42f - side / 2
                    )
                    .size(side)
            )
        }
    }
}

internal fun buildSetInsetsJs(topDp: Int, bottomDp: Int): String =
    "window.rapcha && window.rapcha.setInsets({top:${topDp.coerceAtLeast(0)}, bottom:${bottomDp.coerceAtLeast(0)}})"

internal fun systemBarsInsetsDp(insets: WindowInsetsCompat, density: Float): Pair<Int, Int> {
    val safeDensity = if (density > 0f) density else 1f
    val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
    val topDp = (bars.top / safeDensity).roundToInt().coerceAtLeast(0)
    val bottomDp = (bars.bottom / safeDensity).roundToInt().coerceAtLeast(0)
    return topDp to bottomDp
}

internal fun buildSetStatusJs(bubble: Boolean, typing: Boolean): String =
    "window.rapcha && window.rapcha.setStatus({bubble:$bubble, typing:$typing})"

internal fun buildGoToJs(step: Int): String {
    val safeStep = step.coerceIn(ONBOARDING_WEB_STEP_MIN, ONBOARDING_WEB_STEP_MAX)
    return "window.rapcha && window.rapcha.goTo($safeStep)"
}

internal fun mapHapticConstant(type: String, sdkInt: Int = Build.VERSION.SDK_INT): Int =
    when (type) {
        "tick" -> HapticFeedbackConstants.CLOCK_TICK
        "confirm" -> if (sdkInt >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        "heavy" -> HapticFeedbackConstants.LONG_PRESS
        else -> HapticFeedbackConstants.CLOCK_TICK
    }

internal class RapchaBridge(
    private val onReady: () -> Unit,
    private val onStep: (Int) -> Unit,
    private val onHaptic: (String) -> Unit,
    private val onClose: () -> Unit,
    private val onRequestOverlay: () -> Unit,
    private val onRequestAccessibility: () -> Unit,
    private val onPermissionsDone: () -> Unit,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val onPainted: () -> Unit = {}
) {
    @Volatile
    var isDisposed: Boolean = false

    @JavascriptInterface
    fun onEvent(name: String, json: String) {
        if (isDisposed) return
        val payload = runCatching {
            if (json.isBlank()) JSONObject() else JSONObject(json)
        }.getOrElse { JSONObject() }

        mainHandler.post {
            if (isDisposed) return@post
            when (name) {
                "painted", "shown" -> onPainted()
                "ready" -> onReady()
                "step" -> {
                    val step = payload.optInt("step", -1)
                    if (step in ONBOARDING_WEB_STEP_MIN..ONBOARDING_WEB_STEP_MAX) {
                        onStep(step)
                    }
                }
                "haptic" -> {
                    val type = payload.optString("type", "tick")
                    onHaptic(type)
                }
                "close" -> onClose()
                "requestOverlay" -> onRequestOverlay()
                "requestAccessibility" -> onRequestAccessibility()
                "permissionsDone" -> onPermissionsDone()
            }
        }
    }
}

private class OnboardingWebViewHolder {
    var view: WebView? = null
    var isPageReady: Boolean = false
    var lastInsetsDp: Pair<Int, Int>? = null
}

/**
 * Full-screen edge-to-edge WebView host for the approved `rapcha_onboarding.html`
 * covering onboarding steps 1 to 3 (Pouch, Hello, Apps + permissions).
 *
 * Opening: frame 1 shows the stored picture of the wrapper, then the WebView starts behind it.
 * The page has its own copy of the picture at the same place, so the change cannot be seen.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun OnboardingWebViewStage(
    savedStep: Int,
    onStepChanged: (Int) -> Unit,
    hasOverlay: Boolean,
    hasTyping: Boolean,
    onRefreshAndGetStatus: () -> Pair<Boolean, Boolean>,
    onClose: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onPermissionsDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val isDarkTheme by ThemeRepository.isDarkTheme.collectAsState()
    val colorScheme = MaterialTheme.colorScheme
    val themePayload = remember(colorScheme, isDarkTheme) {
        OnboardingThemePayload.fromColorScheme(colorScheme, isDarkTheme)
    }
    val backgroundArgb = remember(themePayload.background) {
        runCatching { AndroidColor.parseColor(themePayload.background) }
            .getOrElse { colorScheme.background.toArgb() }
    }

    var retryNonce by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }

    val latestSavedStep by rememberUpdatedState(savedStep)
    val latestOnStepChanged by rememberUpdatedState(onStepChanged)
    val latestThemePayload by rememberUpdatedState(themePayload)
    val latestHasOverlay by rememberUpdatedState(hasOverlay)
    val latestHasTyping by rememberUpdatedState(hasTyping)
    val latestOnRefreshAndGetStatus by rememberUpdatedState(onRefreshAndGetStatus)
    val latestOnClose by rememberUpdatedState(onClose)
    val latestOnRequestOverlay by rememberUpdatedState(onRequestOverlay)
    val latestOnRequestAccessibility by rememberUpdatedState(onRequestAccessibility)
    val latestOnPermissionsDone by rememberUpdatedState(onPermissionsDone)

    val applyThemeAndColors: (WebView, OnboardingThemePayload) -> Unit = remember {
        { view, payload ->
            view.setBackgroundColor(
                runCatching { AndroidColor.parseColor(payload.background) }
                    .getOrElse { AndroidColor.TRANSPARENT }
            )
            // Send setTheme FIRST, then setColors per WIRING_FOR_AGENT.md.
            view.evaluateJavascript(payload.toSetThemeJs(), null)
            view.evaluateJavascript(payload.toSetColorsJs(), null)
        }
    }

    val syncReadyState: (WebView, OnboardingWebViewHolder) -> Unit = remember {
        { view, holder ->
            // Send setInsets, setTheme, setColors, setStatus, then goTo(savedStep) per WIRING_FOR_AGENT.md.
            val insetsDp = holder.lastInsetsDp ?: ViewCompat.getRootWindowInsets(view)?.let {
                systemBarsInsetsDp(it, view.resources.displayMetrics.density)
            }
            if (insetsDp != null) {
                holder.lastInsetsDp = insetsDp
                view.evaluateJavascript(buildSetInsetsJs(insetsDp.first, insetsDp.second), null)
            }
            applyThemeAndColors(view, latestThemePayload)
            val (bubble, typing) = latestOnRefreshAndGetStatus()
            view.evaluateJavascript(buildSetStatusJs(bubble, typing), null)
            val restoreStep = latestSavedStep.coerceIn(
                ONBOARDING_WEB_STEP_MIN,
                ONBOARDING_WEB_STEP_MAX
            )
            if (restoreStep > ONBOARDING_WEB_STEP_MIN) {
                view.evaluateJavascript(buildGoToJs(restoreStep), null)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .testTag("onboarding_webview_stage")
    ) {
        if (loadError != null) {
            OnboardingWebViewFallback(
                onRetry = {
                    loadError = null
                    retryNonce++
                },
                onContinue = {
                    latestOnPermissionsDone()
                },
                modifier = Modifier.fillMaxSize()
            )
            return@Box
        }

        key(retryNonce) {
            val holder = remember { OnboardingWebViewHolder() }
            var isPageReady by remember { mutableStateOf(false) }

            // First the picture of the wrapper, then the WebView: creating a WebView blocks the main thread,
            // so it must wait until the picture is on the screen.
            val context = LocalContext.current
            val density = LocalDensity.current
            val topInsetDp = (WindowInsets.systemBars.getTop(density) / density.density).roundToInt()
            val bottomInsetDp = (WindowInsets.systemBars.getBottom(density) / density.density).roundToInt()
            val poster = remember {
                if (savedStep == ONBOARDING_WEB_STEP_MIN) OnboardingPoster.get(context) else null
            }
            var startWebView by remember { mutableStateOf(false) }
            var pagePainted by remember { mutableStateOf(false) }
            var showPoster by remember { mutableStateOf(poster != null) }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                withFrameNanos { }
                startWebView = true
            }
            LaunchedEffect(pagePainted) {
                if (pagePainted) {
                    delay(250)
                    showPoster = false
                    OnboardingPoster.clear()
                }
            }

            val bridge = remember {
                RapchaBridge(
                    onReady = {
                        holder.isPageReady = true
                        isPageReady = true
                        loadError = null
                        holder.view?.let { view ->
                            syncReadyState(view, holder)
                        }
                    },
                    onStep = { step ->
                        latestOnStepChanged(step)
                    },
                    onHaptic = { type ->
                        holder.view?.performHapticFeedback(mapHapticConstant(type))
                    },
                    onClose = {
                        latestOnClose()
                    },
                    onRequestOverlay = {
                        latestOnRequestOverlay()
                    },
                    onRequestAccessibility = {
                        latestOnRequestAccessibility()
                    },
                    onPermissionsDone = {
                        latestOnPermissionsDone()
                    },
                    onPainted = {
                        pagePainted = true
                    }
                )
            }

            // Re-send theme and dynamic colors whenever light/dark mode or wallpaper colors change.
            LaunchedEffect(isPageReady, themePayload) {
                if (isPageReady) {
                    holder.view?.let { view ->
                        applyThemeAndColors(view, themePayload)
                    }
                }
            }

            // Keep chips synchronized whenever permission state updates (e.g. Accessibility connects after resume).
            LaunchedEffect(isPageReady, hasOverlay, hasTyping) {
                if (isPageReady) {
                    holder.view?.evaluateJavascript(buildSetStatusJs(hasOverlay, hasTyping), null)
                }
            }

            // Keep WebView paused/resumed with the screen lifecycle and refresh permission status on ON_RESUME.
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    val view = holder.view ?: return@LifecycleEventObserver
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> {
                            view.onResume()
                            if (isPageReady) {
                                val (bubble, typing) = latestOnRefreshAndGetStatus()
                                view.evaluateJavascript(buildSetStatusJs(bubble, typing), null)
                            }
                        }
                        Lifecycle.Event.ON_PAUSE -> {
                            view.onPause()
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            // Release the WebView cleanly when leaving onboarding steps 1 to 3.
            DisposableEffect(Unit) {
                onDispose {
                    bridge.isDisposed = true
                    holder.isPageReady = false
                    isPageReady = false
                    val view = holder.view
                    holder.view = null
                    destroyOnboardingWebView(view)
                }
            }

            // Step 1 or 2 back press steps back inside the WebView instead of closing the app.
            BackHandler(enabled = savedStep > ONBOARDING_WEB_STEP_MIN) {
                val prevStep = (savedStep - 1).coerceAtLeast(ONBOARDING_WEB_STEP_MIN)
                latestOnStepChanged(prevStep)
                holder.view?.evaluateJavascript(buildGoToJs(prevStep), null)
            }

            if (startWebView) AndroidView(
                factory = { context ->
                    val created = runCatching {
                        WebView(context).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            // Keep default LAYER_TYPE_NONE so Chromium composites directly into the
                            // hardware-accelerated window (explicit LAYER_TYPE_HARDWARE blanks WebGL
                            // inside Compose AndroidView on virtual devices / streaming emulators).
                            setBackgroundColor(backgroundArgb)
                            isHapticFeedbackEnabled = true
                            isVerticalScrollBarEnabled = false
                            isHorizontalScrollBarEnabled = false
                            overScrollMode = View.OVER_SCROLL_NEVER

                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                allowFileAccess = false
                                allowContentAccess = false
                                setSupportZoom(false)
                                builtInZoomControls = false
                                displayZoomControls = false
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                    if (consoleMessage != null) {
                                        val msg = "${consoleMessage.message()} (${consoleMessage.lineNumber()})"
                                        when (consoleMessage.messageLevel()) {
                                            ConsoleMessage.MessageLevel.ERROR -> Log.e(TAG, msg)
                                            ConsoleMessage.MessageLevel.WARNING -> Log.w(TAG, msg)
                                            else -> Log.d(TAG, msg)
                                        }
                                    }
                                    return true
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? =
                                    interceptOnboardingAssetRequest(context, request?.url)

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = !isOnboardingAssetUri(request?.url)

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (view == null || bridge.isDisposed) return
                                    view.evaluateJavascript(
                                        "(function(){return typeof window.rapcha==='object'&&window.rapcha!==null;})()"
                                    ) { result ->
                                        if (bridge.isDisposed) return@evaluateJavascript
                                        if (result == "true") {
                                            if (!isPageReady) {
                                                holder.isPageReady = true
                                                isPageReady = true
                                                syncReadyState(view, holder)
                                            }
                                        } else if (isOnboardingAssetUri(url?.let(Uri::parse))) {
                                            Log.e(TAG, "Onboarding page loaded without window.rapcha (WebGL/JS error)")
                                            loadError = "script_init_failed"
                                        }
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        val desc = error?.description?.toString().orEmpty()
                                        Log.e(TAG, "WebView main frame error: $desc")
                                        loadError = desc.ifBlank { "load_error" }
                                    }
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    val crashed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        detail?.didCrash() == true
                                    } else {
                                        true
                                    }
                                    Log.e(TAG, "WebView render process gone (didCrash=$crashed)")
                                    bridge.isDisposed = true
                                    holder.isPageReady = false
                                    isPageReady = false
                                    holder.view = null
                                    destroyOnboardingWebView(view)
                                    loadError = "render_process_gone"
                                    return true
                                }
                            }

                            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                                val dp = systemBarsInsetsDp(insets, view.resources.displayMetrics.density)
                                val changed = holder.lastInsetsDp != dp
                                holder.lastInsetsDp = dp
                                if (holder.isPageReady && changed && !bridge.isDisposed) {
                                    (view as? WebView)?.evaluateJavascript(
                                        buildSetInsetsJs(dp.first, dp.second),
                                        null
                                    )
                                }
                                insets
                            }

                            holder.view = this
                            addJavascriptInterface(bridge, RAPCHA_BRIDGE_NAME)
                            holder.lastInsetsDp = topInsetDp to bottomInsetDp
                            loadUrl(
                                buildOnboardingUrl(latestThemePayload, topInsetDp, bottomInsetDp, latestSavedStep)
                            )
                            post {
                                if (!bridge.isDisposed) {
                                    ViewCompat.requestApplyInsets(this)
                                }
                            }
                            onResume()
                        }
                    }.onFailure { err ->
                        Log.e(TAG, "Failed to create onboarding WebView", err)
                        loadError = err.message ?: "webview_init_failed"
                    }.getOrNull()

                    created ?: View(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(backgroundArgb)
                    }
                },
                update = { view ->
                    view.setBackgroundColor(backgroundArgb)
                    if (view is WebView && holder.view == null && !bridge.isDisposed) {
                        holder.view = view
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            if (showPoster && poster != null) OnboardingPosterPicture(poster, topInsetDp)
        }
    }
}

private fun destroyOnboardingWebView(view: WebView?) {
    if (view == null) return
    runCatching {
        ViewCompat.setOnApplyWindowInsetsListener(view, null)
        view.removeJavascriptInterface(RAPCHA_BRIDGE_NAME)
        view.stopLoading()
        view.loadUrl("about:blank")
        view.onPause()
        view.clearHistory()
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }
}

@Composable
private fun OnboardingWebViewFallback(
    onRetry: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .background(colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Couldn't load intro",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onRetry,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_webview_retry_button")
            ) {
                Text("Retry")
            }
            TextButton(
                onClick = onContinue,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_webview_continue_button")
            ) {
                Text("Continue")
            }
        }
    }
}
