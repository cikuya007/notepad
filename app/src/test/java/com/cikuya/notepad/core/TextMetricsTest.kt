package com.cikuya.notepad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextMetricsTest {

    @Test
    fun computesLineAndColumn() {
        val text = "abc\ndefg\nhi"
        assertEquals(CursorPosition(1, 1), TextMetrics.getCursorPosition(text, 0))
        assertEquals(CursorPosition(1, 4), TextMetrics.getCursorPosition(text, 3))
        assertEquals(CursorPosition(2, 1), TextMetrics.getCursorPosition(text, 4))
        assertEquals(CursorPosition(2, 3), TextMetrics.getCursorPosition(text, 6))
        assertEquals(CursorPosition(3, 3), TextMetrics.getCursorPosition(text, text.length))
    }

    @Test
    fun findsOffsetForLine() {
        val text = "first\nsecond\nthird"
        assertEquals(0, TextMetrics.getOffsetForLine(text, 1))
        assertEquals(6, TextMetrics.getOffsetForLine(text, 2))
        assertEquals(13, TextMetrics.getOffsetForLine(text, 3))
        assertNull(TextMetrics.getOffsetForLine(text, 0))
        assertNull(TextMetrics.getOffsetForLine(text, 4))
    }

    @Test
    fun countsWordsProperly() {
        assertEquals(0, TextMetrics.countWords(""))
        assertEquals(0, TextMetrics.countWords("   \n\t  "))
        assertEquals(4, TextMetrics.countWords("Hello,  world!\nNotepad  app"))
    }

    @Test
    fun detectsAndConvertsLineEndings() {
        assertEquals(LineEnding.CRLF, TextMetrics.detectLineEnding("a\r\nb\r\nc"))
        assertEquals(LineEnding.LF, TextMetrics.detectLineEnding("a\nb\nc"))
        assertEquals("a\nb\nc", TextMetrics.normalizeToLf("a\r\nb\rc"))
        assertEquals("a\r\nb\r\nc", TextMetrics.applyLineEnding("a\nb\r\nc", LineEnding.CRLF))
    }

    @Test
    fun derivesConciseTitleFromFirstNonBlankLine() {
        assertEquals("Untitled", TextMetrics.deriveTitleFromFirstLine(""))
        assertEquals("Untitled", TextMetrics.deriveTitleFromFirstLine("   \n\t\n  "))
        assertEquals("Mantap", TextMetrics.deriveTitleFromFirstLine("\n  Mantap  \nSecond line"))
        assertEquals(
            "Hello world note",
            TextMetrics.deriveTitleFromFirstLine("Hello   world\t note\nMore text")
        )
        val longLine = "This is a very long first line title that exceeds twenty eight characters"
        val derived = TextMetrics.deriveTitleFromFirstLine(longLine, maxLength = 28)
        assertEquals(true, derived.length <= 28)
        assertEquals(true, derived.endsWith("…"))
    }
}
