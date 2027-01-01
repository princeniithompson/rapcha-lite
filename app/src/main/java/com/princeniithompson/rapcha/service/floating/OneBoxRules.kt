package com.princeniithompson.rapcha.service.floating

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The rules of the one box next to the picked message: on which side it opens, how much room it has,
 * and how its buttons and tiles are spread. Only numbers, so a test can check every rule.
 *
 * All places are pixels on the screen, counted from the top.
 */
internal object OneBoxRules {
    /** Free space between the message and the box. */
    const val GAP_DP = 9f

    /** With this much free space below the message the box always opens there. */
    const val GOOD_ROOM_DP = 262f

    /** With less than this the box looks for the other side of the message. */
    const val LITTLE_ROOM_DP = 170f

    /**
     * The box can always get this high. So no button is ever cut, also when it has to cover a little of a
     * very long message.
     */
    const val LEAST_HEIGHT_DP = 250f

    /** The box with only its buttons: handle 12, buttons 70, 2 free. */
    const val REST_HEIGHT_DP = 84f

    /** The box opens from a thin strip next to the message. */
    const val OPENS_FROM_DP = 30f

    /** Free space above the text field or the keyboard. */
    const val FIELD_GAP_DP = 8f

    /** With less than this above the text field, the box may cover the field. Else there is no room at all. */
    const val TOO_LITTLE_DP = 180f

    /** With a lower box everything in the tray scrolls together, so every button can be reached. */
    const val TIGHT_DP = 190f

    /** The little Undo pill sits this much above the box. */
    const val PILL_ABOVE_BOX_DP = 58f

    enum class Side { BELOW, ABOVE }

    /** What the box holds on to. BELOW the message: [edge] is its top. ABOVE: [edge] is its bottom. */
    data class Spot(val side: Side, val edge: Int, val room: Int)

    /** A strip of the screen. */
    data class Strip(val top: Int, val height: Int) {
        val bottom: Int get() = top + height
    }

    /**
     * The lowest place the box may use. It stays above the keyboard and above the text field, so the user
     * always sees where the words will go.
     *
     * A text field that is not near the bottom (a whole page in a notes app), or the one the user picked
     * text from, does not count: the box may cover it.
     */
    fun freeBottom(
        top: Int,
        screenBottom: Int,
        keyboardTop: Int,
        field: ScreenRectPx?,
        picked: ScreenRectPx?,
        density: Float
    ): Int {
        val gap = (FIELD_GAP_DP * density).toInt()
        val floor = if (keyboardTop in (top + 1) until screenBottom) keyboardTop - gap else screenBottom
        if (field == null || !field.isValid) return floor
        val isPicked = picked != null &&
            picked.left < field.right && field.left < picked.right &&
            picked.top < field.bottom && field.top < picked.bottom
        val isLow = field.top > top + (floor - top) * 0.45f && field.top < floor
        val leavesRoom = field.top - gap - top >= TOO_LITTLE_DP * density
        return if (isPicked || !isLow || !leavesRoom) floor else min(floor, field.top - gap)
    }

    /**
     * A text field at the bottom goes up and down together with the keyboard. So a place that was seen
     * with another keyboard is moved by the same way.
     */
    fun fieldNow(field: ScreenRectPx, keyboardTopThen: Int, keyboardTopNow: Int, screenFloor: Int): ScreenRectPx {
        val then = if (keyboardTopThen > 0) keyboardTopThen else screenFloor
        val now = if (keyboardTopNow > 0) keyboardTopNow else screenFloor
        val way = now - then
        return ScreenRectPx(field.left, field.top + way, field.right, field.bottom + way)
    }

    /** Right below the message when there is enough room, otherwise on the side that has more room. */
    fun spotNextTo(
        messageTop: Int,
        messageBottom: Int,
        top: Int,
        bottom: Int,
        density: Float,
        before: Side? = null
    ): Spot {
        val gap = (GAP_DP * density).toInt()
        val little = (LITTLE_ROOM_DP * density).toInt()
        val below = bottom - messageBottom - gap
        val above = messageTop - gap - top
        var side = before ?: if (below + gap >= GOOD_ROOM_DP * density || below >= above) Side.BELOW else Side.ABOVE
        if (side == Side.BELOW && below < little && above > below) {
            side = Side.ABOVE
        } else if (side == Side.ABOVE && above < little && below > above) {
            side = Side.BELOW
        }
        return if (side == Side.BELOW) {
            Spot(side, messageBottom + gap, max(little, below))
        } else {
            Spot(side, messageTop - gap, max(little, above))
        }
    }

    /** While picking many, the box sits at the bottom, so the messages are free. */
    fun spotAtBottom(top: Int, bottom: Int): Spot = Spot(Side.ABOVE, bottom, max(1, bottom - top))

    /** The most the box may take. */
    fun mostHeight(spot: Spot, top: Int, bottom: Int, density: Float): Int {
        val whole = max(1, bottom - top)
        return max(spot.room, (LEAST_HEIGHT_DP * density).toInt()).coerceAtMost(whole)
    }

    /**
     * The top of a box that is [height] high. It grows away from the message. [moved] = how far the user
     * pulled it. It never leaves the free part of the screen.
     */
    fun boxTop(spot: Spot, height: Int, moved: Int, top: Int, bottom: Int): Int {
        val own = if (spot.side == Side.BELOW) spot.edge else spot.edge - height
        return (own + moved).coerceIn(top, max(top, bottom - height))
    }

