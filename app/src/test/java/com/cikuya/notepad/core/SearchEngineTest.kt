package com.cikuya.notepad.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchEngineTest {

    @Test
    fun findAllRespectsCaseSensitivity() {
        val text = "Note note NOTE notepad"
        val insensitive = SearchEngine.findAll(text, "note", matchCase = false)
        assertEquals(4, insensitive.size)

        val sensitive = SearchEngine.findAll(text, "note", matchCase = true)
        assertEquals(listOf(MatchRange(5, 9), MatchRange(15, 19)), sensitive)
    }

    @Test
    fun findsNextAndPreviousWithWrapAround() {
        val matches = listOf(MatchRange(0, 2), MatchRange(5, 7), MatchRange(10, 12))
        assertEquals(1, SearchEngine.findNextIndex(matches, 1, wrapAround = true))
        assertEquals(0, SearchEngine.findNextIndex(matches, 11, wrapAround = true))
        assertEquals(-1, SearchEngine.findNextIndex(matches, 11, wrapAround = false))

        assertEquals(0, SearchEngine.findPreviousIndex(matches, 5, wrapAround = true))
        assertEquals(2, SearchEngine.findPreviousIndex(matches, 0, wrapAround = true))
        assertEquals(-1, SearchEngine.findPreviousIndex(matches, 0, wrapAround = false))
    }

    @Test
    fun replaceAllReplacesEveryMatch() {
        val result = SearchEngine.replaceAll(
            text = "foo bar Foo baz FOO",
            query = "foo",
            replacement = "qux",
            matchCase = false
        )
        assertEquals("qux bar qux baz qux", result.text)
        assertEquals(3, result.count)
    }
}
