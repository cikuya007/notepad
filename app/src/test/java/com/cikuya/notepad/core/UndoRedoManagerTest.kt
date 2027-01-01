package com.cikuya.notepad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoRedoManagerTest {

    @Test
    fun undoAndRedoSingleEdit() {
        val manager = UndoRedoManager()
        manager.recordChange("", "Hello", timestampMs = 1000L)
        assertTrue(manager.canUndo)
        assertFalse(manager.canRedo)

        val undone = manager.undo("Hello")
        assertNotNull(undone)
        assertEquals("", undone!!.text)
        assertEquals(0, undone.cursorPosition)
        assertFalse(manager.canUndo)
        assertTrue(manager.canRedo)

        val redone = manager.redo(undone.text)
        assertNotNull(redone)
        assertEquals("Hello", redone!!.text)
        assertEquals(5, redone.cursorPosition)
    }

    @Test
    fun coalescesContiguousTypingWithinWindow() {
        val manager = UndoRedoManager(coalesceWindowMs = 800L)
        manager.recordChange("", "H", timestampMs = 1000L)
        manager.recordChange("H", "Hi", timestampMs = 1150L)
        manager.recordChange("Hi", "Hi!", timestampMs = 1300L)

        val undone = manager.undo("Hi!")
        assertEquals("", undone!!.text)
        assertFalse(manager.canUndo)
    }

    @Test
    fun breaksCoalescingAfterTimeout() {
        val manager = UndoRedoManager(coalesceWindowMs = 500L)
        manager.recordChange("", "A", timestampMs = 1000L)
        manager.recordChange("A", "AB", timestampMs = 2000L)

        val firstUndo = manager.undo("AB")
        assertEquals("A", firstUndo!!.text)
        val secondUndo = manager.undo("A")
        assertEquals("", secondUndo!!.text)
    }

    @Test
    fun clearsRedoStackOnNewEdit() {
        val manager = UndoRedoManager()
        manager.recordChange("", "one", timestampMs = 1000L)
        manager.undo("one")
        assertTrue(manager.canRedo)

        manager.recordChange("", "two", timestampMs = 3000L)
        assertFalse(manager.canRedo)
    }
}
