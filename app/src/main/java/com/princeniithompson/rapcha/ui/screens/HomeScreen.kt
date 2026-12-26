package com.princeniithompson.rapcha.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyOff
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.service.floating.DevicePerformanceTier
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager
import com.princeniithompson.rapcha.service.floating.FloatingNotificationManager
import com.princeniithompson.rapcha.service.floating.HomeCarouselPolicy
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.components.FloatingDictationPopup
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.components.RapchaTabTopBar
import com.princeniithompson.rapcha.ui.components.overlay.CompactRecordingBar
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowOverlayPill
import com.princeniithompson.rapcha.ui.components.overlay.rememberDynamicAuroraPalette
import com.princeniithompson.rapcha.ui.expressive.AskFirstDialog
import com.princeniithompson.rapcha.ui.expressive.Cookie12Soft
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.FitButtons
import com.princeniithompson.rapcha.ui.expressive.FitPreview
import com.princeniithompson.rapcha.ui.expressive.FixPill
import com.princeniithompson.rapcha.ui.expressive.HomeCards
import com.princeniithompson.rapcha.ui.expressive.LocalRapchaSnack
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.LongPhase
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaRow
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SnackKind
import com.princeniithompson.rapcha.ui.expressive.SpeedCard
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.WordsCard
import com.princeniithompson.rapcha.ui.expressive.popIn
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberHomeCardsState
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shakeOn
import com.princeniithompson.rapcha.ui.expressive.shortTap
import com.princeniithompson.rapcha.ui.expressive.tick
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Home screen redesigned in Material 3 Expressive look (pictures H1-H11).
 * Same order and actions: alerts, swipe cards, dots, new word card, day title, history.
 */
