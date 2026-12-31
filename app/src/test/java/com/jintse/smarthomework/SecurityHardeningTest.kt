package com.jintse.smarthomework

import com.jintse.smarthomework.data.BookRepository
import com.jintse.smarthomework.model.BookPage
import com.jintse.smarthomework.sync.escapeDriveQueryLiteral
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecurityHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun bookRepository_rejectsPathTraversalSegments() {
        assertTrue(BookRepository.isSafePathSegment("book-123_abc.json"))
        assertFalse(BookRepository.isSafePathSegment(""))
        assertFalse(BookRepository.isSafePathSegment(".."))
        assertFalse(BookRepository.isSafePathSegment("."))
        assertFalse(BookRepository.isSafePathSegment("../outside"))
        assertFalse(BookRepository.isSafePathSegment("a/b"))
        assertFalse(BookRepository.isSafePathSegment("a\\b"))

        val repo = BookRepository(tempFolder.newFolder("books"))
        assertThrows(IllegalArgumentException::class.java) {
            repo.getBookDir("../evil")
        }

        val badPage = BookPage(
            id = "p1",
            index = 0,
            imageFileName = "../../escape.jpg",
            strokesFileName = "p1.json",
        )
        assertThrows(IllegalArgumentException::class.java) {
            repo.getPageImageFile("valid-book", badPage)
        }
    }

    @Test
    fun escapeDriveQueryLiteral_escapesQuotesAndBackslashes() {
        assertEquals("abc123", escapeDriveQueryLiteral("abc123"))
        assertEquals("a\\'b\\\\c", escapeDriveQueryLiteral("a'b\\c"))
    }
}
