package com.cikuya.notepad.core

enum class LineEnding(val label: String, val sequence: String) {
    CRLF("CRLF", "\r\n"),
    LF("LF", "\n");

    companion object {
        fun fromLabel(label: String?): LineEnding {
            return entries.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: CRLF
        }
    }
}

data class CursorPosition(val line: Int, val column: Int)

object TextMetrics {

    fun getCursorPosition(text: CharSequence, cursorOffset: Int): CursorPosition {
        val safeOffset = cursorOffset.coerceIn(0, text.length)
        var line = 1
        var col = 1
        for (i in 0 until safeOffset) {
            if (text[i] == '\n') {
                line++
                col = 1
            } else {
                col++
            }
        }
        return CursorPosition(line, col)
    }

    fun getLineCount(text: CharSequence): Int {
        var count = 1
        for (i in 0 until text.length) {
            if (text[i] == '\n') count++
        }
        return count
    }

    /**
     * Returns the character offset at the start of the given 1-indexed line,
     * or null if [lineNumber] is outside [1, lineCount].
     */
    fun getOffsetForLine(text: CharSequence, lineNumber: Int): Int? {
        if (lineNumber < 1) return null
        if (lineNumber == 1) return 0

        var currentLine = 1
        for (i in 0 until text.length) {
            if (text[i] == '\n') {
                currentLine++
                if (currentLine == lineNumber) {
                    return i + 1
                }
            }
        }
        return null
    }

    fun countWords(text: CharSequence): Int {
        var inWord = false
        var words = 0
        for (i in 0 until text.length) {
            val isSpace = text[i].isWhitespace()
            if (!isSpace && !inWord) {
                words++
                inWord = true
            } else if (isSpace) {
                inWord = false
            }
        }
        return words
    }

    fun detectLineEnding(rawText: String): LineEnding {
        var crlfCount = 0
        var totalLf = 0
        val len = rawText.length
        for (i in 0 until len) {
            if (rawText[i] == '\n') {
                totalLf++
                if (i > 0 && rawText[i - 1] == '\r') {
                    crlfCount++
                }
            }
        }
        val pureLfCount = totalLf - crlfCount
        return if (crlfCount > 0 && crlfCount >= pureLfCount) LineEnding.CRLF else LineEnding.LF
    }

    fun normalizeToLf(rawText: String): String {
        return rawText.replace("\r\n", "\n").replace("\r", "\n")
    }

    fun applyLineEnding(lfText: String, target: LineEnding): String {
        val normalized = normalizeToLf(lfText)
        return if (target == LineEnding.CRLF) {
            normalized.replace("\n", "\r\n")
        } else {
            normalized
        }
    }

    /**
     * Derives a concise tab title from the first non-blank line of [text],
     * capped at [maxLength] characters (with an ellipsis when truncated).
     */
    fun deriveTitleFromFirstLine(
        text: CharSequence,
        maxLength: Int = DEFAULT_AUTO_TITLE_MAX_LENGTH,
        fallback: String = "Untitled"
    ): String {
        val firstNonBlank = text.lineSequence()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return fallback

        if (firstNonBlank.length <= maxLength) {
            return firstNonBlank
        }
        val safeMax = maxLength.coerceAtLeast(2)
        return firstNonBlank.take(safeMax - 1).trimEnd() + "…"
    }

    const val DEFAULT_AUTO_TITLE_MAX_LENGTH = 28
}
