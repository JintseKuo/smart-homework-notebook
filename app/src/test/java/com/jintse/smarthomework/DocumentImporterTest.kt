package com.jintse.smarthomework

import com.jintse.smarthomework.importer.isPdfHeader
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentImporterTest {

    @Test
    fun detectsPdfByHeader() {
        assertTrue(isPdfHeader("%PDF-".toByteArray(), 5))
        assertFalse(isPdfHeader(byteArrayOf(-1, -40, -1, -32, 0), 5))
        assertFalse(isPdfHeader(ByteArray(5), -1))
    }
}
