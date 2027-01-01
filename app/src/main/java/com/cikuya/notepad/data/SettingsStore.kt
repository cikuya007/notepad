package com.cikuya.notepad.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class EditorFontFamily(val id: String, val displayName: String) {
    MONOSPACE("monospace", "Monospace (Consolas style)"),
    SANS_SERIF("sans", "Sans Serif"),
    SERIF("serif", "Serif");

    companion object {
        fun fromId(id: String?): EditorFontFamily {
            return entries.firstOrNull { it.id == id } ?: MONOSPACE
        }
    }
}

enum class AppThemeMode(val id: String, val displayName: String) {
    SYSTEM("system", "Follow System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromId(id: String?): AppThemeMode {
            return entries.firstOrNull { it.id == id } ?: SYSTEM
        }
    }
}

data class RecentFile(
    val name: String,
    val uriString: String
)

class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var wordWrap: Boolean
        get() = prefs.getBoolean(KEY_WORD_WRAP, true)
        set(value) = prefs.edit().putBoolean(KEY_WORD_WRAP, value).apply()

    var showStatusBar: Boolean
        get() = prefs.getBoolean(KEY_STATUS_BAR, true)
        set(value) = prefs.edit().putBoolean(KEY_STATUS_BAR, value).apply()

    var zoomPercent: Int
        get() = prefs.getInt(KEY_ZOOM_PERCENT, 100).coerceIn(MIN_ZOOM, MAX_ZOOM)
        set(value) = prefs.edit().putInt(KEY_ZOOM_PERCENT, value.coerceIn(MIN_ZOOM, MAX_ZOOM)).apply()

    var baseFontSizeSp: Float
        get() = prefs.getFloat(KEY_FONT_SIZE, DEFAULT_FONT_SIZE_SP).coerceIn(8f, 48f)
        set(value) = prefs.edit().putFloat(KEY_FONT_SIZE, value.coerceIn(8f, 48f)).apply()

    var fontFamily: EditorFontFamily
        get() = EditorFontFamily.fromId(prefs.getString(KEY_FONT_FAMILY, EditorFontFamily.MONOSPACE.id))
        set(value) = prefs.edit().putString(KEY_FONT_FAMILY, value.id).apply()

    var fontBold: Boolean
        get() = prefs.getBoolean(KEY_FONT_BOLD, false)
        set(value) = prefs.edit().putBoolean(KEY_FONT_BOLD, value).apply()

    var fontItalic: Boolean
        get() = prefs.getBoolean(KEY_FONT_ITALIC, false)
        set(value) = prefs.edit().putBoolean(KEY_FONT_ITALIC, value).apply()

    var themeMode: AppThemeMode
        get() = AppThemeMode.fromId(prefs.getString(KEY_THEME_MODE, AppThemeMode.LIGHT.id))
        set(value) = prefs.edit().putString(KEY_THEME_MODE, value.id).apply()

    fun getRecentFiles(): List<RecentFile> {
        val raw = prefs.getString(KEY_RECENT_FILES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { index ->
                val obj = arr.getJSONObject(index)
                RecentFile(
                    name = obj.optString("name", "Untitled"),
                    uriString = obj.optString("uri", "")
                )
            }.filter { it.uriString.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun addRecentFile(name: String, uriString: String) {
        if (uriString.isBlank()) return
        val updated = buildList {
            add(RecentFile(name, uriString))
            addAll(getRecentFiles().filterNot { it.uriString == uriString })
        }.take(MAX_RECENT_FILES)

        val arr = JSONArray()
        for (item in updated) {
            arr.put(
                JSONObject()
                    .put("name", item.name)
                    .put("uri", item.uriString)
            )
        }
        prefs.edit().putString(KEY_RECENT_FILES, arr.toString()).apply()
    }

    fun clearRecentFiles() {
        prefs.edit().remove(KEY_RECENT_FILES).apply()
    }

    companion object {
        private const val PREFS_NAME = "cikuya_notepad_prefs"
        private const val KEY_WORD_WRAP = "word_wrap"
        private const val KEY_STATUS_BAR = "status_bar"
        private const val KEY_ZOOM_PERCENT = "zoom_percent"
        private const val KEY_FONT_SIZE = "font_size_sp"
        private const val KEY_FONT_FAMILY = "font_family"
        private const val KEY_FONT_BOLD = "font_bold"
        private const val KEY_FONT_ITALIC = "font_italic"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_RECENT_FILES = "recent_files"

        const val DEFAULT_FONT_SIZE_SP = 15f
        const val MIN_ZOOM = 50
        const val MAX_ZOOM = 400
        const val ZOOM_STEP = 10
        private const val MAX_RECENT_FILES = 10
    }
}
