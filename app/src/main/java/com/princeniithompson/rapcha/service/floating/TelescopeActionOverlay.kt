package com.princeniithompson.rapcha.service.floating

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
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Density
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
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.data.ToneItem
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.RapchaAccessibilityService
import com.princeniithompson.rapcha.ui.motion.SteadyMove
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure execution policy for floating bar taps:
 * - Grammar & Custom Modules execute immediately.
 * - Translate, Reply, and Tone ONLY open their choices and wait for a tap on one of them.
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
) {
    /** What was tapped inside the open button. */
    val choice: String?
        get() = selectedPersonaIntent?.name
            ?: selectedReplyLength?.name
            ?: selectedLanguageId
            ?: selectedToneId

    /** The same box with no button open. */
    fun closedTray(): TelescopeActionUiState = copy(
        activeModuleId = null,
        selectedLanguageId = null,
        selectedReplyLength = null,
        activePersonaId = null,
        enteredPersonaFromReplySubMenu = false,
        selectedPersonaIntent = null,
        selectedToneId = null,
        cardTitle = "",
        isLoading = false,
        resultText = null,
        errorMessage = null
    )
}

/**
 * In-memory snapshot of a box that was closed while an answer was open or messages were picked. Held for
 * at most 5 seconds, so "Restore" brings back exactly the same box. Never touches the clipboard.
 */
internal data class TelescopeActionRestoreSnapshot(
    val id: String,
    val uiState: TelescopeActionUiState,
    val lastRequest: TextActionRequest?,
    val lastPersonaRun: Pair<String, ReplyIntent>?,
    val pendingPersonaCommit: PendingPersonaCommit?,
    val createdAtElapsedMs: Long,
    /** The message the box belongs to. Null while picking many. */
    val message: Rect? = null,
    val side: OneBoxRules.Side? = null,
    /** How far the user had pulled the box. */
    val moved: Int = 0,
    val picks: List<SelectedMessageItem> = emptyList(),
    val kept: KeptAnswers = KeptAnswers(),
    /** What was open in each button. */
    val before: Map<String, TelescopeActionUiState> = emptyMap()
) {
    val isMany: Boolean get() = picks.isNotEmpty()
}

/**
 * The one box next to the picked message (see [TelescopeWorkspaceContent] for its look).
 *
 * This class is the window and the work behind it: it opens right under or above the message, grows and
 * moves smoothly, runs the modules, keeps every answer that was made, and closes.
 *
 * Strictly lazy: the window and its Compose tree exist only while the box is open, so it costs no memory
 * at rest on low-end phones.
 */
