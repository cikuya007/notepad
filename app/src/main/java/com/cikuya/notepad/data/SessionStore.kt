package com.cikuya.notepad.data

import android.content.Context
import androidx.core.util.AtomicFile
import com.cikuya.notepad.core.LineEnding
import com.cikuya.notepad.model.NotepadTab
import com.cikuya.notepad.model.TextEncoding
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class SavedSession(
    val tabs: List<NotepadTab>,
    val activeIndex: Int
)

/**
 * Persists open tabs (including unsaved drafts) across app restarts, like Windows 11 Notepad.
 */
class SessionStore(context: Context) {

    private val sessionFile = File(context.filesDir, SESSION_FILE_NAME)
    private val atomicFile = AtomicFile(sessionFile)

    fun save(tabs: List<NotepadTab>, activeIndex: Int) {
        var stream: FileOutputStream? = null
        runCatching {
            val arr = JSONArray()
            for (tab in tabs) {
                arr.put(
                    JSONObject()
                        .put("id", tab.id)
                        .put("title", tab.title)
                        .put("uri", tab.uriString ?: JSONObject.NULL)
                        .put("content", tab.content)
                        .put("savedContent", tab.savedContent)
                        .put("cursorStart", tab.cursorStart)
                        .put("cursorEnd", tab.cursorEnd)
                        .put("scrollX", tab.scrollX)
                        .put("scrollY", tab.scrollY)
                        .put("encoding", tab.encoding.label)
                        .put("lineEnding", tab.lineEnding.label)
                        .put("cloudId", tab.cloudId ?: JSONObject.NULL)
                        .put("updatedAtMs", tab.updatedAtMs)
                        .put("lastSyncedAtMs", tab.lastSyncedAtMs)
                        .put("hasCustomTitle", tab.hasCustomTitle)
                )
            }
            val root = JSONObject()
                .put("activeIndex", activeIndex.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)))
                .put("tabs", arr)
            val bytes = root.toString().toByteArray(Charsets.UTF_8)
            val s = atomicFile.startWrite()
            stream = s
            s.write(bytes)
            atomicFile.finishWrite(s)
        }.onFailure {
            if (stream != null) {
                atomicFile.failWrite(stream)
            }
        }
    }

    fun load(): SavedSession? {
        if (!sessionFile.exists() && !File(sessionFile.path + ".bak").exists()) return null
        return runCatching {
            val raw = atomicFile.openRead().use { it.readBytes().toString(Charsets.UTF_8) }
            val root = JSONObject(raw)
            val arr = root.optJSONArray("tabs") ?: return null
            if (arr.length() == 0) return null

            val tabs = ArrayList<NotepadTab>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val content = obj.optString("content", "")
                val savedContent = obj.optString("savedContent", "")
                val uriString = if (obj.isNull("uri")) null else obj.optString("uri", "").takeIf { it.isNotBlank() && it != "null" }
                val cloudId = if (obj.isNull("cloudId")) null else obj.optString("cloudId", "").takeIf { it.isNotBlank() && it != "null" }
                tabs.add(
                    NotepadTab(
                        id = obj.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                        title = obj.optString("title", NotepadTab.DEFAULT_TITLE)
                            .ifBlank { NotepadTab.DEFAULT_TITLE },
                        uriString = uriString,
                        content = content,
                        savedContent = savedContent,
                        cursorStart = obj.optInt("cursorStart", 0).coerceIn(0, content.length),
                        cursorEnd = obj.optInt("cursorEnd", 0).coerceIn(0, content.length),
                        scrollX = obj.optInt("scrollX", 0).coerceAtLeast(0),
                        scrollY = obj.optInt("scrollY", 0).coerceAtLeast(0),
                        encoding = TextEncoding.fromLabel(obj.optString("encoding")),
                        lineEnding = LineEnding.fromLabel(obj.optString("lineEnding")),
                        cloudId = cloudId,
                        updatedAtMs = obj.optLong("updatedAtMs", 0L),
                        lastSyncedAtMs = obj.optLong("lastSyncedAtMs", 0L),
                        hasCustomTitle = obj.optBoolean("hasCustomTitle", false)
                    )
                )
            }
            val activeIndex = root.optInt("activeIndex", 0).coerceIn(0, tabs.lastIndex)
            SavedSession(tabs, activeIndex)
        }.getOrNull()
    }

    companion object {
        private const val SESSION_FILE_NAME = "notepad_session.json"
    }
}
