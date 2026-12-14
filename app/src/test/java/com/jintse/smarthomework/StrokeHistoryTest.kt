package com.jintse.smarthomework

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeHistoryTest {
  @Test fun erasingMultipleStrokesIsOneUndoableEdit() {
    val history = StrokeHistory<String>()
    history.replace(listOf("a", "b", "c", "d"))
    history.beginErase()
    history.eraseAt(1)
    history.eraseAt(2)
    history.endErase()

    assertEquals(listOf("a", "c"), history.strokes)
    assertTrue(history.undo())
    assertEquals(listOf("a", "b", "c", "d"), history.strokes)
    assertTrue(history.redo())
    assertEquals(listOf("a", "c"), history.strokes)
    assertTrue(history.undo())
    assertEquals(listOf("a", "b", "c", "d"), history.strokes)
  }

  @Test fun drawAndEraseUndoInOrderAndNewEditClearsRedo() {
    val history = StrokeHistory<String>()
    history.draw("a")
    history.draw("b")
    history.beginErase()
    history.eraseAt(0)
    history.endErase()

    assertTrue(history.undo())
    assertTrue(history.undo())
    assertEquals(listOf("a"), history.strokes)
    assertTrue(history.redo())
    assertEquals(listOf("a", "b"), history.strokes)
    history.draw("c")
    assertFalse(history.redo())
  }

  @Test fun erasingNothingKeepsRedoAvailable() {
    val history = StrokeHistory<String>()
    history.draw("a")
    assertTrue(history.undo())
    history.beginErase()
    history.endErase()
    assertTrue(history.redo())
    assertEquals(listOf("a"), history.strokes)
  }

  @Test fun loadedStrokesRemainUndoable() {
    val history = StrokeHistory<String>()
    history.replace(listOf("a", "b"))
    assertTrue(history.undo())
    assertEquals(listOf("a"), history.strokes)
    assertTrue(history.redo())
    assertEquals(listOf("a", "b"), history.strokes)
  }
}
