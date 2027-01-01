package com.princeniithompson.rapcha.service.floating

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import com.princeniithompson.rapcha.service.RapchaAccessibilityService
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Puts an answer of the one box into the text field, and swaps it back with Undo and Redo.
 *
 * Scope:
 * - Invoked ONLY when the user taps Insert in the one box (Tone, Grammar, Translate, Reply, etc.).
 * - Normal voice dictation NEVER calls this manager and keeps its exact caret-aware append flow.
 * - On insert: remembers what was in the field, replaces it atomically (safe for Google Keep / Samsung
 *   Notes), and offers Undo for 5 seconds. Also when the field was empty.
 * - On Undo: the old text comes back and Redo is offered. Redo brings the answer back and offers Undo
 *   again. Nothing is lost, and the clipboard stays as it is.
 * - Only when a swap is not possible any more, the text the user wants back is copied.
 */
object TelescopeReplaceUndoManager {

    private const val TAG = "TelescopeReplaceUndo"
    /**
     * The pill stays 5 seconds. It comes a moment after the text changed, and a tap in its last moment
     * still counts, so the text is kept a little longer than that.
     */
    const val MAX_UNDO_AGE_MS = TelescopeUndoPillOverlay.AUTO_DISMISS_MS + 1_000L

    enum class UndoKind {
        /** Undo: the old text comes back. */
        FIELD_REPLACE,

        /** Redo: the answer comes back. */
        REDO,

        /** Restore: the closed box comes back. */
        RESTORE_CARD,

        /** Undo in the list of picked messages. */
        PICKS
    }

    /**
     * @param originalText what comes back when the pill is tapped
     * @param injectedText what is in the field right now
     */
    data class UndoSnapshot(
        val id: String,
        val originalText: String,
        val injectedText: String,
        val targetPackage: String,
        val createdAtMs: Long,
        val kind: UndoKind = UndoKind.FIELD_REPLACE
    )

    sealed interface TelescopeInsertOutcome {
        data class ReplacedWithUndo(val snapshot: UndoSnapshot) : TelescopeInsertOutcome
        data class InsertedIntoEmptyField(val snapshot: UndoSnapshot) : TelescopeInsertOutcome
        object CopiedToClipboardFallback : TelescopeInsertOutcome
        data class ReplaceFailedCopiedToClipboard(val reason: String) : TelescopeInsertOutcome
        object Failed : TelescopeInsertOutcome
    }

    sealed interface TelescopeUndoOutcome {
        /** Done. [next] is for the other pill: Redo after Undo, Undo after Redo. */
        data class Swapped(val done: UndoSnapshot, val next: UndoSnapshot) : TelescopeUndoOutcome

        /** The user is in another app now. [copied] = the text he wanted is on the clipboard. */
        data class BlockedWrongApp(val snapshot: UndoSnapshot, val copied: Boolean) : TelescopeUndoOutcome
        data class FieldUnavailable(val snapshot: UndoSnapshot, val copied: Boolean) : TelescopeUndoOutcome
        object NothingToUndo : TelescopeUndoOutcome
    }

    private val activeSnapshot = AtomicReference<UndoSnapshot?>(null)

    @Volatile internal var clock: () -> Long = { System.currentTimeMillis() }

    /** Optional test seams for JVM/Robolectric verification without live accessibility bindings. */
    @Volatile
    internal var replaceExecutor: (suspend (String) -> RapchaAccessibilityService.TelescopeReplaceResult)? = null

    @Volatile
    internal var restoreExecutor: (suspend (String, String) -> RapchaAccessibilityService.TelescopeRestoreResult)? = null

    @Volatile
    internal var normalInsertExecutor: (suspend (Context, String) -> RapchaTextInserter.InsertionResult)? = null

    @Volatile
    internal var clipboardWriter: ((Context, String) -> Boolean)? = null

    @Volatile
    internal var undoNotifier: ((Context, UndoSnapshot) -> Unit)? = null

