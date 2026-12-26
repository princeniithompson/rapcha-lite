package com.princeniithompson.rapcha.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddReaction
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.ui.expressive.AskFirstDialog
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.LongPhase
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.Tick
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import com.princeniithompson.rapcha.ui.expressive.shakeOn
import com.princeniithompson.rapcha.ui.expressive.tick

internal const val DUPLICATE_NAME_ERROR = "Already here. Try another name"

/**
 * Expressive bottom-sheet form for Modules, Tones, and Target Languages.
 * Enforces live 19-char Name counter, 500-char Query/Instruction counter,
 * inline shake validation, and plays the long green check on the icon cookie when saved.
 */
@Composable
internal fun ItemEditorModalDialog(
    title: String,
    nameLabel: String = "Name",
    namePlaceholder: String = "Name",
    bodyLabel: String,
    bodyPlaceholder: String,
    bodyRequired: Boolean,
    initialName: String = "",
    initialBody: String = "",
    showIconPicker: Boolean = false,
    initialEmoji: String = "",
    initialIconKey: String = "",
    initialColorKey: String = "",
    confirmLabel: String,
    isDuplicateName: (String) -> Boolean,
    onDismiss: () -> Unit,
    onConfirm: (
        name: String,
        body: String,
        iconEmoji: String,
        iconKey: String,
        iconColorKey: String
    ) -> Unit,
    pickerShowFlagsTab: Boolean = false,
    pickerShowIconsTab: Boolean = true,
    defaultPickerIcon: ImageVector = Icons.Rounded.AddReaction,
    emptyNameError: String = "Type a name first",
    emptyBodyError: String = "Tell it what to do"
) {
    var name by rememberSaveable { mutableStateOf(initialName.take(ToneRepository.MAX_NAME_LENGTH)) }
    var body by rememberSaveable { mutableStateOf(initialBody.take(ToneRepository.MAX_QUERY_LENGTH)) }
    var iconEmoji by rememberSaveable { mutableStateOf(initialEmoji) }
    var iconKey by rememberSaveable { mutableStateOf(initialIconKey) }
    var iconColorKey by rememberSaveable { mutableStateOf(initialColorKey) }
    var showPicker by rememberSaveable { mutableStateOf(false) }

    var nameFocused by remember { mutableStateOf(false) }
    var bodyFocused by remember { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var badField by rememberSaveable { mutableStateOf("") } // "name" or "body"
    var nameShake by remember { mutableIntStateOf(0) }
    var bodyShake by remember { mutableIntStateOf(0) }

    val c = MaterialTheme.colorScheme
    val tones = rapchaTones()
    val view = LocalView.current
    val done = rememberLongAction()

    val trimmedName = ToneRepository.sanitizeName(name)
    val trimmedBody = ToneRepository.sanitizeQuery(body)
    val liveDuplicate = trimmedName.isNotEmpty() && isDuplicateName(trimmedName)
    val showDuplicate = liveDuplicate
    val activeError = if (showDuplicate) DUPLICATE_NAME_ERROR else errorMessage
    val nameHasError = showDuplicate || badField == "name"
    val bodyHasError = badField == "body"

    RapchaSheet(
        onDismiss = { if (done.phase == LongPhase.Rest) onDismiss() },
        locked = done.phase != LongPhase.Rest,
        modifier = Modifier.testTag("item_editor_dialog"),
        actions = { close ->
            RapchaPill(
                text = "Cancel",
                style = PillStyle.Soft,
                enabled = done.phase == LongPhase.Rest,
                onClick = { close {} },
                after = 80L,
                modifier = Modifier.testTag("editor_cancel_button")
            )
            RapchaPill(
                text = confirmLabel,
                icon = Icons.Rounded.Check,
                style = PillStyle.Main,
                enabled = done.phase == LongPhase.Rest,
                after = 0L,
                onClick = {
                    when {
                        trimmedName.isEmpty() -> {
                            badField = "name"
                            errorMessage = emptyNameError
                            nameShake++
                            view.tick(Tick.Stop)
                        }
                        liveDuplicate -> {
                            badField = "name"
                            errorMessage = DUPLICATE_NAME_ERROR
                            nameShake++
                            view.tick(Tick.Stop)
                        }
                        bodyRequired && trimmedBody.isEmpty() -> {
                            badField = "body"
                            errorMessage = emptyBodyError
                            bodyShake++
                            view.tick(Tick.Stop)
                        }
                        else -> {
                            badField = ""
                            errorMessage = null
                            done.play(success = true) {
                                close {
                                    onConfirm(trimmedName, trimmedBody, iconEmoji, iconKey, iconColorKey)
                                }
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("editor_save_button")
            )
        }
    ) { _ ->
        Text(
            text = title,
            style = RapchaType.PageTitle,
            fontSize = 24.sp,
            color = c.onSurface
        )

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (showIconPicker) {
                val hasCustomBadge = iconEmoji.isNotBlank() || iconKey.isNotBlank()
                LongCookie(
                    action = done,
                    icon = if (hasCustomBadge) null else defaultPickerIcon,
                    size = 56.dp,
                    iconSize = 26.dp,
                    shape = SquareCookie,
                    container = c.surfaceContainerHigh,
                    content = if (hasCustomBadge) c.primary else c.onSurfaceVariant,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = done.phase == LongPhase.Rest,
                            role = Role.Button
                        ) {
                            view.tick()
                            showPicker = true
                        }
                        .semantics { contentDescription = "Pick an icon" }
                        .testTag("editor_icon_badge_button"),
                    glyph = if (hasCustomBadge) {
                        {
                            ItemBadgeGlyph(
                                iconEmoji = iconEmoji,
                                iconKey = iconKey,
                                iconColorKey = iconColorKey,
                                defaultTint = c.primary,
                                iconSize = 26.dp,
                                emojiSize = 28.sp
                            )
                        }
                    } else null
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .shakeOn(nameShake)
                    .heightIn(min = 56.dp)
                    .background(tones.field, RoundedCornerShape(18.dp))
                    .then(
                        when {
                            nameHasError -> Modifier.border(2.dp, c.error, RoundedCornerShape(18.dp))
                            nameFocused -> Modifier.border(2.dp, c.primary, RoundedCornerShape(18.dp))
                            else -> Modifier
                        }
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (name.isEmpty()) {
                        Text(
                            text = namePlaceholder,
                            style = RapchaType.Body,
                            color = c.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                    BasicTextField(
                        value = name,
                        onValueChange = { raw ->
                            name = raw.replace("\n", " ").replace("\r", " ")
                                .take(ToneRepository.MAX_NAME_LENGTH)
                            if (badField == "name") badField = ""
                            errorMessage = null
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = c.onSurface,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = RapchaType.Body.fontFamily
                        ),
                        cursorBrush = SolidColor(c.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { nameFocused = it.isFocused }
                            .semantics { contentDescription = nameLabel }
                            .testTag("editor_name_input")
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${name.length}/${ToneRepository.MAX_NAME_LENGTH}",
                    style = RapchaType.Small,
                    color = if (nameHasError) c.error else c.onSurfaceVariant,
                    modifier = Modifier.testTag("editor_name_counter")
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = bodyLabel,
                style = RapchaType.Section,
                color = c.onSurfaceVariant
            )
            if (!bodyRequired) {
                Text(
                    text = " (optional)",
                    style = RapchaType.Small,
                    color = c.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shakeOn(bodyShake)
                .heightIn(min = 122.dp)
                .background(tones.field, RoundedCornerShape(18.dp))
                .then(
                    when {
                        bodyHasError -> Modifier.border(2.dp, c.error, RoundedCornerShape(18.dp))
                        bodyFocused -> Modifier.border(2.dp, c.primary, RoundedCornerShape(18.dp))
                        else -> Modifier
                    }
                )
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 76.dp)
            ) {
                if (body.isEmpty()) {
                    Text(
                        text = bodyPlaceholder,
                        style = RapchaType.Soft,
                        color = c.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
                BasicTextField(
                    value = body,
                    onValueChange = { raw ->
                        body = raw.take(ToneRepository.MAX_QUERY_LENGTH)
                        if (badField == "body") badField = ""
                        errorMessage = null
                    },
                    textStyle = TextStyle(
                        color = c.onSurface,
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                        fontFamily = RapchaType.Body.fontFamily
                    ),
                    cursorBrush = SolidColor(c.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 76.dp)
                        .onFocusChanged { bodyFocused = it.isFocused }
                        .semantics { contentDescription = bodyLabel }
                        .testTag("editor_body_input")
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${body.length}/${ToneRepository.MAX_QUERY_LENGTH}",
                style = RapchaType.Small,
                color = c.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.End)
                    .testTag("editor_body_counter")
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp)) {
            if (activeError != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = if (showDuplicate) Modifier.testTag("editor_duplicate_error") else Modifier
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = c.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = activeError,
                        style = RapchaType.Small,
                        fontSize = 14.sp,
                        color = c.error
                    )
                }
            }
        }
    }

    if (showPicker) {
        IconEmojiPickerDialog(
            initialEmoji = iconEmoji,
            initialIconKey = iconKey,
            initialColorKey = iconColorKey,
            showFlagsTab = pickerShowFlagsTab,
            showIconsTab = pickerShowIconsTab,
            onDismiss = { showPicker = false },
            onClear = {
                iconEmoji = ""
                iconKey = ""
                iconColorKey = ""
                showPicker = false
            },
            onSelectEmoji = { emoji ->
                iconEmoji = emoji
                iconKey = ""
                iconColorKey = ""
                showPicker = false
            },
            onSelectIcon = { key, colorKey ->
                iconEmoji = ""
                iconKey = key
                iconColorKey = colorKey
                showPicker = false
            }
        )
    }
}

@Composable
internal fun ConfirmDeleteItemDialog(
    itemType: String,
    itemName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AskFirstDialog(
        title = "Delete $itemName?",
        line = "It leaves your floating bar.",
        yes = "Delete",
        no = "Cancel",
        icon = Icons.Rounded.DeleteOutline,
        onYes = onConfirm,
        onNo = onDismiss,
        yesModifier = Modifier.testTag("confirm_delete_button")
    )
}
