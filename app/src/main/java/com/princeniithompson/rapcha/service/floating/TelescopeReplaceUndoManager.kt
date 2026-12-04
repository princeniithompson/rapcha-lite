package com.princeniithompson.rapcha.service.floating

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import com.princeniithompson.rapcha.service.RapchaAccessibilityService
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Coordinates Magnifier (Telescope)-only full-field replacement and one-tap Undo
 * (strict 5-second maximum lifetime).
 *
 * Scope:
 * - Invoked ONLY when the user inserts a Telescope result (Tone, Grammar, Translate, Rewrite, etc.).
 * - Normal voice dictation NEVER calls this manager and keeps its exact caret-aware append flow.
 * - On replace: snapshots the field's previous text, replaces it atomically without ever clearing
 *   the field to empty (safe for Google Keep / Samsung Notes), and arms a 5-second Undo pill.
 * - On Undo: restores the original text atomically and copies the replaced/new version to the
 *   clipboard so the user never loses the generated result.
 */
object TelescopeReplaceUndoManager {

    private const val TAG = "TelescopeReplaceUndo"
    /** Strict 5-second maximum lifetime for Undo and Restore pills. */
    const val MAX_UNDO_AGE_MS = TelescopeUndoPillOverlay.AUTO_DISMISS_MS

    enum class UndoKind {
        FIELD_REPLACE,
        RESTORE_CARD
    }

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
        object InsertedIntoEmptyField : TelescopeInsertOutcome
        object CopiedToClipboardFallback : TelescopeInsertOutcome
        data class ReplaceFailedCopiedToClipboard(val reason: String) : TelescopeInsertOutcome
        object Failed : TelescopeInsertOutcome
    }

    sealed interface TelescopeUndoOutcome {
        data class RestoredAndCopiedNew(val snapshot: UndoSnapshot) : TelescopeUndoOutcome
        data class BlockedWrongApp(val snapshot: UndoSnapshot) : TelescopeUndoOutcome
        data class FieldUnavailableCopiedNew(val snapshot: UndoSnapshot) : TelescopeUndoOutcome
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
     * If the field is empty or no field is focused, falls back to the standard insert / clipboard flow.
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
                    is RapchaTextInserter.InsertionResult.SuccessDirect ->
                        TelescopeInsertOutcome.InsertedIntoEmptyField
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
     * Undoes the most recent magnifier replacement within the strict 5-second window:
     * 1. Copies the replaced/new version (e.g., Romantic rewrite) to the clipboard.
     * 2. Restores the original text back into the same app's text field atomically.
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

        // Always place the injected/rewritten version onto the clipboard so it is never lost.
        writeClipboard(context, current.injectedText)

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
            RapchaAccessibilityService.TelescopeRestoreResult.Restored ->
                TelescopeUndoOutcome.RestoredAndCopiedNew(current)

            is RapchaAccessibilityService.TelescopeRestoreResult.WrongApp ->
                TelescopeUndoOutcome.BlockedWrongApp(current)

            RapchaAccessibilityService.TelescopeRestoreResult.NoTargetField,
            is RapchaAccessibilityService.TelescopeRestoreResult.Failed ->
                TelescopeUndoOutcome.FieldUnavailableCopiedNew(current)
        }
    }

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
