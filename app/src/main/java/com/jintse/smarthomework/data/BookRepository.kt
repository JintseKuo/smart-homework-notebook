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

    fun getBookDir(bookId: String): File = resolveSafeChild(rootDir, bookId)

    fun getPageImageFile(bookId: String, page: BookPage): File =
        resolveSafeChild(File(getBookDir(bookId), "pages"), page.imageFileName)

    fun getPageStrokesFile(bookId: String, page: BookPage): File =
        resolveSafeChild(File(getBookDir(bookId), "strokes"), page.strokesFileName)

    private fun resolveSafeChild(parent: File, segment: String): File {
        require(isSafePathSegment(segment)) { "Invalid path segment: $segment" }
        val child = File(parent, segment)
        require(child.canonicalFile.parentFile == parent.canonicalFile) {
            "Path escapes parent directory: $segment"
        }
        return child
    }

    companion object {
        fun isSafePathSegment(segment: String): Boolean =
            segment.isNotBlank() &&
                segment != "." &&
                segment != ".." &&
                !segment.contains('/') &&
                !segment.contains('\\') &&
                !segment.contains('\u0000')

        fun writeFileAtomically(target: File, bytes: ByteArray) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.tmp")
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(bytes)
                    tmp.delete()
                }
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
        }

        fun writeTextAtomically(target: File, text: String) {
            writeFileAtomically(target, text.toByteArray(Charsets.UTF_8))
        }
    }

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
        writeTextAtomically(metaFile, json.encodeToString(book))
    }

    suspend fun createBookFromStreams(
        title: String,
        pageStreams: List<() -> java.io.InputStream?>,
    ): Book = withContext(Dispatchers.IO) {
        val now = clock()
        val bookId = UUID.randomUUID().toString()
        val pages = writePagesFromStreams(bookId, pageStreams, startIndex = 0, now = now)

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
        val addedPages = writePagesFromStreams(
            bookId = bookId,
            pageStreams = pageStreams,
            startIndex = existing.pages.size,
            now = now,
        )
        val updated = existing.copy(updatedAt = now, pages = existing.pages + addedPages)
        saveBook(updated)
        updated
    }

    private fun writePagesFromStreams(
        bookId: String,
        pageStreams: List<() -> java.io.InputStream?>,
        startIndex: Int,
        now: Long,
    ): List<BookPage> {
        val bookDir = getBookDir(bookId)
        val pagesDir = File(bookDir, "pages").apply { mkdirs() }
        val strokesDir = File(bookDir, "strokes").apply { mkdirs() }

        val pages = mutableListOf<BookPage>()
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
                writeTextAtomically(File(strokesDir, strokesName), json.encodeToString(emptyStrokes))
                pages += BookPage(
                    id = pageId,
                    index = startIndex + pages.size,
                    imageFileName = imageName,
                    strokesFileName = strokesName,
                    updatedAt = now,
                )
            }
        }
        return pages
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
        writeTextAtomically(file, json.encodeToString(stamped))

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
