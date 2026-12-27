package com.jintse.smarthomework

import com.jintse.smarthomework.model.InkStroke
import com.jintse.smarthomework.model.PageStrokes
import com.jintse.smarthomework.sync.isConflict
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncConflictTest {

    @Test
    fun conflictOnlyWhenBothSidesChanged() {
        fun page(time: Long, id: String) =
            PageStrokes("p", time, listOf(InkStroke(id, 0L, 0.1f, emptyList())))
        assertTrue(isConflict(1L, page(2L, "a"), page(3L, "b")))
        assertFalse(isConflict(1L, page(1L, "a"), page(3L, "b")))
    }
}
