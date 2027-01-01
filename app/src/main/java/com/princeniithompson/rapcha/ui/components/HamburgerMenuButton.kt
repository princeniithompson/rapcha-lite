package com.princeniithompson.rapcha.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.ui.expressive.LifesaverRing
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shortTap

// Vivid notification red with 4.83:1 WCAG AA contrast against pure white text in both Light & Dark themes
private val AlertBadgeRed = Color(0xFFDC2626)

/** What stands in the red badge. Nothing when there is nothing to tell. */
internal fun alertBadge(count: Int): String = when {
    count <= 0 -> ""
    count > 99 -> "99+"
    else -> count.toString()
}

/**
 * Shared top-bar Hamburger menu button used across Home, Dictionary, and Modules.
 * Uses the Expressive short tilt animation with no grey ripple, keeping the red alert badge
 * outside the icon container so the circle is never clipped.
 */
@Composable
fun HamburgerMenuButton(
    alertCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val badgeText = alertBadge(alertCount)
    val a11yDescription = if (alertCount > 0) {
        val word = if (alertCount == 1) "alert" else "alerts"
        "Open menu, $alertCount $word"
    } else {
        "Open menu"
    }
    val tap = rememberShortTap()
    val turn by animateFloatAsState(if (tap.down) -12f else 0f, RapchaMotion.bounce(450), label = "menu_turn")
    val scale by animateFloatAsState(if (tap.down) 0.88f else 1f, RapchaMotion.bounce(450), label = "menu_scale")

    Box(
        modifier = modifier.size(48.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .testTag("hamburger_menu_button")
                .shortTap(tap, after = 40L, onClick = onClick)
                .semantics { contentDescription = a11yDescription },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = a11yDescription,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        rotationZ = turn
                        scaleX = scale
                        scaleY = scale
                    }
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

/**
 * Shared 56 dp top bar for Home, Dictionary, and Modules:
 * menu left, 23 dp lifesaver ring + "Rapcha" centered, optional trailing actions.
 */
@Composable
fun RapchaTabTopBar(
    alertCount: Int,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        HamburgerMenuButton(
            alertCount = alertCount,
            onClick = onOpenMenu,
            modifier = Modifier.align(Alignment.CenterStart)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            modifier = Modifier.align(Alignment.Center)
        ) {
            LifesaverRing(size = 23.dp)
            Text(
                text = "Rapcha",
                style = RapchaType.Name,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )
        }
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 4.dp),
                content = trailing
            )
        }
    }
}
