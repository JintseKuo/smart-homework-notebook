package com.jintse.smarthomework

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.jintse.smarthomework.data.BookRepository
import com.jintse.smarthomework.importer.DocumentImporter
import com.jintse.smarthomework.model.Book
import com.jintse.smarthomework.scanner.DocumentScannerHelper
import com.jintse.smarthomework.sync.GoogleDriveSyncManager
import com.jintse.smarthomework.ui.bookshelf.BookshelfScreen
import com.jintse.smarthomework.ui.bookshelf.DriveUiState
import com.jintse.smarthomework.ui.writer.ReaderWriterScreen
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicReference

class MainActivity : ComponentActivity() {

    /** Files shared into the app (e.g. from Samsung Notes) waiting to be imported. */
    private val sharedUris = mutableStateOf<List<Uri>>(emptyList())

    private val syncTick = mutableStateOf(0)

    override fun onStart() {
        super.onStart()
        syncTick.value++
    }

    override fun onStop() {
        super.onStop()
        syncTick.value++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShareIntent(intent)
    }

    private fun readShareIntent(intent: Intent) {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java),
            )
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    .orEmpty()
            else -> emptyList()
        }
        // content:// only, so another app cannot point us at our own private files.
        val safe = uris.filter { it.scheme == "content" }
        if (safe.isNotEmpty()) sharedUris.value = safe
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val repository = BookRepository(File(filesDir, "books"))
        val driveSyncManager = GoogleDriveSyncManager(applicationContext, repository)
        val importer = DocumentImporter(applicationContext)
        if (savedInstanceState == null) readShareIntent(intent)

        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                var books by remember { mutableStateOf<List<Book>>(emptyList()) }
                var activeBook by remember { mutableStateOf<Book?>(null) }
                val activeBookIdRef = remember { AtomicReference<String?>(null) }
                var syncPending by remember { mutableStateOf(false) }

                // Pending scanned URIs waiting for a book title
                var pendingNewBookUris by remember { mutableStateOf<List<Uri>?>(null) }
                // Target book ID when adding pages to an existing book
                var appendTargetBookId by remember { mutableStateOf<String?>(null) }

                var importing by remember { mutableStateOf(false) }
                var importTargetBookId by remember { mutableStateOf<String?>(null) }
                var importWorkDir by remember { mutableStateOf<File?>(null) }
                var importTitle by remember { mutableStateOf<String?>(null) }

                var driveState by remember {
                    mutableStateOf(
                        DriveUiState(
                            signedInEmail = driveSyncManager.getSignedInAccount()?.email,
                        ),
                    )
                }

                suspend fun refreshBooks(keepActiveId: String? = activeBook?.id) {
                    val loaded = repository.listBooks()
                    books = loaded
                    if (keepActiveId != null) {
                        activeBook = loaded.find { it.id == keepActiveId }
                    }
                }

                fun runDriveSync() {
                    val account = driveSyncManager.getSignedInAccount() ?: return
                    if (driveState.isSyncing) {
                        syncPending = true
                        return
                    }
                    driveState = driveState.copy(isSyncing = true, statusMessage = "正在與 Google Drive 同步...")
                    scope.launch {
                        var finalMessage = driveState.statusMessage
                        try {
                            val result = runCatching {
                                driveSyncManager.syncAll(account) { bookId ->
                                    activeBookIdRef.get() == bookId
                                }
                            }.getOrElse {
                                com.jintse.smarthomework.sync.SyncResult(0, 0, "同步失敗：${it.localizedMessage}")
                            }
                            refreshBooks()
                            finalMessage = if (result.error != null) {
                                result.error
                            } else {
                                "同步完成：上傳 ${result.uploaded} 本、下載 ${result.downloaded} 本"
                            }
                        } finally {
                            driveState = driveState.copy(isSyncing = false, statusMessage = finalMessage)
                            if (syncPending && activeBook == null) {
                                syncPending = false
                                runDriveSync()
                            }
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    refreshBooks(keepActiveId = null)
                }

                fun toast(message: String) {
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                }

                fun startImport(uris: List<Uri>, targetBookId: String?) {
                    if (importing) {
                        toast("上一個匯入還在處理中")
                        return
                    }
                    importing = true
                    scope.launch {
                        val result = importer.import(uris)
                        if (result.pages.isEmpty()) {
                            result.workDir.deleteRecursively()
                            toast("匯入失敗：請從 Samsung Notes 匯出 PDF 或圖片")
                        } else {
                            if (result.failedCount > 0) {
                                toast("有 ${result.failedCount} 個檔案無法匯入")
                            }
                            val pageUris = result.pages.map { Uri.fromFile(it) }
                            if (targetBookId != null) {
                                repository.appendPagesFromStreams(
                                    targetBookId,
                                    pageUris.map { uri -> { contentResolver.openInputStream(uri) } },
                                )
                                result.workDir.deleteRecursively()
                                refreshBooks()
                                toast("已新增 ${pageUris.size} 頁")
                            } else {
                                importWorkDir?.deleteRecursively()
                                importWorkDir = result.workDir
                                importTitle = result.suggestedTitle
                                pendingNewBookUris = pageUris
                            }
                        }
                        importing = false
                    }
                }

                val importLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenMultipleDocuments(),
                ) { uris ->
                    val target = importTargetBookId
                    importTargetBookId = null
                    if (uris.isNotEmpty()) startImport(uris, target)
                }

                fun launchImport(targetBookId: String?) {
                    importTargetBookId = targetBookId
                    importLauncher.launch(arrayOf("application/pdf", "image/*"))
                }

                val incoming = sharedUris.value
                LaunchedEffect(incoming) {
                    if (incoming.isNotEmpty()) {
                        sharedUris.value = emptyList()
                        startImport(incoming, null)
                    }
                }

                // Auto sync on the bookshelf only, so an open page is never overwritten:
                // app start/resume/leave, and after closing a book.
                val tick = syncTick.value
                LaunchedEffect(tick, activeBook?.id) {
                    if (activeBook == null) runDriveSync()
                }

                val scannerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartIntentSenderForResult(),
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        val uris = DocumentScannerHelper.extractScannedPageUris(result.data)
                        if (uris.isNotEmpty()) {
                            val targetId = appendTargetBookId
                            if (targetId != null) {
                                appendTargetBookId = null
                                scope.launch {
                                    val streams = uris.map { uri ->
                                        { contentResolver.openInputStream(uri) }
                                    }
                                    repository.appendPagesFromStreams(targetId, streams)
                                    refreshBooks(keepActiveId = targetId)
                                }
                            } else {
                                importTitle = null
                                pendingNewBookUris = uris
                            }
                        }
                    } else {
                        appendTargetBookId = null
                    }
                }

                val signInLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult(),
                ) { result ->
                    val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
                    runCatching { task.result }.onSuccess { account ->
                        driveState = driveState.copy(
                            signedInEmail = account.email,
                            statusMessage = "已登入 ${account.email}",
                        )
                        runDriveSync()
                    }.onFailure { e ->
                        val apiEx = e as? com.google.android.gms.common.api.ApiException
                        val detail = when (apiEx?.statusCode) {
                            10 -> "尚未設定 OAuth 用戶端 ID 或簽章 SHA-1 不符（錯誤碼 10），請於 Google Cloud Console 設定 Android OAuth 2.0（套件 com.smart.homeworknotebook）"
                            12501 -> "已取消 Google 登入"
                            else -> e.localizedMessage ?: "請確認 OAuth 設定"
                        }
                        driveState = driveState.copy(
                            statusMessage = "Google 登入未完成：$detail",
                        )
                    }
                }

                fun launchScanner(targetBookId: String?) {
                    appendTargetBookId = targetBookId
                    DocumentScannerHelper.getStartScanIntentSender(
                        activity = this@MainActivity,
                        onReady = { intentSender ->
                            scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                        },
                        onError = { e ->
                            appendTargetBookId = null
                            Toast.makeText(
                                this@MainActivity,
                                "無法啟動掃描器：${e.localizedMessage}",
                                Toast.LENGTH_LONG,
                            ).show()
                        },
                    )
                }

                val openedBook = activeBook
                if (openedBook != null) {
                    val closeBook: () -> Unit = {
                        scope.launch {
                            activeBookIdRef.set(null)
                            refreshBooks(keepActiveId = null)
                            activeBook = null
                        }
                    }
                    BackHandler(onBack = closeBook)
                    ReaderWriterScreen(
                        book = openedBook,
                        repository = repository,
                        onBack = closeBook,
                        onAddPages = { launchScanner(openedBook.id) },
                    )
                } else {
                    BookshelfScreen(
                        books = books,
                        repository = repository,
                        driveState = driveState,
                        onOpenBook = { book ->
                            activeBookIdRef.set(book.id)
                            activeBook = book
                        },
                        onSetCategory = { book, category ->
                            scope.launch {
                                repository.setCategory(book.id, category)
                                refreshBooks(keepActiveId = null)
                                runDriveSync()
                            }
                        },
                        onScanNewBook = { launchScanner(targetBookId = null) },
                        onAddPagesToBook = { book -> launchScanner(targetBookId = book.id) },
                        onImportNewBook = { launchImport(targetBookId = null) },
                        onImportToBook = { book -> launchImport(targetBookId = book.id) },
                        onRenameBook = { book, newTitle ->
                            scope.launch {
                                repository.renameBook(book.id, newTitle)
                                refreshBooks(keepActiveId = null)
                            }
                        },
                        onDeleteBook = { book ->
                            scope.launch {
                                repository.deleteBook(book.id)
                                refreshBooks(keepActiveId = null)
                            }
                        },
                        onDriveAction = {
                            val account = driveSyncManager.getSignedInAccount()
                            if (account == null) {
                                signInLauncher.launch(driveSyncManager.getSignInIntent())
                            } else {
                                runDriveSync()
                            }
                        },
                        onDriveSignOut = {
                            scope.launch {
                                driveSyncManager.signOut()
                                driveState = DriveUiState(statusMessage = "已登出 Google 帳號")
                            }
                        },
                    )
                }

                if (importing) {
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("匯入中…") },
                        text = { CircularProgressIndicator() },
                        confirmButton = {},
                    )
                }

                // Dialog to name newly scanned book
                pendingNewBookUris?.let { uris ->
                    val defaultName = remember(uris) {
                        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("MM/dd"))
                        importTitle ?: "課本練習 $today"
                    }
                    var titleText by remember(uris) { mutableStateOf(defaultName) }
                    AlertDialog(
                        onDismissRequest = {
                            pendingNewBookUris = null
                            importWorkDir?.deleteRecursively()
                        },
                        title = { Text("建立新練習本（共 ${uris.size} 頁）") },
                        text = {
                            OutlinedTextField(
                                value = titleText,
                                onValueChange = { titleText = it },
                                singleLine = true,
                                label = { Text("書名（例如：數學課本、國語習作）") },
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    val captured = uris
                                    pendingNewBookUris = null
                                    val workDir = importWorkDir
                                    importWorkDir = null
                                    scope.launch {
                                        val streams = captured.map { uri ->
                                            { contentResolver.openInputStream(uri) }
                                        }
                                        val created = repository.createBookFromStreams(titleText, streams)
                                        workDir?.deleteRecursively()
                                        activeBookIdRef.set(created.id)
                                        refreshBooks(keepActiveId = created.id)
                                    }
                                },
                            ) { Text("建立並開始寫字") }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    pendingNewBookUris = null
                                    importWorkDir?.deleteRecursively()
                                },
                            ) { Text("取消") }
                        },
                    )
                }
            }
        }
    }
}
