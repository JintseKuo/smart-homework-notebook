package com.jintse.smarthomework

import com.jintse.smarthomework.data.BookRepository
import com.jintse.smarthomework.model.InkStroke
import com.jintse.smarthomework.model.PageStrokes
import com.jintse.smarthomework.sync.isConflict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SyncConflictTest {

    @Test
    fun conflictOnlyWhenBothSidesChanged() {
        fun page(time: Long, id: String) =
            PageStrokes("p", time, listOf(InkStroke(id, 0L, 0.1f, emptyList())))
        assertTrue(isConflict(1L, page(2L, "a"), page(3L, "b")))
        assertFalse(isConflict(1L, page(1L, "a"), page(3L, "b")))
    }

    @Test
    fun atomicWriteReplacesTargetWithoutLeavingTempFiles() {
        val dir = Files.createTempDirectory("atomic-write-test").toFile()
        try {
            val target = File(dir, "book.json")
            BookRepository.writeTextAtomically(target, "{\"v\":1}")
            assertEquals("{\"v\":1}", target.readText())

            BookRepository.writeTextAtomically(target, "{\"v\":2}")
            assertEquals("{\"v\":2}", target.readText())

            val leftoverTmp = dir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
            assertTrue("Expected no leftover .tmp files, found: $leftoverTmp", leftoverTmp.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
