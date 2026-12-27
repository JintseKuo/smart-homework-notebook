package com.jintse.smarthomework

import android.app.Activity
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
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.jintse.smarthomework.data.BookRepository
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

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val repository = BookRepository(File(filesDir, "books"))
        val driveSyncManager = GoogleDriveSyncManager(applicationContext, repository)

        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                var books by remember { mutableStateOf<List<Book>>(emptyList()) }
                var activeBook by remember { mutableStateOf<Book?>(null) }

                // Pending scanned URIs waiting for a book title
                var pendingNewBookUris by remember { mutableStateOf<List<Uri>?>(null) }
                // Target book ID when adding pages to an existing book
                var appendTargetBookId by remember { mutableStateOf<String?>(null) }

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
                    scope.launch {
                        driveState = driveState.copy(isSyncing = true, statusMessage = "正在與 Google Drive 同步...")
                        val result = driveSyncManager.syncAll(account)
                        refreshBooks()
                        val msg = if (result.error != null) {
                            result.error
                        } else {
                            "同步完成：上傳 ${result.uploaded} 本、下載 ${result.downloaded} 本"
                        }
                        driveState = driveState.copy(isSyncing = false, statusMessage = msg)
                    }
                }

                LaunchedEffect(Unit) {
                    refreshBooks(keepActiveId = null)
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
                    BackHandler {
                        scope.launch {
                            refreshBooks(keepActiveId = null)
                            activeBook = null
                        }
                    }
                    ReaderWriterScreen(
                        book = openedBook,
                        repository = repository,
                        onBack = {
                            scope.launch {
                                refreshBooks(keepActiveId = null)
                                activeBook = null
                            }
                        },
                        onAddPages = { launchScanner(openedBook.id) },
                    )
                } else {
                    BookshelfScreen(
                        books = books,
                        repository = repository,
                        driveState = driveState,
                        onOpenBook = { book -> activeBook = book },
                        onScanNewBook = { launchScanner(targetBookId = null) },
                        onAddPagesToBook = { book -> launchScanner(targetBookId = book.id) },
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

                // Dialog to name newly scanned book
                pendingNewBookUris?.let { uris ->
                    val defaultName = remember(uris) {
                        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("MM/dd"))
                        "課本練習 $today"
                    }
                    var titleText by remember(uris) { mutableStateOf(defaultName) }
                    AlertDialog(
                        onDismissRequest = { pendingNewBookUris = null },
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
                                    scope.launch {
                                        val streams = captured.map { uri ->
                                            { contentResolver.openInputStream(uri) }
                                        }
                                        val created = repository.createBookFromStreams(titleText, streams)
                                        refreshBooks(keepActiveId = created.id)
                                    }
                                },
                            ) { Text("建立並開始寫字") }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingNewBookUris = null }) { Text("取消") }
                        },
                    )
                }
            }
        }
    }
}
