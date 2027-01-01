package com.cikuya.notepad.core

data class MatchRange(val start: Int, val end: Int)

data class ReplaceAllResult(
    val text: String,
    val count: Int
)

object SearchEngine {

    fun findAll(
        text: String,
        query: String,
        matchCase: Boolean = false
    ): List<MatchRange> {
        if (query.isEmpty() || text.isEmpty()) return emptyList()
        val matches = mutableListOf<MatchRange>()
        var searchFrom = 0
        val ignoreCase = !matchCase
        while (searchFrom <= text.length - query.length) {
            val idx = text.indexOf(query, startIndex = searchFrom, ignoreCase = ignoreCase)
            if (idx == -1) break
            matches.add(MatchRange(idx, idx + query.length))
            searchFrom = idx + query.length
        }
        return matches
    }

    /**
     * Finds the index within [matches] for the next match at or after [fromOffset].
     */
    fun findNextIndex(
        matches: List<MatchRange>,
        fromOffset: Int,
        wrapAround: Boolean = true
    ): Int {
        if (matches.isEmpty()) return -1
        val next = matches.indexOfFirst { it.start >= fromOffset }
        return if (next != -1) {
            next
        } else if (wrapAround) {
            0
        } else {
            -1
        }
    }

    /**
     * Finds the index within [matches] for the previous match strictly before [beforeOffset].
     */
    fun findPreviousIndex(
        matches: List<MatchRange>,
        beforeOffset: Int,
        wrapAround: Boolean = true
    ): Int {
        if (matches.isEmpty()) return -1
        val prev = matches.indexOfLast { it.start < beforeOffset }
        return if (prev != -1) {
            prev
        } else if (wrapAround) {
            matches.lastIndex
        } else {
            -1
        }
    }

    fun replaceRange(text: String, range: MatchRange, replacement: String): String {
        val safeStart = range.start.coerceIn(0, text.length)
        val safeEnd = range.end.coerceIn(safeStart, text.length)
        return buildString(text.length - (safeEnd - safeStart) + replacement.length) {
            append(text, 0, safeStart)
            append(replacement)
            append(text, safeEnd, text.length)
        }
    }

    fun replaceAll(
        text: String,
        query: String,
        replacement: String,
        matchCase: Boolean = false
    ): ReplaceAllResult {
        val matches = findAll(text, query, matchCase)
        if (matches.isEmpty()) return ReplaceAllResult(text, 0)

        val sb = StringBuilder(text.length)
        var cursor = 0
        for (match in matches) {
            sb.append(text, cursor, match.start)
            sb.append(replacement)
            cursor = match.end
        }
        sb.append(text, cursor, text.length)
        return ReplaceAllResult(sb.toString(), matches.size)
    }
}