internal class TelescopeActionOverlay(
    private val context: Context,
    private val onInsertText: (String) -> Unit,
    private val onEnterMultiSelect: () -> Unit = {},
    private val onUnhandledResultDismissed: (TelescopeActionRestoreSnapshot) -> Unit = {},
    private val many: TelescopeMultiSelectOverlay? = null,
    /** The top of the box while it moves, so the Undo pill of the picks can go along. */
    private val onBoxMoved: (topPx: Int) -> Unit = {},
    /** The keyboard came or went, so the messages below moved. */
    private val onKeyboardMoved: () -> Unit = {},
    private val onDismissed: () -> Unit
) {
    companion object {
        private const val TAG = "TelescopeActionOverlay"
        private const val MOVE_MS = 380L
        private const val COME_MS = 200L
        private const val LEAVE_MS = 160L

        /** The handle and the row with the buttons. Pulling there moves the whole box. */
        private const val PULL_ZONE_DP = 66f
        private val SMOOTH = PathInterpolator(0.2f, 0f, 0f, 1f)
    }

    /** One window with its content. A box that fades out keeps its own, so a new one can open at once. */
    private class Mounted(
        val container: FrameLayout,
        val compose: ComposeView,
        val owner: FloatingOverlayLifecycleOwner,
        val params: WindowManager.LayoutParams
    ) {
        /** It comes or it goes. Every box has its own, so a new one can not stop an old one from leaving. */
        var fade: SteadyMove? = null
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mounted: Mounted? = null
    private var leaving: Mounted? = null
    private var scope: CoroutineScope? = null
    private var activeJob: Job? = null
    private var reader: AnswerReader? = null

    private val uiState = MutableStateFlow(TelescopeActionUiState())
    private val keptChoices = MutableStateFlow<Set<String>>(emptySet())
    private var kept = KeptAnswers()
    private val handledAnswers = HashSet<String>()

    /** What was open in each button, so it comes back when the user returns to it. */
    private val before = HashMap<String, TelescopeActionUiState>()
    private var lastRequest: TextActionRequest? = null
    private var lastPersonaRun: Pair<String, ReplyIntent>? = null
    private var pendingPersonaCommit: PendingPersonaCommit? = null
    private var lastCommittedGenerationId: Long = -1L
    private var generationCounter: Long = 0L
    private var resultExplicitlyHandled: Boolean = false

    // Where the box is.
    private var stage = OneBoxStage()
    private var message: Rect? = null
    private var spot = OneBoxRules.Spot(OneBoxRules.Side.BELOW, 0, 0)
    private var spotIsNew = true
    private var moved = 0
    private var contentHeight = 0
    private var goal = OneBoxRules.Strip(0, 0)
    private var mover: SteadyMove? = null
    private var isPulled = false
    private val screen = FreeScreen(context)

    val isShowing: Boolean
        get() = mounted != null

    /** Where the words of the answer stood on the screen when Insert was tapped. */
    var insertedFromPx: Int? = null
        private set

    /** The top of the box on the screen, or null when it is closed. */
    val boxTopPx: Int?
        get() = if (mounted != null) goal.top else null

    fun show(targetText: String, targetBounds: Rect) {
        dismiss(notifyCaller = false)
        resultExplicitlyHandled = false
        ToneRepository.init(context)
        ReplyPersonaRepository.init(context)
        uiState.value = TelescopeActionUiState(
            sourceText = targetText,
            isMultiSelectActive = false,
            selectedMessageCount = if (targetText.isNotBlank()) 1 else 0
        )
        keptChoices.value = emptySet()
        kept = KeptAnswers()
        message = Rect(targetBounds)
        spotIsNew = true
        moved = 0
        open()
    }

    /** Brings back a box that was closed by accident: the same answers, the same picks, the same place. */
    fun restore(snapshot: TelescopeActionRestoreSnapshot) {
        dismiss(notifyCaller = false)
        resultExplicitlyHandled = false
        ToneRepository.init(context)
        ReplyPersonaRepository.init(context)
        kept = snapshot.kept.copy()
        before.putAll(snapshot.before)
        lastRequest = snapshot.lastRequest
        lastPersonaRun = snapshot.lastPersonaRun
        pendingPersonaCommit = snapshot.pendingPersonaCommit
        message = snapshot.message?.let { Rect(it) }
        moved = snapshot.moved
        spotIsNew = snapshot.side == null
        if (snapshot.side != null) spot = spot.copy(side = snapshot.side)
        publish(snapshot.uiState.copy(isLoading = false, isMultiSelectActive = snapshot.isMany))
        open()
    }

    internal fun currentUiStateForTest(): TelescopeActionUiState = uiState.value

    internal fun setStateForTest(state: TelescopeActionUiState, handled: Boolean = false) {
        uiState.value = state
        resultExplicitlyHandled = handled
    }

    // ───────────────────────────── picking many ─────────────────────────────

    /** "Many" was tapped: nothing is picked yet, and the box goes to the bottom so all messages are free. */
    fun enterMany(keyboardLeaves: Boolean) {
        if (!isShowing) return
        stopWork()
        before.clear()
        moved = 0
        screen.keyboardIsLeaving(keyboardLeaves)
        publish(
            uiState.value.closedTray().copy(
                sourceText = "",
                isMultiSelectActive = true,
                selectedMessageCount = 0
            )
        )
        place(animated = true)
    }

    /** The picked messages changed. The tray closes, because its answer was for other messages. */
    fun setMultiSelectState(active: Boolean, combinedText: String, selectedCount: Int) {
        if (!isShowing) return
        val current = uiState.value
        val changed = current.sourceText != combinedText
        if (changed) {
            stopWork()
            before.clear()
        }
        publish(
            (if (changed) current.closedTray() else current).copy(
                sourceText = combinedText,
                isMultiSelectActive = active,
                selectedMessageCount = selectedCount
            )
        )
    }

    /**
     * The keyboard, the text field or the screen changed.
     *
     * @param keyboardStays we wanted to close the keyboard, but it is still there
     */
    fun onSpaceChanged(keyboardStays: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { onSpaceChanged(keyboardStays) }
            return
        }
        if (keyboardStays) screen.keyboardIsLeaving(false)
        if (isShowing && !isPulled) place(animated = true)
    }

    val messageText: String
        get() = uiState.value.sourceText

    /** After turning the phone the message stands somewhere else. Null = it is not on the screen any more. */
    fun messageMoved(bounds: Rect?) {
        if (!isShowing) return
        message = bounds?.let { Rect(it) }
        spotIsNew = true
        moved = 0
        place(animated = true)
    }

    /** The phone was turned or unfolded. */
    fun reclampForDisplayChange() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { reclampForDisplayChange() }
            return
        }
        val now = mounted ?: return
        val (screenWidth, screenHeight) = screen.sizePx()
        if (screenWidth <= 0 || screenHeight <= 0) return
        val horizontal = horizontalPlace(screenWidth)
        now.params.width = horizontal.widthPx
        now.params.x = horizontal.xPx
        place(animated = false, force = true)
    }

    // ───────────────────────────── the window ─────────────────────────────

    /** The free part of the screen: below the clock, above the keyboard and the text field. */
    private fun freeSpace(): FreeScreen.Space = screen.space(
        picked = message
            ?.takeIf { !uiState.value.isMultiSelectActive }
            ?.let { ScreenRectPx(it.left, it.top, it.right, it.bottom) }
    )

    private fun place(animated: Boolean, force: Boolean = false) {
        val density = context.resources.displayMetrics.density
        val space = freeSpace()
        spot = spotFor(space, density)
        spotIsNew = false
        stage.mostHeight = OneBoxRules.mostHeight(spot, space.top, space.bottom, density)
        val height = contentHeight.coerceAtMost(stage.mostHeight)
        glideTo(OneBoxRules.Strip(OneBoxRules.boxTop(spot, height, moved, space.top, space.bottom), height), animated, force)
    }

    /**
     * Moves and grows the box. While it moves, its window is big enough for the start and the goal, and the
     * box is drawn inside. Android shows a new window size together with the next picture, so nothing jumps.
     */
    private fun glideTo(next: OneBoxRules.Strip, animated: Boolean, force: Boolean = false) {
        val now = mounted ?: return
        val from = OneBoxRules.Strip(stage.boxTop.roundToInt(), stage.boxHeight.roundToInt())
        val nearly = abs(next.top - goal.top) <= 2 && abs(next.height - goal.height) <= 2
        if (mover?.isRunning == true && nearly && animated) {
            goal = next
            setWindow(now, OneBoxRules.around(from, next), force)
            return
        }
        mover?.cancel()
        goal = next
        if (!animated || from == next) {
            arrive(now, force)
            return
        }
        setWindow(now, OneBoxRules.around(from, next), force)
        mover = SteadyMove(
            ms = MOVE_MS,
            shape = SMOOTH,
            onEnd = { if (mounted === now) arrive(now, false) }
        ) { t ->
            if (mounted === now) {
                stage.boxTop = from.top + (goal.top - from.top) * t
                stage.boxHeight = from.height + (goal.height - from.height) * t
                onBoxMoved(stage.boxTop.roundToInt())
            }
        }.start()
    }

    private fun arrive(now: Mounted, force: Boolean) {
        stage.boxTop = goal.top.toFloat()
        stage.boxHeight = goal.height.toFloat()
        setWindow(now, goal, force)
        onBoxMoved(goal.top)
    }

    private fun setWindow(now: Mounted, strip: OneBoxRules.Strip, force: Boolean = false) {
        if (!force && now.params.y == strip.top && now.params.height == strip.height) return
        now.params.y = strip.top
        now.params.height = strip.height
        stage.windowTop = strip.top
        if (now.container.isAttachedToWindow) {
            try {
                windowManager?.updateViewLayout(now.container, now.params)
            } catch (_: Throwable) {
            }
        }
    }

    private fun horizontalPlace(screenWidth: Int) = TelescopeOverlayLayoutMath.computeHorizontalPlacement(
        screenWidthPx = screenWidth,
        density = context.resources.displayMetrics.density,
        maxWidthDp = TelescopeOverlayLayoutMath.MAX_BAR_WIDTH_DP
    )

    private fun open() {
        val wm = windowManager ?: return
        ThemeRepository.init(context)
        val density = context.resources.displayMetrics.density
        val work = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = work
        reader = AnswerReader(context)
        screen.keyboardIsLeaving(false)
        isPulled = false
        val here = OneBoxStage()
        stage = here

        val owner = FloatingOverlayLifecycleOwner().apply {
            onCreate()
            onStart()
            onResume()
        }
        val safeContext = createFontWeightSafeContext(context)
        val container = PullableBox(safeContext).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        owner.attachToView(container)
        val compose = ComposeView(safeContext).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            owner.attachToView(this)
            isFocusable = false
            isFocusableInTouchMode = false
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner))
            setContent { Content(here) }
        }
        container.addView(
            compose,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // First the place for the closed box. It opens from a thin strip on the side of the message.
        contentHeight = (OneBoxRules.REST_HEIGHT_DP * density).toInt()
        val space = freeSpace()
        spot = spotFor(space, density)
        spotIsNew = false
        here.mostHeight = OneBoxRules.mostHeight(spot, space.top, space.bottom, density)
        goal = OneBoxRules.Strip(
            OneBoxRules.boxTop(spot, contentHeight, moved, space.top, space.bottom),
            contentHeight
        )
        val thin = (OneBoxRules.OPENS_FROM_DP * density).toInt().coerceAtMost(goal.height)
        here.windowTop = goal.top
        here.boxHeight = thin.toFloat()
        here.boxTop = (if (spot.side == OneBoxRules.Side.BELOW) goal.top else goal.bottom - thin).toFloat()

        val horizontal = horizontalPlace(screen.sizePx().first)
        @Suppress("DEPRECATION")
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            horizontal.widthPx,
            goal.height,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = horizontal.xPx
            y = goal.top
            windowAnimations = 0
            standStill()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val now = Mounted(container, compose, owner, params)
        try {
            wm.addView(container, params)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed attaching TelescopeActionOverlay", t)
            takeDown(now)
            work.cancel()
            scope = null
            reader?.release()
            reader = null
            return
        }
        mounted = now
        here.onHeight = { height ->
            // The box was measured in the middle of drawing. The window may only change after that.
            mainHandler.post {
                if (mounted === now && stage === here && height > 0 && height != contentHeight) {
                    contentHeight = height
                    place(animated = !isPulled)
                }
            }
        }
        compose.alpha = 0f
        now.fade = SteadyMove(COME_MS, AccelerateDecelerateInterpolator()) { compose.alpha = it }.start()
        glideTo(goal, animated = true)

        work.launch {
            combine(FloatingBubbleManager.imeWindowState, FloatingBubbleManager.focusedFieldBounds) { a, b -> a to b }
                .drop(1)
                .collect { onSpaceChanged() }
        }
        work.launch {
            FloatingBubbleManager.imeWindowState.drop(1).collect { onKeyboardMoved() }
        }
    }

    private fun spotFor(space: FreeScreen.Space, density: Float): OneBoxRules.Spot {
        val at = message
        if (uiState.value.isMultiSelectActive || at == null) return OneBoxRules.spotAtBottom(space.top, space.bottom)
        return OneBoxRules.spotNextTo(
            messageTop = at.top,
            messageBottom = at.bottom,
            top = space.top,
            bottom = space.bottom,
            density = density,
            before = if (spotIsNew) null else spot.side
        )
    }

    @Composable
    private fun Content(here: OneBoxStage) {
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
        val keptNow by keptChoices.collectAsState()
        val picking = many?.state?.collectAsState()?.value
        // While the box fades out the picks are gone already. Until then it keeps showing them.
        val lastPicking = remember { arrayOfNulls<TelescopeMultiSelectUiState>(1) }
        if (picking != null) lastPicking[0] = picking
        val reading = reader?.reading?.collectAsState()?.value
        val dark by ThemeRepository.isDarkTheme.collectAsState()
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
            MyApplicationTheme(darkTheme = dark, dynamicColor = true) {
                TelescopeWorkspaceContent(
                    state = state,
                    enabledModules = enabledModules,
                    pinnedPersonas = pinnedPersonas,
                    enabledLanguages = enabledLanguages,
                    enabledTones = enabledTones,
                    enabledPersonas = enabledPersonas,
                    replyOrderIds = replyOrderIds,
                    disabledBuiltInReplies = disabledBuiltInReplies,
                    onEnterMultiSelect = { if (!uiState.value.isMultiSelectActive) onEnterMultiSelect() },
                    onSelectModule = { handleModuleSelected(it) },
                    onSelectPinnedPersona = { handlePersonaOpened(it, fromReplySubMenu = false) },
                    onSelectLanguage = { handleLanguageSelected(it) },
                    onSelectReplyLength = { handleReplyLengthSelected(it) },
                    onSelectReplyPersona = { handlePersonaOpened(it, fromReplySubMenu = true) },
                    onBackFromPersonaToReply = { handleBackFromPersonaToReply() },
                    onSelectPersonaIntent = { persona, intent -> handlePersonaIntentSelected(persona, intent) },
                    onSelectTone = { handleToneSelected(it) },
                    onCloseCard = { handleClose() },
                    onCopyResult = { text ->
                        markHandled()
                        commitPendingPersonaTurnIfNeeded()
                        copyToClipboard(text)
                    },
                    onRetry = { retryLastAction() },
                    onInsertResult = { text ->
                        markHandled()
                        commitPendingPersonaTurnIfNeeded()
                        insertedFromPx = here.wordsTop?.let { here.windowTop + it.roundToInt() }
                        dismiss(notifyCaller = true, offerRestore = false)
                        onInsertText(text)
                    },
                    many = if (state.isMultiSelectActive) {
                        picking ?: lastPicking[0] ?: TelescopeMultiSelectUiState()
                    } else {
                        null
                    },
                    manyActions = many,
                    keptChoices = keptNow,
                    reading = reading,
                    onListen = { text -> listen(text) },
                    stage = here
                )
            }
        }
    }

    /**
     * Closes the box. With [notifyCaller] the user closed it: it fades out, and an answer that was neither
     * copied nor inserted, or a set of picked messages, can be brought back with Restore.
     */
    fun dismiss(notifyCaller: Boolean = true, offerRestore: Boolean = true) {
        val now = mounted
        val current = uiState.value
        val picks = if (current.isMultiSelectActive) many?.picked.orEmpty() else emptyList()
        val hasLooseAnswer = !resultExplicitlyHandled && !current.resultText.isNullOrBlank() && !current.isLoading
        val snapshot = if (notifyCaller && offerRestore && now != null && (hasLooseAnswer || picks.isNotEmpty())) {
            TelescopeActionRestoreSnapshot(
                id = UUID.randomUUID().toString(),
                uiState = current.copy(isLoading = false),
                lastRequest = lastRequest,
                lastPersonaRun = lastPersonaRun,
                pendingPersonaCommit = pendingPersonaCommit,
                createdAtElapsedMs = SystemClock.elapsedRealtime(),
                message = message?.let { Rect(it) },
                side = spot.side,
                moved = moved,
                picks = picks,
                kept = kept.copy(),
                before = before.toMap()
            )
        } else {
            null
        }

        mover?.cancel()
        mover = null
        activeJob?.cancel()
        activeJob = null
        scope?.cancel()
        scope = null
        reader?.release()
        reader = null
        mounted = null
        isPulled = false
        before.clear()
        handledAnswers.clear()
        lastRequest = null
        lastPersonaRun = null
        pendingPersonaCommit = null

        leaving?.let { takeDown(it) }
        leaving = null
        if (now != null) {
            if (notifyCaller && now.container.isAttachedToWindow) fadeAway(now) else takeDown(now)
        }
        if (notifyCaller && now != null) {
            onDismissed()
            if (snapshot != null) onUnhandledResultDismissed(snapshot)
        }
    }

    private fun fadeAway(old: Mounted) {
        leaving = old
        old.params.flags = old.params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager?.updateViewLayout(old.container, old.params) }
        old.fade?.cancel()
        val shownNow = old.compose.alpha
        old.fade = SteadyMove(
            ms = LEAVE_MS,
            shape = AccelerateDecelerateInterpolator(),
            onEnd = {
                if (leaving === old) {
                    leaving = null
                    takeDown(old)
                }
            }
        ) { old.compose.alpha = shownNow * (1f - it) }.start()
    }

    private fun takeDown(old: Mounted) {
        old.fade?.cancel()
        try {
            old.compose.disposeComposition()
        } catch (_: Throwable) {
        }
        try {
            windowManager?.removeViewImmediate(old.container)
        } catch (_: Throwable) {
            try {
                windowManager?.removeView(old.container)
            } catch (_: Throwable) {
            }
        }
        try {
            old.owner.onPause()
            old.owner.onStop()
            old.owner.onDestroy()
        } catch (_: Throwable) {
        }
    }

    /**
     * ✕ closes only what is open: first the list or the tray, and the picked messages stay. With nothing
     * open it closes the box.
     */
    private fun handleClose() {
        if (uiState.value.isMultiSelectActive) {
            if (many?.closeList() == true) return
            if (uiState.value.activeModuleId != null) {
                rememberOpenButton()
                stopWork()
                publish(uiState.value.closedTray())
                return
            }
        }
        dismiss(notifyCaller = true)
    }

    /** The user can pull the box up or down at its handle and its row of buttons. */
    private inner class PullableBox(ctx: Context) : FrameLayout(ctx) {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        private val zone = PULL_ZONE_DP * ctx.resources.displayMetrics.density
        private var canPull = false
        private var downX = 0f
        private var downY = 0f
        private var movedBefore = 0

        private fun down(ev: MotionEvent) {
            val top = stage.boxTop - stage.windowTop
            canPull = mounted?.container === this && ev.y >= top && ev.y <= top + zone
            isPulled = false
            downX = ev.rawX
            downY = ev.rawY
            movedBefore = moved
        }

        private fun isPull(ev: MotionEvent): Boolean {
            if (!canPull) return false
            val dx = abs(ev.rawX - downX)
            val dy = abs(ev.rawY - downY)
            return dy > slop && dy > dx * 1.25f
        }

        private fun pull(ev: MotionEvent) {
            val now = mounted ?: return
            if (now.container !== this) return
            val space = freeSpace()
            val height = contentHeight.coerceAtMost(stage.mostHeight)
            val own = if (spot.side == OneBoxRules.Side.BELOW) spot.edge else spot.edge - height
            val top = OneBoxRules.boxTop(spot, height, movedBefore + (ev.rawY - downY).roundToInt(), space.top, space.bottom)
            moved = top - own
            mover?.cancel()
            goal = OneBoxRules.Strip(top, height)
            arrive(now, false)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> down(ev)
                MotionEvent.ACTION_MOVE -> if (isPull(ev)) {
                    isPulled = true
                    pull(ev)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
            }
            return super.onInterceptTouchEvent(ev)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> {
                    // While picking many, every tap on a message is outside this window: the box stays.
                    if (!uiState.value.isMultiSelectActive) dismiss(notifyCaller = true)
                }
                MotionEvent.ACTION_DOWN -> down(event)
                MotionEvent.ACTION_MOVE -> if (isPulled || isPull(event)) {
                    isPulled = true
                    pull(event)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
            }
            return true
        }

        private fun release() {
            canPull = false
            isPulled = false
        }
    }

    // ───────────────────────────── the buttons ─────────────────────────────

    private fun publish(next: TelescopeActionUiState) {
        uiState.value = next
        val button = next.activeModuleId
        keptChoices.value = if (button == null) {
            emptySet()
        } else {
            kept.choices(next.sourceText, button, next.activePersonaId)
        }
    }

    private fun keyOf(s: TelescopeActionUiState): String =
        kept.key(s.sourceText, s.activeModuleId.orEmpty(), s.activePersonaId, s.choice)

    /** Shows an answer that was made before. False when there is none yet. */
    private fun showKept(next: TelescopeActionUiState): Boolean {
        val key = keyOf(next)
        val answer = kept[key] ?: return false
        stopWork()
        lastRequest = answer.request
        lastPersonaRun = answer.personaRun
        pendingPersonaCommit = answer.commit?.takeIf { it.generationId != lastCommittedGenerationId }
        resultExplicitlyHandled = key in handledAnswers
        publish(next.copy(cardTitle = answer.title, isLoading = false, resultText = answer.text, errorMessage = null))
        return true
    }

    private fun stopWork() {
        activeJob?.cancel()
        activeJob = null
        generationCounter++
        lastRequest = null
        lastPersonaRun = null
        pendingPersonaCommit = null
        reader?.stop()
    }

    private fun markHandled() {
        resultExplicitlyHandled = true
        handledAnswers.add(keyOf(uiState.value))
    }

    /** What is open right now comes back when the user returns to this button. */
    private fun rememberOpenButton() {
        val s = uiState.value
        val button = s.activeModuleId ?: return
        before[button] = s
    }

    private fun ensureHasSourceText(): Boolean {
        if (uiState.value.sourceText.isNotBlank()) return true
        Toast.makeText(context, "Tap a message first", Toast.LENGTH_SHORT).show()
        return false
    }

    private fun handleModuleSelected(module: ModuleItem) {
        val listWasOpen = many?.closeList() == true
        val current = uiState.value
        val isOpen = current.activeModuleId == module.id && !listWasOpen
        val closed = current.closedTray()
        if (TelescopeExecutionPolicy.executesImmediatelyOnTap(module.id)) {
            if (isOpen && (current.isLoading || current.resultText != null)) return
            if (!ensureHasSourceText()) return
            rememberOpenButton()
            val next = closed.copy(activeModuleId = module.id, cardTitle = module.name)
            if (showKept(next)) return
            publish(next)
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

        // These only open their choices and wait for a tap there (zero API calls).
        val emptyHint = when (module.id) {
            ToneRepository.MODULE_TRANSLATE ->
                if (ToneRepository.getEnabledLanguages().isEmpty()) "Add a language in Rapcha first." else null
            ToneRepository.MODULE_TONE ->
                if (ToneRepository.getEnabledTones().isEmpty()) "Add a tone in Rapcha first." else null
            else -> null
        }
        val open = closed.copy(activeModuleId = module.id, cardTitle = module.name, errorMessage = emptyHint)
        if (!isOpen) {
            rememberOpenButton()
            if (comeBackTo(open)) return
        }
        stopWork()
        publish(open)
    }

    /** The user returns to a button: the same answer, or the same person, is open again. */
    private fun comeBackTo(open: TelescopeActionUiState): Boolean {
        val old = before[open.activeModuleId] ?: return false
        val same = old.copy(
            sourceText = open.sourceText,
            isMultiSelectActive = open.isMultiSelectActive,
            selectedMessageCount = open.selectedMessageCount
        )
        if (old.choice != null && showKept(same)) return true
        if (old.activePersonaId == null || !old.enteredPersonaFromReplySubMenu) return false
        stopWork()
        publish(
            open.copy(
                activePersonaId = old.activePersonaId,
                enteredPersonaFromReplySubMenu = true,
                cardTitle = old.cardTitle
            )
        )
        return true
    }

    private fun handlePersonaOpened(persona: ReplyPersona, fromReplySubMenu: Boolean) {
        val listWasOpen = many?.closeList() == true
        val current = uiState.value
        val button = if (fromReplySubMenu) {
            ToneRepository.MODULE_REPLY
        } else {
            TelescopeExecutionPolicy.pinnedBarIdFor(persona.id)
        }
        val open = current.closedTray().copy(
            activeModuleId = button,
            activePersonaId = persona.id,
            enteredPersonaFromReplySubMenu = fromReplySubMenu,
            cardTitle = titleOf(persona)
        )
        if (!fromReplySubMenu && (current.activeModuleId != button || listWasOpen)) {
            rememberOpenButton()
            if (comeBackTo(open)) return
        }
        stopWork()
        publish(open)
    }

    private fun titleOf(persona: ReplyPersona): String =
        if (persona.iconEmoji.isNotBlank()) "${persona.iconEmoji} ${persona.name}" else persona.name

    private fun handleBackFromPersonaToReply() {
        stopWork()
        publish(uiState.value.closedTray().copy(activeModuleId = ToneRepository.MODULE_REPLY, cardTitle = "Reply"))
    }

    /** A choice was tapped: its answer is there already, or it is made now. */
    private fun choose(next: TelescopeActionUiState, run: () -> Unit) {
        val current = uiState.value
        val isSame = current.activeModuleId == next.activeModuleId &&
            current.activePersonaId == next.activePersonaId &&
            current.choice == next.choice
        if (isSame && (current.isLoading || current.resultText != null)) return
        if (!ensureHasSourceText()) return
        if (showKept(next)) return
        publish(next)
        run()
    }

    private fun handlePersonaIntentSelected(persona: ReplyPersona, intent: ReplyIntent) {
        val current = uiState.value
        val title = "${titleOf(persona)} • ${intent.label}"
        choose(
            current.copy(
                activePersonaId = persona.id,
                selectedPersonaIntent = intent,
                selectedReplyLength = null,
                cardTitle = title,
                isLoading = false,
                resultText = null,
                errorMessage = null
            )
        ) { runPersonaRequest(personaId = persona.id, intent = intent, title = title) }
    }

    private fun handleLanguageSelected(lang: TargetLanguageItem) {
        val current = uiState.value
        choose(
            current.closedTray().copy(
                activeModuleId = ToneRepository.MODULE_TRANSLATE,
                selectedLanguageId = lang.id,
                cardTitle = lang.name
            )
        ) {
            ToneRepository.setLastTranslateLanguage(lang.name)
            runRequest(
                TextActionRequest.Translate(
                    text = current.sourceText,
                    languageName = lang.name,
                    instruction = lang.instruction
                ),
                title = lang.name
            )
        }
    }

    private fun handleReplyLengthSelected(length: ReplyLength) {
        val current = uiState.value
        choose(
            current.closedTray().copy(
                activeModuleId = ToneRepository.MODULE_REPLY,
                selectedReplyLength = length,
                cardTitle = length.displayName
            )
        ) {
            ToneRepository.setLastReplyLength(length.displayName)
            runRequest(TextActionRequest.Reply(current.sourceText, length), title = length.displayName)
        }
    }

    private fun handleToneSelected(tone: ToneItem) {
        val current = uiState.value
        choose(
            current.closedTray().copy(
                activeModuleId = ToneRepository.MODULE_TONE,
                selectedToneId = tone.id,
                cardTitle = tone.displayLabel
            )
        ) {
            runRequest(
                TextActionRequest.Tone(current.sourceText, tone.name, tone.instruction),
                title = tone.displayLabel
            )
        }
    }

    private fun retryLastAction() {
        val title = uiState.value.cardTitle
        val personaRun = lastPersonaRun
        val request = lastRequest
        if (personaRun == null && request == null) return
        kept.remove(keyOf(uiState.value))
        handledAnswers.remove(keyOf(uiState.value))
        if (personaRun != null) {
            runPersonaRequest(personaId = personaRun.first, intent = personaRun.second, title = title)
        } else if (request != null) {
            runRequest(request, title = title)
        }
    }

    private fun listen(text: String) {
        val state = uiState.value
        val language = if (state.activeModuleId == ToneRepository.MODULE_TRANSLATE) {
            ToneRepository.languages.value
                .firstOrNull { it.id == state.selectedLanguageId }
                ?.let { LanguageFlags.locale(BoxPictures.word(it)) }
        } else {
            null
        }
        reader?.toggle(text, language) {
            Toast.makeText(context, "No voice on this phone", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startWork(title: String): Long {
        reader?.stop()
        activeJob?.cancel()
        resultExplicitlyHandled = false
        pendingPersonaCommit = null
        publish(uiState.value.copy(cardTitle = title, isLoading = true, resultText = null, errorMessage = null))
        return ++generationCounter
    }

    private fun runPersonaRequest(personaId: String, intent: ReplyIntent, title: String) {
        val livePersona = ReplyPersonaRepository.getPersonaById(personaId) ?: return
        val incoming = uiState.value.sourceText
        val genId = startWork(title)
        val key = keyOf(uiState.value)
        lastRequest = null
        lastPersonaRun = personaId to intent
        val s = scope ?: return
        activeJob = s.launch {
            val res = ReplyPersonaGeminiClient.streamPersonaReply(
                context = context,
                persona = livePersona,
                incomingMessage = incoming,
                intent = intent,
                onPartialText = { partial -> s.launch(Dispatchers.Main.immediate) { showPart(genId, partial) } }
            )
            if (generationCounter != genId) return@launch
            when (res) {
                is PersonaStreamResult.Success -> {
                    val commit = PendingPersonaCommit(
                        generationId = genId,
                        personaId = personaId,
                        incomingMessage = incoming,
                        intent = intent,
                        generatedReply = res.text,
                        promptTokenCount = res.promptTokenCount
                    )
                    pendingPersonaCommit = commit
                    finish(key, KeptAnswers.Answer(res.text, title, null, personaId to intent, commit))
                }
                is PersonaStreamResult.Error -> fail(res.message)
            }
        }
    }

    private fun runRequest(request: TextActionRequest, title: String) {
        val genId = startWork(title)
        val key = keyOf(uiState.value)
        lastRequest = request
        lastPersonaRun = null
        val s = scope ?: return
        activeJob = s.launch {
            val res = FloatingTextActionsClient.executeStreaming(
                context = context,
                request = request,
                onPartialText = { partial -> s.launch(Dispatchers.Main.immediate) { showPart(genId, partial) } }
            )
            if (generationCounter != genId) return@launch
            when (res) {
                is TextActionResult.Success -> finish(key, KeptAnswers.Answer(res.text, title, request, null, null))
                is TextActionResult.Error -> fail(res.message)
            }
        }
    }

    private fun showPart(genId: Long, partial: String) {
        if (generationCounter == genId && uiState.value.isLoading) {
            uiState.value = uiState.value.copy(resultText = partial, errorMessage = null)
        }
    }

    private fun finish(key: String, answer: KeptAnswers.Answer) {
        kept.put(key, answer)
        publish(uiState.value.copy(isLoading = false, resultText = answer.text, errorMessage = null))
    }

    private fun fail(words: String) {
        publish(uiState.value.copy(isLoading = false, resultText = null, errorMessage = words))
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

    /** The button shows a check. Android 13 and newer also shows by itself what was copied. */
    private fun copyToClipboard(text: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Rapcha result", text))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            }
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
