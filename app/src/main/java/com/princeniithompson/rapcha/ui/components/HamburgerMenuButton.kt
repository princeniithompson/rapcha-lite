package com.princeniithompson.rapcha.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.ui.protection.SystemAnimationStatus

// Vivid notification red with 4.83:1 WCAG AA contrast against pure white text in both Light & Dark themes
private val AlertBadgeRed = Color(0xFFDC2626)

/**
 * Shared top-bar Hamburger menu button used across Home, Dictionary, and Modules.
 *
 * The red alert badge sits outside [IconButton]'s internal circular ripple clip inside an
 * unclipped 48dp container so the circle is always 100% round and never chopped off on any edge.
 */
@Composable
fun HamburgerMenuButton(
    alertCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val badgeText = SystemAnimationStatus.formatBadgeCount(alertCount)
    val contentDescription = if (alertCount > 0) {
        val word = if (alertCount == 1) "alert" else "alerts"
        "Open menu, $alertCount $word"
    } else {
        "Open menu"
    }

    Box(
        modifier = modifier.size(48.dp),
        contentAlignment = Alignment.Center
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(48.dp)
                .testTag("hamburger_menu_button")
        ) {
            Icon(
                imageVector = Icons.Filled.Menu,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(24.dp)
            )
        }
        if (badgeText.isNotEmpty()) {
            val isSingleDigit = badgeText.length == 1
            val shapeModifier = if (isSingleDigit) {
                Modifier.size(19.dp)
            } else {
                Modifier
                    .height(19.dp)
                    .defaultMinSize(minWidth = 19.dp)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 4.dp)
                    .then(shapeModifier)
                    .clip(CircleShape)
                    .background(AlertBadgeRed)
                    .border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.background,
                        shape = CircleShape
                    )
                    .then(if (isSingleDigit) Modifier else Modifier.padding(horizontal = 4.dp))
                    .testTag("hamburger_alert_badge"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeText,
                    color = Color.White,
                    style = TextStyle(
                        fontSize = 11.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    maxLines = 1
                )
            }
        }
    }
}
