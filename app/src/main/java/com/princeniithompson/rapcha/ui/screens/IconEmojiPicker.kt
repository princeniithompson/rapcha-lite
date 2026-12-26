package com.princeniithompson.rapcha.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Interests
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.SentimentSatisfiedAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Spellcheck
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Subject
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.WorkOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.expressive.RapchaChoice
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shortTap

data class CuratedIconOption(
    val key: String,
    val label: String,
    val vector: ImageVector
)

data class IconAccentDot(
    val key: String,
    val label: String,
    val color: Color? // null = theme primary
)

/**
 * Lightweight, zero-asset catalog of native Unicode emojis, flags, and curated Material vector icons
 * for custom Tones, Modules, Languages, and Personas.
 */
object CuratedIconCatalog {
    val EMOJIS: List<String> = listOf(
        // Moods & people
        "\uD83D\uDCBC", "\uD83C\uDF39", "\uD83D\uDE42", "\uD83D\uDE02", "\uD83D\uDE03", "\uD83D\uDE44",
        "\uD83C\uDFAF", "\uD83D\uDE0E", "\uD83E\uDD73", "\uD83E\uDD14", "\uD83D\uDE0C", "\uD83D\uDE24",
        "\uD83E\uDD7A", "\uD83E\uDD1D", "\uD83D\uDE4C", "\uD83D\uDC4F", "\uD83D\uDE0D", "\uD83E\uDD17",
        // Hearts & sparkles
        "\uD83D\uDC96", "\u2764\uFE0F", "\uD83D\uDD25", "\u2728", "\u2B50", "\uD83D\uDCAB",
        "\uD83C\uDF89", "\uD83D\uDCAC", "\uD83D\uDC8C", "\uD83E\uDEF6", "\uD83C\uDF1F", "\uD83D\uDC4D",
        // Work, writing & symbols
        "\u270D\uFE0F", "\uD83D\uDCDD", "\uD83D\uDCA1", "\u26A1", "\uD83E\uDDE0", "\uD83D\uDCDA",
        "\uD83D\uDD0D", "\uD83D\uDCCC", "\u2705", "\uD83D\uDE80", "\uD83D\uDCBB", "\uD83D\uDCF1",
        "\uD83C\uDF99\uFE0F", "\uD83D\uDDE3\uFE0F", "\uD83C\uDF0D", "\uD83C\uDFC6", "\uD83C\uDFA8", "\uD83C\uDFB5"
    )

    val FLAGS: List<String> = listOf(
        "🇬🇭", "🇳🇬", "🇰🇪", "🇿🇦", "🇨🇮", "🇸🇳",
        "🇹🇬", "🇨🇲", "🇪🇬", "🇲🇦", "🇪🇹", "🇹🇿",
        "🇬🇧", "🇺🇸", "🇫🇷", "🇩🇪", "🇪🇸", "🇮🇹",
        "🇵🇹", "🇧🇷", "🇳🇱", "🇨🇳", "🇯🇵", "🇰🇷",
        "🇮🇳", "🇸🇦", "🇹🇷", "🇷🇺", "🇺🇦", "🇯🇲"
    )

    val VECTOR_ICONS: List<CuratedIconOption> = listOf(
        CuratedIconOption("record_voice_over", "Speak", Icons.Rounded.RecordVoiceOver),
        CuratedIconOption("auto_fix", "Modules", RapchaIcons.Modules),
        CuratedIconOption("auto_awesome", "Sparkle", Icons.Rounded.AutoAwesome),
        CuratedIconOption("edit", "Edit", Icons.Rounded.Edit),
        CuratedIconOption("translate", "Translate", Icons.Rounded.Translate),
        CuratedIconOption("chat", "Chat", Icons.Rounded.ChatBubbleOutline),
        CuratedIconOption("work", "Work", Icons.Rounded.WorkOutline),
        CuratedIconOption("favorite", "Heart", Icons.Rounded.Favorite),
        CuratedIconOption("star", "Star", Icons.Rounded.Star),
        CuratedIconOption("bolt", "Bolt", Icons.Rounded.Bolt),
        CuratedIconOption("lightbulb", "Idea", Icons.Rounded.Lightbulb),
        CuratedIconOption("book", "Book", Icons.Rounded.MenuBook),
        CuratedIconOption("check", "Check", Icons.Rounded.CheckCircle),
        CuratedIconOption("sentiment", "Friendly", Icons.Rounded.SentimentSatisfiedAlt),
        CuratedIconOption("rocket", "Launch", Icons.Rounded.RocketLaunch),
        CuratedIconOption("code", "Code", Icons.Rounded.Code),
        CuratedIconOption("summarize", "Summary", Icons.Rounded.Subject),
        CuratedIconOption("campaign", "Announce", Icons.Rounded.Campaign),
        CuratedIconOption("home", "Home", Icons.Rounded.Home),
        CuratedIconOption("group", "Bond", Icons.Rounded.Group),
        CuratedIconOption("coffee", "Casual", Icons.Rounded.LocalCafe),
        CuratedIconOption("shield", "Respect", Icons.Rounded.Shield)
    )