    @Volatile
    internal var undoCanceller: ((Context) -> Unit)? = null

    fun peekActiveSnapshot(): UndoSnapshot? = activeSnapshot.get()

    fun expireSnapshotIfMatching(snapshotId: String) {
        val current = activeSnapshot.get() ?: return
        if (current.id == snapshotId) {
            activeSnapshot.compareAndSet(current, null)
        }
    }

    fun clearSnapshot(context: Context? = null) {
        activeSnapshot.set(null)
        if (context != null) {
            cancelUndoNotification(context)
        }
    }

    internal fun resetForTesting() {
        activeSnapshot.set(null)
        clock = { System.currentTimeMillis() }
        replaceExecutor = null
        restoreExecutor = null
        normalInsertExecutor = null
        clipboardWriter = null
        undoNotifier = null
        undoCanceller = null
    }

    /**
     * Replaces existing text in the focused editable field with [generatedText] and arms Undo.
     * If the field is empty it is inserted the normal way, and Undo makes the field empty again.
     * If no field is focused, falls back to the standard insert / clipboard flow.
     */
    suspend fun insertOrReplaceForTelescope(
        context: Context,
        generatedText: String
    ): TelescopeInsertOutcome {
        val cleaned = generatedText.trim()
        if (cleaned.isEmpty()) return TelescopeInsertOutcome.Failed

        val replaceResult = try {
            val custom = replaceExecutor
            if (custom != null) {
                custom(cleaned)
            } else {
                RapchaAccessibilityService.instance?.replaceFocusedFieldForTelescope(cleaned)
                    ?: RapchaAccessibilityService.TelescopeReplaceResult.NoTargetField
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Telescope replace threw: ${t.message}", t)
            RapchaAccessibilityService.TelescopeReplaceResult.Failed(t.message ?: "Replace threw")
        }

        return when (replaceResult) {
            is RapchaAccessibilityService.TelescopeReplaceResult.Replaced -> {
                val snapshot = UndoSnapshot(
                    id = UUID.randomUUID().toString(),
                    originalText = replaceResult.originalText,
                    injectedText = replaceResult.injectedText,
                    targetPackage = replaceResult.targetPackage,
                    createdAtMs = clock(),
                    kind = UndoKind.FIELD_REPLACE
                )
                activeSnapshot.set(snapshot)
                postUndoNotification(context, snapshot)
                TelescopeInsertOutcome.ReplacedWithUndo(snapshot)
            }

            RapchaAccessibilityService.TelescopeReplaceResult.FieldWasEmpty,
            RapchaAccessibilityService.TelescopeReplaceResult.NoTargetField -> {
                clearSnapshot(context)
                val standardResult = runNormalInsert(context, cleaned)
                when (standardResult) {
                    is RapchaTextInserter.InsertionResult.SuccessDirect -> {
                        val snapshot = UndoSnapshot(
                            id = UUID.randomUUID().toString(),
                            originalText = "",
                            injectedText = cleaned,
                            targetPackage = RapchaAccessibilityService.instance?.getActivePackageName().orEmpty(),
                            createdAtMs = clock(),
                            kind = UndoKind.FIELD_REPLACE
                        )
                        activeSnapshot.set(snapshot)
                        TelescopeInsertOutcome.InsertedIntoEmptyField(snapshot)
                    }
                    is RapchaTextInserter.InsertionResult.SuccessClipboardFallback ->
                        TelescopeInsertOutcome.CopiedToClipboardFallback
                    is RapchaTextInserter.InsertionResult.Failed ->
                        TelescopeInsertOutcome.Failed
                }
            }

            is RapchaAccessibilityService.TelescopeReplaceResult.Failed -> {
                // Focused field had text but refused atomic replacement: never append onto old text
                // and never leave the user empty-handed — copy the rewritten text to clipboard.
                val copied = writeClipboard(context, cleaned)
                if (copied) {
                    TelescopeInsertOutcome.ReplaceFailedCopiedToClipboard(replaceResult.reason)
                } else {
                    TelescopeInsertOutcome.Failed
                }
            }
        }
    }

    /**
     * Undo or Redo within 5 seconds: swaps the text in the same field of the same app. What was in the
     * field is kept for the other pill, also when the user changed it in the meantime.
     */
    suspend fun undoReplacement(
        context: Context,
        snapshotId: String? = null
    ): TelescopeUndoOutcome {
        val current = activeSnapshot.get() ?: run {
            cancelUndoNotification(context)
            return TelescopeUndoOutcome.NothingToUndo
        }

        if (snapshotId != null && current.id != snapshotId) {
            return TelescopeUndoOutcome.NothingToUndo
        }

        val ageMs = (clock() - current.createdAtMs).coerceAtLeast(0L)
        if (ageMs > MAX_UNDO_AGE_MS) {
            activeSnapshot.compareAndSet(current, null)
            cancelUndoNotification(context)
            return TelescopeUndoOutcome.NothingToUndo
        }

        if (!activeSnapshot.compareAndSet(current, null)) {
            return TelescopeUndoOutcome.NothingToUndo
        }
        cancelUndoNotification(context)

        val restoreResult = try {
            val custom = restoreExecutor
            if (custom != null) {
                custom(current.originalText, current.targetPackage)
            } else {
                RapchaAccessibilityService.instance?.restoreOriginalTextForTelescope(
                    originalText = current.originalText,
                    expectedPackage = current.targetPackage
                ) ?: RapchaAccessibilityService.TelescopeRestoreResult.NoTargetField
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Telescope undo restore threw: ${t.message}", t)
            RapchaAccessibilityService.TelescopeRestoreResult.Failed(t.message ?: "Restore threw")
        }

        return when (restoreResult) {
            is RapchaAccessibilityService.TelescopeRestoreResult.Restored -> {
                val next = UndoSnapshot(
                    id = UUID.randomUUID().toString(),
                    originalText = restoreResult.replacedText ?: current.injectedText,
                    injectedText = current.originalText,
                    targetPackage = current.targetPackage,
                    createdAtMs = clock(),
                    kind = if (current.kind == UndoKind.REDO) UndoKind.FIELD_REPLACE else UndoKind.REDO
                )
                activeSnapshot.set(next)
                TelescopeUndoOutcome.Swapped(done = current, next = next)
            }

            is RapchaAccessibilityService.TelescopeRestoreResult.WrongApp ->
                TelescopeUndoOutcome.BlockedWrongApp(current, copied = copyWanted(context, current))

            RapchaAccessibilityService.TelescopeRestoreResult.NoTargetField,
            is RapchaAccessibilityService.TelescopeRestoreResult.Failed ->
                TelescopeUndoOutcome.FieldUnavailable(current, copied = copyWanted(context, current))
        }
    }

    private fun copyWanted(context: Context, snapshot: UndoSnapshot): Boolean =
        snapshot.originalText.isNotBlank() && writeClipboard(context, snapshot.originalText)

    private suspend fun runNormalInsert(
        context: Context,
        text: String
    ): RapchaTextInserter.InsertionResult {
        val custom = normalInsertExecutor
        if (custom != null) return custom(context, text)
        return FloatingTextInjector.injectReporting(context, text)
    }

    private fun writeClipboard(context: Context, text: String): Boolean {
        val custom = clipboardWriter
        if (custom != null) return custom(context, text)
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false
            clipboard.setPrimaryClip(ClipData.newPlainText("Rapcha Replaced Text", text))
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed writing replaced text to clipboard", t)
            false
        }
    }

    private fun postUndoNotification(context: Context, snapshot: UndoSnapshot) {
        undoNotifier?.invoke(context, snapshot)
    }

    private fun cancelUndoNotification(context: Context) {
        val custom = undoCanceller
        if (custom != null) {
            custom(context)
            return
        }
        FloatingNotificationManager.cancelTelescopeUndoNotification(context)
    }
}
