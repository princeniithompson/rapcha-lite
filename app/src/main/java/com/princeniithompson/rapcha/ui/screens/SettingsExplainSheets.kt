package com.princeniithompson.rapcha.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.Feature
import com.princeniithompson.rapcha.ui.expressive.FeaturePicture
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaSwitch
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.WholeWords
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import java.util.Locale

internal data class ControlExplainSpec(
    val feature: Feature,
    val title: String,
    val icon: ImageVector,
    val onLine: String,
    val offLine: String
)

internal fun controlExplainSpec(feature: Feature, pixelGlowTitle: String, smartIcon: ImageVector, ringIcon: ImageVector, pinIcon: ImageVector, landscapeIcon: ImageVector, offlineIcon: ImageVector, keyboardIcon: ImageVector): ControlExplainSpec =
    when (feature) {
        Feature.SmartMode -> ControlExplainSpec(
            feature = feature,
            title = "Smart mode",
            icon = smartIcon,
            onLine = "Gemini cleans up your words",
            offLine = "Rapcha types your words as they are"
        )
        Feature.VoiceRing -> ControlExplainSpec(
            feature = feature,
            title = "Voice ring",
            icon = ringIcon,
            onLine = "The lifesaver ring shows up so you can talk",
            offLine = "The ring is off. It won't show up anywhere"
        )
        Feature.AlwaysOn -> ControlExplainSpec(
            feature = feature,
            title = "Always on",
            icon = pinIcon,
            onLine = "Always on, but out of your way. Shows up when you need it",
            offLine = "Hidden until you tap a text box"
        )
        Feature.HideInLandscape -> ControlExplainSpec(
            feature = feature,
            title = "Hide in landscape",
            icon = landscapeIcon,
            onLine = "No ring in games and videos. It only comes when you type",
            offLine = "With Always on, the ring stays in games and videos too"
        )
        Feature.HideWhenOffline -> ControlExplainSpec(
            feature = feature,
            title = "Hide when internet is off",
            icon = offlineIcon,
            onLine = "No internet, no ring. It comes back by itself",
            offLine = "The ring also comes without internet"
        )
        Feature.PixelGlow -> ControlExplainSpec(
            feature = feature,
            title = pixelGlowTitle,
            icon = keyboardIcon,
            onLine = "A glow starts right above your keyboard",
            offLine = "The glow starts where you last left it"
        )
    }

@Composable
internal fun ControlExplainSheet(
    spec: ControlExplainSpec,
    isOn: Boolean,
    onToggle: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val statusColor = if (isOn) t.good else c.error
    val statusBox = if (isOn) t.goodBox else c.errorContainer
    val statusLine = if (isOn) spec.onLine else spec.offLine

    RapchaSheet(onDismiss = onDismiss) { _ ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("control_explain_sheet_${spec.feature.name.lowercase(Locale.US)}"),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            FeaturePicture(feature = spec.feature, on = isOn)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CookieIcon(
                    icon = spec.icon,
                    size = 56.dp,
                    iconSize = 26.dp,
                    container = if (isOn) c.primaryContainer else c.surfaceContainerHigh,
                    content = if (isOn) c.onPrimaryContainer else c.onSurfaceVariant
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WholeWords(
                        text = spec.title,
                        style = RapchaType.SheetTitle,
                        color = c.onSurface
                    )
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(20.dp)
                                .background(statusBox, SquareCookie),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isOn) Icons.Rounded.Check else Icons.Rounded.Close,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = statusLine,
                            style = RapchaType.Soft,
                            color = c.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                RapchaSwitch(
                    checked = isOn,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("control_explain_switch")
                )
            }
        }
    }
}


