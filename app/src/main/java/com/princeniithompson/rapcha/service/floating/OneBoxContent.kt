package com.princeniithompson.rapcha.service.floating

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Spellcheck
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ModuleItem
import com.princeniithompson.rapcha.data.ReplyIntent
import com.princeniithompson.rapcha.data.ReplyLength
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.data.TargetLanguageItem
import com.princeniithompson.rapcha.data.ToneItem
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.WavyLines
import com.princeniithompson.rapcha.ui.screens.CuratedIconCatalog
import kotlin.math.roundToInt

/*
 * The one box next to the picked message. It took the place of four boxes: the bar, the chips, the answer
 * card and the top bar of "Many".
 *
 *   handle
 *   Many | Grammar | Translate | Reply ...            | ✕
 *   ┌ the open button is a coloured tab ┐
 *   │ choices as pictures, or the answer │
 *   └────────────────────────────────────┘
 *
 * Its look is approved. Do not change sizes, colours or words without asking.
 */

/** Where the box is on the screen right now. [TelescopeActionOverlay] moves it, the box draws itself there. */
@Stable
internal class OneBoxStage {
    /** The top of the window that the box lives in. */
    var windowTop by mutableIntStateOf(0)
    var boxTop by mutableFloatStateOf(0f)
    var boxHeight by mutableFloatStateOf(0f)

    /** The box never gets higher than this. Long answers scroll inside. */
    var mostHeight by mutableIntStateOf(0)

    /** The top of the answer inside the window. From there its card flies into the text field. */
    var wordsTop: Float? = null

    /** Called when the box needs another height. */
    var onHeight: (Int) -> Unit = {}
    private var told = -1

    internal fun tell(height: Int) {
        if (height == told) return
        told = height
        onHeight(height)
    }
}

/** What the user can do while picking many messages. */
internal interface ManyActions {
    /** The blue button: looks again when nothing is picked, otherwise opens or closes the list. */
    fun onManyTapped()
    fun onRemove(id: String)
    fun onClear()
}

/** A small picture for a button or a tile. */
internal sealed interface BoxPicture {
    data class Symbol(val icon: ImageVector, val tint: Color? = null) : BoxPicture
    data class Emoji(val emoji: String) : BoxPicture

    /** Nothing was chosen: the first letter of the name. */
    data class Letter(val letter: String) : BoxPicture

    /** Written lines: 2 short, 3 medium, 4 long. */
    data class Lines(val count: Int) : BoxPicture
}

@Composable
internal fun BoxPictureView(picture: BoxPicture, size: Dp, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        when (picture) {
            is BoxPicture.Symbol ->
                Icon(picture.icon, contentDescription = null, tint = picture.tint ?: color, modifier = Modifier.size(size))
            is BoxPicture.Emoji ->
                Text(
                    text = picture.emoji,
                    fontFamily = FontFamily.Default,
                    fontSize = (size.value * 0.84f).sp,
                    lineHeight = size.value.sp,
                    maxLines = 1,
                    softWrap = false
                )
            is BoxPicture.Letter ->
                Text(
                    text = picture.letter,
                    style = RapchaType.Button.copy(
                        fontSize = (size.value * 0.78f).sp,
                        lineHeight = size.value.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = color,
                    maxLines = 1,
                    softWrap = false
                )
            is BoxPicture.Lines -> WavyLines(picture.count, size = size, color = color)
        }
    }
}

/** Finds the right picture for everything the user can tap. */
internal object BoxPictures {
    fun forModule(module: ModuleItem): BoxPicture = when (module.id) {
        ToneRepository.MODULE_GRAMMAR -> BoxPicture.Symbol(Icons.Filled.Spellcheck)
        ToneRepository.MODULE_TRANSLATE -> BoxPicture.Symbol(Icons.Filled.Translate)
        ToneRepository.MODULE_REPLY -> BoxPicture.Symbol(Icons.AutoMirrored.Filled.Reply)
        ToneRepository.MODULE_TONE -> BoxPicture.Symbol(Icons.Rounded.RecordVoiceOver)
        else -> chosen(module.iconEmoji, module.iconKey, module.iconColorKey, module.name)
    }

    fun forTone(tone: ToneItem): BoxPicture = chosen(tone.iconEmoji, tone.iconKey, tone.iconColorKey, tone.name)

    fun forPersona(persona: ReplyPersona): BoxPicture =
        chosen(persona.iconEmoji, persona.iconKey, persona.iconColorKey, persona.name)

    fun forLength(length: ReplyLength): BoxPicture = when (length) {
        ReplyLength.SHORT -> BoxPicture.Lines(2)
        ReplyLength.MEDIUM -> BoxPicture.Lines(3)
        ReplyLength.LONG -> BoxPicture.Lines(4)
        ReplyLength.NO_REPLY -> BoxPicture.Symbol(Icons.Rounded.ThumbDown)
    }