    val ACCENT_DOTS: List<IconAccentDot> = listOf(
        IconAccentDot("", "Theme", null),
        IconAccentDot("coral", "Coral", Color(0xFFFB7185)),
        IconAccentDot("amber", "Amber", Color(0xFFF59E0B)),
        IconAccentDot("emerald", "Emerald", Color(0xFF10B981)),
        IconAccentDot("sky", "Sky", Color(0xFF38BDF8)),
        IconAccentDot("violet", "Violet", Color(0xFFA78BFA))
    )

    private val vectorByKey = VECTOR_ICONS.associateBy { it.key }
    private val colorByKey = ACCENT_DOTS.associateBy { it.key }

    fun resolveVector(key: String): ImageVector? = when (key) {
        "spellcheck" -> Icons.Rounded.Spellcheck
        "reply" -> Icons.AutoMirrored.Rounded.Reply
        else -> vectorByKey[key]?.vector
    }

    fun builtInModuleIconKey(moduleId: String): String = when (moduleId) {
        ToneRepository.MODULE_GRAMMAR -> "spellcheck"
        ToneRepository.MODULE_TRANSLATE -> "translate"
        ToneRepository.MODULE_REPLY -> "reply"
        ToneRepository.MODULE_TONE -> "record_voice_over"
        else -> "auto_fix"
    }

    fun resolveAccentColor(key: String): Color? = colorByKey[key]?.color
}

/**
 * Renders either a chosen native emoji or a chosen Material vector icon (respecting optional
 * accent tint or theme default). Renders nothing if both are empty.
 */
