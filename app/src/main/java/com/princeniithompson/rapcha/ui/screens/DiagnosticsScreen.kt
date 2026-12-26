package com.princeniithompson.rapcha.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SignalCellularAlt2Bar
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.princeniithompson.rapcha.audio.AudioSourcePreference
import com.princeniithompson.rapcha.diagnostics.AccuracyAudioVault
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.expressive.AskFirstDialog
import com.princeniithompson.rapcha.ui.expressive.BarIcon
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.EqualCards
import com.princeniithompson.rapcha.ui.expressive.FitButtons
import com.princeniithompson.rapcha.ui.expressive.LocalRapchaSnack
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.LongPhase
import com.princeniithompson.rapcha.ui.expressive.OkBadge
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaRow
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaSwitch
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SnackKind
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostics & Accuracy Capture screen (S24–S26).
 * Includes Voice clips card, 3 stat cards, reasons list, Share / Save sheet / Clear,
 * recent talks list -> talk detail sheet, For testing row, and hidden 7-tap audio debug card.
 */
@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    onOpenSimulateSetup: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val snack = LocalRapchaSnack.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(context) {
        DictationTelemetryRepository.init(context)
        AccuracyAudioVault.init(context)
    }

    val snapshot by DictationTelemetryRepository.snapshot.collectAsState()
    val vaultSnapshot by AccuracyAudioVault.snapshot.collectAsState()
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var showSaveSheet by rememberSaveable { mutableStateOf(false) }
    var selectedTalkTs by rememberSaveable { mutableStateOf<Long?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var forceVoiceRecognition by rememberSaveable {
        mutableStateOf(AudioSourcePreference.isForceVoiceRecognitionEnabled(context))
    }
    var debugTitleTapCount by rememberSaveable { mutableIntStateOf(0) }
    var showHiddenDebugControls by rememberSaveable { mutableStateOf(forceVoiceRecognition) }

    val logSavedCookie = rememberLongAction()
    val audioSavedCookie = rememberLongAction()

    val clipSessionTimestamps = remember(vaultSnapshot.clips) {
        vaultSnapshot.clips.map { it.sessionTimestampMs }.toSet()
    }
    val selectedTalk = remember(selectedTalkTs, snapshot.recentEvents) {
        selectedTalkTs?.let { ts -> snapshot.recentEvents.firstOrNull { it.timestampMs == ts } }
    }

    val saveLogLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isExporting = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val reportText = DictationTelemetryRepository.buildReportText(context)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(reportText.toByteArray(Charsets.UTF_8))
                    }
                }
            }
            isExporting = false
            result.onSuccess {
                logSavedCookie.play(true) { logSavedCookie.reset() }
                snack.show("Log saved")
            }.onFailure {
                snack.show("Could not save log", Icons.Rounded.Warning, SnackKind.Info)
            }
        }
    }

    val saveAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/mp4")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isExporting = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tempFile = File(context.cacheDir, "diagnostics/tmp_export_${System.currentTimeMillis()}.m4a")
                    tempFile.parentFile?.mkdirs()
                    try {
                        val combined = AccuracyAudioVault.exportCombinedAudio(context, tempFile)
                            ?: error("No recorded audio")
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            combined.audioFile.inputStream().use { input ->
                                input.copyTo(out)
                            }
                        }
                    } finally {
                        runCatching { if (tempFile.exists()) tempFile.delete() }
                    }
                }
            }
            isExporting = false
            result.onSuccess {
                audioSavedCookie.play(true) { audioSavedCookie.reset() }
                snack.show("Audio saved")
            }.onFailure {
                snack.show("Could not save audio", Icons.Rounded.Warning, SnackKind.Info)
            }
        }
    }

    val shareTwoFiles: () -> Unit = {
        if (!isExporting) {
            scope.launch {
                isExporting = true
                val exportResult = withContext(Dispatchers.IO) {
                    runCatching { DictationTelemetryRepository.exportCombinedPackage(context) }
                }
                isExporting = false
                exportResult.onSuccess { pkg ->
                    val filesToShare = buildList {
                        add(pkg.logFile)
                        pkg.audioFile?.let { add(it) }
                    }
                    val ok = shareFilesViaChooser(
                        context = context,
                        files = filesToShare,
                        subject = "Rapcha Accuracy Logs",
                        chooserTitle = if (filesToShare.size > 1) "Share log and audio" else "Share log"
                    )
                    if (!ok) snack.show("Could not share files", Icons.Rounded.Warning, SnackKind.Info)
                }.onFailure {
                    snack.show("Could not prepare export", Icons.Rounded.Warning, SnackKind.Info)
                }
            }
        }
    }

    val shareSingleTalk: (DictationTelemetryEvent) -> Unit = { event ->
        if (!isExporting) {
            scope.launch {
                isExporting = true
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val logFile = DictationTelemetryRepository.exportSingleTalkLogFile(context, event)
                        val clipFile = AccuracyAudioVault.getClipFileForSession(context, event.timestampMs)
                        buildList {
                            add(logFile)
                            if (clipFile != null) add(clipFile)
                        }
                    }
                }
                isExporting = false
                result.onSuccess { files ->
                    val ok = shareFilesViaChooser(
                        context = context,
                        files = files,
                        subject = "Rapcha Talk Check",
                        chooserTitle = "Share talk"
                    )
                    if (!ok) snack.show("Could not share talk", Icons.Rounded.Warning, SnackKind.Info)
                }.onFailure {
                    snack.show("Could not share talk", Icons.Rounded.Warning, SnackKind.Info)
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("diagnostics_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            // Top bar with 7-tap hidden audio debug trigger on title
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                BarIcon(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .testTag("diagnostics_back_button")
                )
                val titleInteraction = remember { MutableInteractionSource() }
                Text(
                    text = "Diagnostics",
                    style = RapchaType.BarTitle,
                    color = c.onBackground,
                    modifier = Modifier
                        .clickable(
                            interactionSource = titleInteraction,
                            indication = null
                        ) {
                            if (showHiddenDebugControls) {
                                if (!forceVoiceRecognition) {
                                    showHiddenDebugControls = false
                                    debugTitleTapCount = 0
                                }
                            } else {
                                debugTitleTapCount += 1
                                val remaining = 7 - debugTitleTapCount
                                if (remaining <= 0) {
                                    showHiddenDebugControls = true
                                    debugTitleTapCount = 0
                                    snack.show("Audio debug unlocked")
                                } else if (remaining <= 3) {
                                    snack.show(
                                        "$remaining more tap${if (remaining == 1) "" else "s"} for Audio debug",
                                        Icons.Rounded.Mic,
                                        SnackKind.Info
                                    )
                                }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .semantics { heading() }
                        .testTag("diagnostics_title_header")
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Save voice clips card (S24 / S25)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.surface, RoundedCornerShape(24.dp))
                        .padding(16.dp)
                        .testTag("diagnostics_accuracy_vault_card"),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CookieIcon(
                            icon = Icons.Rounded.GraphicEq,
                            container = if (vaultSnapshot.isNearFull) t.warnBox else c.surfaceContainerHigh,
                            content = if (vaultSnapshot.isNearFull) t.warn else c.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Save voice clips",
                                style = RapchaType.Row.copy(fontWeight = FontWeight.SemiBold),
                                color = c.onSurface
                            )
                            Text(
                                text = "${vaultSnapshot.clipCount} talks \u00B7 ${
                                    AccuracyAudioVault.formatDurationShort(vaultSnapshot.totalDurationMs)
                                } \u00B7 on this phone",
                                style = RapchaType.Small,
                                color = c.onSurfaceVariant
                            )
                        }
                        RapchaSwitch(
                            checked = vaultSnapshot.enabled,
                            onCheckedChange = { enabled ->
                                AccuracyAudioVault.setEnabled(context, enabled)
                            },
                            modifier = Modifier.testTag("diagnostics_accuracy_capture_switch")
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val barColor = if (vaultSnapshot.isNearFull) t.warn else c.primary
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(CircleShape)
                                .background(c.surfaceContainerHigh)
                                .testTag("diagnostics_vault_progress")
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(vaultSnapshot.usageFraction.coerceIn(0f, 1f))
                                    .height(8.dp)
                                    .clip(CircleShape)
                                    .background(barColor)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${(vaultSnapshot.usageFraction * 100f).toInt()}% full",
                                style = RapchaType.Small.copy(fontFeatureSettings = "tnum"),
                                color = if (vaultSnapshot.isNearFull) t.warn else c.onSurfaceVariant
                            )
                            Text(
                                text = "Up to 3 h \u00B7 30 MB",
                                style = RapchaType.Small,
                                color = c.onSurfaceVariant
                            )
                        }
                    }

                    AnimatedVisibility(visible = vaultSnapshot.isNearFull) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(t.warnBox, RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("diagnostics_vault_near_full_banner"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = "Almost full",
                                tint = t.warn,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Almost full. Save it before old talks are deleted.",
                                style = RapchaType.Small.copy(fontWeight = FontWeight.Medium),
                                color = c.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // 2. Three stat cards (Talks / Live / Backup)
                EqualCards(
                    columns = 3,
                    gap = 10.dp,
                    modifier = Modifier.testTag("diagnostics_summary_card")
                ) {
                    DiagnosticsStatCard(
                        value = snapshot.totalSessions.toString(),
                        label = "Talks",
                        icon = Icons.Rounded.Mic,
                        valueColor = c.onSurface
                    )
                    DiagnosticsStatCard(
                        value = snapshot.liveOkCount.toString(),
                        label = "Live",
                        icon = Icons.Rounded.Wifi,
                        valueColor = t.good
                    )
                    DiagnosticsStatCard(
                        value = snapshot.batchFallbackCount.toString(),
                        label = "Backup",
                        icon = Icons.Rounded.SignalCellularAlt2Bar,
                        valueColor = if (snapshot.batchFallbackCount > 0) t.warn else c.onSurfaceVariant
                    )
                }

                // Reasons list (only when non-empty)
                val sortedReasons = snapshot.reasonCounts.entries
                    .filter { it.value > 0 }
                    .sortedByDescending { it.value }
                if (sortedReasons.isNotEmpty()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.testTag("diagnostics_reasons_list")
                    ) {
                        sortedReasons.forEachIndexed { idx, (reason, count) ->
                            RapchaRow(
                                icon = Icons.Rounded.PriorityHigh,
                                title = reason.shortLabel,
                                index = idx,
                                count = sortedReasons.size,
                                cookie = t.warnBox,
                                cookieInk = t.warn,
                                trailing = {
                                    Text(
                                        text = count.toString(),
                                        style = RapchaType.Row.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = c.onSurface
                                    )
                                }
                            )
                        }
                    }
                }

                // 3. Action row: Share / Save (opens sheet) / Clear
                FitButtons(gap = 8.dp) {
                    RapchaPill(
                        text = "Share",
                        icon = Icons.Rounded.Share,
                        style = PillStyle.Main,
                        busyText = if (isExporting) "Preparing\u2026" else null,
                        onClick = shareTwoFiles,
                        modifier = Modifier.testTag("diagnostics_share_button")
                    )
                    RapchaPill(
                        text = "Save",
                        icon = Icons.Rounded.Download,
                        style = PillStyle.Soft,
                        enabled = !isExporting,
                        onClick = { showSaveSheet = true },
                        modifier = Modifier.testTag("diagnostics_save_sheet_button")
                    )
                    RapchaPill(
                        text = "Clear",
                        icon = Icons.Rounded.DeleteOutline,
                        style = PillStyle.SoftDanger,
                        enabled = !isExporting,
                        onClick = { showClearDialog = true },
                        modifier = Modifier.testTag("diagnostics_clear_button")
                    )
                }

                // 4. Recent talks (connected list -> tap opens talk sheet S26)
                if (snapshot.recentEvents.isNotEmpty()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.testTag("diagnostics_recent_card")
                    ) {
                        Text(
                            text = "Recent",
                            style = RapchaType.Section,
                            color = c.onSurfaceVariant,
                            modifier = Modifier
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .semantics { heading() }
                        )
                        val visible = snapshot.recentEvents.take(10)
                        visible.forEachIndexed { idx, event ->
                            DiagnosticRecentRow(
                                event = event,
                                index = idx,
                                count = visible.size,
                                onClick = { selectedTalkTs = event.timestampMs }
                            )
                        }
                    }
                }

                // 5. For testing row (moved from Settings per §6)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "For testing",
                        style = RapchaType.Section,
                        color = c.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .semantics { heading() }
                    )
                    RapchaRow(
                        icon = Icons.Rounded.PlayArrow,
                        title = "Test setup",
                        line = "Walk through first-run setup",
                        index = 0,
                        count = 1,
                        onClick = onOpenSimulateSetup,
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = c.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        modifier = Modifier.testTag("settings_simulate_setup_row")
                    )
                }

                // 6. Hidden Audio Debug Card (7 taps on title)
                AnimatedVisibility(visible = showHiddenDebugControls || forceVoiceRecognition) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.surface, RoundedCornerShape(24.dp))
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("diagnostics_hidden_audio_debug_card"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CookieIcon(
                            icon = Icons.Rounded.Mic,
                            container = if (forceVoiceRecognition) c.primaryContainer else c.surfaceContainerHigh,
                            content = if (forceVoiceRecognition) c.onPrimaryContainer else c.onSurfaceVariant
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Force VOICE_RECOGNITION",
                                style = RapchaType.Row.copy(fontWeight = FontWeight.SemiBold),
                                color = c.onSurface
                            )
                            Text(
                                text = if (forceVoiceRecognition) "src=VR" else "src=MIC",
                                style = RapchaType.Small,
                                color = c.onSurfaceVariant
                            )
                        }
                        RapchaSwitch(
                            checked = forceVoiceRecognition,
                            onCheckedChange = { enabled ->
                                forceVoiceRecognition = enabled
                                AudioSourcePreference.setForceVoiceRecognitionEnabled(context, enabled)
                                snack.show(
                                    if (enabled) "AudioSource: VOICE_RECOGNITION" else "AudioSource: MIC",
                                    Icons.Rounded.Mic,
                                    SnackKind.Info
                                )
                            },
                            modifier = Modifier.testTag("diagnostics_force_vr_switch")
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // Save sheet: Log file + Voice clips (only when clips exist)
    if (showSaveSheet) {
        RapchaSheet(onDismiss = { showSaveSheet = false }) { _ ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Save",
                    style = RapchaType.SheetTitle,
                    color = c.onSurface
                )
                val rowCount = if (vaultSnapshot.clipCount > 0) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    RapchaRow(
                        icon = null,
                        title = "Log file",
                        line = "Text report of talks and speeds",
                        index = 0,
                        count = rowCount,
                        onClick = { saveLogLauncher.launch(DictationTelemetryRepository.suggestedFileName()) },
                        leading = {
                            LongCookie(
                                action = logSavedCookie,
                                icon = Icons.Rounded.Description,
                                size = 40.dp,
                                iconSize = 20.dp,
                                shape = SquareCookie,
                                container = c.surfaceContainerHigh,
                                content = c.primary
                            )
                        },
                        modifier = Modifier.testTag("diagnostics_download_button")
                    )
                    if (vaultSnapshot.clipCount > 0) {
                        RapchaRow(
                            icon = null,
                            title = "Voice clips",
                            line = "${vaultSnapshot.clipCount} talks combined",
                            index = 1,
                            count = 2,
                            onClick = {
                                val fileTs = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                saveAudioLauncher.launch("rapcha_audio_$fileTs.m4a")
                            },
                            leading = {
                                LongCookie(
                                    action = audioSavedCookie,
                                    icon = Icons.Rounded.GraphicEq,
                                    size = 40.dp,
                                    iconSize = 20.dp,
                                    shape = SquareCookie,
                                    container = c.surfaceContainerHigh,
                                    content = c.primary
                                )
                            },
                            modifier = Modifier.testTag("diagnostics_download_audio_button")
                        )
                    }
                }
            }
        }
    }

    // Talk detail sheet (S26)
    selectedTalk?.let { event ->
        val isLive = event.outcome == DictationSessionOutcome.LIVE_OK
        val hasClip = clipSessionTimestamps.contains(event.timestampMs)
        val hasCutoffGap = event.lastSpeechMs >= 0L && event.lastWordMs >= 0L && (event.lastSpeechMs - event.lastWordMs) >= 2_500L
        val good = isLive && !event.socketTimedOut && !hasCutoffGap
        val dayTime = remember(event.timestampMs) {
            SimpleDateFormat("HH:mm", Locale.US).format(Date(event.timestampMs))
        }
        val totalSec = remember(event.totalMs) { String.format(Locale.US, "%.1f s", event.totalMs / 1000.0) }

        RapchaSheet(
            onDismiss = { selectedTalkTs = null },
            actions = if (hasClip) {
                { close ->
                    RapchaPill(
                        text = "Share this talk",
                        icon = Icons.Rounded.Share,
                        style = PillStyle.Main,
                        onClick = { close { shareSingleTalk(event) } },
                        modifier = Modifier.testTag("diagnostics_share_talk_${event.timestampMs}")
                    )
                }
            } else null
        ) { _ ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(modifier = Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .background(if (good) t.goodBox else t.warnBox, Cookie12),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (good) Icons.Rounded.Mic else Icons.Rounded.CloudOff,
                            contentDescription = null,
                            tint = if (good) t.good else t.warn,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    OkBadge(
                        good = good,
                        goodIcon = Icons.Rounded.Check,
                        warnIcon = Icons.Rounded.PriorityHigh,
                        size = 24.dp,
                        edge = c.surface,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(2.dp)
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (isLive) "Live talk" else event.reason.shortLabel,
                        style = RapchaType.SheetTitle,
                        color = c.onSurface
                    )
                    Text(
                        text = "Today \u00B7 $dayTime",
                        style = RapchaType.Soft,
                        color = c.onSurfaceVariant
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    TalkFactRow(Icons.Rounded.Schedule, "Length", "${event.audioSec} s", 0)
                    TalkFactRow(Icons.Rounded.Wifi, "Internet", event.networkType, 1)
                    TalkFactRow(Icons.Rounded.Bolt, "Text ready in", totalSec, 2)
                }
            }
        }
    }

    if (showClearDialog) {
        AskFirstDialog(
            title = "Clear all?",
            line = "Logs and voice clips will be deleted.",
            yes = "Clear",
            no = "Cancel",
            icon = Icons.Rounded.DeleteOutline,
            onNo = { showClearDialog = false },
            onYes = {
                showClearDialog = false
                DictationTelemetryRepository.clearAll(context)
                snack.show("Cleared", Icons.Rounded.DeleteOutline, SnackKind.Removed)
            },
            modifier = Modifier.testTag("diagnostics_clear_dialog"),
            yesModifier = Modifier.testTag("diagnostics_clear_confirm_button"),
            noModifier = Modifier.testTag("diagnostics_clear_cancel_button")
        )
    }
}

