package com.princeniithompson.rapcha.service.floating

import com.princeniithompson.rapcha.service.floating.OneBoxRules.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of the one box next to the message, of the kept answers, and of Undo in the list. */
class OneBoxRulesTest {
    // A phone of 412 x 915 dp with 2 pixels per dp.
    private val density = 2f
    private val top = 88
    private val floor = 1766
    private val field = ScreenRectPx(20, 1682, 804, 1766)

    private fun spot(from: Int, to: Int, bottom: Int = 1666, before: Side? = null) =
        OneBoxRules.spotNextTo(from, to, top, bottom, density, before)

    // ───────────────────────────── where the box opens ─────────────────────────────

    @Test
    fun `with enough room the box opens 9 dp below the message`() {
        val s = spot(900, 1012)
        assertEquals(Side.BELOW, s.side)
        assertEquals(1012 + 18, OneBoxRules.boxTop(s, 168, 0, top, 1666))
        // It grows down. Its top stays where it is.
        assertEquals(1012 + 18, OneBoxRules.boxTop(s, 480, 0, top, 1666))
    }

    @Test
    fun `low on the screen the box opens above and grows up`() {
        val s = spot(1520, 1592)
        assertEquals(Side.ABOVE, s.side)
        assertEquals(1520 - 18, OneBoxRules.boxTop(s, 168, 0, top, 1666) + 168)
        assertEquals(1520 - 18, OneBoxRules.boxTop(s, 500, 0, top, 1666) + 500)
    }

    @Test
    fun `the box never covers the message while there is room on one side`() {
        for (from in top..1500 step 20) {
            val to = from + 120
            val s = spot(from, to)
            val most = OneBoxRules.mostHeight(s, top, 1666, density)
            val height = minOf(480, most)
            val y = OneBoxRules.boxTop(s, height, 0, top, 1666)
            assertTrue("box $y..${y + height} covers $from..$to", y >= to || y + height <= from)
        }
    }

    @Test
    fun `no button is cut, also next to a message that fills the screen`() {
        val s = spot(100, 1650)
        val most = OneBoxRules.mostHeight(s, top, 1666, density)
        assertTrue(most >= OneBoxRules.LEAST_HEIGHT_DP * density)
        val y = OneBoxRules.boxTop(s, most, 0, top, 1666)
        assertTrue(y >= top && y + most <= 1666)
    }

    @Test
    fun `the box keeps its side while it is open`() {
        // At first there is room below. Then the keyboard comes: still enough, so it stays.
        assertEquals(Side.BELOW, spot(600, 700, bottom = 1666).side)
        assertEquals(Side.BELOW, spot(600, 700, bottom = 1100, before = Side.BELOW).side)
        // Now there is almost nothing left below.
        assertEquals(Side.ABOVE, spot(600, 700, bottom = 900, before = Side.BELOW).side)
    }

    @Test
    fun `pulling moves the box but never off the screen`() {
        val s = spot(900, 1012)
        assertEquals(1030 - 300, OneBoxRules.boxTop(s, 168, -300, top, 1666))
        assertEquals(top, OneBoxRules.boxTop(s, 168, -5000, top, 1666))
        assertEquals(1666 - 168, OneBoxRules.boxTop(s, 168, 5000, top, 1666))
    }

    @Test
    fun `while picking many the box sits at the bottom`() {
        val s = OneBoxRules.spotAtBottom(top, 1666)
        assertEquals(1666, OneBoxRules.boxTop(s, 168, 0, top, 1666) + 168)
        assertEquals(1666, OneBoxRules.boxTop(s, 600, 0, top, 1666) + 600)
    }

    @Test
    fun `while the box moves its window holds the start and the goal`() {
        val a = OneBoxRules.Strip(1170, 168)
        val b = OneBoxRules.Strip(900, 500)
        val around = OneBoxRules.around(a, b)
        assertEquals(900, around.top)
        assertEquals(1400, around.bottom)
    }

    // ───────────────────────────── the free part of the screen ─────────────────────────────

    private fun free(
        keyboardTop: Int = 0,
        field: ScreenRectPx? = this.field,
        picked: ScreenRectPx? = null,
        top: Int = this.top,
        bottom: Int = floor
    ) = OneBoxRules.freeBottom(top, bottom, keyboardTop, field, picked, density)

    @Test
    fun `the box stays above the text field and the keyboard`() {
        assertEquals(1682 - 16, free())
        assertEquals(1122, free(keyboardTop = 1222, field = ScreenRectPx(20, 1138, 804, 1206)))
        assertEquals(1222 - 16, free(keyboardTop = 1222, field = null))
        assertEquals(floor, free(field = null))
    }

    @Test
    fun `a page of notes or the field the text came from may be covered`() {
        assertEquals(floor, free(field = ScreenRectPx(20, 200, 804, 1700)))
        assertEquals(floor, free(picked = ScreenRectPx(20, 1690, 804, 1760)))
    }

    @Test
    fun `when almost nothing is left the field does not count`() {
        // A phone on its side with an open keyboard.
        assertEquals(320 - 16, free(keyboardTop = 320, field = ScreenRectPx(20, 230, 1580, 304), top = 32, bottom = 656))
    }

    @Test
    fun `the text field goes up and down with the keyboard`() {
        // Seen while the keyboard was closed, used while it is open, and the other way round.
        val up = OneBoxRules.fieldNow(field, keyboardTopThen = 0, keyboardTopNow = 1222, screenFloor = 1782)
        assertEquals(1682 - 560, up.top)
        val down = OneBoxRules.fieldNow(up, keyboardTopThen = 1222, keyboardTopNow = 0, screenFloor = 1782)
        assertEquals(field, down)
        assertEquals(field, OneBoxRules.fieldNow(field, 0, 0, 1782))
    }

