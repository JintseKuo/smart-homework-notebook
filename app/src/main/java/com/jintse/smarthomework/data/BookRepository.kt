package com.jintse.smarthomework.data

import com.jintse.smarthomework.model.Book
import com.jintse.smarthomework.model.BookPage
import com.jintse.smarthomework.model.PageStrokes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * File-based repository storing scanned textbook books, page images, and S Pen stroke JSONs.
 *
 * Directory structure:
 *   <rootDir>/<bookId>/book.json
 *   <rootDir>/<bookId>/pages/<pageId>.jpg
 *   <rootDir>/<bookId>/strokes/<pageId>.json
 */
class BookRepository(
    val rootDir: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
    }

    fun getBookDir(bookId: String): File = File(rootDir, bookId)

    fun getPageImageFile(bookId: String, page: BookPage): File =
        File(File(getBookDir(bookId), "pages"), page.imageFileName)

    fun getPageStrokesFile(bookId: String, page: BookPage): File =
        File(File(getBookDir(bookId), "strokes"), page.strokesFileName)

    suspend fun listBooks(): List<Book> = withContext(Dispatchers.IO) {
        val dirs = rootDir.listFiles { file -> file.isDirectory } ?: return@withContext emptyList()
        dirs.mapNotNull { dir ->
            val metaFile = File(dir, "book.json")
            if (!metaFile.exists()) return@mapNotNull null
            runCatching {
                json.decodeFromString<Book>(metaFile.readText())
            }.getOrNull()
        }.sortedByDescending { it.updatedAt }
    }

    suspend fun getBook(bookId: String): Book? = withContext(Dispatchers.IO) {
        val metaFile = File(getBookDir(bookId), "book.json")
        if (!metaFile.exists()) return@withContext null
        runCatching { json.decodeFromString<Book>(metaFile.readText()) }.getOrNull()
    }

    suspend fun saveBook(book: Book) = withContext(Dispatchers.IO) {
        val bookDir = getBookDir(book.id)
        bookDir.mkdirs()
        File(bookDir, "pages").mkdirs()
        File(bookDir, "strokes").mkdirs()
        val metaFile = File(bookDir, "book.json")
        metaFile.writeText(json.encodeToString(book))
    }

    suspend fun createBookFromStreams(
        title: String,
        pageStreams: List<() -> java.io.InputStream?>,
    ): Book = withContext(Dispatchers.IO) {
        val now = clock()
        val bookId = UUID.randomUUID().toString()
        val bookDir = getBookDir(bookId)
        val pagesDir = File(bookDir, "pages").apply { mkdirs() }
        val strokesDir = File(bookDir, "strokes").apply { mkdirs() }

        val pages = mutableListOf<BookPage>()
        pageStreams.forEachIndexed { idx, opener ->
            val pageId = UUID.randomUUID().toString()
            val imageName = "$pageId.jpg"
            val strokesName = "$pageId.json"
            val targetImage = File(pagesDir, imageName)
            opener()?.use { input ->
                targetImage.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (targetImage.exists() && targetImage.length() > 0L) {
                val emptyStrokes = PageStrokes(pageId = pageId, updatedAt = now, strokes = emptyList())
                File(strokesDir, strokesName).writeText(json.encodeToString(emptyStrokes))
                pages += BookPage(
                    id = pageId,
                    index = pages.size,
                    imageFileName = imageName,
                    strokesFileName = strokesName,
                    updatedAt = now,
                )
            }
        }

        val book = Book(
            id = bookId,
            title = title.ifBlank { "未命名課本" },
            createdAt = now,
            updatedAt = now,
            pages = pages,
        )
        saveBook(book)
        book
    }

    suspend fun appendPagesFromStreams(
        bookId: String,
        pageStreams: List<() -> java.io.InputStream?>,
    ): Book? = withContext(Dispatchers.IO) {
        val existing = getBook(bookId) ?: return@withContext null
        val now = clock()
        val bookDir = getBookDir(bookId)
        val pagesDir = File(bookDir, "pages").apply { mkdirs() }
        val strokesDir = File(bookDir, "strokes").apply { mkdirs() }

        val updatedPages = existing.pages.toMutableList()
        pageStreams.forEach { opener ->
            val pageId = UUID.randomUUID().toString()
            val imageName = "$pageId.jpg"
            val strokesName = "$pageId.json"
            val targetImage = File(pagesDir, imageName)
            opener()?.use { input ->
                targetImage.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (targetImage.exists() && targetImage.length() > 0L) {
                val emptyStrokes = PageStrokes(pageId = pageId, updatedAt = now, strokes = emptyList())
                File(strokesDir, strokesName).writeText(json.encodeToString(emptyStrokes))
                updatedPages += BookPage(
                    id = pageId,
                    index = updatedPages.size,
                    imageFileName = imageName,
                    strokesFileName = strokesName,
                    updatedAt = now,
                )
            }
        }

        val updated = existing.copy(updatedAt = now, pages = updatedPages)
        saveBook(updated)
        updated
    }

    suspend fun renameBook(bookId: String, newTitle: String): Book? = withContext(Dispatchers.IO) {
        val existing = getBook(bookId) ?: return@withContext null
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return@withContext existing
        val updated = existing.copy(title = trimmed, updatedAt = clock())
        saveBook(updated)
        updated
    }

    suspend fun setCategory(bookId: String, category: String): Book? = withContext(Dispatchers.IO) {
        val existing = getBook(bookId) ?: return@withContext null
        val updated = existing.copy(category = category.trim(), updatedAt = clock())
        saveBook(updated)
        updated
    }

    suspend fun deleteBook(bookId: String) = withContext(Dispatchers.IO) {
        getBookDir(bookId).deleteRecursively()
    }

    suspend fun deletePage(bookId: String, pageId: String): Book? = withContext(Dispatchers.IO) {
        val existing = getBook(bookId) ?: return@withContext null
        val target = existing.pages.find { it.id == pageId } ?: return@withContext existing
        getPageImageFile(bookId, target).delete()
        getPageStrokesFile(bookId, target).delete()
        val reindexed = existing.pages
            .filterNot { it.id == pageId }
            .mapIndexed { idx, page -> page.copy(index = idx) }
        val updated = existing.copy(updatedAt = clock(), pages = reindexed)
        saveBook(updated)
        updated
    }

    suspend fun loadPageStrokes(bookId: String, page: BookPage): PageStrokes =
        withContext(Dispatchers.IO) {
            val file = getPageStrokesFile(bookId, page)
            if (!file.exists()) {
                return@withContext PageStrokes(pageId = page.id)
            }
            runCatching {
                json.decodeFromString<PageStrokes>(file.readText())
            }.getOrElse {
                PageStrokes(pageId = page.id)
            }
        }

    suspend fun savePageStrokes(
        bookId: String,
        page: BookPage,
        pageStrokes: PageStrokes,
    ): PageStrokes = withContext(Dispatchers.IO) {
        val now = clock()
        val stamped = pageStrokes.copy(pageId = page.id, updatedAt = now)
        val file = getPageStrokesFile(bookId, page)
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(stamped))

        val book = getBook(bookId)
        if (book != null) {
            val updatedPages = book.pages.map {
                if (it.id == page.id) it.copy(updatedAt = now) else it
            }
            saveBook(book.copy(updatedAt = now, pages = updatedPages))
        }
        stamped
    }
}