    fun forIntent(intent: ReplyIntent): BoxPicture = when (intent) {
        ReplyIntent.YES -> BoxPicture.Symbol(Icons.Rounded.ThumbUp)
        ReplyIntent.NO -> BoxPicture.Symbol(Icons.Rounded.ThumbDown)
    }

    /** "🇫🇷 French" is a flag and a word. A name without a picture gets its flag, or its first letter. */
    fun forLanguage(language: TargetLanguageItem): BoxPicture {
        val (picture, word) = splitPicture(language.name)
        if (picture.isNotEmpty()) return BoxPicture.Emoji(picture)
        val flag = LanguageFlags.flag(word)
        return if (flag.isNotEmpty()) BoxPicture.Emoji(flag) else letter(word)
    }

    fun word(language: TargetLanguageItem): String = splitPicture(language.name).second

    /** Splits the emoji at the start from the rest of a name. */
    fun splitPicture(name: String): Pair<String, String> {
        val clean = name.trim()
        var i = 0
        var seen = false
        while (i < clean.length) {
            val c = clean.codePointAt(i)
            if (Character.isLetterOrDigit(c)) break
            if (c >= 0x2000) seen = true
            i += Character.charCount(c)
        }
        if (!seen || i >= clean.length) return "" to clean
        return clean.substring(0, i).trim() to clean.substring(i).trim()
    }

    private fun chosen(emoji: String, iconKey: String, colorKey: String, name: String): BoxPicture {
        if (emoji.isNotBlank()) return BoxPicture.Emoji(emoji)
        val vector = iconKey.takeIf { it.isNotBlank() }?.let { CuratedIconCatalog.resolveVector(it) }
        if (vector != null) return BoxPicture.Symbol(vector, CuratedIconCatalog.resolveAccentColor(colorKey))
        return letter(name)
    }

    private fun letter(name: String): BoxPicture {
        val clean = name.trim()
        if (clean.isEmpty()) return BoxPicture.Symbol(RapchaIcons.Modules)
        val first = clean.codePointAt(0)
        return BoxPicture.Letter(String(Character.toChars(first)).uppercase())
    }
}

/** One thing the user can choose in the tray. */
@Immutable
internal class BoxChoice(
    val id: String,
    val word: String,
    val picture: BoxPicture,
    val tag: String,
    val chosen: Boolean,
    /** An answer for it is there already. */
    val kept: Boolean,
    val onPick: () -> Unit
)

@Immutable
internal class BoxChoices(val tag: String, val items: List<BoxChoice>, val onBack: (() -> Unit)? = null)

/** What is under the buttons right now. */
internal sealed interface BoxTray {
    data object Closed : BoxTray
    class Tiles(val choices: BoxChoices, val hint: String?) : BoxTray
    class Answer(val choices: BoxChoices?) : BoxTray
    data object Picked : BoxTray
}

