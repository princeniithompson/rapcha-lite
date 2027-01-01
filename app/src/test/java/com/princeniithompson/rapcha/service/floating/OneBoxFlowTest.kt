package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.graphics.Rect
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.data.ToneRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** What the one box and "Many" do, one step after the other, with the real windows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class OneBoxFlowTest {

    private lateinit var context: Context
    private val told = ArrayList<Pair<String, Int>>()
    private val canUndo = ArrayList<Boolean>()
    private var looks = 0
    private var closed = 0
    private var snapshot: TelescopeActionRestoreSnapshot? = null
    private lateinit var many: TelescopeMultiSelectOverlay
    private lateinit var box: TelescopeActionOverlay

    private val message = Rect(40, 600, 700, 700)

    private fun item(id: String) = SelectedMessageItem(id, "text $id", "text $id")
    private val three = listOf(item("a"), item("b"), item("c"))

    private fun idle(ms: Long = 1_000L) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ToneRepository.init(context)
        many = TelescopeMultiSelectOverlay(
            context = context,
            onSelectionChanged = { text, count ->
                told += text to count
                box.setMultiSelectState(active = true, combinedText = text, selectedCount = count)
            },
            onRequestScreenRescan = { looks++ },
            onCanUndoChanged = { canUndo += it }
        )
        box = TelescopeActionOverlay(
            context = context,
            onInsertText = {},
            onEnterMultiSelect = {},
            onUnhandledResultDismissed = { snapshot = it },
            many = many,
            onDismissed = {
                closed++
                many.dismiss()
            }
        )
    }

    @After
    fun tearDown() {
        box.dismiss(notifyCaller = false)
        many.dismiss()
        idle()
    }

    private fun startMany(picked: List<SelectedMessageItem> = emptyList()) {
        many.prepare()
        box.show("Did you buy the watermelon?", message)
        idle()
        many.begin(picked)
        box.enterMany(keyboardLeaves = false)
        if (picked.isNotEmpty()) {
            box.setMultiSelectState(active = true, combinedText = picked.joinToString("\n") { it.text }, selectedCount = picked.size)
        }
        idle()
    }

    @Test
    fun theBoxOpensJustBelowTheMessage() {
        box.show("Did you buy the watermelon?", message)
        idle()
        assertTrue(box.isShowing)
        val density = context.resources.displayMetrics.density
        assertEquals(message.bottom + (OneBoxRules.GAP_DP * density).toInt(), box.boxTopPx)
    }

    @Test
    fun manyStartsWithNothingAndTheBoxStaysOpen() {
        startMany()
        assertTrue(many.isShowing)
        assertTrue("Nothing may be picked", many.picked.isEmpty())
        assertTrue(box.isShowing)
        assertTrue(box.currentUiStateForTest().isMultiSelectActive)
        assertEquals("", box.currentUiStateForTest().sourceText)

        // The blue button looks at the screen again while nothing is picked.
        many.onManyTapped()
        assertEquals(1, looks)
        assertFalse(many.state.value!!.isListExpanded)
    }

    @Test
    fun takingEverythingAwayNeverClosesTheBox_andUndoGoesBackStepByStep() {
        startMany(three)
        many.onManyTapped()
        assertTrue("The blue button opens the list", many.state.value!!.isListExpanded)

        many.onRemove("b")
        assertEquals(listOf("a", "c"), many.picked.map { it.id })
        assertTrue("The list stays open", many.state.value!!.isListExpanded)
        assertEquals(true, canUndo.last())

        many.onClear()
        idle()
        assertTrue(many.picked.isEmpty())
        assertTrue("The box must stay", box.isShowing)
        assertTrue("Picking goes on", many.isShowing)
        assertEquals(0, closed)

        many.undoTakeAway()
        assertEquals(listOf("a", "c"), many.picked.map { it.id })
        assertEquals("There is one more step", true, canUndo.last())
        many.undoTakeAway()
        assertEquals(listOf("a", "b", "c"), many.picked.map { it.id })
        assertTrue("The list is open again", many.state.value!!.isListExpanded)
        assertEquals("Nothing more to bring back", false, canUndo.last())
        assertEquals("text a\ntext b\ntext c" to 3, told.last())
    }

    @Test
    fun closingTheListKeepsThePicks() {
        startMany(three)
        many.onManyTapped()
        assertTrue(many.closeList())
        assertEquals(3, many.picked.size)
        assertTrue(box.isShowing)
        assertFalse("The list is closed already", many.closeList())
    }

    @Test
    fun closingTheBoxOffersRestoreWithTheSamePicks() {
        startMany(three)
        box.dismiss()
        idle()
        assertFalse(box.isShowing)
        assertFalse(many.isShowing)
        val saved = snapshot
        assertNotNull("Picked messages must be offered again", saved)
        assertTrue(saved!!.isMany)
        assertEquals(listOf("a", "b", "c"), saved.picks.map { it.id })

        many.prepare()
        box.restore(saved)
        many.begin(saved.picks)
        idle()
        assertTrue(box.isShowing)
        assertEquals(listOf("a", "b", "c"), many.picked.map { it.id })
        assertEquals(3, box.currentUiStateForTest().selectedMessageCount)
    }

    @Test
    fun closingWithNothingToSaveOffersNothing() {
        startMany()
        box.dismiss()
        assertNull(snapshot)
        assertEquals(1, closed)
    }

    @Test
    fun anotherPickClosesTheOldAnswer() {
        startMany(three)
        box.setStateForTest(
            box.currentUiStateForTest().copy(
                activeModuleId = ToneRepository.MODULE_GRAMMAR,
                resultText = "An answer for three messages"
            )
        )
        box.setMultiSelectState(active = true, combinedText = "text a", selectedCount = 1)
        assertNull("This answer was for other messages", box.currentUiStateForTest().resultText)
        assertNull(box.currentUiStateForTest().activeModuleId)
    }
}