@Composable
private fun DiagnosticsStatCard(
    value: String,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .background(c.surface, RoundedCornerShape(22.dp))
            .padding(horizontal = 10.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = value,
            style = RapchaType.BigNumber.copy(
                fontSize = 30.sp,
                lineHeight = 34.sp,
                fontFeatureSettings = "tnum"
            ),
            color = valueColor,
            maxLines = 1
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(13.dp))
            Text(text = label, style = RapchaType.Small, color = c.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun DiagnosticRecentRow(
    event: DictationTelemetryEvent,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val isLive = event.outcome == DictationSessionOutcome.LIVE_OK
    val hasCutoffGap = event.lastSpeechMs >= 0L &&
        event.lastWordMs >= 0L &&
        (event.lastSpeechMs - event.lastWordMs) >= 2_500L
    val good = isLive && !event.socketTimedOut && !hasCutoffGap
    val timeText = remember(event.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.US).format(Date(event.timestampMs))
    }
    val totalSec = remember(event.totalMs) { String.format(Locale.US, "%.1f s", event.totalMs / 1000.0) }

    RapchaRow(
        icon = if (good) Icons.Rounded.Check else Icons.Rounded.PriorityHigh,
        title = "${if (isLive) "Live" else event.reason.shortLabel} \u00B7 $timeText",
        line = "${event.audioSec} s \u00B7 ${event.networkType}",
        index = index,
        count = count,
        cookie = if (good) t.goodBox else t.warnBox,
        cookieInk = if (good) t.good else t.warn,
        onClick = onClick,
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = if (good) t.good else t.warn,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = totalSec,
                    style = RapchaType.Small.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = if (good) t.good else t.warn
                )
            }
        }
    )
}

@Composable
private fun TalkFactRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    index: Int
) {
    val c = MaterialTheme.colorScheme
    RapchaRow(
        icon = icon,
        title = label,
        index = index,
        count = 3,
        cookie = c.surfaceContainerHigh,
        cookieInk = c.primary,
        trailing = {
            Text(
                text = value,
                style = RapchaType.Row.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                color = c.onSurface
            )
        }
    )
}

private fun shareFilesViaChooser(
    context: Context,
    files: List<File>,
    subject: String,
    chooserTitle: String
): Boolean {
    if (files.isEmpty()) return false
    return runCatching {
        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList<Uri>(files.size)
        files.forEach { file ->
            uris.add(FileProvider.getUriForFile(context, authority, file))
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = if (files[0].name.endsWith(".m4a")) "audio/mp4" else "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_STREAM, uris[0])
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                val clip = ClipData.newRawUri(subject, uris[0])
                for (i in 1 until uris.size) {
                    clip.addItem(ClipData.Item(uris[i]))
                }
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
        true
    }.getOrDefault(false)
}
