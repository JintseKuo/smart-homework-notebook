package com.jintse.smarthomework.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class ImportResult(
    val workDir: File,
    val pages: List<File>,
    val suggestedTitle: String?,
    val failedCount: Int,
)

/**
 * Converts files exported from Samsung Notes (PDF or images) into one JPEG per page.
 * The native .sdocx format is proprietary and not supported.
 */
class DocumentImporter(private val context: Context) {

    suspend fun import(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, "import/${UUID.randomUUID()}").apply { mkdirs() }
        val pages = mutableListOf<File>()
        var failed = 0
        for (uri in uris) {
            ensureActive()
            val before = pages.size
            runCatching {
                val source = File(workDir, "source")
                val input = checkNotNull(context.contentResolver.openInputStream(uri))
                input.use { stream -> copyWithLimit(stream, source, MAX_SOURCE_BYTES) }
                val header = ByteArray(5)
                val read = source.inputStream().use { it.read(header) }
                if (isPdfHeader(header, read)) {
                    renderPdf(source, workDir, pages)
                } else {
                    pages += convertImage(source, workDir, pages.size)
                }
                source.delete()
            }.onFailure {
                // Drop partially rendered pages of a broken file.
                while (pages.size > before) pages.removeAt(pages.lastIndex).delete()
                failed++
            }
        }
        ImportResult(workDir, pages, uris.firstOrNull()?.let(::titleOf), failed)
    }

    private fun renderPdf(source: File, workDir: File, pages: MutableList<File>) {
        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                val pageLimit = minOf(renderer.pageCount, MAX_PDF_PAGES)
                for (i in 0 until pageLimit) {
                    renderer.openPage(i).use { page ->
                        val scale = MAX_DIM.toFloat() / max(page.width, page.height)
                        val bitmap = Bitmap.createBitmap(
                            (page.width * scale).roundToInt().coerceAtLeast(1),
                            (page.height * scale).roundToInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888,
                        )
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        pages += saveJpeg(bitmap, workDir, pages.size)
                    }
                }
            }
        }
    }

    private fun convertImage(source: File, workDir: File, index: Int): File {
        val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > MAX_DIM) {
                val scale = MAX_DIM.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
        // Flatten transparency onto white so it does not turn black in JPEG.
        val flat = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        flat.eraseColor(Color.WHITE)
        Canvas(flat).drawBitmap(decoded, 0f, 0f, null)
        decoded.recycle()
        return saveJpeg(flat, workDir, index)
    }

    private fun saveJpeg(bitmap: Bitmap, workDir: File, index: Int): File {
        val file = File(workDir, "page_$index.jpg")
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    private fun titleOf(uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.substringBeforeLast('.') else null
        }
    }.getOrNull()

    private fun copyWithLimit(input: java.io.InputStream, target: File, maxBytes: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        target.outputStream().use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalStateException("檔案超過匯入大小上限（50 MB）")
                }
                out.write(buffer, 0, read)
            }
        }
    }

    private companion object {
        const val MAX_DIM = 2400
        const val MAX_SOURCE_BYTES = 50L * 1024 * 1024
        const val MAX_PDF_PAGES = 200
    }
}

internal fun isPdfHeader(header: ByteArray, length: Int): Boolean =
    length >= 5 && String(header, 0, 5, Charsets.US_ASCII) == "%PDF-"
