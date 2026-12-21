package com.princeniithompson.rapcha.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.princeniithompson.rapcha.audio.AudioSourcePreference
import com.princeniithompson.rapcha.diagnostics.AccuracyAudioVault
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.components.elevatedCardBorder
import com.princeniithompson.rapcha.ui.components.elevatedCardSurfaceColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val StatusGoodGreen = Color(0xFF16A34A)
private val StatusWarnAmber = Color(0xFFEA580C)

/**
 * Diagnostics & Accuracy Capture screen.
 * Shows network + accuracy counters, private rolling audio vault usage (3h / 30 MB cap),
 * 2-file export (combined audio .m4a + matching .txt log), 1-talk share, and Clear all.
 */
@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(context) {
        DictationTelemetryRepository.init(context)
        AccuracyAudioVault.init(context)
    }

    val snapshot by DictationTelemetryRepository.snapshot.collectAsState()
    val vaultSnapshot by AccuracyAudioVault.snapshot.collectAsState()
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    var forceVoiceRecognition by rememberSaveable {
        mutableStateOf(AudioSourcePreference.isForceVoiceRecognitionEnabled(context))
    }
    var debugTitleTapCount by rememberSaveable { mutableIntStateOf(0) }
    var showHiddenDebugControls by rememberSaveable { mutableStateOf(forceVoiceRecognition) }

    val clipSessionTimestamps = remember(vaultSnapshot.clips) {
        vaultSnapshot.clips.map { it.sessionTimestampMs }.toSet()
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
                Toast.makeText(context, "Log saved", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Could not save log", Toast.LENGTH_SHORT).show()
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
                Toast.makeText(context, "Audio saved", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Could not save audio", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val shareTwoFiles: () -> Unit = {
        if (!isExporting) {
            scope.launch {
                isExporting = true
                val exportResult = withContext(Dispatchers.IO) {
                    runCatching {
                        DictationTelemetryRepository.exportCombinedPackage(context)
                    }
                }
                isExporting = false
                exportResult.onSuccess { pkg ->
                    val filesToShare = buildList {
                        add(pkg.logFile)
                        pkg.audioFile?.let { add(it) }
                    }
                    shareFilesViaChooser(
                        context = context,
                        files = filesToShare,
                        subject = "Rapcha Accuracy Logs",
                        chooserTitle = if (filesToShare.size > 1) "Share log and audio" else "Share log"
                    )
                }.onFailure {
                    Toast.makeText(context, "Could not prepare export", Toast.LENGTH_SHORT).show()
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
                    shareFilesViaChooser(
                        context = context,
                        files = files,
                        subject = "Rapcha Talk Check",
                        chooserTitle = "Share talk"
                    )
                }.onFailure {
                    Toast.makeText(context, "Could not share talk", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
        // Centered top bar matching Settings & Daily usage
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .testTag("diagnostics_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            val titleInteraction = remember { MutableInteractionSource() }
            Text(
                text = "Diagnostics",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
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
                                Toast.makeText(context, "Audio debug unlocked", Toast.LENGTH_SHORT).show()
                            } else if (remaining <= 3) {
                                Toast.makeText(
                                    context,
                                    "$remaining more tap${if (remaining == 1) "" else "s"} for Audio debug",
                                    Toast.LENGTH_SHORT
                                ).show()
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
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(2.dp))

            // 1. Accuracy Audio Capture Card (toggle + rolling 3h / 30 MB meter + 80% alert)
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = elevatedCardSurfaceColor(),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = elevatedCardBorder(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("diagnostics_accuracy_vault_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (vaultSnapshot.isNearFull) {
                                        StatusWarnAmber.copy(alpha = 0.14f)
                                    } else {
                                        MaterialTheme.colorScheme.primaryContainer
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = if (vaultSnapshot.isNearFull) {
                                    StatusWarnAmber
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Accuracy audio",
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${vaultSnapshot.clipCount} talks • ${
                                    AccuracyAudioVault.formatDurationShort(vaultSnapshot.totalDurationMs)
                                } • ${AccuracyAudioVault.formatSizeMb(vaultSnapshot.totalBytes)}",
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = vaultSnapshot.enabled,
                            onCheckedChange = { enabled ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                AccuracyAudioVault.setEnabled(context, enabled)
                            },
                            modifier = Modifier.testTag("diagnostics_accuracy_capture_switch")
                        )
                    }

                    // Storage bar (3h / 30 MB cap)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { vaultSnapshot.usageFraction },
                            color = if (vaultSnapshot.isNearFull) StatusWarnAmber else StatusGoodGreen,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(CircleShape)
                                .testTag("diagnostics_vault_progress")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${(vaultSnapshot.usageFraction * 100f).toInt()}%",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (vaultSnapshot.isNearFull) {
                                    StatusWarnAmber
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Text(
                                text = "Cap 3h / 30 MB",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // 80%+ full warning banner
                    AnimatedVisibility(visible = vaultSnapshot.isNearFull) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = StatusWarnAmber.copy(alpha = 0.14f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("diagnostics_vault_near_full_banner")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Warning,
                                    contentDescription = "Almost full",
                                    tint = StatusWarnAmber,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Almost full. Export before oldest talks delete.",
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Summary Counter Card (Sessions | Live | Offline)
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = elevatedCardSurfaceColor(),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = elevatedCardBorder(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("diagnostics_summary_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DiagnosticStatCell(
                            value = snapshot.totalSessions.toString(),
                            label = "Sessions",
                            valueColor = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        DiagnosticStatCell(
                            value = snapshot.liveOkCount.toString(),
                            label = "Live",
                            valueColor = StatusGoodGreen,
                            modifier = Modifier.weight(1f)
                        )
                        DiagnosticStatCell(
                            value = snapshot.batchFallbackCount.toString(),
                            label = "Offline",
                            valueColor = if (snapshot.batchFallbackCount > 0) {
                                StatusWarnAmber
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    val sortedReasons = snapshot.reasonCounts.entries
                        .filter { it.value > 0 }
                        .sortedByDescending { it.value }

                    if (sortedReasons.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.testTag("diagnostics_reasons_list")
                        ) {
                            sortedReasons.forEach { (reason, count) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = reason.shortLabel,
                                        fontSize = 15.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Start,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.secondaryContainer)
                                            .padding(horizontal = 12.dp, vertical = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = count.toString(),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                            }
                        }
                    } else if (snapshot.totalSessions == 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MonitorHeart,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "No talks yet",
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            // 3. Export Actions: Primary Share (2 files: log + combined audio) + Save log / Save audio
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = shareTwoFiles,
                    enabled = !isExporting,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .testTag("diagnostics_share_button")
                ) {
                    if (isExporting) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Preparing...",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (vaultSnapshot.clipCount > 0) "Share 2 files" else "Share log",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {
                            saveLogLauncher.launch(DictationTelemetryRepository.suggestedFileName())
                        },
                        enabled = !isExporting,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("diagnostics_download_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Save log",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    FilledTonalButton(
                        onClick = {
                            val fileTs = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                            saveAudioLauncher.launch("rapcha_audio_$fileTs.m4a")
                        },
                        enabled = !isExporting && vaultSnapshot.clipCount > 0,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("diagnostics_download_audio_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Save audio",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            // 4. Destructive Action: Clear all
            Surface(
                onClick = { showClearDialog = true },
                shape = RoundedCornerShape(20.dp),
                color = elevatedCardSurfaceColor(),
                contentColor = MaterialTheme.colorScheme.error,
                border = elevatedCardBorder(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .testTag("diagnostics_clear_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Clear all",
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Start
                    )
                }
            }

            // 5. Recent Talks Card (with 1-tap share when audio clip is available)
            if (snapshot.recentEvents.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = elevatedCardSurfaceColor(),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = elevatedCardBorder(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("diagnostics_recent_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Recent (${minOf(snapshot.recentEvents.size, 10)} of ${snapshot.recentEvents.size})",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        snapshot.recentEvents.take(10).forEachIndexed { idx, event ->
                            if (idx > 0) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            DiagnosticEventRow(
                                event = event,
                                hasAudioClip = clipSessionTimestamps.contains(event.timestampMs),
                                shareEnabled = !isExporting,
                                onShareTalk = { shareSingleTalk(event) }
                            )
                        }
                    }
                }
            }

            // 6. Hidden Audio Debug Toggle (unlocked via 7 taps on "Diagnostics" title, or while active)
            AnimatedVisibility(visible = showHiddenDebugControls || forceVoiceRecognition) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = elevatedCardSurfaceColor(),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = elevatedCardBorder(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("diagnostics_hidden_audio_debug_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = if (forceVoiceRecognition) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Force VOICE_RECOGNITION",
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (forceVoiceRecognition) {
                                    "src=VR"
                                } else {
                                    "src=MIC"
                                },
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = forceVoiceRecognition,
                            onCheckedChange = { enabled ->
                                forceVoiceRecognition = enabled
                                AudioSourcePreference.setForceVoiceRecognitionEnabled(context, enabled)
                                Toast.makeText(
                                    context,
                                    if (enabled) "AudioSource forced to VOICE_RECOGNITION" else "AudioSource reset to MIC",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            modifier = Modifier.testTag("diagnostics_force_vr_switch")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { /* Strictly requires Cancel or Clear tap */ },
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false
            ),
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            iconContentColor = MaterialTheme.colorScheme.error,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("diagnostics_clear_warning_icon")
                )
            },
            title = {
                Text(
                    text = "Clear all?",
                    fontSize = 22.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    text = "Logs and saved audio will be deleted.",
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { showClearDialog = false },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("diagnostics_clear_cancel_button")
                    ) {
                        Text(
                            text = "Cancel",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Button(
                        onClick = {
                            showClearDialog = false
                            DictationTelemetryRepository.clearAll(context)
                            Toast.makeText(context, "Cleared", Toast.LENGTH_SHORT).show()
                        },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("diagnostics_clear_confirm_button")
                    ) {
                        Text(
                            text = "Clear",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            },
            modifier = Modifier.testTag("diagnostics_clear_dialog")
        )
    }
}

private fun shareFilesViaChooser(
    context: Context,
    files: List<File>,
    subject: String,
    chooserTitle: String
) {
    if (files.isEmpty()) return
    runCatching {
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
    }.onFailure {
        Toast.makeText(context, "Could not share files", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun DiagnosticStatCell(
    value: String,
    label: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun DiagnosticEventRow(
    event: DictationTelemetryEvent,
    hasAudioClip: Boolean,
    shareEnabled: Boolean,
    onShareTalk: () -> Unit
) {
    val isLive = event.outcome == DictationSessionOutcome.LIVE_OK
    val isOffline = event.outcome == DictationSessionOutcome.BATCH_FALLBACK
    val hasCutoffGap = event.lastSpeechMs >= 0L &&
        event.lastWordMs >= 0L &&
        (event.lastSpeechMs - event.lastWordMs) >= 2_500L
    val needsAttention = event.socketTimedOut || hasCutoffGap
    val tint = when {
        needsAttention -> StatusWarnAmber
        isLive -> StatusGoodGreen
        isOffline -> StatusWarnAmber
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusIcon = when {
        needsAttention -> Icons.Rounded.Warning
        isLive -> Icons.Rounded.CheckCircle
        else -> Icons.Rounded.CloudOff
    }
    val timeText = remember(event.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(event.timestampMs))
    }
    val totalSec = remember(event.totalMs) {
        String.format(Locale.US, "%.1fs", event.totalMs / 1000.0)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = statusIcon,
            contentDescription = event.outcome.shortLabel,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isLive) "Live" else event.reason.shortLabel,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "$timeText • ${event.audioSec}s • ${event.networkType}",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = totalSec,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = tint
        )
        if (hasAudioClip) {
            IconButton(
                onClick = onShareTalk,
                enabled = shareEnabled,
                modifier = Modifier.testTag("diagnostics_share_talk_${event.timestampMs}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "Share talk",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
