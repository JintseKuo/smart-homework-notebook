package com.jintse.smarthomework.sync

import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.jintse.smarthomework.data.BookRepository
import com.jintse.smarthomework.model.Book
import com.jintse.smarthomework.model.PageStrokes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLEncoder

/**
 * Bidirectional Google Drive sync using Drive REST API v3 with the `drive.file` scope.
 *
 * Folder layout in Google Drive:
 *   SmartHomeworkNotebook/
 *     <bookId>/
 *       book.json
 *       <pageId>.jpg
 *       <pageId>.strokes.json
 */
class GoogleDriveSyncManager(
    private val context: Context,
    private val repository: BookRepository,
) {
    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val ROOT_FOLDER_NAME = "SmartHomeworkNotebook"
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
    }

    private val client = OkHttpClient()

    /** Stroke timestamp per page as of the last successful sync on this device. */
    private val synced = context.getSharedPreferences("sync_state", Context.MODE_PRIVATE)

    private fun markSynced(bookId: String, pageId: String, time: Long) {
        synced.edit().putLong("$bookId/$pageId", time).apply()
    }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun getSignInClient(): GoogleSignInClient {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(DRIVE_FILE_SCOPE))
            .build()
        return GoogleSignIn.getClient(context, gso)
    }

    fun getSignedInAccount(): GoogleSignInAccount? {
        val account = GoogleSignIn.getLastSignedInAccount(context) ?: return null
        return if (GoogleSignIn.hasPermissions(account, Scope(DRIVE_FILE_SCOPE))) {
            account
        } else {
            null
        }
    }

    fun getSignInIntent(): Intent = getSignInClient().signInIntent

    suspend fun signOut() {
        suspendCancellableCoroutine { cont ->
            getSignInClient().signOut().addOnCompleteListener {
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }

    suspend fun syncAll(
        account: GoogleSignInAccount,
        isBookActive: (String) -> Boolean = { false },
    ): SyncResult = withContext(Dispatchers.IO) {
        val androidAccount = account.account
            ?: return@withContext SyncResult(uploaded = 0, downloaded = 0, error = "找不到 Google 帳號資訊")

        val token = runCatching {
            GoogleAuthUtil.getToken(context, androidAccount, "oauth2:$DRIVE_FILE_SCOPE")
        }.getOrElse { e ->
            return@withContext SyncResult(0, 0, "無法取得雲端授權：${e.localizedMessage}")
        }

        val rootFolderId = findOrCreateFolder(token, ROOT_FOLDER_NAME, parentId = null)
            ?: return@withContext SyncResult(0, 0, "無法建立 Google Drive 資料夾")

        runCatching {
            val remoteBookFolders = listFilesInFolder(token, rootFolderId)
                .filter { it.mimeType == FOLDER_MIME && BookRepository.isSafePathSegment(it.name) }
                .associateBy { it.name }

            val localBooks = repository.listBooks().associateBy { it.id }
            val allBookIds = (localBooks.keys + remoteBookFolders.keys).toSet()

            var uploadedCount = 0
            var downloadedCount = 0

            for (bookId in allBookIds) {
                if (isBookActive(bookId)) continue
                val localBook = localBooks[bookId]
                val remoteFolder = remoteBookFolders[bookId]

                if (localBook != null && remoteFolder == null) {
                    // New local book -> upload entire book
                    val folderId = findOrCreateFolder(token, bookId, rootFolderId)
                        ?: throw java.io.IOException("無法建立課本資料夾（$bookId）")
                    uploadBook(token, folderId, localBook)
                    localBook.pages.forEach {
                        markSynced(bookId, it.id, repository.loadPageStrokes(bookId, it).updatedAt)
                    }
                    uploadedCount++
                } else if (localBook == null && remoteFolder != null) {
                    // New remote book -> download entire book
                    if (downloadBook(token, bookId, remoteFolder.id)) {
                        repository.getBook(bookId)?.pages?.forEach {
                            markSynced(bookId, it.id, repository.loadPageStrokes(bookId, it).updatedAt)
                        }
                        downloadedCount++
                    }
                } else if (localBook != null && remoteFolder != null) {
                    // Both exist -> sync pages & strokes by timestamp
                    val (up, down) = syncExistingBook(token, localBook, remoteFolder.id, isBookActive)
                    if (up) uploadedCount++
                    if (down) downloadedCount++
                }
            }

            SyncResult(uploaded = uploadedCount, downloaded = downloadedCount, error = null)
        }.getOrElse { e ->
            SyncResult(uploaded = 0, downloaded = 0, error = "同步失敗：${e.localizedMessage ?: "網路或權限錯誤"}")
        }
    }

    private suspend fun uploadBook(token: String, folderId: String, book: Book) {
        val remoteFiles = listFilesInFolder(token, folderId).associateBy { it.name }
        val bookMetaFile = File(repository.getBookDir(book.id), "book.json")
        if (bookMetaFile.exists()) {
            uploadOrUpdateFile(token, folderId, "book.json", "application/json", bookMetaFile, remoteFiles["book.json"]?.id)
        }
        for (page in book.pages) {
            val imgFile = repository.getPageImageFile(book.id, page)
            if (imgFile.exists() && !remoteFiles.containsKey(page.imageFileName)) {
                uploadOrUpdateFile(token, folderId, page.imageFileName, "image/jpeg", imgFile, null)
            }
            val strokesFile = repository.getPageStrokesFile(book.id, page)
            val remoteStrokeName = "${page.id}.strokes.json"
            if (strokesFile.exists()) {
                uploadOrUpdateFile(
                    token,
                    folderId,
                    remoteStrokeName,
                    "application/json",
                    strokesFile,
                    remoteFiles[remoteStrokeName]?.id,
                )
            }
        }
    }

    private suspend fun downloadBook(token: String, bookId: String, folderId: String): Boolean {
        val remoteFiles = listFilesInFolder(token, folderId).associateBy { it.name }
        val metaEntry = remoteFiles["book.json"] ?: return false
        val metaBytes = downloadFileBytes(token, metaEntry.id) ?: return false
        val remoteBook = runCatching {
            json.decodeFromString<Book>(metaBytes.decodeToString())
        }.getOrNull() ?: return false

        val bookDir = repository.getBookDir(bookId).apply { mkdirs() }
        File(bookDir, "pages").mkdirs()
        File(bookDir, "strokes").mkdirs()

        for (page in remoteBook.pages) {
            remoteFiles[page.imageFileName]?.let { imgEntry ->
                downloadFileBytes(token, imgEntry.id)?.let { bytes ->
                    BookRepository.writeFileAtomically(repository.getPageImageFile(bookId, page), bytes)
                }
            }
            val remoteStrokeName = "${page.id}.strokes.json"
            remoteFiles[remoteStrokeName]?.let { strokeEntry ->
                downloadFileBytes(token, strokeEntry.id)?.let { bytes ->
                    BookRepository.writeFileAtomically(repository.getPageStrokesFile(bookId, page), bytes)
                }
            }
        }
        // Write book.json last so books are only visible once all page assets are on disk.
        BookRepository.writeFileAtomically(File(bookDir, "book.json"), metaBytes)
        return true
    }

    private suspend fun syncExistingBook(
        token: String,
        localBook: Book,
        folderId: String,
        isBookActive: (String) -> Boolean = { false },
    ): Pair<Boolean, Boolean> {
        val remoteFiles = listFilesInFolder(token, folderId).associateBy { it.name }
        val remoteMetaBytes = remoteFiles["book.json"]?.let { downloadFileBytes(token, it.id) }
        val remoteBook = remoteMetaBytes?.let {
            runCatching { json.decodeFromString<Book>(it.decodeToString()) }.getOrNull()
        }

        var didUpload = false
        var didDownload = false

        val newer = if (remoteBook != null && remoteBook.updatedAt > localBook.updatedAt) remoteBook else localBook
        val copies = mutableMapOf<String, com.jintse.smarthomework.model.BookPage>()

        val localPagesMap = localBook.pages.associateBy { it.id }
        val remotePagesMap = remoteBook?.pages?.associateBy { it.id }.orEmpty()
        val allPageIds = (localPagesMap.keys + remotePagesMap.keys).toList()

        val mergedPages = mutableListOf<com.jintse.smarthomework.model.BookPage>()
        for ((idx, pageId) in allPageIds.withIndex()) {
            if (isBookActive(localBook.id)) return didUpload to didDownload
            val lp = localPagesMap[pageId]
            val rp = remotePagesMap[pageId]
            val basePage = (lp ?: rp)?.copy(index = idx) ?: continue

            // Ensure page image exists both locally and remotely
            val localImg = repository.getPageImageFile(localBook.id, basePage)
            val remoteImg = remoteFiles[basePage.imageFileName]
            if (!localImg.exists() && remoteImg != null) {
                downloadFileBytes(token, remoteImg.id)?.let {
                    if (isBookActive(localBook.id)) return didUpload to didDownload
                    BookRepository.writeFileAtomically(localImg, it)
                    didDownload = true
                }
            } else if (localImg.exists() && remoteImg == null) {
                uploadOrUpdateFile(token, folderId, basePage.imageFileName, "image/jpeg", localImg, null)
                didUpload = true
            }

            // Sync strokes by updatedAt
            val remoteStrokeName = "${basePage.id}.strokes.json"
            val remoteStrokeEntry = remoteFiles[remoteStrokeName]
            val localStrokes = repository.loadPageStrokes(localBook.id, basePage)
            val remoteStrokes = remoteStrokeEntry?.let { entry ->
                downloadFileBytes(token, entry.id)?.let { bytes ->
                    runCatching { json.decodeFromString<PageStrokes>(bytes.decodeToString()) }.getOrNull()
                }
            }

            if (isBookActive(localBook.id)) return didUpload to didDownload

            // Download failed: leave both sides untouched and retry next time.
            if (remoteStrokeEntry != null && remoteStrokes == null) {
                mergedPages += basePage
                continue
            }

            val key = "${localBook.id}/${basePage.id}"
            val base = if (synced.contains(key)) synced.getLong(key, 0L) else null
            val conflict = remoteStrokes != null &&
                isConflict(base, localStrokes, remoteStrokes)

            if (conflict && remoteStrokes != null) {
                // Keep both: local stays on this page, the cloud version becomes a new page.
                val newId = java.util.UUID.randomUUID().toString()
                val copy = basePage.copy(
                    id = newId,
                    imageFileName = "$newId.jpg",
                    strokesFileName = "$newId.json",
                    updatedAt = remoteStrokes.updatedAt,
                    conflict = true,
                )
                val copyImg = repository.getPageImageFile(localBook.id, copy)
                localImg.copyTo(copyImg, overwrite = true)
                val copyStrokes = repository.getPageStrokesFile(localBook.id, copy)
                BookRepository.writeTextAtomically(
                    copyStrokes,
                    json.encodeToString(remoteStrokes.copy(pageId = newId)),
                )
                uploadOrUpdateFile(token, folderId, copy.imageFileName, "image/jpeg", copyImg, null)
                if (uploadOrUpdateFile(token, folderId, "$newId.strokes.json", "application/json", copyStrokes, null)) {
                    markSynced(localBook.id, newId, remoteStrokes.updatedAt)
                }
                copies[basePage.id] = copy
                didDownload = true
            }

            val takeRemote = !conflict && remoteStrokes != null &&
                remoteStrokes.updatedAt != localStrokes.updatedAt &&
                (localStrokes.updatedAt == base ||
                    (remoteStrokes.updatedAt != base && remoteStrokes.updatedAt > localStrokes.updatedAt))

            if (takeRemote && remoteStrokes != null) {
                if (isBookActive(localBook.id)) return didUpload to didDownload
                BookRepository.writeTextAtomically(
                    repository.getPageStrokesFile(localBook.id, basePage),
                    json.encodeToString(remoteStrokes),
                )
                markSynced(localBook.id, basePage.id, remoteStrokes.updatedAt)
                didDownload = true
                mergedPages += basePage.copy(updatedAt = remoteStrokes.updatedAt)
            } else {
                val strokesFile = repository.getPageStrokesFile(localBook.id, basePage)
                if (remoteStrokes?.updatedAt == localStrokes.updatedAt) {
                    markSynced(localBook.id, basePage.id, localStrokes.updatedAt)
                } else if (strokesFile.exists() &&
                    uploadOrUpdateFile(
                        token,
                        folderId,
                        remoteStrokeName,
                        "application/json",
                        strokesFile,
                        remoteStrokeEntry?.id,
                    )
                ) {
                    markSynced(localBook.id, basePage.id, localStrokes.updatedAt)
                    didUpload = true
                }
                mergedPages += basePage.copy(updatedAt = localStrokes.updatedAt)
            }
        }
        if (isBookActive(localBook.id)) return didUpload to didDownload

        val allPages = mergedPages
            .flatMap { listOfNotNull(it, copies[it.id]) }
            .mapIndexed { i, page -> page.copy(index = i) }

        val mergedBook = Book(
            id = localBook.id,
            title = newer.title,
            createdAt = minOf(localBook.createdAt, remoteBook?.createdAt ?: localBook.createdAt),
            updatedAt = maxOf(localBook.updatedAt, remoteBook?.updatedAt ?: localBook.updatedAt),
            pages = allPages,
            category = newer.category,
        )
        repository.saveBook(mergedBook)
        if (didUpload || copies.isNotEmpty() || remoteBook == null || localBook.updatedAt > remoteBook.updatedAt) {
            val metaFile = File(repository.getBookDir(localBook.id), "book.json")
            uploadOrUpdateFile(token, folderId, "book.json", "application/json", metaFile, remoteFiles["book.json"]?.id)
        }
        return didUpload to didDownload
    }

    private fun findOrCreateFolder(token: String, name: String, parentId: String?): String? {
        val existing = listFilesInFolder(token, parentId)
            .firstOrNull { it.mimeType == FOLDER_MIME && it.name == name }
        if (existing != null) return existing.id

        val bodyJson = if (parentId != null) {
            json.encodeToString(DriveChildFolderCreateRequest(name = name, mimeType = FOLDER_MIME, parents = listOf(parentId)))
        } else {
            json.encodeToString(DriveRootFolderCreateRequest(name = name, mimeType = FOLDER_MIME))
        }
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .addHeader("Authorization", "Bearer $token")
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            return runCatching { json.decodeFromString<DriveIdResponse>(body).id }.getOrNull()
        }
    }

    private fun listFilesInFolder(token: String, parentId: String?): List<DriveFileItem> {
        val query = if (parentId != null) {
            "'${escapeDriveQueryLiteral(parentId)}' in parents and trashed = false"
        } else {
            "'root' in parents and trashed = false"
        }
        val encodedQ = URLEncoder.encode(query, "UTF-8")
        val url = "https://www.googleapis.com/drive/v3/files?q=$encodedQ&fields=files(id,name,mimeType)&pageSize=200"
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            return runCatching { json.decodeFromString<DriveFileListResponse>(body).files }
                .getOrDefault(emptyList())
        }
    }

    private fun downloadFileBytes(token: String, fileId: String): ByteArray? {
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.bytes()
        }
    }

    private fun uploadOrUpdateFile(
        token: String,
        parentId: String,
        fileName: String,
        mimeType: String,
        file: File,
        existingFileId: String?,
    ): Boolean {
        val req = if (existingFileId != null) {
            Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files/$existingFileId?uploadType=media")
                .addHeader("Authorization", "Bearer $token")
                .patch(file.asRequestBody(mimeType.toMediaType()))
                .build()
        } else {
            val metadataJson = json.encodeToString(
                DriveFileMetadataRequest(name = fileName, parents = listOf(parentId)),
            )
            val multipart = MultipartBody.Builder()
                .setType("multipart/related".toMediaType())
                .addPart(metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .addPart(file.asRequestBody(mimeType.toMediaType()))
                .build()
            Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart")
                .addHeader("Authorization", "Bearer $token")
                .post(multipart)
                .build()
        }
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw java.io.IOException("上傳 $fileName 失敗（HTTP ${resp.code}）")
            }
            true
        }
    }

    @Serializable
    private data class DriveRootFolderCreateRequest(
        val name: String,
        val mimeType: String,
    )

    @Serializable
    private data class DriveChildFolderCreateRequest(
        val name: String,
        val mimeType: String,
        val parents: List<String>,
    )

    @Serializable
    private data class DriveFileMetadataRequest(
        val name: String,
        val parents: List<String>,
    )

    @Serializable
    private data class DriveIdResponse(val id: String)

    @Serializable
    private data class DriveFileItem(
        val id: String,
        val name: String,
        val mimeType: String = "",
    )

    @Serializable
    private data class DriveFileListResponse(
        val files: List<DriveFileItem> = emptyList(),
    )
}

data class SyncResult(
    val uploaded: Int,
    val downloaded: Int,
    val error: String?,
)

/** True when both devices changed the same page since the last sync. */
internal fun isConflict(base: Long?, local: PageStrokes, remote: PageStrokes): Boolean {
    if (local.strokes == remote.strokes) return false
    if (base == null) return local.strokes.isNotEmpty() && remote.strokes.isNotEmpty()
    return local.updatedAt != base && remote.updatedAt != base
}

/** Escapes backslashes and single quotes for Google Drive API v3 query string literals. */
internal fun escapeDriveQueryLiteral(value: String): String =
    value.replace("\\", "\\\\").replace("'", "\\'")
