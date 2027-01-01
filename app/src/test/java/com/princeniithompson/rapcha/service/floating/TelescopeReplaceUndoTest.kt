package com.princeniithompson.rapcha.service.floating

import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.service.RapchaAccessibilityService
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TelescopeReplaceUndoTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TelescopeReplaceUndoManager.resetForTesting()
    }

    @After
    fun tearDown() {
        TelescopeReplaceUndoManager.resetForTesting()
    }

    @Test
    fun replaceTextSafely_replacesAtomicallyWithoutEverWritingEmptyString_forKeepAndSamsungNotes() {
        val writtenTexts = mutableListOf<String>()
        var lastSelectionStart = -1
        var lastSelectionEnd = -1

        val node = object : AccessibilityNodeInfo() {
            override fun isFocused(): Boolean = true
            override fun isEditable(): Boolean = true
            override fun getPackageName(): CharSequence = "com.google.android.keep"
            override fun getText(): CharSequence = writtenTexts.lastOrNull() ?: "I will see you tonight"
            override fun performAction(action: Int, arguments: Bundle?): Boolean {
                when (action) {
                    ACTION_SET_TEXT -> {
                        val value = arguments?.getCharSequence(ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE)?.toString() ?: ""
                        writtenTexts.add(value)
                        return true
                    }
                    ACTION_SET_SELECTION -> {
                        lastSelectionStart = arguments?.getInt(ACTION_ARGUMENT_SELECTION_START_INT, -1) ?: -1
                        lastSelectionEnd = arguments?.getInt(ACTION_ARGUMENT_SELECTION_END_INT, -1) ?: -1
                        return true
                    }
                }
                return true
            }
        }

        val romanticText = "I cannot wait to see you tonight, my love."
        val ok = FloatingTextInjector.replaceTextSafely(node, romanticText)

        assertTrue(ok)
        assertEquals(2, writtenTexts.size)
        // Must NEVER pass an empty string (prevents Keep / Samsung Notes "Empty note discarded")
        assertTrue("Never write empty string during replace", writtenTexts.all { it.isNotEmpty() })
        assertEquals(romanticText.dropLast(1), writtenTexts[0])
        assertEquals(romanticText, writtenTexts[1])
        // Old text is completely gone — replaced, NOT appended!
        assertFalse(writtenTexts.last().contains("I will see you tonight"))
        assertEquals(romanticText.length, lastSelectionStart)
        assertEquals(romanticText.length, lastSelectionEnd)

        // Blank text must always be refused without touching the field
        assertFalse(FloatingTextInjector.replaceTextSafely(node, "   "))
        assertEquals(2, writtenTexts.size)
    }

    @Test
    fun voiceDictation_injectTextSafely_stillAppendsAtCaretAndNeverReplacesExistingText() {
        val writtenTexts = mutableListOf<String>()
        val node = object : AccessibilityNodeInfo() {
            override fun isFocused(): Boolean = true
            override fun isEditable(): Boolean = true
            override fun getText(): CharSequence = "Existing draft"
            override fun getTextSelectionStart(): Int = 14
            override fun getTextSelectionEnd(): Int = 14
            override fun performAction(action: Int, arguments: Bundle?): Boolean {
                if (action == ACTION_SET_TEXT) {
                    writtenTexts.add(arguments?.getCharSequence(ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE)?.toString() ?: "")
                }
                return true
            }
        }

        val ok = FloatingTextInjector.injectTextSafely(node, "more words")
        assertTrue(ok)
        assertEquals("Existing draft more words", writtenTexts.last())
    }

    @Test
    fun undoBringsTheOldTextBack_redoBringsTheAnswerBack_andTheClipboardStaysAsItIs() = runBlocking {
        var notifiedSnapshot: TelescopeReplaceUndoManager.UndoSnapshot? = null
        var cancelledCount = 0
        var copiedClipboardText: String? = null
        var restoredOriginal: String? = null
        var restoredExpectedPkg: String? = null
        var field = "Meet me at 7"

        TelescopeReplaceUndoManager.replaceExecutor = { newText ->
            field = newText
            RapchaAccessibilityService.TelescopeReplaceResult.Replaced(
                originalText = "Meet me at 7",
                injectedText = newText,
                targetPackage = "com.whatsapp"
            )
        }
        TelescopeReplaceUndoManager.restoreExecutor = { original, pkg ->
            restoredOriginal = original
            restoredExpectedPkg = pkg
            val inTheField = field
            field = original
            RapchaAccessibilityService.TelescopeRestoreResult.Restored(inTheField)
        }
        TelescopeReplaceUndoManager.clipboardWriter = { _, text ->
            copiedClipboardText = text
            true
        }
        TelescopeReplaceUndoManager.undoNotifier = { _, snap -> notifiedSnapshot = snap }
        TelescopeReplaceUndoManager.undoCanceller = { cancelledCount++ }

        val romantic = "I would love to see you at 7 tonight."
        val insertOutcome = TelescopeReplaceUndoManager.insertOrReplaceForTelescope(context, romantic)

        assertTrue(insertOutcome is TelescopeReplaceUndoManager.TelescopeInsertOutcome.ReplacedWithUndo)
        assertNotNull(notifiedSnapshot)
        assertEquals("Meet me at 7", notifiedSnapshot?.originalText)
        assertEquals(romantic, notifiedSnapshot?.injectedText)
        assertEquals("com.whatsapp", notifiedSnapshot?.targetPackage)

        // Undo: the old text is back, and Redo is offered.
        val undone = TelescopeReplaceUndoManager.undoReplacement(context, notifiedSnapshot!!.id)
        assertTrue(undone is TelescopeReplaceUndoManager.TelescopeUndoOutcome.Swapped)
        assertEquals("Meet me at 7", restoredOriginal)
        assertEquals("Meet me at 7", field)
        assertEquals("com.whatsapp", restoredExpectedPkg)
        assertEquals(1, cancelledCount)
        val redo = (undone as TelescopeReplaceUndoManager.TelescopeUndoOutcome.Swapped).next
        assertEquals(TelescopeReplaceUndoManager.UndoKind.REDO, redo.kind)

        // A second tap on the old pill does nothing.
        assertEquals(
            TelescopeReplaceUndoManager.TelescopeUndoOutcome.NothingToUndo,
            TelescopeReplaceUndoManager.undoReplacement(context, notifiedSnapshot!!.id)
        )

        // Redo: the answer is back, and Undo is offered again.
        val redone = TelescopeReplaceUndoManager.undoReplacement(context, redo.id)
        assertTrue(redone is TelescopeReplaceUndoManager.TelescopeUndoOutcome.Swapped)
        assertEquals(romantic, field)
        assertEquals(
            TelescopeReplaceUndoManager.UndoKind.FIELD_REPLACE,
            (redone as TelescopeReplaceUndoManager.TelescopeUndoOutcome.Swapped).next.kind
        )
        assertNull("The clipboard must stay as it is", copiedClipboardText)
    }

    @Test
    fun undoInAnotherAppChangesNothing_andCopiesTheOldText() = runBlocking {
        var copiedClipboardText: String? = null
        TelescopeReplaceUndoManager.replaceExecutor = { newText ->
            RapchaAccessibilityService.TelescopeReplaceResult.Replaced(
                originalText = "Old note in Keep",
                injectedText = newText,
                targetPackage = "com.google.android.keep"
            )
        }
        TelescopeReplaceUndoManager.restoreExecutor = { _, expectedPkg ->
            RapchaAccessibilityService.TelescopeRestoreResult.WrongApp(
                expectedPackage = expectedPkg,
                actualPackage = "com.whatsapp"
            )
        }
        TelescopeReplaceUndoManager.clipboardWriter = { _, text ->
            copiedClipboardText = text
            true
        }
        TelescopeReplaceUndoManager.undoNotifier = { _, _ -> }
        TelescopeReplaceUndoManager.undoCanceller = { }

        val rewritten = "Polished note in Keep."
        val inserted = TelescopeReplaceUndoManager.insertOrReplaceForTelescope(context, rewritten)
        val snap = (inserted as TelescopeReplaceUndoManager.TelescopeInsertOutcome.ReplacedWithUndo).snapshot

        val undoOutcome = TelescopeReplaceUndoManager.undoReplacement(context, snap.id)
        assertTrue(undoOutcome is TelescopeReplaceUndoManager.TelescopeUndoOutcome.BlockedWrongApp)
        assertEquals("The text the user wanted back", "Old note in Keep", copiedClipboardText)
    }

    @Test
    fun answerInAnEmptyField_goesInTheNormalWay_andUndoEmptiesTheFieldAgain() = runBlocking {
        var normalInsertCalledWith: String? = null
        var undoNotified = false

        TelescopeReplaceUndoManager.replaceExecutor = {
            RapchaAccessibilityService.TelescopeReplaceResult.FieldWasEmpty
        }
        TelescopeReplaceUndoManager.normalInsertExecutor = { _, text ->
            normalInsertCalledWith = text
            RapchaTextInserter.InsertionResult.SuccessDirect
        }
        TelescopeReplaceUndoManager.undoNotifier = { _, _ -> undoNotified = true }
        TelescopeReplaceUndoManager.undoCanceller = { }

        val outcome = TelescopeReplaceUndoManager.insertOrReplaceForTelescope(context, "Sounds great!")
        assertTrue(outcome is TelescopeReplaceUndoManager.TelescopeInsertOutcome.InsertedIntoEmptyField)
        assertEquals("Sounds great!", normalInsertCalledWith)
        assertFalse(undoNotified)

        var broughtBack: String? = null
        TelescopeReplaceUndoManager.restoreExecutor = { original, _ ->
            broughtBack = original
            RapchaAccessibilityService.TelescopeRestoreResult.Restored("Sounds great!")
        }
        val snapshot = (outcome as TelescopeReplaceUndoManager.TelescopeInsertOutcome.InsertedIntoEmptyField).snapshot
        val undone = TelescopeReplaceUndoManager.undoReplacement(context, snapshot.id)
        assertTrue(undone is TelescopeReplaceUndoManager.TelescopeUndoOutcome.Swapped)
        assertEquals("", broughtBack)
    }

    @Test
    fun postTelescopeUndoNotification_buildsSilentNotificationWithUndoAction() {
        val snap = TelescopeReplaceUndoManager.UndoSnapshot(
            id = "snap-123",
            originalText = "Original draft",
            injectedText = "Romantic draft",
            targetPackage = "com.google.android.keep",
            createdAtMs = 1_000L
        )
        // Robolectric SDK 33: grant POST_NOTIFICATIONS via shadowApplication
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)

        FloatingNotificationManager.postTelescopeUndoNotification(app, snap)

        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posted = shadowOf(nm).getNotification(FloatingNotificationManager.TELESCOPE_UNDO_NOTIFICATION_ID)
        assertNotNull("Undo notification must be posted", posted)
        assertEquals(1, posted.actions.size)
        assertEquals("Undo", posted.actions[0].title.toString())

        FloatingNotificationManager.cancelTelescopeUndoNotification(app)
        assertNull(shadowOf(nm).getNotification(FloatingNotificationManager.TELESCOPE_UNDO_NOTIFICATION_ID))
    }

    @Test
    fun floatingUndoPill_lastsMaximum5SecondsAndAutoDismissesCleanly() {
        assertEquals(5_000L, TelescopeUndoPillOverlay.AUTO_DISMISS_MS)
        // A tap in the last moment of the pill still counts.
        assertEquals(6_000L, TelescopeReplaceUndoManager.MAX_UNDO_AGE_MS)

        var dismissedId: String? = null
        val pill = TelescopeUndoPillOverlay(
            context = context,
            onUndoClicked = {},
            onDismissedWithoutUndo = { id -> dismissedId = id }
        )
        val snap = TelescopeReplaceUndoManager.UndoSnapshot(
            id = "pill-5s-test",
            originalText = "Kofi is a boy and he likes playing PUBG",
            injectedText = "Kofi enjoys playing PUBG in his free time.",
            targetPackage = "com.google.android.keep",
            createdAtMs = 1_000L
        )

        val startUptime = android.os.SystemClock.uptimeMillis()
        pill.show(snap)
        assertTrue("Floating Undo pill must be visible immediately after replace", pill.isShowing)
        assertEquals(null, dismissedId)

        // Verify the auto-dismiss timer is scheduled for strictly 5,000ms (never longer)
        val scheduledDelayMs = shadowOf(android.os.Looper.getMainLooper()).lastScheduledTaskTime.toMillis() - startUptime
        assertTrue(
            "Auto-dismiss delay must be <= 5,000ms (got ${scheduledDelayMs}ms)",
            scheduledDelayMs in 4_900L..5_050L
        )

        // By 5.0 seconds it auto-dismisses cleanly (never lasts longer than 5s)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(5_050L, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertFalse("Pill MUST dismiss at 5 seconds max", pill.isShowing)
        assertEquals("pill-5s-test", dismissedId)
    }

    @Test
    fun undoSnapshot_expiresSoonAfterThePillIsGone() = runBlocking {
        var nowMs = 10_000L
        TelescopeReplaceUndoManager.clock = { nowMs }
        TelescopeReplaceUndoManager.replaceExecutor = { newText ->
            RapchaAccessibilityService.TelescopeReplaceResult.Replaced(
                originalText = "Old draft",
                injectedText = newText,
                targetPackage = "com.google.android.keep"
            )
        }
        TelescopeReplaceUndoManager.restoreExecutor = { _, _ ->
            RapchaAccessibilityService.TelescopeRestoreResult.Restored("Polished draft")
        }
        TelescopeReplaceUndoManager.clipboardWriter = { _, _ -> true }
        TelescopeReplaceUndoManager.undoNotifier = { _, _ -> }
        TelescopeReplaceUndoManager.undoCanceller = { }

        val inserted = TelescopeReplaceUndoManager.insertOrReplaceForTelescope(context, "Polished draft")
        val snap = (inserted as TelescopeReplaceUndoManager.TelescopeInsertOutcome.ReplacedWithUndo).snapshot

        // Long after the pill is gone nothing may touch the field.
        nowMs += TelescopeReplaceUndoManager.MAX_UNDO_AGE_MS + 1L
        val outcome = TelescopeReplaceUndoManager.undoReplacement(context, snap.id)
        assertEquals(TelescopeReplaceUndoManager.TelescopeUndoOutcome.NothingToUndo, outcome)
        assertNull(TelescopeReplaceUndoManager.peekActiveSnapshot())
    }

    @Test
    fun telescopeReplaceAndRestore_preferP1InputConnection_MethodABC_overP3SetText() = runBlocking {
        val p1Commits = mutableListOf<String>()
        var liveFieldText = "Kofi is a boy and he likes playing PUBG"

        val fakeService = object : RapchaAccessibilityService() {
            override suspend fun readLiveTextFromAccessibilityInputConnection(): String = liveFieldText
            override suspend fun replaceWithAccessibilityInputConnection(
                newText: String,
                knownFullLength: Int
            ): Boolean {
                p1Commits.add(newText)
                liveFieldText = newText
                return true
            }
        }

        val professional = "Kofi is a young man who enjoys playing PUBG."
        val replaced = fakeService.replaceFocusedFieldForTelescope(professional)
        assertTrue(replaced is RapchaAccessibilityService.TelescopeReplaceResult.Replaced)
        val rep = replaced as RapchaAccessibilityService.TelescopeReplaceResult.Replaced
        assertEquals("Kofi is a boy and he likes playing PUBG", rep.originalText)
        assertEquals(professional, rep.injectedText)
        assertEquals(listOf(professional), p1Commits)

        val restored = fakeService.restoreOriginalTextForTelescope(rep.originalText, rep.targetPackage)
        assertEquals(RapchaAccessibilityService.TelescopeRestoreResult.Restored(professional), restored)
        assertEquals("Kofi is a boy and he likes playing PUBG", liveFieldText)
        assertEquals(2, p1Commits.size)
    }

    @Test
    fun accidentalDismissWithGeneratedResult_neverTouchesClipboard_andRestoresCardIntact() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Important", "Bank Ref #88412"))

        var capturedRestore: TelescopeActionRestoreSnapshot? = null
        val overlay = TelescopeActionOverlay(
            context = context,
            onInsertText = {},
            onUnhandledResultDismissed = { snapshot -> capturedRestore = snapshot },
            onDismissed = {}
        )

        overlay.show("Where are you?", android.graphics.Rect(40, 300, 600, 420))
        overlay.setStateForTest(
            TelescopeActionUiState(
                sourceText = "Where are you?",
                cardTitle = "Reply · Short",
                isLoading = false,
                resultText = "Hey! I'm on my way right now."
            ),
            handled = false
        )

        // Simulate accidental tap outside the card without tapping Copy or Insert
        overlay.dismiss(notifyCaller = true)

        assertFalse("Overlay must be dismissed", overlay.isShowing)
        assertNotNull("Accidental dismiss must capture an in-memory Restore snapshot", capturedRestore)
        assertEquals(
            "Clipboard MUST remain 100% untouched on accidental dismiss",
            "Bank Ref #88412",
            cm.primaryClip?.getItemAt(0)?.text?.toString()
        )
        assertEquals("Hey! I'm on my way right now.", capturedRestore?.uiState?.resultText)
        assertEquals("Reply · Short", capturedRestore?.uiState?.cardTitle)

        // Tapping Restore reopens the exact card intact
        overlay.restore(capturedRestore!!)
        assertTrue("Restore must reopen the Telescope overlay", overlay.isShowing)
        val restoredState = overlay.currentUiStateForTest()
        assertEquals("Where are you?", restoredState.sourceText)
        assertEquals("Reply · Short", restoredState.cardTitle)
        assertEquals("Hey! I'm on my way right now.", restoredState.resultText)
        assertFalse(restoredState.isLoading)

        overlay.dismiss(notifyCaller = false)
    }

    @Test
    fun dismissAfterCopyOrInsert_doesNotOfferRestoreSnapshot() {
        var restoreOffered = false
        val overlay = TelescopeActionOverlay(
            context = context,
            onInsertText = {},
            onUnhandledResultDismissed = { restoreOffered = true },
            onDismissed = {}
        )

        overlay.show("Test draft", android.graphics.Rect(40, 300, 600, 420))
        overlay.setStateForTest(
            TelescopeActionUiState(
                sourceText = "Test draft",
                cardTitle = "Tone · Friendly",
                resultText = "Friendly version!"
            ),
            handled = true
        )

        overlay.dismiss(notifyCaller = true)
        assertFalse("Restore pill must NOT appear after user already Copied or Inserted", restoreOffered)
    }

    @Test
    fun floatingRestorePill_showsRestoreAndAutoDismissesAt5Seconds() {
        var dismissedId: String? = null
        val pill = TelescopeUndoPillOverlay(
            context = context,
            onUndoClicked = {},
            onDismissedWithoutUndo = { id -> dismissedId = id }
        )
        val snap = TelescopeReplaceUndoManager.UndoSnapshot(
            id = "restore-pill-5s",
            originalText = "",
            injectedText = "Accidental dismiss reply",
            targetPackage = "",
            createdAtMs = 1_000L,
            kind = TelescopeReplaceUndoManager.UndoKind.RESTORE_CARD
        )

        val startUptime = android.os.SystemClock.uptimeMillis()
        pill.show(snap)
        assertTrue(pill.isShowing)

        val scheduledDelayMs = shadowOf(android.os.Looper.getMainLooper()).lastScheduledTaskTime.toMillis() - startUptime
        assertTrue("Restore pill must be <= 5,000ms (got ${scheduledDelayMs}ms)", scheduledDelayMs in 4_900L..5_050L)

        shadowOf(android.os.Looper.getMainLooper()).idleFor(5_050L, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertFalse(pill.isShowing)
        assertEquals("restore-pill-5s", dismissedId)
    }
}