@Composable
fun ItemBadgeGlyph(
    iconEmoji: String,
    iconKey: String,
    iconColorKey: String,
    defaultTint: Color,
    iconSize: Dp = 18.dp,
    emojiSize: TextUnit = 18.sp
) {
    if (iconEmoji.isNotBlank()) {
        Text(
            text = iconEmoji,
            fontSize = emojiSize,
            maxLines = 1
        )
    } else if (iconKey.isNotBlank()) {
        val vector = CuratedIconCatalog.resolveVector(iconKey) ?: return
        val tint = CuratedIconCatalog.resolveAccentColor(iconColorKey) ?: defaultTint
        Icon(
            imageVector = vector,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

private enum class PickerTab { EMOJI, FLAGS, ICONS }

/**
 * Expressive bottom-sheet picker supporting Emoji, Flags (for Languages), and tinted Icons.
 */
@Composable
internal fun IconEmojiPickerDialog(
    initialEmoji: String,
    initialIconKey: String,
    initialColorKey: String,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onSelectEmoji: (String) -> Unit,
    onSelectIcon: (iconKey: String, colorKey: String) -> Unit,
    showFlagsTab: Boolean = false,
    showIconsTab: Boolean = true
) {
    val tabs = when {
        showFlagsTab && !showIconsTab -> listOf(PickerTab.FLAGS, PickerTab.EMOJI)
        showFlagsTab && showIconsTab -> listOf(PickerTab.FLAGS, PickerTab.EMOJI, PickerTab.ICONS)
        !showFlagsTab && showIconsTab -> listOf(PickerTab.EMOJI, PickerTab.ICONS)
        else -> listOf(PickerTab.EMOJI)
    }
    val initialTab = when {
        showIconsTab && initialIconKey.isNotEmpty() -> PickerTab.ICONS
        showFlagsTab && initialEmoji in CuratedIconCatalog.FLAGS -> PickerTab.FLAGS
        showFlagsTab && initialEmoji.isEmpty() -> PickerTab.FLAGS
        else -> PickerTab.EMOJI
    }
    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    var chosenColorKey by rememberSaveable { mutableStateOf(initialColorKey) }
    val c = MaterialTheme.colorScheme

    RapchaSheet(
        onDismiss = onDismiss,
        scroll = false,
        modifier = Modifier.testTag("icon_emoji_picker_dialog")
    ) { close ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Pick an icon",
                style = RapchaType.PageTitle,
                fontSize = 24.sp,
                color = c.onSurface
            )
            val clearTap = rememberShortTap()
            val clearScale by animateFloatAsState(if (clearTap.down) 0.92f else 1f, RapchaMotion.bounce(350), label = "clr")
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = clearScale
                        scaleY = clearScale
                    }
                    .heightIn(min = 40.dp)
                    .background(c.surfaceContainerHigh, RoundedCornerShape(20.dp))
                    .shortTap(clearTap, after = 60L, onClick = { close { onClear() } })
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("icon_picker_clear_button"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "None",
                    style = RapchaType.Button,
                    fontSize = 15.sp,
                    color = c.primary
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (tabs.size > 1) {
            RapchaChoice(
                options = tabs,
                selected = selectedTab,
                onSelect = { selectedTab = it },
                container = c.surfaceContainerHigh,
                optionModifier = { tab ->
                    Modifier.testTag(
                        when (tab) {
                            PickerTab.EMOJI -> "icon_picker_tab_emoji"
                            PickerTab.FLAGS -> "icon_picker_tab_flags"
                            PickerTab.ICONS -> "icon_picker_tab_icon"
                        }
                    )
                }
            ) { tab, ink ->
                val icon = when (tab) {
                    PickerTab.EMOJI -> Icons.Rounded.SentimentSatisfiedAlt
                    PickerTab.FLAGS -> Icons.Rounded.Flag
                    PickerTab.ICONS -> Icons.Rounded.Interests
                }
                val label = when (tab) {
                    PickerTab.EMOJI -> "Emoji"
                    PickerTab.FLAGS -> "Flags"
                    PickerTab.ICONS -> "Icons"
                }
                Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
                Text(label, style = RapchaType.Button, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        when (selectedTab) {
            PickerTab.EMOJI, PickerTab.FLAGS -> {
                val list = if (selectedTab == PickerTab.FLAGS) CuratedIconCatalog.FLAGS else CuratedIconCatalog.EMOJIS
                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 310.dp)
                ) {
                    items(list) { emoji ->
                        val isSelected = emoji == initialEmoji
                        val tap = rememberShortTap()
                        val turn by animateFloatAsState(if (tap.down) -12f else 0f, RapchaMotion.bounce(450), label = "em_t")
                        val scale by animateFloatAsState(if (tap.down) 0.9f else 1f, RapchaMotion.bounce(450), label = "em_s")
                        Box(
                            modifier = Modifier
                                .height(52.dp)
                                .shortTap(tap, after = 120L, onClick = { close { onSelectEmoji(emoji) } }),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .graphicsLayer {
                                            rotationZ = turn
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .background(c.primaryContainer, SquareCookie)
                                )
                            }
                            Text(
                                text = emoji,
                                fontSize = 27.sp,
                                modifier = Modifier.graphicsLayer {
                                    rotationZ = turn
                                    scaleX = scale
                                    scaleY = scale
                                }
                            )
                        }
                    }
                }
            }

            PickerTab.ICONS -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CuratedIconCatalog.ACCENT_DOTS.forEach { dot ->
                        val dotColor = dot.color ?: c.primary
                        val isSelected = chosenColorKey == dot.key
                        val tap = rememberShortTap()
                        val scale by animateFloatAsState(if (tap.down) 0.88f else 1f, RapchaMotion.bounce(350), label = "dot_s")
                        val checkInk = if (dot.color == null) c.onPrimary else Color.White
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .background(dotColor, SquareCookie)
                                .shortTap(tap, after = 40L, onClick = { chosenColorKey = dot.key })
                                .testTag("icon_color_dot_${dot.key.ifEmpty { "dynamic" }}"),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = dot.label,
                                    tint = checkInk,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                val previewTint = CuratedIconCatalog.resolveAccentColor(chosenColorKey) ?: c.primary

                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                ) {
                    items(CuratedIconCatalog.VECTOR_ICONS) { option ->
                        val isSelected = option.key == initialIconKey
                        val tap = rememberShortTap()
                        val turn by animateFloatAsState(if (tap.down) -12f else 0f, RapchaMotion.bounce(450), label = "ic_t")
                        val scale by animateFloatAsState(if (tap.down) 0.9f else 1f, RapchaMotion.bounce(450), label = "ic_s")
                        Box(
                            modifier = Modifier
                                .height(52.dp)
                                .shortTap(tap, after = 120L, onClick = { close { onSelectIcon(option.key, chosenColorKey) } })
                                .testTag("icon_option_${option.key}"),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .graphicsLayer {
                                            rotationZ = turn
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .background(c.primaryContainer, SquareCookie)
                                )
                            }
                            Icon(
                                imageVector = option.vector,
                                contentDescription = option.label,
                                tint = previewTint,
                                modifier = Modifier
                                    .size(25.dp)
                                    .graphicsLayer {
                                        rotationZ = turn
                                        scaleX = scale
                                        scaleY = scale
                                    }
                            )
                        }
                    }
                }
            }
        }
    }
}
