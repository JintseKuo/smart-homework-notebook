package com.jintse.smarthomework.ui.writer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.jintse.smarthomework.data.BookRepository
import com.jintse.smarthomework.model.Book
import com.jintse.smarthomework.model.InkStroke
import com.jintse.smarthomework.model.PageStrokes
import com.jintse.smarthomework.model.PenColor
import com.jintse.smarthomework.model.PenThickness
import com.jintse.smarthomework.model.WritingTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ReaderWriterScreen(
    book: Book,
    repository: BookRepository,
    onBack: () -> Unit,
    onAddPages: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var currentPageIndex by remember(book.id) { mutableIntStateOf(0) }
    val safeIndex = currentPageIndex.coerceIn(0, (book.pages.size - 1).coerceAtLeast(0))
    val currentPage = book.pages.getOrNull(safeIndex)
    val prevPage = book.pages.getOrNull(safeIndex - 1)
    val nextPage = book.pages.getOrNull(safeIndex + 1)

    var activeTool by remember { mutableStateOf(WritingTool.PEN) }
    var activeColor by remember { mutableStateOf(PenColor.BLACK) }
    var activeThickness by remember { mutableStateOf(PenThickness.MEDIUM) }
    var readOnlyMode by remember { mutableStateOf(false) }
    var stylusOnlyMode by remember { mutableStateOf(true) }
    var toolbarVisible by remember { mutableStateOf(true) }
    var inkViewRef by remember { mutableStateOf<InkPageView?>(null) }

    val prefs = LocalContext.current.getSharedPreferences("guide", 0)
    var showGuide by remember { mutableStateOf(!prefs.getBoolean("reader_seen", false)) }
    if (showGuide) {
        val close = {
            showGuide = false
            prefs.edit().putBoolean("reader_seen", true).apply()
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("操作說明") },
            text = {
                Text(
                    "✏️ S Pen：書寫（按住側鍵可擦除）\n" +
                        "📖 手指左右滑動：翻書特效翻頁（含防誤觸，拉動不夠長會自動彈回）\n" +
                        "🔍 雙指縮放、點兩下放大；放大時拖曳是移動\n" +
                        "🔒 鎖定後：點左右邊緣也能翻頁\n" +
                        "✋ 開啟手指書寫時，需鎖定才能滑動翻頁\n" +
                        "↔️ 工具列太長時可左右捲動",
                )
            },
            confirmButton = { TextButton(onClick = close) { Text("知道了") } },
        )
    }

    // 3-page window cache (prev, current, next) so book-flip animation reveals real adjacent pages immediately.
    val bitmapCache = remember(book.id) { mutableStateMapOf<String, Bitmap>() }
    val strokesCache = remember(book.id) { mutableStateMapOf<String, List<InkStroke>>() }

    val undoStack = remember { mutableStateListOf<List<InkStroke>>() }
    val redoStack = remember { mutableStateListOf<List<InkStroke>>() }

    // Clear undo/redo history only when the active page itself changes
    LaunchedEffect(book.id, currentPage?.id) {
        undoStack.clear()
        redoStack.clear()
    }

    // Preload current, previous, and next page bitmaps & strokes whenever the 3-page window changes
    LaunchedEffect(book.id, currentPage?.id, prevPage?.id, nextPage?.id) {
        val windowPages = listOfNotNull(currentPage, nextPage, prevPage)
        val keepIds = windowPages.map { it.id }.toSet()

        for (page in windowPages) {
            if (!bitmapCache.containsKey(page.id)) {
                val imageFile = repository.getPageImageFile(book.id, page)
                val decoded = decodeScaledBitmap(imageFile, maxDim = 2400)
                if (decoded != null) {
                    bitmapCache[page.id] = decoded
                }
            }
            if (!strokesCache.containsKey(page.id)) {
                strokesCache[page.id] = repository.loadPageStrokes(book.id, page).strokes
            }
        }

        // Evict pages outside the 3-page window
        val toEvict = bitmapCache.keys.filter { it !in keepIds }
        for (id in toEvict) {
            val removed = bitmapCache.remove(id)
            if (removed != null && !removed.isRecycled) {
                removed.recycle()
            }
        }
        val strokesToEvict = strokesCache.keys.filter { it !in keepIds }
        for (id in strokesToEvict) {
            strokesCache.remove(id)
        }
    }

    DisposableEffect(book.id) {
        onDispose {
            bitmapCache.values.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            bitmapCache.clear()
            strokesCache.clear()
        }
    }

    val pageBitmap = currentPage?.let { bitmapCache[it.id] }
    val currentStrokes = currentPage?.let { strokesCache[it.id] }.orEmpty()
    val prevPageBitmap = prevPage?.let { bitmapCache[it.id] }
    val prevPageStrokes = prevPage?.let { strokesCache[it.id] }.orEmpty()
    val nextPageBitmap = nextPage?.let { bitmapCache[it.id] }
    val nextPageStrokes = nextPage?.let { strokesCache[it.id] }.orEmpty()

    fun commitStrokes(newStrokes: List<InkStroke>, pushUndo: Boolean = true) {
        val page = currentPage ?: return
        if (pushUndo) {
            undoStack.add(currentStrokes)
            if (undoStack.size > 40) undoStack.removeAt(0)
            redoStack.clear()
        }
        strokesCache[page.id] = newStrokes
        scope.launch {
            repository.savePageStrokes(
                bookId = book.id,
                page = page,
                pageStrokes = PageStrokes(pageId = page.id, strokes = newStrokes),
            )
        }
    }

    fun requestAnimatedPageTurn(delta: Int) {
        val next = (safeIndex + delta).coerceIn(0, (book.pages.size - 1).coerceAtLeast(0))
        if (next == safeIndex) return
        val view = inkViewRef
        if (view != null) {
            view.animatePageTurn(delta)
        } else {
            currentPageIndex = next
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF3EFE8)),
    ) {
        if (currentPage == null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "這本書還沒有頁面，點右上角相機新增課本頁面",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color(0xFF5D574F),
                )
            }
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    InkPageView(ctx).also { inkViewRef = it }
                },
                update = { view ->
                    inkViewRef = view
                    if (view.pageBitmap !== pageBitmap) {
                        view.pageBitmap = pageBitmap
                    }
                    view.strokes = currentStrokes
                    view.prevPageBitmap = prevPageBitmap
                    view.prevPageStrokes = prevPageStrokes
                    view.nextPageBitmap = nextPageBitmap
                    view.nextPageStrokes = nextPageStrokes
                    view.canGoPrev = safeIndex > 0
                    view.canGoNext = safeIndex < book.pages.lastIndex
                    view.activeTool = activeTool
                    view.activeColor = activeColor
                    view.activeThickness = activeThickness
                    view.readOnlyMode = readOnlyMode
                    view.stylusOnlyMode = stylusOnlyMode
                    view.onStrokesChanged = { updated ->
                        commitStrokes(updated, pushUndo = true)
                    }
                    view.onPageSwipe = { delta ->
                        val next = (safeIndex + delta).coerceIn(0, (book.pages.size - 1).coerceAtLeast(0))
                        if (next != safeIndex) {
                            currentPageIndex = next
                        }
                    }
                },
            )
        }

        // Minimalist floating toolbar
        AnimatedVisibility(
            visible = toolbarVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFAFFFFFF),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Left: Back & Page Navigation
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回書櫃",
                            )
                        }
                        TextButton(onClick = { showGuide = true }) { Text("說明") }
                        Text(
                            text = book.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(120.dp),
                        )
                        IconButton(
                            onClick = { requestAnimatedPageTurn(-1) },
                            enabled = safeIndex > 0,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "上一頁",
                            )
                        }
                        Text(
                            text = if (book.pages.isEmpty()) "0/0" else "${safeIndex + 1}/${book.pages.size}" +
                                if (currentPage?.conflict == true) "（衝突副本）" else "",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        IconButton(
                            onClick = { requestAnimatedPageTurn(1) },
                            enabled = safeIndex < book.pages.lastIndex,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "下一頁",
                            )
                        }
                    }

                    // Center: Simple Pen, Colors, Thickness, Eraser, Undo/Redo
                    if (!readOnlyMode) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            // Pen button
                            ToolPillButton(
                                selected = activeTool == WritingTool.PEN,
                                onClick = { activeTool = WritingTool.PEN },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Default.Create,
                                        contentDescription = "書寫筆",
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                label = "筆",
                            )

                            if (activeTool == WritingTool.PEN) {
                                // 4 simple pen colors
                                PenColor.entries.forEach { preset ->
                                    val selected = activeColor == preset
                                    Box(
                                        modifier = Modifier
                                            .size(if (selected) 26.dp else 22.dp)
                                            .clip(CircleShape)
                                            .background(Color(preset.argb))
                                            .then(
                                                if (selected) {
                                                    Modifier.border(2.5.dp, Color(0xFFFFB300), CircleShape)
                                                } else {
                                                    Modifier.border(1.dp, Color(0x33000000), CircleShape)
                                                },
                                            )
                                            .clickable { activeColor = preset },
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                // 3 simple thicknesses
                                PenThickness.entries.forEach { thick ->
                                    val selected = activeThickness == thick
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) Color(0xFFE3F2FD) else Color.Transparent)
                                            .clickable { activeThickness = thick },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size((thick.previewDp * 1.8f).dp)
                                                .clip(CircleShape)
                                                .background(Color(activeColor.argb)),
                                        )
                                    }
                                }
                            }

                            // Eraser button
                            ToolPillButton(
                                selected = activeTool == WritingTool.ERASER,
                                onClick = { activeTool = WritingTool.ERASER },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixNormal,
                                        contentDescription = "橡皮擦",
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                label = "擦",
                            )

                            IconButton(
                                onClick = {
                                    if (undoStack.isNotEmpty()) {
                                        redoStack.add(currentStrokes)
                                        val prev = undoStack.removeAt(undoStack.lastIndex)
                                        commitStrokes(prev, pushUndo = false)
                                    }
                                },
                                enabled = undoStack.isNotEmpty(),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "復原")
                            }
                            IconButton(
                                onClick = {
                                    if (redoStack.isNotEmpty()) {
                                        undoStack.add(currentStrokes)
                                        val next = redoStack.removeAt(redoStack.lastIndex)
                                        commitStrokes(next, pushUndo = false)
                                    }
                                },
                                enabled = redoStack.isNotEmpty(),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "重做")
                            }
                        }
                    } else {
                        Text(
                            text = "純閱讀模式（已鎖定書寫）",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color(0xFF1565C0),
                        )
                    }

                    // Right: Read-only lock, Stylus-only toggle, Add Page, Fullscreen
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { readOnlyMode = !readOnlyMode }) {
                            Icon(
                                imageVector = if (readOnlyMode) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = if (readOnlyMode) "解除閱讀鎖定" else "純閱讀鎖定",
                                tint = if (readOnlyMode) Color(0xFF1565C0) else Color(0xFF444444),
                            )
                        }
                        IconButton(onClick = { stylusOnlyMode = !stylusOnlyMode }) {
                            Icon(
                                imageVector = Icons.Default.TouchApp,
                                contentDescription = if (stylusOnlyMode) "目前僅S Pen書寫" else "目前可用手指書寫",
                                tint = if (stylusOnlyMode) Color(0xFF888888) else Color(0xFF2E7D32),
                            )
                        }
                        IconButton(onClick = onAddPages) {
                            Icon(Icons.Default.AddAPhoto, contentDescription = "掃描新增頁面")
                        }
                        IconButton(onClick = { toolbarVisible = false }) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "隱藏工具列")
                        }
                    }
                }
            }
        }

        // Small restore pill when toolbar is hidden
        if (!toolbarVisible) {
            Surface(
                shape = CircleShape,
                color = Color(0xDDFFFFFF),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp),
            ) {
                IconButton(onClick = { toolbarVisible = true }) {
                    Icon(Icons.Default.FullscreenExit, contentDescription = "顯示工具列")
                }
            }
        }
    }
}

@Composable
private fun ToolPillButton(
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    label: String,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) Color(0xFFDCEBFF) else Color(0xFFF2F2F2),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}

private suspend fun decodeScaledBitmap(file: File, maxDim: Int): Bitmap? =
    withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }
