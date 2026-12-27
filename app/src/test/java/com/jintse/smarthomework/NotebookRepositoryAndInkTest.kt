package com.jintse.smarthomework

import com.jintse.smarthomework.data.BookRepository
import com.jintse.smarthomework.model.InkStroke
import com.jintse.smarthomework.model.PageStrokes
import com.jintse.smarthomework.model.PenColor
import com.jintse.smarthomework.model.PenThickness
import com.jintse.smarthomework.model.StrokePoint
import com.jintse.smarthomework.ui.writer.InkGeometry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

class NotebookRepositoryAndInkTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun createBook_appendPages_and_saveStrokes_roundTrip() = runTest {
        var time = 1000L
        val repo = BookRepository(tempFolder.newFolder("books"), clock = { ++time })

        val book = repo.createBookFromStreams(
            title = "國小數學 3上",
            pageStreams = listOf(
                { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
                { ByteArrayInputStream(byteArrayOf(4, 5, 6)) },
            ),
        )

        assertEquals("國小數學 3上", book.title)
        assertEquals(2, book.pages.size)
        assertTrue(repo.getPageImageFile(book.id, book.pages[0]).exists())

        val stroke = InkStroke(
            id = "s1",
            colorArgb = PenColor.BLUE.argb,
            widthRatio = PenThickness.MEDIUM.widthRatio,
            points = listOf(
                StrokePoint(0.1f, 0.2f, 0.8f),
                StrokePoint(0.3f, 0.4f, 0.9f),
            ),
        )
        val firstPage = book.pages[0]
        repo.savePageStrokes(book.id, firstPage, PageStrokes(firstPage.id, strokes = listOf(stroke)))

        val loaded = repo.loadPageStrokes(book.id, firstPage)
        assertEquals(1, loaded.strokes.size)
        assertEquals("s1", loaded.strokes[0].id)
        assertEquals(PenColor.BLUE.argb, loaded.strokes[0].colorArgb)

        val appended = repo.appendPagesFromStreams(
            book.id,
            listOf { ByteArrayInputStream(byteArrayOf(7, 8, 9)) },
        )
        assertNotNull(appended)
        assertEquals(3, appended!!.pages.size)

        val renamed = repo.renameBook(book.id, "數學作業本")
        assertEquals("數學作業本", renamed?.title)

        val deletedPageBook = repo.deletePage(book.id, appended.pages[1].id)
        assertEquals(2, deletedPageBook?.pages?.size)
        assertEquals(0, deletedPageBook?.pages?.get(0)?.index)
        assertEquals(1, deletedPageBook?.pages?.get(1)?.index)

        repo.deleteBook(book.id)
        assertNull(repo.getBook(book.id))
    }

    @Test
    fun inkGeometry_hitTesting_and_pointSampling() {
        val stroke = InkStroke(
            id = "s1",
            colorArgb = PenColor.BLACK.argb,
            widthRatio = 0.004f,
            points = listOf(
                StrokePoint(0.2f, 0.2f),
                StrokePoint(0.8f, 0.2f),
            ),
        )

        assertTrue(InkGeometry.isPointNearStroke(stroke, 0.5f, 0.21f, eraserRadiusNorm = 0.015f))
        assertFalse(InkGeometry.isPointNearStroke(stroke, 0.5f, 0.35f, eraserRadiusNorm = 0.015f))

        val last = StrokePoint(0.5f, 0.5f)
        assertFalse(InkGeometry.shouldAppendPoint(last, 0.5005f, 0.5005f))
        assertTrue(InkGeometry.shouldAppendPoint(last, 0.51f, 0.51f))
    }
}
