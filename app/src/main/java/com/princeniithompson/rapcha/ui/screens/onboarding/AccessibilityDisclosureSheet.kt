package com.princeniithompson.rapcha.ui.screens.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaRow
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaType

/**
 * Prominent Google Play Accessibility disclosure bottom sheet (S15).
 * Always shown before opening Android's Accessibility page. Only Agree / Not now close it.
 */
@Composable
fun AccessibilityDisclosureSheet(
    onAgree: () -> Unit,
    onDecline: () -> Unit
) {
    val c = MaterialTheme.colorScheme

    RapchaSheet(
        onDismiss = {},
        locked = true,
        actions = { close ->
            RapchaPill(
                text = "Not now",
                style = PillStyle.Soft,
                onClick = { close { onDecline() } },
                modifier = Modifier.testTag("btn_disclosure_not_now")
            )
            RapchaPill(
                text = "Agree",
                icon = Icons.Rounded.Check,
                style = PillStyle.Main,
                onClick = { close { onAgree() } },
                modifier = Modifier.testTag("btn_disclosure_agree")
            )
        }
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("accessibility_disclosure_sheet"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .background(c.surfaceContainerHigh, Cookie12),
                contentAlignment = Alignment.Center
            ) {
                CookieIcon(
                    icon = RapchaIcons.Typing,
                    size = 56.dp,
                    iconSize = 30.dp,
                    shape = Cookie12,
                    container = c.primaryContainer,
                    content = c.onPrimaryContainer
                )
            }

            Text(
                text = "Turn on Typing",
                style = RapchaType.SheetTitle,
                color = c.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() }
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                DisclosureConnectedLine(RapchaIcons.Visibility, "Reads the box you type in", 0)
                DisclosureConnectedLine(RapchaIcons.TextFormat, "Types your words", 1)
                DisclosureConnectedLine(RapchaIcons.Search, "Reads the screen only with Telescope", 2)
                DisclosureConnectedLine(RapchaIcons.Cloud, "Sends to Gemini only when you use it", 3)
            }

        }
    }
}

@Composable
private fun DisclosureConnectedLine(
    icon: ImageVector,
    line: String,
    index: Int
) {
    val c = MaterialTheme.colorScheme
    RapchaRow(
        icon = icon,
        title = line,
        index = index,
        count = 4,
        cookie = c.surfaceContainerHigh,
        cookieInk = c.primary
    )
}
