package com.cikuya.notepad.model

import com.cikuya.notepad.core.LineEnding
import com.cikuya.notepad.core.UndoRedoManager
import java.util.UUID

enum class TextEncoding(val label: String, val charsetName: String) {
    UTF_8("UTF-8", "UTF-8"),
    UTF_16_LE("UTF-16 LE", "UTF-16LE"),
    ISO_8859_1("ISO-8859-1", "ISO-8859-1");

    companion object {
        fun fromLabel(label: String?): TextEncoding {
            return entries.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: UTF_8
        }
    }
}

class NotepadTab(
    val id: String = UUID.randomUUID().toString(),
    var title: String = DEFAULT_TITLE,
    var uriString: String? = null,
    var content: String = "",
    var savedContent: String = "",
    var cursorStart: Int = 0,
    var cursorEnd: Int = 0,
    var scrollX: Int = 0,
    var scrollY: Int = 0,
    var encoding: TextEncoding = TextEncoding.UTF_8,
    var lineEnding: LineEnding = LineEnding.CRLF,
    var cloudId: String? = null,
    var updatedAtMs: Long = 0L,
    var lastSyncedAtMs: Long = 0L,
    var hasCustomTitle: Boolean = false,
    val undoManager: UndoRedoManager = UndoRedoManager()
) {
    val isDirty: Boolean
        get() = content != savedContent

    val isCloudDirty: Boolean
        get() = updatedAtMs > lastSyncedAtMs

    fun markSaved(newTitle: String? = null, newUri: String? = null) {
        if (newTitle != null) title = newTitle
        if (newUri != null) uriString = newUri
        savedContent = content
    }

    companion object {
        const val DEFAULT_TITLE = "Untitled"
    }
}
