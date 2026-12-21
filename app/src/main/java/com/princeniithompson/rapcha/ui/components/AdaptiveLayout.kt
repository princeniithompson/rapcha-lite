package com.princeniithompson.rapcha.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared readable content width cap for Medium / Expanded windows (foldables, tablets,
 * desktop/freeform windows). Keeps outer backgrounds full-bleed edge-to-edge while
 * preventing cards, lists, and forms from stretching awkwardly across wide displays.
 */
val AdaptiveContentMaxWidth: Dp = 640.dp

/**
 * Shared dialog width cap for large screens so modal dialogs remain comfortable to scan.
 */
val AdaptiveDialogMaxWidth: Dp = 560.dp

/**
 * Centers its inner [content] horizontally inside a readable [maxWidth] cap (default 640dp)
 * while letting the caller's outer surface/background span edge-to-edge across the full window.
 */
@Composable
fun AdaptiveContentBox(
    modifier: Modifier = Modifier,
    maxWidth: Dp = AdaptiveContentMaxWidth,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxWidth(),
            contentAlignment = contentAlignment,
            content = content
        )
    }
}

/**
 * Centers a [Column] horizontally inside a readable [maxWidth] cap (default 640dp)
 * while preserving full-bleed backgrounds on outer containers.
 */
@Composable
fun AdaptiveContentColumn(
    modifier: Modifier = Modifier,
    maxWidth: Dp = AdaptiveContentMaxWidth,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxWidth(),
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            content = content
        )
    }
}
