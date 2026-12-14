package com.jintse.smarthomework

internal class StrokeHistory<T> {
  private data class Removed<T>(val index: Int, val stroke: T)
  private sealed class Edit<T> {
    class Draw<T>(val stroke: T) : Edit<T>()
    class Erase<T>(val removed: List<Removed<T>>) : Edit<T>()
  }

  private val items = mutableListOf<T>()
  private val undoStack = mutableListOf<Edit<T>>()
  private val redoStack = mutableListOf<Edit<T>>()
  private var erasing: MutableList<Removed<T>>? = null
  val strokes: List<T> get() = items

  fun replace(strokes: List<T>) {
    items.clear()
    items.addAll(strokes)
    undoStack.clear()
    strokes.forEach { undoStack.add(Edit.Draw(it)) }
    redoStack.clear()
    erasing = null
  }

  fun draw(stroke: T) {
    items.add(stroke)
    undoStack.add(Edit.Draw(stroke))
    redoStack.clear()
  }

  fun beginErase() {
    erasing = mutableListOf()
  }

  fun eraseAt(index: Int) {
    val removed = checkNotNull(erasing)
    removed.add(Removed(index, items.removeAt(index)))
    redoStack.clear()
  }

  fun endErase() {
    val removed = checkNotNull(erasing)
    if (removed.isNotEmpty()) undoStack.add(Edit.Erase(removed.toList()))
    erasing = null
  }

  fun undo(): Boolean {
    if (undoStack.isEmpty()) return false
    val edit = undoStack.removeAt(undoStack.lastIndex)
    when (edit) {
      is Edit.Draw -> items.removeAt(items.lastIndex)
      is Edit.Erase -> edit.removed.asReversed().forEach { items.add(it.index, it.stroke) }
    }
    redoStack.add(edit)
    return true
  }

  fun redo(): Boolean {
    if (redoStack.isEmpty()) return false
    val edit = redoStack.removeAt(redoStack.lastIndex)
    when (edit) {
      is Edit.Draw -> items.add(edit.stroke)
      is Edit.Erase -> edit.removed.forEach { items.removeAt(it.index) }
    }
    undoStack.add(edit)
    return true
  }
}