@Composable
internal fun TelescopeWorkspaceContent(
    state: TelescopeActionUiState,
    enabledModules: List<ModuleItem>,
    pinnedPersonas: List<ReplyPersona> = emptyList(),
    enabledLanguages: List<TargetLanguageItem>,
    enabledTones: List<ToneItem>,
    enabledPersonas: List<ReplyPersona> = emptyList(),
    replyOrderIds: List<String> = ReplyPersonaRepository.BUILTIN_REPLY_IDS,
    disabledBuiltInReplies: Set<String> = emptySet(),
    onEnterMultiSelect: () -> Unit = {},
    onSelectModule: (ModuleItem) -> Unit,
    onSelectPinnedPersona: (ReplyPersona) -> Unit = {},
    onSelectLanguage: (TargetLanguageItem) -> Unit,
    onSelectReplyLength: (ReplyLength) -> Unit,
    onSelectReplyPersona: (ReplyPersona) -> Unit = {},
    onBackFromPersonaToReply: () -> Unit = {},
    onSelectPersonaIntent: (ReplyPersona, ReplyIntent) -> Unit = { _, _ -> },
    onSelectTone: (ToneItem) -> Unit,
    onCloseCard: () -> Unit,
    onCopyResult: (String) -> Unit,
    onRetry: () -> Unit,
    onInsertResult: (String) -> Unit,
    /** Null on the practice page: there is nothing to pick there. */
    many: TelescopeMultiSelectUiState? = null,
    manyActions: ManyActions? = null,
    /** The choices of the open button that have an answer already. */
    keptChoices: Set<String> = emptySet(),
    reading: AnswerReader.Reading? = null,
    onListen: ((String) -> Unit)? = null,
    stage: OneBoxStage? = null
) {
    val c = rememberOneBoxColors()
    val persona = remember(state.activePersonaId, enabledPersonas) {
        state.activePersonaId?.let { id -> enabledPersonas.firstOrNull { it.id == id } }
    }
    val choices: BoxChoices? = when {
        persona != null -> BoxChoices(
            tag = "telescope_persona_yes_no_chips",
            items = ReplyIntent.entries.map { intent ->
                BoxChoice(
                    id = intent.name,
                    word = if (intent == ReplyIntent.YES) "Say yes" else "Say no",
                    picture = BoxPictures.forIntent(intent),
                    tag = "persona_intent_${intent.name.lowercase()}",
                    chosen = state.selectedPersonaIntent == intent,
                    kept = intent.name in keptChoices,
                    onPick = { onSelectPersonaIntent(persona, intent) }
                )
            },
            onBack = if (state.enteredPersonaFromReplySubMenu) onBackFromPersonaToReply else null
        )
        state.activeModuleId == ToneRepository.MODULE_TRANSLATE -> BoxChoices(
            tag = "telescope_translate_chips",
            items = enabledLanguages.map { language ->
                BoxChoice(
                    id = language.id,
                    word = BoxPictures.word(language),
                    picture = BoxPictures.forLanguage(language),
                    tag = "translate_chip_${language.id}",
                    chosen = state.selectedLanguageId == language.id,
                    kept = language.id in keptChoices,
                    onPick = { onSelectLanguage(language) }
                )
            }
        )
        state.activeModuleId == ToneRepository.MODULE_REPLY -> BoxChoices(
            tag = "telescope_reply_chips",
            items = replyChoices(
                state = state,
                order = replyOrderIds,
                off = disabledBuiltInReplies,
                personas = enabledPersonas,
                kept = keptChoices,
                onLength = onSelectReplyLength,
                onPersona = onSelectReplyPersona
            )
        )
        state.activeModuleId == ToneRepository.MODULE_TONE -> BoxChoices(
            tag = "telescope_tone_chips",
            items = enabledTones.map { tone ->
                BoxChoice(
                    id = tone.id,
                    word = tone.name,
                    picture = BoxPictures.forTone(tone),
                    tag = "tone_chip_${tone.id}",
                    chosen = state.selectedToneId == tone.id,
                    kept = tone.id in keptChoices,
                    onPick = { onSelectTone(tone) }
                )
            }
        )
        else -> null
    }

    val listOpen = many != null && many.isListExpanded && many.selectedItems.isNotEmpty()
    val hasAnswer = state.isLoading || state.resultText != null ||
        (state.errorMessage != null && (choices == null || choices.items.any { it.chosen }))
    val tray: BoxTray = when {
        listOpen -> BoxTray.Picked
        state.activeModuleId == null -> BoxTray.Closed
        hasAnswer -> BoxTray.Answer(choices)
        choices != null -> BoxTray.Tiles(choices, state.errorMessage)
        else -> BoxTray.Closed
    }
    val nothingPicked = many != null && many.selectedItems.isEmpty()
    var shakes by remember { mutableIntStateOf(0) }

    val buttons = enabledModules.map { module ->
        BoxButton(
            id = module.id,
            word = module.name,
            picture = BoxPictures.forModule(module),
            tag = "action_bar_${module.id}",
            onTap = { if (nothingPicked) shakes++ else onSelectModule(module) }
        )
    } + pinnedPersonas.map { person ->
        BoxButton(
            id = TelescopeExecutionPolicy.pinnedBarIdFor(person.id),
            word = person.name,
            picture = BoxPictures.forPersona(person),
            tag = "action_bar_persona_${person.id}",
            onTap = { if (nothingPicked) shakes++ else onSelectPinnedPersona(person) }
        )
    }

    OneBoxFrame(stage = stage, colors = c, edge = if (many != null) Color(c.many.on) else c.edge) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(12.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(width = 30.dp, height = 4.dp)
                        .background(c.soft.copy(alpha = 0.6f), CircleShape)
                        .testTag("telescope_bar_drag_handle")
                )
            }
            OneBoxBar(
                buttons = buttons,
                openId = if (tray is BoxTray.Tiles || tray is BoxTray.Answer) state.activeModuleId else null,
                active = tray !is BoxTray.Closed,
                colors = c,
                many = many,
                dim = nothingPicked,
                shakes = shakes,
                onMany = { if (many != null) manyActions?.onManyTapped() else onEnterMultiSelect() },
                onClose = onCloseCard
            )
            if (buttons.isEmpty()) {
                Text(
                    text = "Turn on a module in Rapcha",
                    style = RapchaType.Soft,
                    color = c.soft,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                )
            }
            if (tray !is BoxTray.Closed) {
                val tight = stage != null && stage.mostHeight > 0 &&
                    stage.mostHeight < with(LocalDensity.current) { OneBoxRules.TIGHT_DP.dp.toPx() }
                OneBoxTray(c, Modifier.weight(1f, fill = false)) {
                    when (tray) {
                        is BoxTray.Closed -> Unit
                        is BoxTray.Tiles -> TilesTray(tray.choices, tray.hint, c)
                        is BoxTray.Answer -> AnswerTray(
                            choices = tray.choices,
                            state = state,
                            colors = c,
                            reading = reading,
                            onRetry = onRetry,
                            onCopy = onCopyResult,
                            onListen = onListen,
                            onInsert = onInsertResult,
                            tight = tight,
                            onWordsAt = { stage?.wordsTop = it }
                        )
                        is BoxTray.Picked -> PickedTray(
                            items = many?.selectedItems.orEmpty(),
                            colors = c,
                            onRemove = { manyActions?.onRemove(it) },
                            onClear = { manyActions?.onClear() }
                        )
                    }
                }
            }
        }
    }
}

