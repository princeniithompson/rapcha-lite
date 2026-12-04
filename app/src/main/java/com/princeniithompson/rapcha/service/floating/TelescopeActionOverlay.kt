package com.princeniithompson.rapcha.service.floating

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.UUID
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.abs
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Spellcheck
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.data.FloatingTextActionsClient
import com.princeniithompson.rapcha.data.ModuleItem
import com.princeniithompson.rapcha.data.PersonaStreamResult
import com.princeniithompson.rapcha.data.ReplyIntent
import com.princeniithompson.rapcha.data.ReplyLength
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ReplyPersonaGeminiClient
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.data.TargetLanguageItem
import com.princeniithompson.rapcha.data.TextActionRequest
import com.princeniithompson.rapcha.data.TextActionResult
import com.princeniithompson.rapcha.data.ToneItem
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.screens.CuratedIconCatalog
import com.princeniithompson.rapcha.ui.screens.ItemBadgeGlyph
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Pure execution policy for floating bar taps:
 * - Grammar & Custom Modules execute immediately.
 * - Translate, Reply, and Tone ONLY open their sub-option chips and wait for an explicit chip tap.
 */
internal object TelescopeExecutionPolicy {
    const val PINNED_PERSONA_PREFIX = "pinned_persona:"

    fun pinnedBarIdFor(personaId: String): String = "$PINNED_PERSONA_PREFIX$personaId"

    fun personaIdFromPinnedBarId(barId: String?): String? =
        barId?.takeIf { it.startsWith(PINNED_PERSONA_PREFIX) }?.removePrefix(PINNED_PERSONA_PREFIX)

    fun executesImmediatelyOnTap(moduleId: String): Boolean {
        if (moduleId.startsWith(PINNED_PERSONA_PREFIX)) return false
        return when (moduleId) {
            ToneRepository.MODULE_TRANSLATE,
            ToneRepository.MODULE_REPLY,
            ToneRepository.MODULE_TONE -> false
            else -> true
        }
    }
}

internal data class PendingPersonaCommit(
    val generationId: Long,
    val personaId: String,
    val incomingMessage: String,
    val intent: ReplyIntent,
    val generatedReply: String,
    val promptTokenCount: Int?
)

internal data class TelescopeActionUiState(
    val sourceText: String = "",
    val isMultiSelectActive: Boolean = false,
    val selectedMessageCount: Int = 1,
    val activeModuleId: String? = null,
    val selectedLanguageId: String? = null,
    val selectedReplyLength: ReplyLength? = null,
    val activePersonaId: String? = null,
    val enteredPersonaFromReplySubMenu: Boolean = false,
    val selectedPersonaIntent: ReplyIntent? = null,
    val selectedToneId: String? = null,
    val cardTitle: String = "",
    val isLoading: Boolean = false,
    val resultText: String? = null,
    val errorMessage: String? = null
)

/**
 * In-memory snapshot of an accidentally dismissed Telescope result card (neither Copied nor
 * Inserted). Held strictly for at most 5 seconds so tapping "Restore" reopens the exact card
 * without ever touching the user's clipboard.
 */
internal data class TelescopeActionRestoreSnapshot(
    val id: String,
    val uiState: TelescopeActionUiState,
    val lastRequest: TextActionRequest?,
    val lastPersonaRun: Pair<String, ReplyIntent>?,
    val pendingPersonaCommit: PendingPersonaCommit?,
    val dock: ActionBarDock,
    val windowY: Int?,
    val createdAtElapsedMs: Long
)

/**
 * Compact, non-focus-stealing, vertically draggable floating workspace anchored above (or below)
 * the highlighted text. Works cleanly on phones and tablets and supports Multi-Select mode.
 *
 * Strictly lazy: creates its ComposeView + LifecycleOwner only when shown, and disposes both
 * completely on dismiss so idle RAM overhead is zero on low-end devices.
 */
