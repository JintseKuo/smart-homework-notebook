package com.jintse.smarthomework.ui.bookshelf

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.jintse.smarthomework.data.BookRepository
import com.jintse.smarthomework.model.Book
import java.io.File

data class DriveUiState(
    val signedInEmail: String? = null,
    val isSyncing: Boolean = false,
    val statusMessage: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    books: List<Book>,
    repository: BookRepository,
    driveState: DriveUiState,
    onOpenBook: (Book) -> Unit,
    onSetCategory: (Book, String) -> Unit,
    onScanNewBook: () -> Unit,
    onAddPagesToBook: (Book) -> Unit,
    onImportNewBook: () -> Unit,
    onImportToBook: (Book) -> Unit,
    onRenameBook: (Book, String) -> Unit,
    onDeleteBook: (Book) -> Unit,
    onDriveAction: () -> Unit,
    onDriveSignOut: () -> Unit,
) {
    var categorizingBook by remember { mutableStateOf<Book?>(null) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }
    var renamingBook by remember { mutableStateOf<Book?>(null) }
    var deletingBook by remember { mutableStateOf<Book?>(null) }
    var showDriveMenu by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Color(0xFFF6F3EC),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFFF6F3EC),
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.MenuBook,
                            contentDescription = null,
                            tint = Color(0xFF1565C0),
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "智慧練習本",
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                actions = {
                    Box {
                        OutlinedButton(
                            onClick = {
                                if (driveState.signedInEmail == null) {
                                    onDriveAction()
                                } else {
                                    showDriveMenu = true
                                }
                            },
                            enabled = !driveState.isSyncing,
                            modifier = Modifier.padding(end = 12.dp),
                        ) {
                            if (driveState.isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("同步中...")
                            } else if (driveState.signedInEmail == null) {
                                Icon(
                                    imageVector = Icons.Default.CloudOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("連接 Google 雲端")
                            } else {
                                Icon(
                                    imageVector = Icons.Default.CloudDone,
                                    contentDescription = null,
                                    tint = Color(0xFF2E7D32),
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("雲端同步")
                            }
                        }

                        DropdownMenu(
                            expanded = showDriveMenu,
                            onDismissRequest = { showDriveMenu = false },
                        ) {
                            driveState.signedInEmail?.let { email ->
                                DropdownMenuItem(
                                    text = { Text(email, color = Color(0xFF666666)) },
                                    onClick = {},
                                    enabled = false,
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("立即與 Google Drive 同步") },
                                leadingIcon = {
                                    Icon(Icons.Default.CloudSync, contentDescription = null)
                                },
                                onClick = {
                                    showDriveMenu = false
                                    onDriveAction()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("登出 Google 帳號") },
                                onClick = {
                                    showDriveMenu = false
                                    onDriveSignOut()
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExtendedFloatingActionButton(
                    onClick = onImportNewBook,
                    containerColor = Color.White,
                    contentColor = Color(0xFF1565C0),
                    text = { Text("匯入 PDF／圖片", fontWeight = FontWeight.SemiBold) },
                    icon = { Icon(Icons.Default.MenuBook, contentDescription = null) },
                )
                ExtendedFloatingActionButton(
                    onClick = onScanNewBook,
                    containerColor = Color(0xFF1565C0),
                    contentColor = Color.White,
                    icon = { Icon(Icons.Default.AddAPhoto, contentDescription = null) },
                    text = { Text("掃描新課本", fontWeight = FontWeight.SemiBold) },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!driveState.statusMessage.isNullOrBlank()) {
                Text(
                    text = driveState.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF455A64),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }

            if (books.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.MenuBook,
                            contentDescription = null,
                            tint = Color(0xFFB0BEC5),
                            modifier = Modifier.size(72.dp),
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "書櫃目前是空的",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF37474F),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "用手機拍課本頁面、自動裁切邊緣做成練習本，\n再用平板的 S Pen 直接書寫作答。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF607D8B),
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(onClick = onScanNewBook) {
                            Icon(Icons.Default.AddAPhoto, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("開始掃描第一本課本")
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 180.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    books.groupBy { it.category }.toSortedMap().forEach { (name, shelf) ->
                    item(key = "shelf:$name", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = (if (name in collapsed) "▶ " else "▼ ") +
                                "${name.ifEmpty { "未分類" }}（${shelf.size}）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFFE3D5BD), RoundedCornerShape(8.dp))
                                .clickable {
                                    collapsed = if (name in collapsed) collapsed - name else collapsed + name
                                }
                                .padding(12.dp),
                        )
                    }
                    items(if (name in collapsed) emptyList() else shelf, key = { it.id }) { book ->
                        val coverFile = book.pages.firstOrNull()?.let {
                            repository.getPageImageFile(book.id, it)
                        }
                        BookCard(
                            book = book,
                            coverFile = coverFile,
                            onClick = { onOpenBook(book) },
                            onAddPages = { onAddPagesToBook(book) },
                            onImport = { onImportToBook(book) },
                            onRename = { renamingBook = book },
                            onDelete = { deletingBook = book },
                            onCategory = { categorizingBook = book },
                        )
                    }
                    }
                }
            }
        }
    }

    categorizingBook?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.category) }
        AlertDialog(
            onDismissRequest = { categorizingBook = null },
            title = { Text("設定分類") },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        label = { Text("分類名稱（留空為未分類）") },
                    )
                    books.map { it.category }.filter { it.isNotEmpty() }.distinct().take(8).forEach {
                        TextButton(onClick = { text = it }) { Text(it) }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSetCategory(target, text)
                        categorizingBook = null
                    },
                ) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { categorizingBook = null }) { Text("取消") }
            },
        )
    }

    renamingBook?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renamingBook = null },
            title = { Text("重新命名課本") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("課本名稱") },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameBook(target, text)
                        renamingBook = null
                    },
                ) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { renamingBook = null }) { Text("取消") }
            },
        )
    }

    deletingBook?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingBook = null },
            title = { Text("刪除課本？") },
            text = { Text("確定要刪除「${target.title}」及上面的所有書寫筆跡嗎？") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteBook(target)
                        deletingBook = null
                    },
                ) { Text("刪除") }
            },
            dismissButton = {
                TextButton(onClick = { deletingBook = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun BookCard(
    book: Book,
    coverFile: File?,
    onClick: () -> Unit,
    onAddPages: () -> Unit,
    onImport: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onCategory: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .background(Color(0xFFECE8DF))
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (coverFile != null && coverFile.exists()) {
                    AsyncImage(
                        model = coverFile,
                        contentDescription = book.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.MenuBook,
                        contentDescription = null,
                        tint = Color(0xFF90A4AE),
                        modifier = Modifier.size(48.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${book.pages.size} 頁",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF607D8B),
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "更多選項",
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("掃描新增頁面") },
                            onClick = {
                                menuExpanded = false
                                onAddPages()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("匯入 PDF／圖片") },
                            onClick = {
                                menuExpanded = false
                                onImport()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("設定分類") },
                            onClick = {
                                menuExpanded = false
                                onCategory()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("重新命名") },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("刪除", color = Color(0xFFD32F2F)) },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}
