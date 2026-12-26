package com.princeniithompson.rapcha.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SignalCellularAlt2Bar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.data.ApiUsageSnapshot
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import kotlinx.coroutines.delay

internal enum class UsageExplainKind { Backup, Modules }

@Composable
internal fun UsageExplainSheet(
    kind: UsageExplainKind,
    usage: ApiUsageSnapshot,
    localResetTime: String,
    onDismiss: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val isDark = c.background.luminance() < 0.5f
    var round by remember { mutableIntStateOf(0) }

    val icon: ImageVector = when (kind) {
        UsageExplainKind.Backup -> Icons.Rounded.SignalCellularAlt2Bar
        UsageExplainKind.Modules -> RapchaIcons.Modules
    }
    val title = when (kind) {
        UsageExplainKind.Backup -> "Backup"
        UsageExplainKind.Modules -> "Modules"
    }
    val mainText = when (kind) {
        UsageExplainKind.Backup ->
            "Weak network? Rapcha sends your voice again. On a slow network, your text can take 10 seconds or more."
        UsageExplainKind.Modules ->
            "Every time you use Translate, Reply or another module, this number goes down."
    }
    val smallText = when (kind) {
        UsageExplainKind.Backup -> when {
            usage.offlineUnlimited ->
                "Unlimited times a day. Normal talking does not use this. No internet at all? Rapcha keeps your talk so you can tap Retry."
            usage.offlineRateLimited || usage.offlineRemaining == 0 ->
                "Used up for today. Comes back at $localResetTime. No internet at all? Rapcha keeps your talk so you can tap Retry."
            else ->
                "${usage.offlineLimit} times a day. Normal talking does not use these. No internet at all? Rapcha keeps your talk so you can tap Retry."
        }
        UsageExplainKind.Modules -> when {
            usage.modulesUnlimited ->
                "Unlimited times a day. Rapcha also uses this to learn your new words."
            usage.modulesRateLimited || usage.modulesRemaining == 0 ->
                "Used up for today. Comes back at $localResetTime. Rapcha also uses some to learn your new words."
            else ->
                "${usage.modulesLimit} times a day. Rapcha also uses some to learn your new words."
        }
    }

    val sheetTag = if (kind == UsageExplainKind.Backup) "usage_explain_sheet_backup" else "usage_explain_sheet_modules"
    val pictureBg = if (isDark) c.surfaceContainerLowest else c.surfaceContainerLow

    RapchaSheet(onDismiss = onDismiss) { _ ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(sheetTag),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(184.dp)
                    .background(pictureBg, RoundedCornerShape(24.dp))
                    .then(
                        if (isDark) Modifier.border(1.dp, c.outline.copy(alpha = 0.6f), RoundedCornerShape(24.dp))
                        else Modifier
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = "Play again",
                        role = Role.Button
                    ) { round += 1 }
                    .testTag("${sheetTag}_picture"),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.runtime.key(kind, round) {
                    when (kind) {
                        UsageExplainKind.Backup -> BackupScene()
                        UsageExplainKind.Modules -> ModulesScene(
                            startNumber = if (usage.modulesUnlimited) null else usage.modulesRemaining.coerceAtLeast(1)
                        )
                    }
                }
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .size(32.dp)
                        .background(if (isDark) c.surfaceContainerHigh else c.surface, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Replay, contentDescription = null, tint = c.primary, modifier = Modifier.size(17.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CookieIcon(
                    icon = icon,
                    size = 56.dp,
                    iconSize = 26.dp,
                    container = if (isDark) c.primary else c.primaryContainer,
                    content = if (isDark) c.onPrimary else c.onPrimaryContainer
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = RapchaType.SheetTitle,
                        color = c.onSurface
                    )
                    Text(
                        text = mainText,
                        style = RapchaType.Body,
                        color = c.onSurface
                    )
                    Text(
                        text = smallText,
                        style = RapchaType.Soft,
                        color = c.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** Signal bars drop weak -> voice resends -> clock fills -> text appears with green check. */
@Composable
private fun BackupScene() {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val isDark = c.background.luminance() < 0.5f
    val step = remember { mutableIntStateOf(0) }
    val clockFill = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        delay(220)
        step.intValue = 1 // signal weak
        delay(450)
        step.intValue = 2 // resend voice + clock fills
        clockFill.animateTo(1f, tween(850))
        step.intValue = 3 // text ready + green check
    }

    val weak = step.intValue >= 1
    val sending = step.intValue >= 2
    val ready = step.intValue >= 3
    val sendSlide by animateFloatAsState(if (sending) 1f else 0f, RapchaMotion.smooth(500), label = "backup_send")
    val barInactive = if (isDark) c.onSurfaceVariant.copy(alpha = 0.28f) else c.surfaceContainerHigh
    val cardBg = if (isDark) c.surfaceContainerHigh else c.surface
    val cardBorder = if (isDark) Modifier.border(1.5.dp, c.outline, RoundedCornerShape(18.dp)) else Modifier

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.padding(horizontal = 20.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 3 signal bars going weak
            Canvas(Modifier.size(width = 30.dp, height = 26.dp)) {
                val barW = 6.dp.toPx()
                val gap = 5.dp.toPx()
                val heights = listOf(10.dp.toPx(), 17.dp.toPx(), 24.dp.toPx())
                heights.forEachIndexed { idx, h ->
                    val active = if (weak) idx == 0 else true
                    val color = when {
                        weak && idx == 0 -> t.warn
                        active -> c.primary
                        else -> barInactive
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(idx * (barW + gap), size.height - h),
                        size = Size(barW, h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f)
                    )
                }
            }

            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = if (sending) c.primary else c.onSurfaceVariant,
                modifier = Modifier
                    .size(28.dp)
                    .graphicsLayer { translationX = -6f + 12f * sendSlide }
            )

            // Small filling clock
            Canvas(Modifier.size(34.dp)) {
                val stroke = 3.5.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = barInactive,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
                drawArc(
                    color = if (ready) t.good else c.primary,
                    startAngle = -90f,
                    sweepAngle = 360f * clockFill.value,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
                val center = Offset(size.width / 2f, size.height / 2f)
                drawLine(c.onSurface, center, Offset(center.x, center.y - 7.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                drawLine(c.onSurface, center, Offset(center.x + 5.dp.toPx(), center.y + 1.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            }
        }

        AnimatedVisibility(visible = ready, enter = fadeIn(tween(300)), exit = fadeOut()) {
            Row(
                modifier = Modifier
                    .background(cardBg, RoundedCornerShape(18.dp))
                    .then(cardBorder)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Text ready",
                    style = RapchaType.Soft,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onSurface
                )
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .background(if (isDark) t.good else t.goodBox, SquareCookie),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = if (isDark) c.surfaceContainerLowest else t.good,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

/** Text selected -> module tapped -> new text appears -> number drops by 1. */
@Composable
private fun ModulesScene(startNumber: Int?) {
    val c = MaterialTheme.colorScheme
    val isDark = c.background.luminance() < 0.5f
    val step = remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        delay(240)
        step.intValue = 1 // text selected
        delay(500)
        step.intValue = 2 // module tapped
        delay(420)
        step.intValue = 3 // new text appears + number drops
    }

    val selected = step.intValue >= 1
    val tapped = step.intValue == 2
    val done = step.intValue >= 3
    val pillScale by animateFloatAsState(if (tapped) 0.9f else 1f, RapchaMotion.bounce(350), label = "mod_pill")
    val cardBg = if (isDark) c.surfaceContainerHigh else c.surface
    val cardBorder = if (isDark) Modifier.border(1.5.dp, c.outline, RoundedCornerShape(16.dp)) else Modifier
    val shownCount = when {
        startNumber == null -> "\u221E"
        done -> (startNumber - 1).coerceAtLeast(0).toString()
        else -> startNumber.toString()
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 20.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .background(cardBg, RoundedCornerShape(16.dp))
                    .then(cardBorder)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (done) "Bonjour" else "Hello",
                    style = RapchaType.Soft,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected && !done) c.onPrimaryContainer else c.onSurface,
                    modifier = Modifier
                        .background(
                            if (selected && !done) c.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                            RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }

            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(18.dp))

            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = pillScale
                        scaleY = pillScale
                    }
                    .background(if (tapped || done) c.primary else c.primaryContainer, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "Translate",
                    style = RapchaType.Small,
                    fontWeight = FontWeight.SemiBold,
                    color = if (tapped || done) c.onPrimary else c.onPrimaryContainer
                )
            }
        }

        Box(
            modifier = Modifier
                .background(if (done) c.primaryContainer else cardBg, CircleShape)
                .then(if (isDark && !done) Modifier.border(1.dp, c.outline, CircleShape) else Modifier)
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            Text(
                text = if (startNumber == null) "$shownCount left" else "$shownCount left",
                style = RapchaType.Row.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = if (done) c.onPrimaryContainer else c.onSurface
            )
        }
    }
}