internal class TelescopeActionOverlay(
    private val context: Context,
    private val onInsertText: (String) -> Unit,
    private val onEnterMultiSelect: () -> Unit = {},
    private val onUnhandledResultDismissed: (TelescopeActionRestoreSnapshot) -> Unit = {},
    private val onDismissed: () -> Unit
) {
    companion object {
        private const val TAG = "TelescopeActionOverlay"
        private const val ESTIMATED_BAR_HEIGHT_DP = 76f
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lifecycleOwner: FloatingOverlayLifecycleOwner? = null
    private var rootContainer: FrameLayout? = null
    private var windowLp: WindowManager.LayoutParams? = null
    private var composeView: ComposeView? = null
    private var scope: CoroutineScope? = null
    private var activeJob: Job? = null

    private val uiState = MutableStateFlow(TelescopeActionUiState())
    private var lastRequest: TextActionRequest? = null
    private var lastPersonaRun: Pair<String, ReplyIntent>? = null
    private var pendingPersonaCommit: PendingPersonaCommit? = null
    private var lastCommittedGenerationId: Long = -1L
    private var generationCounter: Long = 0L
    private var isDraggingBar = false
    private var isPlayingPullHint = false
    private var lastMeasuredHeightPx = 0
    private var currentDock: ActionBarDock = ActionBarDock.TOP
    private var activeTopBarClearancePx: Int = 0
    private var pullHintAnimator: ValueAnimator? = null
    private var pullHintRunnable: Runnable? = null
    private var resultExplicitlyHandled: Boolean = false

    val isShowing: Boolean
        get() = rootContainer != null

    @SuppressLint("ClickableViewAccessibility")
    fun show(targetText: String, targetBounds: Rect) {
        dismiss(notifyCaller = false)
        resultExplicitlyHandled = false
        ToneRepository.init(context)
        ReplyPersonaRepository.init(context)

        val density = context.resources.displayMetrics.density
        val (_, screenHeight) = resolveScreenSizePx()
        val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
        val estBarHeightPx = (ESTIMATED_BAR_HEIGHT_DP * density).toInt()

        uiState.value = TelescopeActionUiState(
            sourceText = targetText,
            isMultiSelectActive = false,
            selectedMessageCount = if (targetText.isNotBlank()) 1 else 0
        )

        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        val smartDock = TelescopeOverlayLayoutMath.resolveSmartDock(
            targetBounds = targetBounds,
            screenHeightPx = screenHeight
        )
        currentDock = smartDock
        activeTopBarClearancePx = 0
        val initialY = TelescopeOverlayLayoutMath.computeSmartDockedY(
            dock = smartDock,
            windowHeightPx = estBarHeightPx,
            screenHeightPx = screenHeight,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            multiSelectTopClearancePx = 0
        )
        attachFreshWindow(initialY = initialY, playPullHint = true)
    }

    /**
     * Reopens an accidentally dismissed Telescope result card with its exact generated output,
     * selected action/persona metadata, retry state, and vertical placement intact.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun restore(snapshot: TelescopeActionRestoreSnapshot) {
        dismiss(notifyCaller = false)
        resultExplicitlyHandled = false
        ToneRepository.init(context)
        ReplyPersonaRepository.init(context)

        uiState.value = snapshot.uiState.copy(
            isLoading = false,
            isMultiSelectActive = false
        )
        lastRequest = snapshot.lastRequest
        lastPersonaRun = snapshot.lastPersonaRun
        pendingPersonaCommit = snapshot.pendingPersonaCommit

        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        currentDock = snapshot.dock
        activeTopBarClearancePx = 0

        val initialY = snapshot.windowY ?: run {
            val density = context.resources.displayMetrics.density
            val (_, screenHeight) = resolveScreenSizePx()
            val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
            val estBarHeightPx = (ESTIMATED_BAR_HEIGHT_DP * density).toInt()
            TelescopeOverlayLayoutMath.computeSmartDockedY(
                dock = snapshot.dock,
                windowHeightPx = estBarHeightPx,
                screenHeightPx = screenHeight,
                topInsetPx = topInset,
                bottomInsetPx = bottomInset,
                multiSelectTopClearancePx = 0
            )
        }
        attachFreshWindow(initialY = initialY, playPullHint = false)
    }

    internal fun currentUiStateForTest(): TelescopeActionUiState = uiState.value

    internal fun setStateForTest(state: TelescopeActionUiState, handled: Boolean = false) {
        uiState.value = state
        resultExplicitlyHandled = handled
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachFreshWindow(initialY: Int, playPullHint: Boolean = false) {
        val wm = windowManager ?: return
        val density = context.resources.displayMetrics.density
        val (screenWidth, _) = resolveScreenSizePx()
        val estBarHeightPx = (ESTIMATED_BAR_HEIGHT_DP * density).toInt()

        val owner = FloatingOverlayLifecycleOwner().apply {
            onCreate()
            onStart()
            onResume()
        }
        lifecycleOwner = owner

        val safeContext = createFontWeightSafeContext(context)
        val container = DraggableWorkspaceFrameLayout(safeContext).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            clipChildren = false
            clipToPadding = false
            isFocusable = false
            isFocusableInTouchMode = false
            isHapticFeedbackEnabled = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        owner.attachToView(container)

        val cv = ComposeView(safeContext).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            owner.attachToView(this)
            isFocusable = false
            isFocusableInTouchMode = false
            isHapticFeedbackEnabled = false
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner))
            setContent {
                val state by uiState.collectAsState()
                val allModules by ToneRepository.modules.collectAsState()
                val allTones by ToneRepository.tones.collectAsState()
                val allLanguages by ToneRepository.languages.collectAsState()
                val allPersonas by ReplyPersonaRepository.personas.collectAsState()
                val replyOrderIds by ReplyPersonaRepository.replyOrderIds.collectAsState()
                val disabledBuiltInReplies by ReplyPersonaRepository.disabledBuiltInReplyIds.collectAsState()
                val enabledModules = remember(allModules) { allModules.filter { it.enabled } }
                val enabledTones = remember(allTones) { allTones.filter { it.enabled } }
                val enabledLanguages = remember(allLanguages) { allLanguages.filter { it.enabled } }
                val enabledPersonas = remember(allPersonas) { allPersonas.filter { it.enabled } }
                val pinnedPersonas = remember(enabledPersonas) { enabledPersonas.filter { it.pinnedToMainBar } }
                val config = LocalConfiguration.current
                val pillPalette = remember(config) { resolveDynamicShieldPalette(context) }
                val localDensity = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(localDensity.density, fontScale = 1f)) {
                    MyApplicationTheme(darkTheme = true, dynamicColor = true) {
                        TelescopeWorkspaceContent(
                            state = state,
                            palette = pillPalette,
                            enabledModules = enabledModules,
                            pinnedPersonas = pinnedPersonas,
                            enabledLanguages = enabledLanguages,
                            enabledTones = enabledTones,
                            enabledPersonas = enabledPersonas,
                            replyOrderIds = replyOrderIds,
                            disabledBuiltInReplies = disabledBuiltInReplies,
                            onEnterMultiSelect = {
                                if (!uiState.value.isMultiSelectActive) {
                                    onEnterMultiSelect()
                                }
                            },
                            onSelectModule = { mod -> handleModuleSelected(mod) },
                            onSelectPinnedPersona = { persona -> handlePersonaOpened(persona, fromReplySubMenu = false) },
                            onSelectLanguage = { lang -> handleLanguageSelected(lang) },
                            onSelectReplyLength = { length -> handleReplyLengthSelected(length) },
                            onSelectReplyPersona = { persona -> handlePersonaOpened(persona, fromReplySubMenu = true) },
                            onBackFromPersonaToReply = { handleBackFromPersonaToReply() },
                            onSelectPersonaIntent = { persona, intent -> handlePersonaIntentSelected(persona, intent) },
                            onSelectTone = { tone -> handleToneSelected(tone) },
                            onCloseCard = { dismiss(notifyCaller = true) },
                            onCopyResult = { text ->
                                resultExplicitlyHandled = true
                                commitPendingPersonaTurnIfNeeded()
                                copyToClipboard(text)
                            },
                            onRetry = { retryLastAction() },
                            onInsertResult = { text ->
                                resultExplicitlyHandled = true
                                commitPendingPersonaTurnIfNeeded()
                                dismiss(notifyCaller = true)
                                onInsertText(text)
                            }
                        )
                    }
                }
            }
        }
        container.addView(
            cv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val horiz = TelescopeOverlayLayoutMath.computeHorizontalPlacement(
            screenWidthPx = screenWidth,
            density = density,
            maxWidthDp = TelescopeOverlayLayoutMath.MAX_BAR_WIDTH_DP
        )

        val lp = WindowManager.LayoutParams(
            horiz.widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = horiz.xPx
            y = initialY
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        lastMeasuredHeightPx = estBarHeightPx
        container.addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
            val newH = bottom - top
            if (newH <= 0 || isDraggingBar || isPlayingPullHint || !v.isAttachedToWindow) return@addOnLayoutChangeListener
            val currentLp = windowLp ?: return@addOnLayoutChangeListener
            val (_, curScreenH) = resolveScreenSizePx()
            val (curTopInset, curBottomInset) = resolveSafeVerticalInsetsPx()
            val effectiveTopInset = curTopInset + activeTopBarClearancePx
            val nextY = TelescopeOverlayLayoutMath.compensateYForHeightChange(
                currentY = currentLp.y,
                previousHeightPx = lastMeasuredHeightPx,
                newHeightPx = newH,
                screenHeightPx = curScreenH,
                topInsetPx = effectiveTopInset,
                bottomInsetPx = curBottomInset
            )
            lastMeasuredHeightPx = newH
            if (nextY != currentLp.y) {
                currentLp.y = nextY
                try {
                    windowManager?.updateViewLayout(v, currentLp)
                } catch (_: Throwable) {
                }
            }
        }

        try {
            wm.addView(container, lp)
            rootContainer = container
            windowLp = lp
            composeView = cv
            if (playPullHint) {
                schedulePullHintNudge(container = container, dock = currentDock)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed attaching TelescopeActionOverlay", t)
            dismiss(notifyCaller = false)
        }
    }

    private fun cancelPullHintNudge() {
        pullHintRunnable?.let { mainHandler.removeCallbacks(it) }
        pullHintRunnable = null
        pullHintAnimator?.cancel()
        pullHintAnimator = null
        isPlayingPullHint = false
    }

    /**
     * Plays ONE short, gentle vertical pull-hint nudge right after the bar lands so the user
     * sees where the bar is and immediately understands it can be pulled toward the middle:
     * - TOP dock: nudges slightly downward (+11dp) and returns smoothly up.
     * - BOTTOM dock: nudges slightly upward (-11dp) and returns smoothly down.
     * Zero loops; cancels immediately if the user touches/drags the bar.
     */
    private fun schedulePullHintNudge(container: FrameLayout, dock: ActionBarDock) {
        cancelPullHintNudge()
        val runnable = Runnable {
            pullHintRunnable = null
            if (rootContainer !== container || !container.isAttachedToWindow || isDraggingBar) return@Runnable
            val lp = windowLp ?: return@Runnable
            val wm = windowManager ?: return@Runnable
            val density = context.resources.displayMetrics.density
            val (_, screenH) = resolveScreenSizePx()
            val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
            val effectiveTopInset = topInset + activeTopBarClearancePx
            val winH = container.height.takeIf { it > 0 } ?: lastMeasuredHeightPx
            val baseY = lp.y
            val signedOffsetPx = TelescopeOverlayLayoutMath.computePullHintSignedOffsetPx(dock, density)
            val peakY = TelescopeOverlayLayoutMath.clampVerticalY(
                desiredY = baseY + signedOffsetPx,
                windowHeightPx = winH,
                screenHeightPx = screenH,
                topInsetPx = effectiveTopInset,
                bottomInsetPx = bottomInset
            )
            if (peakY == baseY) return@Runnable

            val totalMs = TelescopeOverlayLayoutMath.PULL_HINT_OUT_DURATION_MS +
                TelescopeOverlayLayoutMath.PULL_HINT_RETURN_DURATION_MS
            val splitFraction = TelescopeOverlayLayoutMath.PULL_HINT_OUT_DURATION_MS.toFloat() / totalMs.toFloat()
            val outInterp = DecelerateInterpolator(1.6f)
            val backInterp = DecelerateInterpolator(1.8f)

            isPlayingPullHint = true
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = totalMs
                addUpdateListener { va ->
                    if (rootContainer !== container || !container.isAttachedToWindow || isDraggingBar) {
                        va.cancel()
                        return@addUpdateListener
                    }
                    val t = (va.animatedValue as? Float) ?: 1f
                    val deltaFactor = if (t <= splitFraction) {
                        outInterp.getInterpolation((t / splitFraction).coerceIn(0f, 1f))
                    } else {
                        1f - backInterp.getInterpolation(((t - splitFraction) / (1f - splitFraction)).coerceIn(0f, 1f))
                    }
                    val nextY = baseY + ((peakY - baseY) * deltaFactor).toInt()
                    if (lp.y != nextY) {
                        lp.y = nextY
                        try {
                            wm.updateViewLayout(container, lp)
                        } catch (_: Throwable) {
                            va.cancel()
                        }
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (pullHintAnimator === animation) {
                            pullHintAnimator = null
                        }
                        isPlayingPullHint = false
                        if (!isDraggingBar && rootContainer === container && container.isAttachedToWindow && lp.y != baseY) {
                            lp.y = baseY
                            runCatching { wm.updateViewLayout(container, lp) }
                        }
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        if (pullHintAnimator === animation) {
                            pullHintAnimator = null
                        }
                        isPlayingPullHint = false
                    }
                })
            }
            pullHintAnimator = anim
            anim.start()
        }
        pullHintRunnable = runnable
        mainHandler.postDelayed(runnable, TelescopeOverlayLayoutMath.PULL_HINT_START_DELAY_MS)
    }

    private fun detachWindowOnly() {
        cancelPullHintNudge()
        val cv = composeView
        composeView = null
        try {
            cv?.disposeComposition()
        } catch (_: Throwable) {
        }

        val container = rootContainer
        rootContainer = null
        windowLp = null
        lastMeasuredHeightPx = 0
        isDraggingBar = false
        if (container != null) {
            try {
                windowManager?.removeViewImmediate(container)
            } catch (_: Throwable) {
                try {
                    windowManager?.removeView(container)
                } catch (_: Throwable) {
                }
            }
        }

        lifecycleOwner?.let { owner ->
            try {
                owner.onPause()
                owner.onStop()
                owner.onDestroy()
            } catch (_: Throwable) {
            }
        }
        lifecycleOwner = null
    }

    /**
     * Syncs live Multi-Select state and combined message text without dismissing or recreating
     * the floating action bar.
     */
    fun setMultiSelectState(active: Boolean, combinedText: String, selectedCount: Int) {
        if (!isShowing) return
        val current = uiState.value
        val changedSelection = current.sourceText != combinedText
        if (changedSelection) {
            activeJob?.cancel()
            activeJob = null
            lastRequest = null
            lastPersonaRun = null
            pendingPersonaCommit = null
        }
        uiState.value = current.copy(
            sourceText = combinedText,
            isMultiSelectActive = active,
            selectedMessageCount = selectedCount,
            isLoading = if (changedSelection) false else current.isLoading,
            resultText = if (changedSelection) null else current.resultText,
            errorMessage = if (changedSelection) null else current.errorMessage
        )
    }

    /**
     * Cleanly remounts a fresh ComposeView + LifecycleOwner above the newly attached Multi-Select
     * canvas using smart top/bottom placement (below the top Multi-Select pill when docked TOP,
     * or at the bottom safe edge when docked BOTTOM), then plays the one-time gentle pull-hint nudge.
     * Avoids ever calling `removeViewImmediate` + `addView` on an existing ComposeView.
     */
    fun remountFreshForMultiSelect(targetBounds: Rect?, topBarClearancePx: Int) {
        if (!isShowing) return
        val (_, screenHeight) = resolveScreenSizePx()
        val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
        val estHeight = rootContainer?.height?.takeIf { it > 0 }
            ?: lastMeasuredHeightPx.takeIf { it > 0 }
            ?: (ESTIMATED_BAR_HEIGHT_DP * context.resources.displayMetrics.density).toInt()
        val smartDock = TelescopeOverlayLayoutMath.resolveSmartDock(
            targetBounds = targetBounds,
            screenHeightPx = screenHeight
        )
        currentDock = smartDock
        activeTopBarClearancePx = topBarClearancePx.coerceAtLeast(0)
        val targetY = TelescopeOverlayLayoutMath.computeSmartDockedY(
            dock = smartDock,
            windowHeightPx = estHeight,
            screenHeightPx = screenHeight,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            multiSelectTopClearancePx = activeTopBarClearancePx
        )
        detachWindowOnly()
        attachFreshWindow(initialY = targetY, playPullHint = true)
    }

    /**
     * Parks the action bar cleanly in its smart Multi-Select dock (TOP below the Multi-Select pill
     * for bottom/middle highlights, or BOTTOM for top highlights) without remounting the window.
     */
    fun dockForMultiSelect(targetBounds: Rect?, topBarClearancePx: Int) {
        val wm = windowManager ?: return
        val container = rootContainer ?: return
        val lp = windowLp ?: return
        cancelPullHintNudge()
        val (_, screenHeight) = resolveScreenSizePx()
        val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
        val currentHeight = container.height.takeIf { it > 0 }
            ?: lastMeasuredHeightPx.takeIf { it > 0 }
            ?: (ESTIMATED_BAR_HEIGHT_DP * context.resources.displayMetrics.density).toInt()
        val smartDock = TelescopeOverlayLayoutMath.resolveSmartDock(
            targetBounds = targetBounds,
            screenHeightPx = screenHeight
        )
        currentDock = smartDock
        activeTopBarClearancePx = topBarClearancePx.coerceAtLeast(0)
        val targetY = TelescopeOverlayLayoutMath.computeSmartDockedY(
            dock = smartDock,
            windowHeightPx = currentHeight,
            screenHeightPx = screenHeight,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            multiSelectTopClearancePx = activeTopBarClearancePx
        )
        if (lp.y != targetY) {
            lp.y = targetY
            if (container.isAttachedToWindow) {
                try {
                    wm.updateViewLayout(container, lp)
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun dismiss(notifyCaller: Boolean = true) {
        val currentUi = uiState.value
        val restoreSnapshot = if (
            notifyCaller &&
            rootContainer != null &&
            !resultExplicitlyHandled &&
            !currentUi.resultText.isNullOrBlank()
        ) {
            TelescopeActionRestoreSnapshot(
                id = UUID.randomUUID().toString(),
                uiState = currentUi.copy(
                    isLoading = false,
                    isMultiSelectActive = false
                ),
                lastRequest = lastRequest,
                lastPersonaRun = lastPersonaRun,
                pendingPersonaCommit = pendingPersonaCommit,
                dock = currentDock,
                windowY = windowLp?.y,
                createdAtElapsedMs = SystemClock.elapsedRealtime()
            )
        } else {
            null
        }
        if (restoreSnapshot != null) {
            resultExplicitlyHandled = true
        }

        cancelPullHintNudge()
        activeJob?.cancel()
        activeJob = null
        scope?.cancel()
        scope = null

        val cv = composeView
        composeView = null
        try {
            cv?.disposeComposition()
        } catch (_: Throwable) {
        }

        val container = rootContainer
        rootContainer = null
        windowLp = null
        lastMeasuredHeightPx = 0
        activeTopBarClearancePx = 0
        isDraggingBar = false
        if (container != null) {
            try {
                windowManager?.removeViewImmediate(container)
            } catch (_: Throwable) {
                try {
                    windowManager?.removeView(container)
                } catch (_: Throwable) {
                }
            }
        }

        lifecycleOwner?.let { owner ->
            try {
                owner.onPause()
                owner.onStop()
                owner.onDestroy()
            } catch (_: Throwable) {
            }
        }
        lifecycleOwner = null
        lastRequest = null
        lastPersonaRun = null
        pendingPersonaCommit = null

        if (notifyCaller && container != null) {
            onDismissed()
            if (restoreSnapshot != null) {
                onUnhandledResultDismissed(restoreSnapshot)
            }
        }
    }

    private fun resolveScreenSizePx(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val bounds = windowManager?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } catch (_: Throwable) {
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun resolveSafeVerticalInsetsPx(): Pair<Int, Int> {
        val density = context.resources.displayMetrics.density
        val minTopPx = (36 * density).toInt()
        val minBottomPx = (16 * density).toInt()
        val extraPadPx = (8 * density).toInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val insets = windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() or
                            WindowInsets.Type.displayCutout() or
                            WindowInsets.Type.navigationBars()
                    )
                if (insets != null) {
                    return (maxOf(insets.top, minTopPx) + extraPadPx) to (maxOf(insets.bottom, minBottomPx) + extraPadPx)
                }
            } catch (_: Throwable) {
            }
        }
        val statusResId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusPx = if (statusResId > 0) context.resources.getDimensionPixelSize(statusResId) else minTopPx
        val navResId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val navPx = if (navResId > 0) context.resources.getDimensionPixelSize(navResId) else minBottomPx
        return (maxOf(statusPx, minTopPx) + extraPadPx) to (maxOf(navPx, minBottomPx) + extraPadPx)
    }

    /**
     * Enables smooth, jitter-free 1:1 vertical dragging using screen-absolute `rawY` whenever the
     * user drags vertically on the action bar or result-card header, while keeping horizontal chip
     * scrolling and vertical reply-text scrolling 100% crisp.
     */
    private inner class DraggableWorkspaceFrameLayout(ctx: Context) : FrameLayout(ctx) {
        private val density = ctx.resources.displayMetrics.density
        private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        private val topGrabZonePx = 56f * density
        private val bottomGrabZonePx = 88f * density

        private var tracking = false
        private var canVerticalDrag = false
        private var downRawX = 0f
        private var downRawY = 0f
        private var startLpY = 0

        private fun isInDragZone(localY: Float): Boolean {
            val h = height.toFloat()
            if (h <= topGrabZonePx + bottomGrabZonePx) return true
            return localY <= topGrabZonePx || localY >= (h - bottomGrabZonePx)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelPullHintNudge()
                    val lp = windowLp ?: return false
                    tracking = true
                    isDraggingBar = false
                    canVerticalDrag = isInDragZone(ev.y)
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startLpY = lp.y
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking || !canVerticalDrag) return false
                    val dx = abs(ev.rawX - downRawX)
                    val dy = abs(ev.rawY - downRawY)
                    if (dy > touchSlop && dy > dx * 1.25f) {
                        isDraggingBar = true
                        applyDragY(ev.rawY - downRawY)
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracking = false
                    canVerticalDrag = false
                    isDraggingBar = false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                // In Multi-Select mode, tapping messages on screen is outside this window — stay open!
                if (!uiState.value.isMultiSelectActive) {
                    dismiss(notifyCaller = true)
                }
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelPullHintNudge()
                    val lp = windowLp ?: return true
                    tracking = true
                    canVerticalDrag = isInDragZone(event.y)
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startLpY = lp.y
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDraggingBar) {
                        applyDragY(event.rawY - downRawY)
                        return true
                    }
                    if (tracking && canVerticalDrag) {
                        val dx = abs(event.rawX - downRawX)
                        val dy = abs(event.rawY - downRawY)
                        if (dy > touchSlop && dy > dx * 1.25f) {
                            isDraggingBar = true
                            applyDragY(event.rawY - downRawY)
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracking = false
                    canVerticalDrag = false
                    isDraggingBar = false
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun applyDragY(deltaY: Float) {
            val lp = windowLp ?: return
            val (_, screenH) = resolveScreenSizePx()
            val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
            val effectiveTopInset = topInset + activeTopBarClearancePx
            val winH = if (height > 0) height else lastMeasuredHeightPx
            val nextY = TelescopeOverlayLayoutMath.clampVerticalY(
                desiredY = startLpY + deltaY.toInt(),
                windowHeightPx = winH,
                screenHeightPx = screenH,
                topInsetPx = effectiveTopInset,
                bottomInsetPx = bottomInset
            )
            if (lp.y == nextY) return
            lp.y = nextY
            currentDock = if (nextY + winH / 2 > screenH / 2) ActionBarDock.BOTTOM else ActionBarDock.TOP
            if (isAttachedToWindow) {
                try {
                    windowManager?.updateViewLayout(this, lp)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun ensureHasSourceText(): Boolean {
        if (uiState.value.sourceText.isNotBlank()) return true
        Toast.makeText(context, "Select a message first", Toast.LENGTH_SHORT).show()
        return false
    }

    private fun handleModuleSelected(module: ModuleItem) {
        val current = uiState.value
        lastPersonaRun = null
        pendingPersonaCommit = null
        if (TelescopeExecutionPolicy.executesImmediatelyOnTap(module.id)) {
            if (!ensureHasSourceText()) return
            uiState.value = current.copy(
                activeModuleId = module.id,
                activePersonaId = null,
                enteredPersonaFromReplySubMenu = false,
                selectedPersonaIntent = null,
                cardTitle = module.name
            )
            val request = if (module.id == ToneRepository.MODULE_GRAMMAR) {
                TextActionRequest.Grammar(current.sourceText)
            } else {
                TextActionRequest.CustomModule(
                    text = current.sourceText,
                    moduleName = module.name,
                    query = module.query
                )
            }
            runRequest(request, title = module.name)
            return
        }

        // Deferred execution: open sub-chips row and WAIT for an explicit sub-chip tap (zero API call).
        activeJob?.cancel()
        activeJob = null
        lastRequest = null

        val emptyHint = when (module.id) {
            ToneRepository.MODULE_TRANSLATE -> {
                if (ToneRepository.getEnabledLanguages().isEmpty()) {
                    "Enable or add a language in Rapcha's Modules tab."
                } else null
            }
            ToneRepository.MODULE_TONE -> {
                if (ToneRepository.getEnabledTones().isEmpty()) {
                    "Enable or add a tone in Rapcha's Modules tab."
                } else null
            }
            else -> null
        }

        uiState.value = current.copy(
            activeModuleId = module.id,
            selectedLanguageId = null,
            selectedReplyLength = null,
            activePersonaId = null,
            enteredPersonaFromReplySubMenu = false,
            selectedPersonaIntent = null,
            selectedToneId = null,
            cardTitle = module.name,
            isLoading = false,
            resultText = null,
            errorMessage = emptyHint
        )
    }

    private fun handlePersonaOpened(persona: ReplyPersona, fromReplySubMenu: Boolean) {
        activeJob?.cancel()
        activeJob = null
        lastRequest = null
        lastPersonaRun = null
        pendingPersonaCommit = null
        val current = uiState.value
        val activeBarId = if (fromReplySubMenu) {
            ToneRepository.MODULE_REPLY
        } else {
            TelescopeExecutionPolicy.pinnedBarIdFor(persona.id)
        }
        val title = if (persona.iconEmoji.isNotBlank()) "${persona.iconEmoji} ${persona.name}" else persona.name
        uiState.value = current.copy(
            activeModuleId = activeBarId,
            activePersonaId = persona.id,
            enteredPersonaFromReplySubMenu = fromReplySubMenu,
            selectedReplyLength = null,
            selectedPersonaIntent = null,
            cardTitle = title,
            isLoading = false,
            resultText = null,
            errorMessage = null
        )
    }

    private fun handleBackFromPersonaToReply() {
        activeJob?.cancel()
        activeJob = null
        lastRequest = null
        lastPersonaRun = null
        pendingPersonaCommit = null
        val current = uiState.value
        uiState.value = current.copy(
            activeModuleId = ToneRepository.MODULE_REPLY,
            activePersonaId = null,
            enteredPersonaFromReplySubMenu = false,
            selectedPersonaIntent = null,
            cardTitle = "Reply",
            isLoading = false,
            resultText = null,
            errorMessage = null
        )
    }

    private fun handlePersonaIntentSelected(persona: ReplyPersona, intent: ReplyIntent) {
        if (!ensureHasSourceText()) return
        val current = uiState.value
        val titlePrefix = if (persona.iconEmoji.isNotBlank()) "${persona.iconEmoji} ${persona.name}" else persona.name
        val cardTitle = "$titlePrefix • ${intent.label}"
        uiState.value = current.copy(
            activePersonaId = persona.id,
            selectedPersonaIntent = intent,
            cardTitle = cardTitle
        )
        runPersonaRequest(personaId = persona.id, intent = intent, title = cardTitle)
    }

    private fun handleLanguageSelected(lang: TargetLanguageItem) {
        if (!ensureHasSourceText()) return
        ToneRepository.setLastTranslateLanguage(lang.name)
        val current = uiState.value
        lastPersonaRun = null
        pendingPersonaCommit = null
        uiState.value = current.copy(
            activeModuleId = ToneRepository.MODULE_TRANSLATE,
            selectedLanguageId = lang.id,
            activePersonaId = null,
            cardTitle = lang.name
        )
        runRequest(
            TextActionRequest.Translate(
                text = current.sourceText,
                languageName = lang.name,
                instruction = lang.instruction
            ),
            title = lang.name
        )
    }

    private fun handleReplyLengthSelected(length: ReplyLength) {
        if (!ensureHasSourceText()) return
        ToneRepository.setLastReplyLength(length.displayName)
        val current = uiState.value
        lastPersonaRun = null
        pendingPersonaCommit = null
        uiState.value = current.copy(
            activeModuleId = ToneRepository.MODULE_REPLY,
            selectedReplyLength = length,
            activePersonaId = null,
            selectedPersonaIntent = null,
            cardTitle = length.displayName
        )
        runRequest(TextActionRequest.Reply(current.sourceText, length), title = length.displayName)
    }

    private fun handleToneSelected(tone: ToneItem) {
        if (!ensureHasSourceText()) return
        val current = uiState.value
        lastPersonaRun = null
        pendingPersonaCommit = null
        uiState.value = current.copy(
            activeModuleId = ToneRepository.MODULE_TONE,
            selectedToneId = tone.id,
            activePersonaId = null,
            cardTitle = tone.displayLabel
        )
        runRequest(
            TextActionRequest.Tone(current.sourceText, tone.name, tone.instruction),
            title = tone.displayLabel
        )
    }

    private fun retryLastAction() {
        val personaRun = lastPersonaRun
        if (personaRun != null) {
            runPersonaRequest(
                personaId = personaRun.first,
                intent = personaRun.second,
                title = uiState.value.cardTitle
            )
            return
        }
        val req = lastRequest ?: return
        runRequest(req, title = uiState.value.cardTitle)
    }

    private fun runPersonaRequest(personaId: String, intent: ReplyIntent, title: String) {
        val livePersona = ReplyPersonaRepository.getPersonaById(personaId) ?: return
        val incoming = uiState.value.sourceText
        val genId = ++generationCounter
        resultExplicitlyHandled = false
        lastRequest = null
        lastPersonaRun = personaId to intent
        pendingPersonaCommit = null
        activeJob?.cancel()
        uiState.value = uiState.value.copy(
            cardTitle = title,
            isLoading = true,
            resultText = null,
            errorMessage = null
        )
        val s = scope ?: return
        activeJob = s.launch {
            val res = ReplyPersonaGeminiClient.streamPersonaReply(
                context = context,
                persona = livePersona,
                incomingMessage = incoming,
                intent = intent,
                onPartialText = { partial ->
                    s.launch(Dispatchers.Main.immediate) {
                        if (generationCounter == genId && uiState.value.isLoading) {
                            uiState.value = uiState.value.copy(
                                resultText = partial,
                                errorMessage = null
                            )
                        }
                    }
                }
            )
            if (generationCounter != genId) return@launch
            when (res) {
                is PersonaStreamResult.Success -> {
                    pendingPersonaCommit = PendingPersonaCommit(
                        generationId = genId,
                        personaId = personaId,
                        incomingMessage = incoming,
                        intent = intent,
                        generatedReply = res.text,
                        promptTokenCount = res.promptTokenCount
                    )
                    uiState.value = uiState.value.copy(
                        isLoading = false,
                        resultText = res.text,
                        errorMessage = null
                    )
                }
                is PersonaStreamResult.Error -> {
                    uiState.value = uiState.value.copy(
                        isLoading = false,
                        resultText = null,
                        errorMessage = res.message
                    )
                }
            }
        }
    }

    private fun commitPendingPersonaTurnIfNeeded() {
        val pending = pendingPersonaCommit ?: return
        if (pending.generationId == lastCommittedGenerationId) return
        lastCommittedGenerationId = pending.generationId
        pendingPersonaCommit = null
        ReplyPersonaRepository.commitTurn(
            personaId = pending.personaId,
            incomingMessage = pending.incomingMessage,
            intent = pending.intent,
            generatedReply = pending.generatedReply,
            reportedPromptTokens = pending.promptTokenCount
        )
    }

    private fun runRequest(request: TextActionRequest, title: String) {
        resultExplicitlyHandled = false
        lastRequest = request
        lastPersonaRun = null
        pendingPersonaCommit = null
        activeJob?.cancel()
        uiState.value = uiState.value.copy(
            cardTitle = title,
            isLoading = true,
            resultText = null,
            errorMessage = null
        )
        val s = scope ?: return
        activeJob = s.launch {
            val res = FloatingTextActionsClient.executeStreaming(
                context = context,
                request = request,
                onPartialText = { partial ->
                    s.launch(Dispatchers.Main.immediate) {
                        if (lastRequest === request && uiState.value.isLoading) {
                            uiState.value = uiState.value.copy(
                                resultText = partial,
                                errorMessage = null
                            )
                        }
                    }
                }
            )
            when (res) {
                is TextActionResult.Success -> {
                    uiState.value = uiState.value.copy(
                        isLoading = false,
                        resultText = res.text,
                        errorMessage = null
                    )
                }
                is TextActionResult.Error -> {
                    uiState.value = uiState.value.copy(
                        isLoading = false,
                        resultText = null,
                        errorMessage = res.message
                    )
                }
            }
        }
    }

    private fun copyToClipboard(text: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Rapcha result", text))
            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }

    private fun createFontWeightSafeContext(base: Context): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return base
        return try {
            val config = Configuration(base.resources.configuration)
            config.fontWeightAdjustment = 0
            base.createConfigurationContext(config)
        } catch (_: Throwable) {
            base
        }
    }
}

private fun builtInModuleIconFor(moduleId: String): ImageVector = when (moduleId) {
    ToneRepository.MODULE_GRAMMAR -> Icons.Filled.Spellcheck
    ToneRepository.MODULE_TRANSLATE -> Icons.Filled.Translate
    ToneRepository.MODULE_REPLY -> Icons.AutoMirrored.Filled.Reply
    ToneRepository.MODULE_TONE -> Icons.Rounded.RecordVoiceOver
    else -> RapchaIcons.Modules
}

@Composable
internal fun TelescopeWorkspaceContent(
    state: TelescopeActionUiState,
    enabledModules: List<ModuleItem>,
    pinnedPersonas: List<ReplyPersona> = emptyList(),
    enabledLanguages: List<TargetLanguageItem>,
    enabledTones: List<ToneItem>,
    enabledPersonas: List<ReplyPersona> = emptyList(),
    replyOrderIds: List<String> = ReplyPersonaRepository.BUILTIN_REPLY_IDS,
    disabledBuiltInReplies: Set<String> = emptySet(),
    palette: DynamicShieldPalette = DynamicShieldPalette.fromSeedArgb(0xFF00895B.toInt()),
    onEnterMultiSelect: () -> Unit = {},
    onSelectModule: (ModuleItem) -> Unit,
    onSelectPinnedPersona: (ReplyPersona) -> Unit = {},
    onSelectLanguage: (TargetLanguageItem) -> Unit,
    onSelectReplyLength: (ReplyLength) -> Unit,
    onSelectReplyPersona: (ReplyPersona) -> Unit = {},
    onBackFromPersonaToReply: () -> Unit = {},
    onSelectPersonaIntent: (ReplyPersona, ReplyIntent) -> Unit = { _, _ -> },
    onSelectTone: (ToneItem) -> Unit,
    onCloseCard: () -> Unit,
    onCopyResult: (String) -> Unit,
    onRetry: () -> Unit,
    onInsertResult: (String) -> Unit
) {
    val showCard = state.activeModuleId != null &&
        (state.isLoading || state.resultText != null || state.errorMessage != null)
    val activePersona = remember(state.activePersonaId, enabledPersonas) {
        state.activePersonaId?.let { id -> enabledPersonas.firstOrNull { it.id == id } }
    }
    val pillFill = Color(palette.pillFillArgb)
    val pillBorder = Color(palette.pillBorderArgb)
    val textColor = Color(palette.pillTextArgb)
    val mutedTextColor = Color(palette.pillMutedTextArgb)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("telescope_action_workspace"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Floating Result Card (above chips and action bar, max height ~220dp)
        if (showCard) {
            TelescopeResultCard(
                title = state.cardTitle,
                palette = palette,
                isLoading = state.isLoading,
                resultText = state.resultText,
                errorMessage = state.errorMessage,
                onClose = onCloseCard,
                onCopy = onCopyResult,
                onRetry = onRetry,
                onInsert = onInsertResult
            )
        }

        // 2. Parameter Chips directly above the action bar (shown immediately on tap, waits for click)
        if (activePersona != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("telescope_persona_yes_no_chips"),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.enteredPersonaFromReplySubMenu) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = pillFill,
                        border = BorderStroke(1.dp, pillBorder),
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .heightIn(min = 38.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .clickable(onClick = onBackFromPersonaToReply)
                            .testTag("persona_back_to_reply_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to Reply options",
                                tint = textColor,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                ReplyIntent.entries.forEach { intent ->
                    ParameterChip(
                        label = intent.label,
                        palette = palette,
                        selected = state.selectedPersonaIntent == intent,
                        onClick = { onSelectPersonaIntent(activePersona, intent) },
                        testTag = "persona_intent_${intent.name.lowercase()}"
                    )
                }
            }
        } else {
            when (state.activeModuleId) {
                ToneRepository.MODULE_TRANSLATE -> {
                    if (enabledLanguages.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .testTag("telescope_translate_chips"),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            enabledLanguages.forEach { lang ->
                                ParameterChip(
                                    label = lang.name,
                                    palette = palette,
                                    selected = state.selectedLanguageId == lang.id,
                                    onClick = { onSelectLanguage(lang) },
                                    testTag = "translate_chip_${lang.id}"
                                )
                            }
                        }
                    }
                }
                ToneRepository.MODULE_REPLY -> {
                    val personasById = remember(enabledPersonas) { enabledPersonas.associateBy { it.id } }
                    val orderedIds = remember(replyOrderIds, enabledPersonas) {
                        val base = replyOrderIds.toMutableList()
                        ReplyPersonaRepository.BUILTIN_REPLY_IDS.forEach { id ->
                            if (id !in base) base.add(id)
                        }
                        enabledPersonas.forEach { p ->
                            if (p.id !in base) base.add(p.id)
                        }
                        base
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("telescope_reply_chips"),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        orderedIds.forEach { id ->
                            val builtInLength = ReplyPersonaRepository.replyLengthForBuiltInId(id)
                            if (builtInLength != null) {
                                if (id !in disabledBuiltInReplies) {
                                    ParameterChip(
                                        label = builtInLength.displayName,
                                        palette = palette,
                                        selected = state.selectedReplyLength == builtInLength,
                                        onClick = { onSelectReplyLength(builtInLength) },
                                        testTag = "reply_chip_${builtInLength.displayName.lowercase().replace(" ", "_")}"
                                    )
                                }
                            } else {
                                val persona = personasById[id]
                                if (persona != null) {
                                    ParameterChip(
                                        label = persona.name,
                                        palette = palette,
                                        iconEmoji = persona.iconEmoji,
                                        iconKey = persona.iconKey,
                                        iconColorKey = persona.iconColorKey,
                                        selected = state.activePersonaId == persona.id,
                                        onClick = { onSelectReplyPersona(persona) },
                                        testTag = "reply_persona_chip_${persona.id}"
                                    )
                                }
                            }
                        }
                    }
                }
                ToneRepository.MODULE_TONE -> {
                    if (enabledTones.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .testTag("telescope_tone_chips"),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            enabledTones.forEach { tone ->
                                ParameterChip(
                                    label = tone.name,
                                    palette = palette,
                                    iconEmoji = tone.iconEmoji,
                                    iconKey = tone.iconKey,
                                    iconColorKey = tone.iconColorKey,
                                    selected = state.selectedToneId == tone.id,
                                    onClick = { onSelectTone(tone) },
                                    testTag = "tone_chip_${tone.id}"
                                )
                            }
                        }
                    }
                }
                else -> Unit
            }
        }

        // 3. Compact Floating Action Bar in deep dynamic color (18% fill @ 0.95 alpha, 1dp 62% border @ 0.85 alpha)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = pillFill,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, pillBorder),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .testTag("telescope_action_bar")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Visual drag-handle indicator (vertical drag anywhere on the bar moves the whole container)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(34.dp)
                            .height(3.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(pillBorder.copy(alpha = 0.55f))
                            .testTag("telescope_bar_drag_handle")
                    )
                }

                if (enabledModules.isEmpty() && pinnedPersonas.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Enable modules in Rapcha's Modules tab",
                            color = mutedTextColor,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 8.dp, end = 8.dp, top = 3.dp, bottom = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ActionBarMultiSelectButton(
                            palette = palette,
                            onClick = onEnterMultiSelect
                        )
                        enabledModules.forEach { module ->
                            ActionBarPillButton(
                                module = module,
                                palette = palette,
                                selected = state.activeModuleId == module.id,
                                onClick = { onSelectModule(module) },
                                testTag = "action_bar_${module.id}"
                            )
                        }
                        pinnedPersonas.forEach { persona ->
                            val pinnedBarId = TelescopeExecutionPolicy.pinnedBarIdFor(persona.id)
                            ActionBarPersonaPillButton(
                                persona = persona,
                                palette = palette,
                                selected = state.activeModuleId == pinnedBarId,
                                onClick = { onSelectPinnedPersona(persona) },
                                testTag = "action_bar_persona_${persona.id}"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionBarMultiSelectButton(
    palette: DynamicShieldPalette,
    onClick: () -> Unit
) {
    // First button on the bottom pill (scan icon): light chip lightness 82%, dark icon lightness 15%
    val container = Color(palette.scanChipFillArgb)
    val content = Color(palette.scanChipIconArgb)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = container,
        modifier = Modifier
            .size(width = 44.dp, height = 40.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("action_bar_multi_select")
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = RapchaIcons.MultiSelect,
                contentDescription = "Select multiple messages",
                tint = content,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun ActionBarPersonaPillButton(
    persona: ReplyPersona,
    palette: DynamicShieldPalette,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val container = Color(if (selected) palette.pillChipActiveFillArgb else palette.pillChipFillArgb)
    val content = Color(palette.pillTextArgb)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = container,
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (persona.iconEmoji.isNotBlank() || persona.iconKey.isNotBlank()) {
                ItemBadgeGlyph(
                    iconEmoji = persona.iconEmoji,
                    iconKey = persona.iconKey,
                    iconColorKey = if (selected) "" else persona.iconColorKey,
                    defaultTint = content,
                    iconSize = 15.5.dp,
                    emojiSize = 14.5.sp
                )
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Reply,
                    contentDescription = persona.name,
                    tint = content,
                    modifier = Modifier.size(15.5.dp)
                )
            }
            Spacer(modifier = Modifier.width(5.5.dp))
            Text(
                text = persona.name,
                color = content,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ActionBarPillButton(
    module: ModuleItem,
    palette: DynamicShieldPalette,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val container = Color(if (selected) palette.pillChipActiveFillArgb else palette.pillChipFillArgb)
    val content = Color(palette.pillTextArgb)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = container,
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!module.isBuiltIn && (module.iconEmoji.isNotBlank() || module.iconKey.isNotBlank())) {
                ItemBadgeGlyph(
                    iconEmoji = module.iconEmoji,
                    iconKey = module.iconKey,
                    iconColorKey = if (selected) "" else module.iconColorKey,
                    defaultTint = content,
                    iconSize = 15.5.dp,
                    emojiSize = 14.5.sp
                )
            } else {
                Icon(
                    imageVector = builtInModuleIconFor(module.id),
                    contentDescription = module.name,
                    tint = content,
                    modifier = Modifier.size(15.5.dp)
                )
            }
            Spacer(modifier = Modifier.width(5.5.dp))
            Text(
                text = module.name,
                color = content,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ParameterChip(
    label: String,
    palette: DynamicShieldPalette,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    iconEmoji: String = "",
    iconKey: String = "",
    iconColorKey: String = ""
) {
    val contentColor = Color(palette.pillTextArgb)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(if (selected) palette.pillChipActiveFillArgb else palette.pillFillArgb),
        border = BorderStroke(1.dp, Color(palette.pillBorderArgb)),
        shadowElevation = 0.dp,
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (iconEmoji.isNotBlank() || iconKey.isNotBlank()) {
                ItemBadgeGlyph(
                    iconEmoji = iconEmoji,
                    iconKey = iconKey,
                    iconColorKey = if (selected) "" else iconColorKey,
                    defaultTint = contentColor,
                    iconSize = 15.dp,
                    emojiSize = 14.5.sp
                )
                Spacer(modifier = Modifier.width(5.5.dp))
            }
            Text(
                text = label,
                color = contentColor,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun TelescopeResultCard(
    title: String,
    palette: DynamicShieldPalette,
    isLoading: Boolean,
    resultText: String?,
    errorMessage: String?,
    onClose: () -> Unit,
    onCopy: (String) -> Unit,
    onRetry: () -> Unit,
    onInsert: (String) -> Unit
) {
    val pillFill = Color(palette.pillFillArgb)
    val pillBorder = Color(palette.pillBorderArgb)
    val textColor = Color(palette.pillTextArgb)
    val mutedTextColor = Color(palette.pillMutedTextArgb)
    val accentChipFill = Color(palette.scanChipFillArgb)
    val accentChipContent = Color(palette.scanChipIconArgb)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = pillFill,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, pillBorder),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .clip(RoundedCornerShape(20.dp))
            .testTag("telescope_result_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp)
        ) {
            // Subtle drag-handle pill on the suggestion card header as well
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(3.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(pillBorder.copy(alpha = 0.55f))
                        .testTag("telescope_card_drag_handle")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_lifebuoy_ring),
                    contentDescription = "Rapcha",
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("telescope_result_close")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close",
                        tint = mutedTextColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            when {
                isLoading && resultText.isNullOrEmpty() -> {
                    TelescopeGeneratingStarRow()
                }
                errorMessage != null -> {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        IconButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("telescope_result_retry")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Retry",
                                tint = accentChipFill
                            )
                        }
                    }
                }
                resultText != null -> {
                    val textScrollState = rememberScrollState()
                    LaunchedEffect(resultText, isLoading) {
                        if (isLoading && textScrollState.maxValue > 0) {
                            textScrollState.scrollTo(textScrollState.maxValue)
                        }
                    }
                    val displayText = if (isLoading) "$resultText \u258D" else resultText
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 112.dp)
                            .verticalScroll(textScrollState)
                    ) {
                        Text(
                            text = displayText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = textColor,
                            modifier = Modifier.testTag("telescope_result_text")
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            IconButton(
                                onClick = { onCopy(resultText) },
                                enabled = !isLoading,
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("telescope_result_copy")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = "Copy",
                                    tint = mutedTextColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onRetry,
                                enabled = !isLoading,
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("telescope_result_retry")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Retry",
                                    tint = mutedTextColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (isLoading) {
                            Text(
                                text = "Streaming...",
                                style = MaterialTheme.typography.labelMedium,
                                color = accentChipFill,
                                modifier = Modifier.padding(end = 4.dp)
                            )
                        } else {
                            Button(
                                onClick = { onInsert(resultText) },
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accentChipFill,
                                    contentColor = accentChipContent
                                ),
                                modifier = Modifier
                                    .height(36.dp)
                                    .testTag("telescope_result_insert")
                            ) {
                                Text(
                                    text = "Insert",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Animated sparkle star shown strictly while waiting for the first streamed token from Gemini.
 * Unmounts cleanly (stopping all GPU transforms) the instant streaming begins.
 */
@Composable
private fun TelescopeGeneratingStarRow() {
    val infiniteTransition = rememberInfiniteTransition(label = "telescope_sparkle_loading")
    val starScale by infiniteTransition.animateFloat(
        initialValue = 0.82f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "star_scale"
    )
    val starRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "star_rotation"
    )
    val haloScale by infiniteTransition.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_scale"
    )
    val haloAlpha by infiniteTransition.animateFloat(
        initialValue = 0.62f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_alpha"
    )

    var dotCount by remember { mutableIntStateOf(1) }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(360L)
            dotCount = (dotCount % 3) + 1
        }
    }
    val dots = ".".repeat(dotCount)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp)
            .testTag("telescope_result_loading"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .graphicsLayer {
                    scaleX = haloScale
                    scaleY = haloScale
                    alpha = haloAlpha
                }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = "Generating",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .size(19.dp)
                    .graphicsLayer {
                        scaleX = starScale
                        scaleY = starScale
                        rotationZ = starRotation
                    }
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(
                text = "Generating$dots",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Please wait, your text is coming",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