    /** One strip that holds both. While the box moves, its window is this big. */
    fun around(a: Strip, b: Strip): Strip {
        val top = min(a.top, b.top)
        return Strip(top, max(a.bottom, b.bottom) - top)
    }

    /**
     * How many tiles stand on each line, without holes. At most [most] on one line.
     * 5 = 3 and 2. 7 = 3 and 4. 10 = 3, 3 and 4.
     */
    fun tileRows(count: Int, most: Int = 4): List<Int> {
        if (count <= 0) return emptyList()
        if (most <= 1) return List(count) { 1 }
        if (count <= 3 && count <= most) return listOf(count)
        if (count == 4) return listOf(2, 2)
        if (count == 5 && most >= 3) return listOf(3, 2)
        val lines = (count + most - 1) / most
        val small = lines * most - count
        // Lines with one tile less come first, except when that line would only have two.
        return if (most > 3) {
            List(small.coerceAtMost(lines)) { most - 1 } + List((lines - small).coerceAtLeast(0)) { most }
        } else {
            List((lines - small).coerceAtLeast(0)) { most } + List(small.coerceAtMost(lines)) { most - 1 }
        }.filter { it > 0 }
    }

    private const val PADDING = 12f

    /**
     * The free space around each word under the buttons, in dp. When everything fits, the space is shared.
     * When not, the button at the edge is cut in the middle, so the user sees that there is more.
     *
     * @param words how wide each word is, in dp
     * @param room the width of the part that slides, in dp
     */
    fun wordPadding(words: List<Float>, room: Float): Float {
        if (words.isEmpty()) return PADDING
        fun total(p: Float) = words.sumOf { buttonWidth(it, p).toDouble() }.toFloat() + BUTTON_GAP_DP * (words.size - 1)
        if (total(6f) <= room) {
            var best = 6f
            while (best < 24f && total(best + 1f) <= room) best += 1f
            return best
        }
        var best = PADDING
        var least = Float.MAX_VALUE
        for (step in 6..24) {
            val p = step.toFloat()
            // A little more than half of the last button is best, with about the normal space.
            val miss = abs(seenAtEdge(words, p, room) - 0.6f) + abs(p - PADDING) * 0.012f
            if (miss < least) {
                least = miss
                best = p
            }
        }
        return best
    }

    /** How much of the button at the right edge can be seen: 0..1, or more when the edge is between two. */
    private fun seenAtEdge(words: List<Float>, padding: Float, room: Float): Float {
        var x = 0f
        for (word in words) {
            val w = buttonWidth(word, padding)
            if (room < x + w + BUTTON_GAP_DP) return (room - x) / w
            x += w + BUTTON_GAP_DP
        }
        return 1f
    }

    const val BUTTON_GAP_DP = 2f

    fun buttonWidth(word: Float, padding: Float): Float = max(52f + padding / 3f, word + padding)
}

/**
 * The answers that are already there. Another button and back shows the same answer at once. Only the
 * round arrow makes a new one.
 */
internal class KeptAnswers {
    data class Answer(
        val text: String,
        val title: String,
        val request: com.princeniithompson.rapcha.data.TextActionRequest?,
        val personaRun: Pair<String, com.princeniithompson.rapcha.data.ReplyIntent>?,
        val commit: PendingPersonaCommit?
    )

    private val answers = LinkedHashMap<String, Answer>()

    fun key(source: String, button: String, person: String?, choice: String?): String =
        listOf(button, person.orEmpty(), choice.orEmpty(), source).joinToString("\u0001")

    operator fun get(key: String): Answer? = answers[key]

    fun put(key: String, answer: Answer) {
        answers.remove(key)
        answers[key] = answer
        while (answers.size > MOST) answers.remove(answers.keys.first())
    }

    fun remove(key: String) {
        answers.remove(key)
    }

    /** The choices of this button that have an answer. They get a small dot. */
    fun choices(source: String, button: String, person: String?): Set<String> {
        val start = listOf(button, person.orEmpty()).joinToString("\u0001") + "\u0001"
        val end = "\u0001" + source
        return answers.keys
            .filter { it.startsWith(start) && it.endsWith(end) && it.length >= start.length + end.length }
            .mapTo(LinkedHashSet()) { it.substring(start.length, it.length - end.length) }
    }

    fun clear() = answers.clear()

    fun copy(): KeptAnswers = KeptAnswers().also { it.answers.putAll(answers) }

    private companion object {
        /** More than anyone needs for one message. Keeps the memory small on cheap phones. */
        const val MOST = 40
    }
}

/** Brings back picked messages that were taken away in the list, one step per tap. */
internal class PickHistory {
    data class Step(val items: List<SelectedMessageItem>, val listOpen: Boolean)

    private val steps = ArrayList<Step>()

    val isEmpty: Boolean get() = steps.isEmpty()

    fun remember(items: List<SelectedMessageItem>, listOpen: Boolean) {
        steps.add(Step(items.toList(), listOpen))
        if (steps.size > MOST) steps.removeAt(0)
    }

    fun back(): Step? = if (steps.isEmpty()) null else steps.removeAt(steps.size - 1)

    fun clear() = steps.clear()

    private companion object {
        const val MOST = 30
    }
}
