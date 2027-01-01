package com.cikuya.notepad.core

/**
 * Reliable, coalescing Undo/Redo stack storing compact diff patches (start, before, after)
 * instead of full document snapshots so it stays fast and memory-friendly even on large files.
 */
class UndoRedoManager(
    private val maxHistory: Int = 200,
    private val coalesceWindowMs: Long = 800L
) {
    data class EditAction(
        val start: Int,
        val before: String,
        val after: String,
        val timestampMs: Long
    )

    data class ApplyResult(
        val text: String,
        val cursorPosition: Int
    )

    private val undoStack = ArrayDeque<EditAction>()
    private val redoStack = ArrayDeque<EditAction>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun recordChange(
        oldText: String,
        newText: String,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        if (oldText == newText) return

        // Compute minimal changed region using common prefix and suffix
        var prefix = 0
        val minLen = minOf(oldText.length, newText.length)
        while (prefix < minLen && oldText[prefix] == newText[prefix]) {
            prefix++
        }

        var oldSuffix = oldText.length
        var newSuffix = newText.length
        while (oldSuffix > prefix && newSuffix > prefix &&
            oldText[oldSuffix - 1] == newText[newSuffix - 1]
        ) {
            oldSuffix--
            newSuffix--
        }

        val before = oldText.substring(prefix, oldSuffix)
        val after = newText.substring(prefix, newSuffix)
        val action = EditAction(prefix, before, after, timestampMs)

        redoStack.clear()

        val last = undoStack.lastOrNull()
        val merged = if (last != null && canCoalesce(last, action)) {
            mergeActions(last, action)
        } else {
            null
        }

        if (merged != null) {
            undoStack.removeLast()
            undoStack.addLast(merged)
        } else {
            undoStack.addLast(action)
            if (undoStack.size > maxHistory) {
                undoStack.removeFirst()
            }
        }
    }

    fun undo(currentText: String): ApplyResult? {
        val action = undoStack.removeLastOrNull() ?: return null
        val start = action.start.coerceIn(0, currentText.length)
        val end = (start + action.after.length).coerceIn(start, currentText.length)
        val updated = buildString(currentText.length - (end - start) + action.before.length) {
            append(currentText, 0, start)
            append(action.before)
            append(currentText, end, currentText.length)
        }
        redoStack.addLast(action)
        val cursor = (start + action.before.length).coerceIn(0, updated.length)
        return ApplyResult(updated, cursor)
    }

    fun redo(currentText: String): ApplyResult? {
        val action = redoStack.removeLastOrNull() ?: return null
        val start = action.start.coerceIn(0, currentText.length)
        val end = (start + action.before.length).coerceIn(start, currentText.length)
        val updated = buildString(currentText.length - (end - start) + action.after.length) {
            append(currentText, 0, start)
            append(action.after)
            append(currentText, end, currentText.length)
        }
        undoStack.addLast(action)
        val cursor = (start + action.after.length).coerceIn(0, updated.length)
        return ApplyResult(updated, cursor)
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    private fun canCoalesce(prev: EditAction, next: EditAction): Boolean {
        if (next.timestampMs - prev.timestampMs > coalesceWindowMs) return false

        // Coalesce contiguous single-character insertions (no newline boundary crossing)
        val prevIsInsert = prev.before.isEmpty() && prev.after.isNotEmpty()
        val nextIsInsert = next.before.isEmpty() && next.after.length == 1
        if (prevIsInsert && nextIsInsert) {
            val ch = next.after[0]
            if (ch == '\n' || prev.after.endsWith('\n')) return false
            if (next.start == prev.start + prev.after.length) {
                // Break coalescing on word boundary after non-space -> space
                val prevEndedSpace = prev.after.last().isWhitespace()
                return !(prevEndedSpace && !ch.isWhitespace())
            }
        }

        // Coalesce contiguous single-character backspaces
        val prevIsDelete = prev.after.isEmpty() && prev.before.isNotEmpty()
        val nextIsDelete = next.after.isEmpty() && next.before.length == 1
        if (prevIsDelete && nextIsDelete) {
            if (next.before == "\n" || prev.before.startsWith('\n')) return false
            if (next.start + 1 == prev.start) {
                return true
            }
        }

        return false
    }

    private fun mergeActions(prev: EditAction, next: EditAction): EditAction {
        return if (prev.before.isEmpty() && next.before.isEmpty()) {
            // Merge contiguous insert
            EditAction(prev.start, "", prev.after + next.after, next.timestampMs)
        } else {
            // Merge contiguous backspace delete
            EditAction(next.start, next.before + prev.before, "", next.timestampMs)
        }
    }
}