@Composable
fun HomeScreen(
    activeChrome: BubbleChromeStyle,
    onChooseChrome: (BubbleChromeStyle) -> Unit,
    totals: DictationStats.Totals,
    recentItems: List<RecentDictations.Item>,
    keepAwakeNeedsFix: Boolean,
    onOpenMenu: () -> Unit,
    onOpenKeepAwake: () -> Unit,
    modifier: Modifier = Modifier,
    onDeleteItem: (Long) -> Unit = {},
    autoScroll: Boolean = true,
    initialPage: Int = HomeCarouselPolicy.PAGE_WORDS_BUBBLE,
    apiKeyMissingOrInvalid: Boolean = false,
    isProvisioningKey: Boolean = false,
    onConnectApiKey: () -> Unit = {},
    onOpenVoiceReview: (String?) -> Unit = {},
    drawerAlertCount: Int = 0
) {
    val context = LocalContext.current
    val snack = LocalRapchaSnack.current
    val scheme = MaterialTheme.colorScheme
    val tones = rapchaTones()
    val coroutineScope = rememberCoroutineScope()
    val groupedHistory = remember(recentItems) { recentItems.groupBy { it.dateHeader() } }
    val pendingCandidates by CustomVocabularyRepository.pendingCandidates.collectAsState()
    val pendingRetry by FailedDictationRetryManager.pendingRetry.collectAsState()
    val isRetryingDictation by FailedDictationRetryManager.isRetrying.collectAsState()

    var retrySuccessSnapshot by remember {
        mutableStateOf<FailedDictationRetryManager.PendingRetryDictation?>(null)
    }
    var retryWrong by remember { mutableIntStateOf(0) }
    val retryDone = rememberLongAction()

    var pendingDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    val pendingDeleteItem = remember(pendingDeleteId, recentItems) {
        pendingDeleteId?.let { id -> recentItems.firstOrNull { it.id == id } }
    }

    LaunchedEffect(Unit) {
        FailedDictationRetryManager.init(context)
    }

    val listState = rememberLazyListState()
    val displayRetryClip = pendingRetry ?: retrySuccessSnapshot

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.background)
            .testTag("home_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            RapchaTabTopBar(
                alertCount = drawerAlertCount,
                onOpenMenu = onOpenMenu
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("home_list"),
                contentPadding = PaddingValues(bottom = 96.dp)
            ) {
                val alertKinds = buildList {
                    if (apiKeyMissingOrInvalid) add("api_key")
                    if (keepAwakeNeedsFix) add("keep_awake")
                    if (displayRetryClip != null) add("retry")
                }

                if (alertKinds.isNotEmpty()) {
                    item(key = "home_alerts_group") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            alertKinds.forEachIndexed { idx, kind ->
                                when (kind) {
                                    "api_key" -> {
                                        RapchaRow(
                                            icon = Icons.Rounded.Key,
                                            title = if (isProvisioningKey) "Checking key" else "API key needed",
                                            index = idx,
                                            count = alertKinds.size,
                                            cookie = tones.warnBox,
                                            cookieInk = tones.warn,
                                            onClick = onConnectApiKey,
                                            modifier = Modifier.testTag("home_api_key_banner"),
                                            trailing = {
                                                FixPill(
                                                    text = if (isProvisioningKey) "Working" else "Set up",
                                                    icon = Icons.AutoMirrored.Rounded.ArrowForward,
                                                    busy = isProvisioningKey,
                                                    onClick = onConnectApiKey,
                                                    modifier = Modifier.testTag("home_api_key_cta")
                                                )
                                            }
                                        )
                                    }
                                    "keep_awake" -> {
                                        RapchaRow(
                                            icon = RapchaIcons.Bubble,
                                            title = "Bubble needs you",
                                            index = idx,
                                            count = alertKinds.size,
                                            cookie = tones.warnBox,
                                            cookieInk = tones.warn,
                                            onClick = onOpenKeepAwake,
                                            modifier = Modifier.testTag("home_keep_awake_banner"),
                                            trailing = {
                                                FixPill(
                                                    text = "Fix",
                                                    icon = Icons.Rounded.Build,
                                                    onClick = onOpenKeepAwake,
                                                    modifier = Modifier.testTag("home_keep_awake_cta")
                                                )
                                            }
                                        )
                                    }
                                    "retry" -> {
                                        val failedClip = displayRetryClip ?: return@forEachIndexed
                                        RapchaRow(
                                            icon = null,
                                            title = "Failed dictation",
                                            line = "${failedClip.audioSec}s",
                                            index = idx,
                                            count = alertKinds.size,
                                            leading = {
                                                LongCookie(
                                                    action = retryDone,
                                                    icon = Icons.Rounded.CloudOff,
                                                    size = 44.dp,
                                                    iconSize = 22.dp,
                                                    shape = SquareCookie,
                                                    container = scheme.errorContainer,
                                                    content = scheme.error
                                                )
                                            },
                                            modifier = Modifier
                                                .shakeOn(retryWrong)
                                                .testTag("home_retry_dictation_card"),
                                            trailing = {
                                                FixPill(
                                                    text = if (isRetryingDictation) "Typing" else "Retry",
                                                    icon = Icons.Rounded.Refresh,
                                                    danger = true,
                                                    busy = isRetryingDictation,
                                                    onClick = {
                                                        if (!isRetryingDictation && retryDone.phase == LongPhase.Rest) {
                                                            coroutineScope.launch {
                                                                val result = FailedDictationRetryManager.retryPending(
                                                                    context = context,
                                                                    triggerSource = "home",
                                                                    showToast = false
                                                                )
                                                                when (result) {
                                                                    is FailedDictationRetryManager.RetryResult.Success -> {
                                                                        retrySuccessSnapshot = failedClip
                                                                        retryDone.play(success = true) {
                                                                            retrySuccessSnapshot = null
                                                                            retryDone.reset()
                                                                            snack.show("Typed")
                                                                        }
                                                                    }
                                                                    FailedDictationRetryManager.RetryResult.NoInternet -> {
                                                                        retryWrong++
                                                                        snack.show("No internet", Icons.Rounded.CloudOff, SnackKind.Removed)
                                                                    }
                                                                    FailedDictationRetryManager.RetryResult.MissingApiKey -> {
                                                                        retryWrong++
                                                                        snack.show("No key", Icons.Rounded.KeyOff, SnackKind.Removed)
                                                                    }
                                                                    is FailedDictationRetryManager.RetryResult.Failed -> {
                                                                        retryWrong++
                                                                        snack.show("Retry failed", Icons.Rounded.CloudOff, SnackKind.Removed)
                                                                    }
                                                                    else -> Unit
                                                                }
                                                            }
                                                        }
                                                    },
                                                    modifier = Modifier.testTag("home_retry_dictation_button")
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }

                // Top carousel: real bubble previews, then Words spoken and WPM
                item(key = "home_carousel_section") {
                    TopCarouselSection(
                        activeChrome = activeChrome,
                        onChooseChrome = onChooseChrome,
                        totals = totals,
                        autoScroll = autoScroll,
                        initialPage = initialPage
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                // Pending Voice-First Learning Card (H9)
                val firstPending = pendingCandidates.firstOrNull()
                if (firstPending != null) {
                    item(key = "pending_vocab_${firstPending.id}") {
                        PendingCandidateCard(
                            prompt = firstPending.spokenPrompt,
                            cardTag = "home_pending_candidate_card",
                            yesTag = "home_pending_candidate_yes",
                            noTag = "home_pending_candidate_no",
                            editTag = "home_pending_candidate_edit",
                            onYes = {
                                CustomVocabularyRepository.approveCandidate(firstPending.id)
                                FloatingNotificationManager.cancelVocabularyNotification(context)
                                snack.show("Added")
                            },
                            onNo = {
                                CustomVocabularyRepository.rejectCandidate(firstPending.id)
                                FloatingNotificationManager.cancelVocabularyNotification(context)
                            },
                            onEdit = { onOpenVoiceReview(firstPending.id) },
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .animateItem()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                // Day-grouped history list or empty state (H10)
                if (groupedHistory.isEmpty()) {
                    item(key = "home_empty_state") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 32.dp, vertical = 48.dp)
                                .testTag("home_empty_history"),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CookieIcon(
                                icon = Icons.Rounded.Mic,
                                size = 88.dp,
                                iconSize = 38.dp,
                                shape = Cookie12Soft,
                                container = scheme.surfaceContainerHigh,
                                content = scheme.primary
                            )
                            Spacer(modifier = Modifier.height(18.dp))
                            Text(
                                text = "No dictations yet",
                                style = RapchaType.CardTitle,
                                color = scheme.onBackground,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Tap the bubble and talk. Your words show up here.",
                                style = RapchaType.Soft,
                                color = scheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    groupedHistory.forEach { (dateHeader, itemsInGroup) ->
                        item(key = "header_$dateHeader") {
                            Text(
                                text = dateHeader,
                                style = RapchaType.PageTitle,
                                color = scheme.onBackground,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                        items(itemsInGroup, key = { it.id }) { item ->
                            HistoryCardItem(
                                item = item,
                                onCopy = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Transcription", item.text))
                                    snack.show("Copied")
                                },
                                onShare = {
                                    val sendIntent = Intent().apply {
                                        action = Intent.ACTION_SEND
                                        putExtra(Intent.EXTRA_TEXT, item.text)
                                        type = "text/plain"
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Share Transcription"))
                                },
                                onDeleteRequest = { pendingDeleteId = item.id },
                                modifier = Modifier
                                    .padding(horizontal = 12.dp)
                                    .animateItem()
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }

    pendingDeleteItem?.let { item ->
        AskFirstDialog(
            title = "Delete this?",
            yes = "Delete",
            onNo = { pendingDeleteId = null },
            onYes = {
                pendingDeleteId = null
                onDeleteItem(item.id)
                snack.show("Deleted", Icons.Rounded.DeleteOutline, SnackKind.Removed)
            }
        )
    }
}

/** Shared expressive card for a pending vocabulary/shortcut suggestion (used on Home H9 and Dictionary D8). */
@Composable
internal fun PendingCandidateCard(
    prompt: String,
    cardTag: String,
    yesTag: String,
    noTag: String,
    editTag: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val done = rememberLongAction()
    val locked = done.phase != LongPhase.Rest

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(scheme.primaryContainer, RoundedCornerShape(28.dp))
            .padding(16.dp)
            .testTag(cardTag),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LongCookie(
                action = done,
                icon = Icons.Rounded.MenuBook,
                size = 44.dp,
                iconSize = 22.dp,
                shape = SquareCookie,
                container = scheme.surface,
                content = scheme.primary
            )
            Text(
                text = prompt,
                style = RapchaType.Row,
                color = scheme.onPrimaryContainer,
                modifier = Modifier.weight(1f)
            )
        }

        FitButtons(gap = 8.dp) {
            RapchaPill(
                text = "No",
                icon = Icons.Rounded.Close,
                style = PillStyle.Soft,
                container = scheme.surface,
                enabled = !locked,
                onClick = onNo,
                modifier = Modifier.testTag(noTag)
            )
            RapchaPill(
                text = "Edit",
                icon = Icons.Rounded.Edit,
                style = PillStyle.Soft,
                container = scheme.surface,
                enabled = !locked,
                onClick = onEdit,
                modifier = Modifier.testTag(editTag)
            )
            RapchaPill(
                text = "Yes",
                icon = Icons.Rounded.Check,
                style = PillStyle.Main,
                enabled = !locked,
                after = 0L,
                onClick = {
                    done.play(success = true) {
                        done.reset()
                        onYes()
                    }
                },
                modifier = Modifier.testTag(yesTag)
            )
        }
    }
}

@Composable
private fun TopCarouselSection(
    activeChrome: BubbleChromeStyle,
    onChooseChrome: (BubbleChromeStyle) -> Unit,
    totals: DictationStats.Totals,
    autoScroll: Boolean,
    initialPage: Int
) {
    val totalPages = HomeCarouselPolicy.PAGE_COUNT
    val safeStart = initialPage.coerceIn(0, totalPages - 1)
    val state = rememberHomeCardsState(count = totalPages, start = safeStart)

    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val autoMoveMs = if (autoScroll && isResumed) HomeCarouselPolicy.IDLE_PAGE_MS else 0L

    HomeCards(
        state = state,
        count = totalPages,
        autoMoveMs = autoMoveMs,
        pagerTag = "home_carousel",
        dotsTag = "home_carousel_dots"
    ) { index, inMiddle ->
        when (index) {
            HomeCarouselPolicy.PAGE_WORDS_BUBBLE -> BubbleChoicePage(
                style = BubbleChromeStyle.ORIGINAL,
                title = "Original",
                active = activeChrome == BubbleChromeStyle.ORIGINAL,
                onChoose = { onChooseChrome(BubbleChromeStyle.ORIGINAL) }
            )
            HomeCarouselPolicy.PAGE_MINI_BUBBLE -> BubbleChoicePage(
                style = BubbleChromeStyle.COMPACT,
                title = "Mini",
                active = activeChrome == BubbleChromeStyle.COMPACT,
                onChoose = { onChooseChrome(BubbleChromeStyle.COMPACT) }
            )
            HomeCarouselPolicy.PAGE_PIXEL_GLOW_BUBBLE -> BubbleChoicePage(
                style = BubbleChromeStyle.PIXEL_GLOW,
                title = "Pixel Glow",
                active = activeChrome == BubbleChromeStyle.PIXEL_GLOW,
                onChoose = { onChooseChrome(BubbleChromeStyle.PIXEL_GLOW) }
            )
            HomeCarouselPolicy.PAGE_WORDS_SPOKEN -> WordsCard(
                words = totals.words.toLong(),
                play = inMiddle,
                modifier = Modifier.testTag("stats_card_$index")
            )
            HomeCarouselPolicy.PAGE_WPM -> SpeedCard(
                wordsInMinute = totals.wpm,
                play = inMiddle,
                modifier = Modifier.testTag("stats_card_$index")
            )
        }
    }
}

@Composable
private fun BubbleChoicePage(
    style: BubbleChromeStyle,
    title: String,
    active: Boolean,
    onChoose: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val key = style.stored()
    val cardShape = RoundedCornerShape(28.dp)

    val borderColor by animateColorAsState(
        targetValue = if (active) scheme.primary else scheme.outlineVariant.copy(alpha = 0.45f),
        animationSpec = RapchaMotion.smooth(280),
        label = "bubble_border_color_$key"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (active) 3.dp else 1.dp,
        animationSpec = RapchaMotion.smooth(250),
        label = "bubble_border_width_$key"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface, cardShape)
            .border(borderWidth, borderColor, cardShape)
            .selectable(
                selected = active,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.RadioButton,
                onClick = {
                    view.tick()
                    onChoose()
                }
            )
            .testTag("bubble_page_$key")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 14.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = RapchaType.CardTitle,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (active) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .popIn(key = "check_$key")
                        .background(scheme.primary, SquareCookie)
                        .testTag("bubble_active_$key"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "$title chosen",
                        tint = scheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .border(2.dp, scheme.outline, CircleShape)
                        .testTag("bubble_unselected_$key")
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(10.dp)
                .testTag("bubble_preview_$key"),
            contentAlignment = Alignment.Center
        ) {
            val base = LocalDensity.current
            val previewContext = LocalContext.current
            val isLowPower = remember(previewContext) {
                DevicePerformanceTier.isLowPowerDevice(previewContext)
            }
            val naturalWidth = when (style) {
                BubbleChromeStyle.ORIGINAL -> 360.dp
                BubbleChromeStyle.COMPACT -> 320.dp
                BubbleChromeStyle.PIXEL_GLOW -> 320.dp
            }
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1f)) {
                MyApplicationTheme(darkTheme = true, dynamicColor = true) {
                    FitPreview(naturalWidth = naturalWidth) {
                        when (style) {
                            BubbleChromeStyle.ORIGINAL -> {
                                FloatingDictationPopup(
                                    transcriptText = "Hey, I'm on my way. See you in ten minutes.",
                                    isRecording = true,
                                    isPendingFinalizing = false,
                                    isPolishing = false,
                                    elapsedSeconds = 12,
                                    audioAmplitude = 0f,
                                    mimicTalkingWhenSilent = true,
                                    bubbleVisible = false,
                                    lowPower = isLowPower,
                                    staticPreview = true,
                                    onCancelClick = {},
                                    onPolishClick = {},
                                    onCompleteClick = {},
                                    onLifebuoyClick = {}
                                )
                            }
                            BubbleChromeStyle.COMPACT -> {
                                CompactRecordingBar(
                                    elapsedSeconds = 7,
                                    appName = "Listening",
                                    palette = rememberDynamicAuroraPalette(),
                                    audioAmplitude = 0f,
                                    mimicTalkingWhenSilent = true,
                                    bubbleVisible = false,
                                    lowPower = isLowPower,
                                    staticPreview = true,
                                    onCancel = {},
                                    onComplete = {}
                                )
                            }
                            BubbleChromeStyle.PIXEL_GLOW -> {
                                PixelGlowOverlayPill(
                                    audioAmplitude = 0.42f,
                                    isDockedAboveKeyboard = true,
                                    isRecording = true,
                                    lowPower = isLowPower,
                                    bubbleVisible = false,
                                    staticPreview = true,
                                    onKeyboardOrCancelClick = {},
                                    onCompleteClick = {}
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryCardItem(
    item: RecentDictations.Item,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDeleteRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val moreTap = rememberShortTap()
    var showMenu by rememberSaveable { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(scheme.surface, RoundedCornerShape(28.dp))
            .padding(start = 18.dp, end = 14.dp, top = 18.dp, bottom = 14.dp)
            .testTag("history_card_${item.id}")
    ) {
        Text(
            text = item.text,
            style = RapchaType.Body,
            color = scheme.onSurface
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = item.formattedTime(),
            style = RapchaType.Small,
            color = scheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FitButtons(modifier = Modifier.weight(1f), gap = 8.dp) {
                RapchaPill(
                    text = if (copied) "Copied" else "Copy",
                    icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    style = if (copied) PillStyle.On else PillStyle.Soft,
                    onClick = {
                        onCopy()
                        copied = true
                        scope.launch {
                            delay(1800)
                            copied = false
                        }
                    }
                )
                RapchaPill(
                    text = "Share",
                    icon = Icons.Rounded.Share,
                    style = PillStyle.Soft,
                    onClick = onShare
                )
            }
            Box {
                val moreTurn by animateFloatAsState(
                    targetValue = if (moreTap.down) -12f else 0f,
                    animationSpec = RapchaMotion.bounce(450),
                    label = "more_turn"
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .shortTap(moreTap, after = 80L, label = "More options") { showMenu = true }
                        .semantics { contentDescription = "More options" },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(
                                color = if (showMenu) scheme.primaryContainer else Color.Transparent,
                                shape = SquareCookie
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = null,
                            tint = if (showMenu) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer { rotationZ = moreTurn }
                        )
                    }
                }

                if (showMenu) {
                    Popup(
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(0, 128),
                        onDismissRequest = { showMenu = false },
                        properties = PopupProperties(focusable = true)
                    ) {
                        Column(
                            modifier = Modifier
                                .width(176.dp)
                                .popIn(key = "menu_${item.id}"),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            MenuBlockRow(
                                icon = Icons.Rounded.ContentCopy,
                                label = "Copy",
                                iconContainer = scheme.primaryContainer,
                                iconTint = scheme.onPrimaryContainer,
                                textColor = scheme.onSurface,
                                onClick = {
                                    showMenu = false
                                    onCopy()
                                    copied = true
                                    scope.launch {
                                        delay(1800)
                                        copied = false
                                    }
                                }
                            )
                            MenuBlockRow(
                                icon = Icons.Rounded.DeleteOutline,
                                label = "Delete",
                                iconContainer = scheme.errorContainer,
                                iconTint = scheme.error,
                                textColor = scheme.error,
                                onClick = {
                                    showMenu = false
                                    onDeleteRequest()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuBlockRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    iconContainer: Color,
    iconTint: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val tap = rememberShortTap()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(8.dp, RoundedCornerShape(18.dp))
            .background(scheme.surface, RoundedCornerShape(18.dp))
            .shortTap(tap, after = 120L, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CookieIcon(
            icon = icon,
            size = 36.dp,
            iconSize = 18.dp,
            container = iconContainer,
            content = iconTint,
            tilt = tap.down
        )
        Text(
            text = label,
            style = RapchaType.Row,
            fontWeight = FontWeight.Medium,
            color = textColor
        )
    }
}