    // ───────────────────────────── buttons and tiles ─────────────────────────────

    @Test
    fun `tiles never leave a hole`() {
        assertEquals(listOf(1), OneBoxRules.tileRows(1))
        assertEquals(listOf(3), OneBoxRules.tileRows(3))
        assertEquals(listOf(2, 2), OneBoxRules.tileRows(4))
        assertEquals(listOf(3, 2), OneBoxRules.tileRows(5))
        assertEquals(listOf(3, 4), OneBoxRules.tileRows(7))
        for (most in 1..4) for (count in 1..40) {
            val rows = OneBoxRules.tileRows(count, most)
            assertEquals("$count tiles, at most $most", count, rows.sum())
            assertTrue("$rows", rows.all { it in 1..most })
        }
    }

    @Test
    fun `when not all buttons fit, one is cut in the middle so the user sees there is more`() {
        val words = listOf(56f, 54f, 33f, 30f, 62f, 48f)
        for (room in 150..420 step 5) {
            val padding = OneBoxRules.wordPadding(words, room.toFloat())
            val widths = words.map { OneBoxRules.buttonWidth(it, padding) }
            val all = widths.sum() + OneBoxRules.BUTTON_GAP_DP * (words.size - 1)
            if (all <= room) continue
            var x = 0f
            val isCut = widths.any { w ->
                val seen = (room - x) / w
                x += w + OneBoxRules.BUTTON_GAP_DP
                seen > 0.3f && seen < 0.85f
            }
            assertTrue("room $room with padding $padding", isCut)
        }
    }

    // ───────────────────────────── answers are kept ─────────────────────────────

    private fun answer(text: String) = KeptAnswers.Answer(text, "Reply", null, null, null)

    @Test
    fun `an answer comes back for the same words, button and choice`() {
        val kept = KeptAnswers()
        kept.put(kept.key("watermelon", "reply", null, "SHORT"), answer("Yes"))
        assertEquals("Yes", kept[kept.key("watermelon", "reply", null, "SHORT")]?.text)
        assertNull(kept[kept.key("watermelon", "reply", null, "LONG")])
        assertNull(kept[kept.key("pineapple", "reply", null, "SHORT")])
        assertNull(kept[kept.key("watermelon", "reply", "mum", "SHORT")])
        assertEquals(setOf("SHORT"), kept.choices("watermelon", "reply", null))
        assertTrue(kept.choices("pineapple", "reply", null).isEmpty())
        kept.remove(kept.key("watermelon", "reply", null, "SHORT"))
        assertTrue(kept.choices("watermelon", "reply", null).isEmpty())
    }

    @Test
    fun `a copy for Restore does not change with the open box`() {
        val kept = KeptAnswers()
        kept.put("a", answer("one"))
        val copy = kept.copy()
        kept.clear()
        assertEquals("one", copy["a"]?.text)
    }

    @Test
    fun `old answers make place for new ones`() {
        val kept = KeptAnswers()
        for (i in 1..100) kept.put("key $i", answer("$i"))
        assertNull(kept["key 1"])
        assertEquals("100", kept["key 100"]?.text)
    }

    // ───────────────────────────── Undo in the list ─────────────────────────────

    private fun item(id: String) = SelectedMessageItem(id, "text $id", "text $id")

    @Test
    fun `undo goes back one step per tap`() {
        val history = PickHistory()
        assertTrue(history.isEmpty)
        history.remember(listOf(item("a"), item("b"), item("c")), listOpen = true)
        history.remember(listOf(item("a"), item("c")), listOpen = true)
        assertEquals(listOf("a", "c"), history.back()?.items?.map { it.id })
        assertFalse(history.isEmpty)
        assertEquals(listOf("a", "b", "c"), history.back()?.items?.map { it.id })
        assertTrue(history.isEmpty)
        assertNull(history.back())
    }

    // ───────────────────────────── the scan line ─────────────────────────────

    @Test
    fun `the scan line goes down one time and shows each message when it passes`() {
        val height = 2400f
        val trail = ScanMath.TRAIL_DP * 3
        val length = ScanMath.FIRST_MS
        assertEquals(0f, ScanMath.lineY(0, length, height, trail), 0.01f)
        assertEquals(height + trail, ScanMath.lineY(length, length, height, trail), 0.01f)
        var before = -1f
        for (ms in 0..length step 20) {
            val y = ScanMath.lineY(ms, length, height, trail)
            assertTrue("the line went back at $ms", y >= before)
            before = y
        }
        for (y in listOf(200f, 1200f, 2300f)) {
            val pass = ScanMath.passesAt(y, length, height, trail)
            assertEquals(y, ScanMath.lineY(pass, length, height, trail), 12f)
            assertEquals(0f, ScanMath.outlineAlpha(pass - 20, y, length, height, trail), 0f)
            assertEquals(1f, ScanMath.outlineAlpha(pass + ScanMath.LINE_IN_MS, y, length, height, trail), 0.01f)
        }
        // At the end every line is there.
        assertEquals(1f, ScanMath.outlineAlpha(length + ScanMath.LINE_IN_MS, height, length, height, trail), 0.01f)
    }

    @Test
    fun `a scan after scrolling is quicker`() {
        assertTrue(ScanMath.AGAIN_MS < ScanMath.FIRST_MS)
    }

    // ───────────────────────────── languages ─────────────────────────────

    @Test
    fun `languages have their flag and their voice`() {
        assertEquals("\uD83C\uDDEB\uD83C\uDDF7", LanguageFlags.flag("French"))
        assertEquals("fr", LanguageFlags.locale("French")?.language)
        assertEquals("de", LanguageFlags.locale(" german ")?.language)
        assertNull(LanguageFlags.locale("Something nobody speaks"))
    }
}