private fun replyChoices(
    state: TelescopeActionUiState,
    order: List<String>,
    off: Set<String>,
    personas: List<ReplyPersona>,
    kept: Set<String>,
    onLength: (ReplyLength) -> Unit,
    onPersona: (ReplyPersona) -> Unit
): List<BoxChoice> {
    val byId = personas.associateBy { it.id }
    val ids = LinkedHashSet(order)
    ids.addAll(ReplyPersonaRepository.BUILTIN_REPLY_IDS)
    ids.addAll(personas.map { it.id })
    return ids.mapNotNull { id ->
        val length = ReplyPersonaRepository.replyLengthForBuiltInId(id)
        if (length != null) {
            if (id in off) return@mapNotNull null
            BoxChoice(
                id = length.name,
                word = if (length == ReplyLength.NO_REPLY) "Say no" else length.displayName,
                picture = BoxPictures.forLength(length),
                tag = "reply_chip_${length.displayName.lowercase().replace(" ", "_")}",
                chosen = state.selectedReplyLength == length,
                kept = length.name in kept,
                onPick = { onLength(length) }
            )
        } else {
            val person = byId[id] ?: return@mapNotNull null
            BoxChoice(
                id = person.id,
                word = person.name,
                picture = BoxPictures.forPersona(person),
                tag = "reply_persona_chip_${person.id}",
                chosen = state.activePersonaId == person.id,
                kept = false,
                onPick = { onPersona(person) }
            )
        }
    }
}

/**
 * The box itself: solid, a thin edge, big round corners. Over other apps it follows [stage]: it grows and
 * moves there without cutting its content. On the practice page it simply is as high as it needs.
 */
@Composable
private fun OneBoxFrame(
    stage: OneBoxStage?,
    colors: OneBoxColors,
    edge: Color,
    content: @Composable () -> Unit
) {
    val corner = 28.dp
    if (stage == null) {
        val shape = RoundedCornerShape(corner)
        Box(
            Modifier
                .fillMaxWidth()
                .animateContentSize(RapchaMotion.smooth(380))
                .clip(shape)
                .background(colors.box)
                .border(1.dp, edge, shape)
                .padding(1.dp)
                .testTag("telescope_action_workspace")
        ) { content() }
        return
    }
    val outline = remember { Path() }
    Layout(
        content = { Box(Modifier.fillMaxWidth().padding(1.dp)) { content() } },
        modifier = Modifier
            .fillMaxSize()
            .testTag("telescope_action_workspace")
            .drawWithContent {
                val top = stage.boxTop - stage.windowTop
                val high = stage.boxHeight
                if (high < 2f) return@drawWithContent
                val half = 0.5.dp.toPx()
                outline.rewind()
                outline.addRoundRect(
                    RoundRect(
                        left = half,
                        top = top + half,
                        right = size.width - half,
                        bottom = top + high - half,
                        cornerRadius = CornerRadius(minOf(corner.toPx(), high / 2f))
                    )
                )
                drawPath(outline, colors.box)
                clipPath(outline) { this@drawWithContent.drawContent() }
                drawPath(outline, edge, style = Stroke(1.dp.toPx()))
            }
    ) { items, room ->
        val most = if (stage.mostHeight > 0) stage.mostHeight else Constraints.Infinity
        val box = items.first().measure(
            Constraints(minWidth = room.maxWidth, maxWidth = room.maxWidth, minHeight = 0, maxHeight = most)
        )
        stage.tell(box.height)
        layout(room.maxWidth, if (room.hasBoundedHeight) room.maxHeight else box.height) {
            box.place(0, (stage.boxTop - stage.windowTop).roundToInt())
        }
    }
}
