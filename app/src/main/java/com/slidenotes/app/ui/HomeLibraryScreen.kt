package com.slidenotes.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidenotes.app.model.LibrarySortField
import com.slidenotes.app.model.NoteFolder
import com.slidenotes.app.model.PageOrientation
import com.slidenotes.app.model.PageTemplate
import com.slidenotes.app.model.RecentDocument
import java.text.Collator
import java.util.Locale
import kotlin.math.roundToInt

private val FOLDER_PRESET_COLORS = listOf(
    0xFF2563EB.toInt(),
    0xFFEA580C.toInt(),
    0xFF16A34A.toInt(),
    0xFF7C3AED.toInt(),
    0xFFDC2626.toInt(),
    0xFF0D9488.toInt()
)

private data class DraggedItem(
    val isFolder: Boolean,
    val id: String,
    val label: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeLibraryScreen(
    isDarkMode: Boolean,
    onToggleDarkMode: () -> Unit,
    isGridView: Boolean,
    onToggleGridView: () -> Unit,
    openTabCount: Int,
    onReturnToTabs: () -> Unit,
    folders: List<NoteFolder>,
    selectedFolderId: String?,
    recentDocs: List<RecentDocument>,
    isLoading: Boolean,
    errorMessage: String?,
    onSelectFolder: (String?) -> Unit,
    onCreateFolder: (name: String, colorArgb: Int, parentId: String?) -> Unit,
    onRenameFolder: (id: String, newName: String) -> Unit,
    onChangeFolderColor: (id: String, colorArgb: Int) -> Unit,
    onMoveFolder: (folderId: String, newParentId: String?) -> Unit,
    onDeleteFolder: (id: String) -> Unit,
    onMoveDocument: (docId: String, folderId: String?) -> Unit,
    onPickFile: () -> Unit,
    onCreateBlankNote: (title: String, template: PageTemplate, orientation: PageOrientation) -> Unit,
    onOpenDemo: () -> Unit,
    onOpenRecent: (RecentDocument) -> Unit,
    onMoveToTrash: (RecentDocument) -> Unit,
    onRestoreFromTrash: (RecentDocument) -> Unit,
    onPermanentDelete: (RecentDocument) -> Unit,
    onEmptyTrash: () -> Unit,
    sortField: LibrarySortField = LibrarySortField.DATE_MODIFIED,
    sortAscending: Boolean = false,
    customFolderOrder: List<String> = emptyList(),
    customDocOrder: List<String> = emptyList(),
    onChangeSort: (LibrarySortField, Boolean) -> Unit = { _, _ -> },
    onUpdateCustomFolderOrder: (List<String>) -> Unit = {},
    onUpdateCustomDocOrder: (List<String>) -> Unit = {},
    driveConnected: Boolean = false,
    driveSyncing: Boolean = false,
    onOpenDriveSync: () -> Unit = {}
) {
    val palette = LocalUiPalette.current
    var showTrashView by remember { mutableStateOf(false) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var isReorderMode by remember { mutableStateOf(false) }
    var showSortDialog by remember { mutableStateOf(false) }
    val selectedDocIds = remember { mutableStateListOf<String>() }
    var showBatchMoveDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showCreateNoteDialog by remember { mutableStateOf(false) }
    var folderToRename by remember { mutableStateOf<NoteFolder?>(null) }
    var folderToRecolor by remember { mutableStateOf<NoteFolder?>(null) }
    var docToMove by remember { mutableStateOf<RecentDocument?>(null) }

    // Drag-and-drop state
    var draggedItem by remember { mutableStateOf<DraggedItem?>(null) }
    var dragFingerPos by remember { mutableStateOf(Offset.Zero) }
    val dropTargets = remember { mutableStateMapOf<String, Rect>() } // key = folderId or "__PARENT__"
    var hoveredTargetKey by remember { mutableStateOf<String?>(null) }

    // Decode & cache cover thumbnails cleanly
    val coverCache = remember { mutableStateMapOf<String, Bitmap?>() }

    val activeDocs = remember(recentDocs) { recentDocs.filterNot { it.isTrashed } }
    val trashedDocs = remember(recentDocs) { recentDocs.filter { it.isTrashed } }

    val activeFolder = folders.firstOrNull { it.id == selectedFolderId }
    val breadcrumbs = remember(folders, selectedFolderId) {
        val chain = mutableListOf<NoteFolder>()
        var cur = activeFolder
        val visited = HashSet<String>()
        while (cur != null && visited.add(cur.id)) {
            chain.add(0, cur)
            cur = folders.firstOrNull { it.id == cur?.parentFolderId }
        }
        chain
    }

    val trCollator = remember { Collator.getInstance(Locale("tr", "TR")) }

    val childFolders = remember(folders, selectedFolderId, sortField, sortAscending, customFolderOrder) {
        val raw = folders.filter { it.parentFolderId == selectedFolderId }
        when (sortField) {
            LibrarySortField.DATE_MODIFIED ->
                if (sortAscending) raw.sortedBy { it.createdAtEpochMs } else raw.sortedByDescending { it.createdAtEpochMs }
            LibrarySortField.TITLE, LibrarySortField.FORMAT -> {
                val sorted = raw.sortedWith { a, b -> trCollator.compare(a.name, b.name) }
                if (sortAscending) sorted else sorted.reversed()
            }
            LibrarySortField.CUSTOM -> {
                val idxMap = customFolderOrder.withIndex().associate { it.value to it.index }
                raw.sortedWith(compareBy<NoteFolder> { idxMap[it.id] ?: Int.MAX_VALUE }.thenBy { it.createdAtEpochMs })
            }
        }
    }

    val visibleDocs = remember(activeDocs, selectedFolderId, sortField, sortAscending, customDocOrder) {
        val raw = if (selectedFolderId == null) activeDocs.filter { it.folderId == null }
        else activeDocs.filter { it.folderId == selectedFolderId }
        when (sortField) {
            LibrarySortField.DATE_MODIFIED ->
                if (sortAscending) raw.sortedBy { it.lastOpenedEpochMs } else raw.sortedByDescending { it.lastOpenedEpochMs }
            LibrarySortField.TITLE -> {
                val sorted = raw.sortedWith { a, b -> trCollator.compare(a.title, b.title) }
                if (sortAscending) sorted else sorted.reversed()
            }
            LibrarySortField.FORMAT -> {
                val sorted = raw.sortedWith { a, b ->
                    val fc = a.format.compareTo(b.format)
                    if (fc != 0) fc else trCollator.compare(a.title, b.title)
                }
                if (sortAscending) sorted else sorted.reversed()
            }
            LibrarySortField.CUSTOM -> {
                val idxMap = customDocOrder.withIndex().associate { it.value to it.index }
                raw.sortedWith(compareBy<RecentDocument> { idxMap[it.documentId] ?: Int.MAX_VALUE }.thenByDescending { it.lastOpenedEpochMs })
            }
        }
    }

    fun moveFolderOrder(folderId: String, delta: Int) {
        val curIds = childFolders.map { it.id }.toMutableList()
        val idx = curIds.indexOf(folderId)
        val target = idx + delta
        if (idx >= 0 && target in curIds.indices) {
            val tmp = curIds[idx]
            curIds[idx] = curIds[target]
            curIds[target] = tmp
            val merged = customFolderOrder.filterNot { it in curIds }.toMutableList()
            merged.addAll(0, curIds)
            if (sortField != LibrarySortField.CUSTOM) {
                onChangeSort(LibrarySortField.CUSTOM, true)
            }
            onUpdateCustomFolderOrder(merged)
        }
    }

    fun moveDocOrder(docId: String, delta: Int) {
        val curIds = visibleDocs.map { it.documentId }.toMutableList()
        val idx = curIds.indexOf(docId)
        val target = idx + delta
        if (idx >= 0 && target in curIds.indices) {
            val tmp = curIds[idx]
            curIds[idx] = curIds[target]
            curIds[target] = tmp
            val merged = customDocOrder.filterNot { it in curIds }.toMutableList()
            merged.addAll(0, curIds)
            if (sortField != LibrarySortField.CUSTOM) {
                onChangeSort(LibrarySortField.CUSTOM, true)
            }
            onUpdateCustomDocOrder(merged)
        }
    }

    // Clear stale drop-target bounds whenever the current folder or visible folder list changes
    LaunchedEffect(selectedFolderId, showTrashView, childFolders) {
        dropTargets.clear()
        hoveredTargetKey = null
    }

    fun updateHoverTarget(rootPos: Offset) {
        val visibleIds = childFolders.mapTo(HashSet()) { it.id }
        val hit = dropTargets.entries.firstOrNull { (key, rect) ->
            val isVisibleTarget = (key == "__PARENT__" && activeFolder != null) || key in visibleIds
            isVisibleTarget && key != draggedItem?.id && rect.contains(rootPos)
        }?.key
        hoveredTargetKey = hit
    }

    fun finishDrag() {
        val item = draggedItem
        val targetKey = hoveredTargetKey
        if (item != null && targetKey != null) {
            val destFolderId = if (targetKey == "__PARENT__") activeFolder?.parentFolderId else targetKey
            if (item.isFolder) {
                onMoveFolder(item.id, destFolderId)
            } else {
                onMoveDocument(item.id, destFolderId)
            }
        }
        draggedItem = null
        hoveredTargetKey = null
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = palette.appBg,
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        when {
                            isReorderMode -> {
                                IconButton(onClick = { isReorderMode = false }) {
                                    Icon(Icons.Default.Check, contentDescription = "Sıralamayı Bitir", tint = palette.accentBlue)
                                }
                            }
                            isSelectionMode -> {
                                IconButton(onClick = {
                                    isSelectionMode = false
                                    selectedDocIds.clear()
                                }) {
                                    Icon(Icons.Default.Close, contentDescription = "Seçimi Kapat", tint = palette.textPrimary)
                                }
                            }
                            showTrashView -> {
                                IconButton(onClick = { showTrashView = false }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri", tint = palette.textPrimary)
                                }
                            }
                            activeFolder != null -> {
                                IconButton(onClick = { onSelectFolder(activeFolder.parentFolderId) }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Üst Klasör", tint = palette.textPrimary)
                                }
                            }
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = when {
                                    isReorderMode -> "Özel Sıralama"
                                    isSelectionMode -> "${selectedDocIds.size} seçildi"
                                    showTrashView -> "Çöp Kutusu"
                                    activeFolder != null -> activeFolder.name
                                    else -> "SlideNotes"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!isSelectionMode) {
                                Text(
                                    text = when {
                                        isReorderMode -> "Oklarla klasör ve belgelerin sırasını değiştirin"
                                        showTrashView -> "${trashedDocs.size} silinmiş belge"
                                        activeFolder != null -> "${childFolders.size} klasör • ${visibleDocs.size} belge"
                                        else -> "PPTX • PPT • PDF • Not Defteri"
                                    },
                                    fontSize = 11.sp,
                                    color = palette.textSecondary
                                )
                            }
                        }
                    },
                    actions = {
                        if (isReorderMode) {
                            FilledTonalButton(
                                onClick = { isReorderMode = false },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.padding(end = 8.dp)
                            ) {
                                Text("Bitti", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else if (isSelectionMode) {
                            IconButton(onClick = {
                                if (selectedDocIds.size == visibleDocs.size) {
                                    selectedDocIds.clear()
                                } else {
                                    selectedDocIds.clear()
                                    selectedDocIds.addAll(visibleDocs.map { it.documentId })
                                }
                            }) {
                                Icon(Icons.Default.SelectAll, contentDescription = "Tümünü Seç", tint = palette.accentBlue)
                            }
                            IconButton(
                                onClick = { if (selectedDocIds.isNotEmpty()) showBatchMoveDialog = true },
                                enabled = selectedDocIds.isNotEmpty()
                            ) {
                                Icon(
                                    Icons.Default.DriveFileMove,
                                    contentDescription = "Seçilenleri Taşı",
                                    tint = if (selectedDocIds.isNotEmpty()) palette.accentBlue else palette.textSecondary
                                )
                            }
                            IconButton(
                                onClick = {
                                    val toTrash = visibleDocs.filter { it.documentId in selectedDocIds }
                                    toTrash.forEach { onMoveToTrash(it) }
                                    selectedDocIds.clear()
                                    isSelectionMode = false
                                },
                                enabled = selectedDocIds.isNotEmpty()
                            ) {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = "Seçilenleri Çöpe Taşı",
                                    tint = if (selectedDocIds.isNotEmpty()) Color(0xFFDC2626) else palette.textSecondary
                                )
                            }
                        } else if (showTrashView) {
                            if (trashedDocs.isNotEmpty()) {
                                TextButton(onClick = onEmptyTrash) {
                                    Text("Çöpü Boşalt", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                }
                            }
                        } else {
                            if (openTabCount > 0) {
                                FilledTonalButton(
                                    onClick = onReturnToTabs,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.padding(end = 4.dp)
                                ) {
                                    Text("Sekmeler ($openTabCount)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (visibleDocs.isNotEmpty()) {
                                IconButton(onClick = {
                                    isSelectionMode = true
                                    selectedDocIds.clear()
                                }) {
                                    Icon(Icons.Default.Checklist, contentDescription = "Çoklu Seç", tint = palette.textSecondary)
                                }
                            }
                            IconButton(onClick = { showTrashView = true }) {
                                BadgedBox(
                                    badge = {
                                        if (trashedDocs.isNotEmpty()) {
                                            Badge(containerColor = Color(0xFFDC2626)) {
                                                Text("${trashedDocs.size}", fontSize = 9.sp, color = Color.White)
                                            }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Çöp Kutusu", tint = palette.textSecondary)
                                }
                            }
                            IconButton(onClick = { showCreateFolderDialog = true }) {
                                Icon(Icons.Default.CreateNewFolder, contentDescription = "Klasör Oluştur", tint = palette.textSecondary)
                            }
                            IconButton(onClick = onOpenDriveSync) {
                                if (driveSyncing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.accentBlue
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (driveConnected) Icons.Default.CloudDone else Icons.Default.CloudQueue,
                                        contentDescription = "Google Drive Eşitleme",
                                        tint = if (driveConnected) palette.accentBlue else palette.textSecondary
                                    )
                                }
                            }
                            IconButton(onClick = { showSortDialog = true }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = "Sırala",
                                    tint = if (sortField == LibrarySortField.CUSTOM) palette.accentBlue else palette.textSecondary
                                )
                            }
                            IconButton(onClick = onToggleGridView) {
                                Icon(
                                    imageVector = if (isGridView) Icons.Default.ViewAgenda else Icons.Default.GridView,
                                    contentDescription = "Görünümü Değiştir",
                                    tint = palette.textSecondary
                                )
                            }
                            IconButton(onClick = onToggleDarkMode) {
                                Icon(
                                    imageVector = if (isDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                                    contentDescription = "Tema",
                                    tint = palette.textSecondary
                                )
                            }
                            IconButton(onClick = onOpenDemo) {
                                Icon(Icons.Default.PlayCircleOutline, contentDescription = "Örnek Sunum", tint = palette.textSecondary)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.cardBg)
                )
            },
            floatingActionButton = {
                if (!showTrashView) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ExtendedFloatingActionButton(
                            onClick = { showCreateNoteDialog = true },
                            containerColor = palette.cardBg,
                            contentColor = palette.accentBlue,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Default.NoteAdd, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Yeni Sayfa", fontWeight = FontWeight.SemiBold)
                        }
                        ExtendedFloatingActionButton(
                            onClick = onPickFile,
                            containerColor = palette.accentBlue,
                            contentColor = Color.White,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Dosya Aç", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        ) { padding ->
            if (showTrashView) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    if (trashedDocs.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(48.dp))
                                Spacer(Modifier.height(8.dp))
                                Text("Çöp kutusu boş.", color = palette.textSecondary, fontSize = 14.sp)
                            }
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(trashedDocs, key = { it.documentId }) { doc ->
                                val bmp = rememberCoverBitmap(doc.thumbnailPath, coverCache)
                                Surface(
                                    color = palette.cardBg,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, palette.hairline),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(width = 52.dp, height = 40.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color.White)
                                                .border(0.5.dp, palette.hairline, RoundedCornerShape(6.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (bmp != null) {
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = doc.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(Icons.Default.Description, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(20.dp))
                                            }
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(doc.title, color = palette.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(buildDocSubtitle(doc), color = palette.textSecondary, fontSize = 11.sp)
                                        }
                                        IconButton(onClick = { onRestoreFromTrash(doc) }) {
                                            Icon(Icons.Default.RestoreFromTrash, contentDescription = "Geri Yükle", tint = palette.accentBlue)
                                        }
                                        IconButton(onClick = { onPermanentDelete(doc) }) {
                                            Icon(Icons.Default.DeleteForever, contentDescription = "Kalıcı Sil", tint = Color(0xFFDC2626))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp)
            ) {
                // ─── BREADCRUMBS (when inside nested folders) ────────
                if (breadcrumbs.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 10.dp)
                    ) {
                        Text(
                            "Ana Klasör",
                            color = palette.accentBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable { onSelectFolder(null) }
                        )
                        breadcrumbs.forEach { crumb ->
                            Text("  ›  ", color = palette.textSecondary, fontSize = 12.sp)
                            Text(
                                crumb.name,
                                color = if (crumb.id == selectedFolderId) palette.textPrimary else palette.accentBlue,
                                fontSize = 12.sp,
                                fontWeight = if (crumb.id == selectedFolderId) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.clickable { onSelectFolder(crumb.id) }
                            )
                        }
                    }
                }

                // ─── DROP ZONE FOR PARENT FOLDER (while dragging inside subfolder) ───
                if (draggedItem != null && activeFolder != null) {
                    val isHovered = hoveredTargetKey == "__PARENT__"
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = if (isHovered) palette.accentBlueSoft else palette.cardBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            width = if (isHovered) 2.dp else 1.dp,
                            color = if (isHovered) palette.accentBlue else palette.hairline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                dropTargets["__PARENT__"] = coords.boundsInRoot()
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Icon(Icons.Default.DriveFolderUpload, contentDescription = null, tint = palette.accentBlue)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Üst Klasöre Taşımak İçin Buraya Bırakın",
                                color = palette.accentBlue,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                } else {
                    dropTargets.remove("__PARENT__")
                }

                if (isLoading) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = palette.cardBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Belge açılıyor...", color = palette.textPrimary, fontSize = 13.sp)
                        }
                    }
                }

                if (errorMessage != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = Color(0xFFFEF2F2),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(errorMessage, color = Color(0xFFB91C1C), fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                    }
                }

                // ─── FOLDERS ROW (supports nested subfolders & drag-drop targets!) ───
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (activeFolder == null) "Klasörler" else "Alt Klasörler",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = palette.textSecondary
                    )
                    TextButton(
                        onClick = { showCreateFolderDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("+ Yeni Klasör", fontSize = 12.sp)
                    }
                }

                if (childFolders.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(childFolders, key = { it.id }) { folder ->
                            val docCount = activeDocs.count { it.folderId == folder.id }
                            val subCount = folders.count { it.parentFolderId == folder.id }
                            val isDropHovered = hoveredTargetKey == folder.id
                            var menuExpanded by remember { mutableStateOf(false) }
                            var folderBounds by remember { mutableStateOf(Rect.Zero) }

                            Surface(
                                color = if (isDropHovered) palette.accentBlueSoft else palette.cardBg,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(
                                    width = if (isDropHovered) 2.5.dp else 1.dp,
                                    color = if (isDropHovered) palette.accentBlue else palette.hairline
                                ),
                                modifier = Modifier
                                    .width(152.dp)
                                    .onGloballyPositioned { coords ->
                                        val rect = coords.boundsInRoot()
                                        folderBounds = rect
                                        dropTargets[folder.id] = rect
                                    }
                                    .pointerInput(folder.id) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { localOffset ->
                                                draggedItem = DraggedItem(true, folder.id, folder.name)
                                                dragFingerPos = folderBounds.topLeft + localOffset
                                                updateHoverTarget(dragFingerPos)
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragFingerPos += dragAmount
                                                updateHoverTarget(dragFingerPos)
                                            },
                                            onDragEnd = { finishDrag() },
                                            onDragCancel = {
                                                draggedItem = null
                                                hoveredTargetKey = null
                                            }
                                        )
                                    }
                                    .clickable { onSelectFolder(folder.id) }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            Icons.Default.Folder,
                                            contentDescription = null,
                                            tint = Color(folder.colorArgb),
                                            modifier = Modifier.size(28.dp)
                                        )
                                        if (isReorderMode) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                IconButton(
                                                    onClick = { moveFolderOrder(folder.id, -1) },
                                                    modifier = Modifier.size(26.dp)
                                                ) {
                                                    Icon(Icons.Default.ChevronLeft, contentDescription = "Sola al", tint = palette.accentBlue, modifier = Modifier.size(18.dp))
                                                }
                                                IconButton(
                                                    onClick = { moveFolderOrder(folder.id, 1) },
                                                    modifier = Modifier.size(26.dp)
                                                ) {
                                                    Icon(Icons.Default.ChevronRight, contentDescription = "Sağa al", tint = palette.accentBlue, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        } else {
                                            Box {
                                                IconButton(
                                                    onClick = { menuExpanded = true },
                                                    modifier = Modifier.size(24.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Default.MoreVert,
                                                        contentDescription = "Klasör seçenekleri",
                                                        tint = palette.textSecondary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                DropdownMenu(
                                                    expanded = menuExpanded,
                                                    onDismissRequest = { menuExpanded = false }
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text("Yeniden Adlandır") },
                                                        onClick = {
                                                            menuExpanded = false
                                                            folderToRename = folder
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Rengi Değiştir") },
                                                        onClick = {
                                                            menuExpanded = false
                                                            folderToRecolor = folder
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Klasörü Sil", color = Color(0xFFDC2626)) },
                                                        onClick = {
                                                            menuExpanded = false
                                                            onDeleteFolder(folder.id)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        folder.name,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (subCount > 0) "$subCount klasör • $docCount belge" else "$docCount belge",
                                        fontSize = 11.sp,
                                        color = palette.textSecondary
                                    )
                                }
                            }
                        }
                    }
                } else if (activeFolder == null) {
                    Surface(
                        color = palette.cardBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showCreateFolderDialog = true }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = null, tint = palette.textSecondary)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "Klasör oluşturun — belgeleri sürükleyip bırakarak düzenleyebilirsiniz",
                                color = palette.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // ─── DOCUMENTS HEADER ────────────────────────────────
                Spacer(Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (activeFolder == null) "Belgeler" else "${activeFolder.name} Belgeleri",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = palette.textSecondary
                    )
                    if (visibleDocs.isNotEmpty() && childFolders.isNotEmpty()) {
                        Text(
                            "Taşımak için basılı tutup sürükleyin",
                            fontSize = 11.sp,
                            color = palette.textSecondary
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                // ─── DOCUMENTS (GRID vs LIST) ────────────────────────
                if (visibleDocs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Default.Description,
                                contentDescription = null,
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (activeFolder == null)
                                    "Henüz belge yok.\n'Yeni Sayfa' veya 'Dosya Aç' ile başlayın."
                                else
                                    "Bu klasörde henüz belge yok.\nBelge açabilir veya buraya sürükleyip bırakabilirsiniz.",
                                color = palette.textSecondary,
                                fontSize = 13.sp
                            )
                        }
                    }
                } else if (isGridView) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 156.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 90.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(visibleDocs, key = { it.documentId }) { doc ->
                            val bmp = rememberCoverBitmap(doc.thumbnailPath, coverCache)
                            val isSelected = doc.documentId in selectedDocIds
                            var cardBounds by remember { mutableStateOf(Rect.Zero) }
                            var menuExpanded by remember { mutableStateOf(false) }

                            Surface(
                                color = if (isSelected) palette.accentBlueSoft else palette.cardBg,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) palette.accentBlue else palette.hairline
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onGloballyPositioned { cardBounds = it.boundsInRoot() }
                                    .pointerInput(doc.documentId, isSelectionMode) {
                                        if (!isSelectionMode) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { localOffset ->
                                                    draggedItem = DraggedItem(false, doc.documentId, doc.title)
                                                    dragFingerPos = cardBounds.topLeft + localOffset
                                                    updateHoverTarget(dragFingerPos)
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragFingerPos += dragAmount
                                                    updateHoverTarget(dragFingerPos)
                                                },
                                                onDragEnd = { finishDrag() },
                                                onDragCancel = {
                                                    draggedItem = null
                                                    hoveredTargetKey = null
                                                }
                                            )
                                        }
                                    }
                                    .clickable {
                                        if (isSelectionMode) {
                                            if (isSelected) selectedDocIds.remove(doc.documentId)
                                            else selectedDocIds.add(doc.documentId)
                                        } else {
                                            onOpenRecent(doc)
                                        }
                                    }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    // Real cover page preview + selection checkbox overlay!
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(112.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.White)
                                            .border(0.5.dp, palette.hairline, RoundedCornerShape(8.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp.asImageBitmap(),
                                                contentDescription = doc.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                Icons.Default.Description,
                                                contentDescription = null,
                                                tint = Color(0xFF94A3B8),
                                                modifier = Modifier.size(34.dp)
                                            )
                                        }
                                        if (isSelectionMode) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .padding(6.dp)
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isSelected) palette.accentBlue else Color.White.copy(alpha = 0.85f))
                                                    .border(1.5.dp, if (isSelected) palette.accentBlue else Color(0xFF94A3B8), CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (isSelected) {
                                                    Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        }
                                        if (isReorderMode) {
                                            Surface(
                                                color = palette.cardBg.copy(alpha = 0.92f),
                                                shape = RoundedCornerShape(10.dp),
                                                shadowElevation = 3.dp,
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(4.dp)
                                            ) {
                                                Row {
                                                    IconButton(
                                                        onClick = { moveDocOrder(doc.documentId, -1) },
                                                        modifier = Modifier.size(28.dp)
                                                    ) {
                                                        Icon(Icons.Default.ChevronLeft, contentDescription = "Öne al", tint = palette.accentBlue, modifier = Modifier.size(18.dp))
                                                    }
                                                    IconButton(
                                                        onClick = { moveDocOrder(doc.documentId, 1) },
                                                        modifier = Modifier.size(28.dp)
                                                    ) {
                                                        Icon(Icons.Default.ChevronRight, contentDescription = "Arkaya al", tint = palette.accentBlue, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                doc.title,
                                                color = palette.textPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                buildDocSubtitle(doc),
                                                color = palette.textSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Box {
                                            IconButton(
                                                onClick = { menuExpanded = true },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(Icons.Default.MoreVert, contentDescription = "Seçenekler", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                                            }
                                            DropdownMenu(
                                                expanded = menuExpanded,
                                                onDismissRequest = { menuExpanded = false }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Klasöre Taşı") },
                                                    onClick = {
                                                        menuExpanded = false
                                                        docToMove = doc
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Çöp Kutusuna Taşı", color = Color(0xFFDC2626)) },
                                                    onClick = {
                                                        menuExpanded = false
                                                        onMoveToTrash(doc)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 90.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(visibleDocs, key = { it.documentId }) { doc ->
                            val bmp = rememberCoverBitmap(doc.thumbnailPath, coverCache)
                            val isSelected = doc.documentId in selectedDocIds
                            var cardBounds by remember { mutableStateOf(Rect.Zero) }
                            var menuExpanded by remember { mutableStateOf(false) }

                            Surface(
                                color = if (isSelected) palette.accentBlueSoft else palette.cardBg,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) palette.accentBlue else palette.hairline
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onGloballyPositioned { cardBounds = it.boundsInRoot() }
                                    .pointerInput(doc.documentId, isSelectionMode) {
                                        if (!isSelectionMode) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { localOffset ->
                                                    draggedItem = DraggedItem(false, doc.documentId, doc.title)
                                                    dragFingerPos = cardBounds.topLeft + localOffset
                                                    updateHoverTarget(dragFingerPos)
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragFingerPos += dragAmount
                                                    updateHoverTarget(dragFingerPos)
                                                },
                                                onDragEnd = { finishDrag() },
                                                onDragCancel = {
                                                    draggedItem = null
                                                    hoveredTargetKey = null
                                                }
                                            )
                                        }
                                    }
                                    .clickable {
                                        if (isSelectionMode) {
                                            if (isSelected) selectedDocIds.remove(doc.documentId)
                                            else selectedDocIds.add(doc.documentId)
                                        } else {
                                            onOpenRecent(doc)
                                        }
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    if (isSelectionMode) {
                                        Box(
                                            modifier = Modifier
                                                .padding(end = 10.dp)
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(if (isSelected) palette.accentBlue else Color.Transparent)
                                                .border(1.5.dp, if (isSelected) palette.accentBlue else Color(0xFF94A3B8), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isSelected) {
                                                Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    }
                                    // Real cover page preview thumbnail!
                                    Box(
                                        modifier = Modifier
                                            .size(width = 58.dp, height = 44.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.White)
                                            .border(0.5.dp, palette.hairline, RoundedCornerShape(8.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp.asImageBitmap(),
                                                contentDescription = doc.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(Icons.Default.Description, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(22.dp))
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            doc.title,
                                            color = palette.textPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            buildDocSubtitle(doc),
                                            color = palette.textSecondary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isReorderMode) {
                                        Row {
                                            IconButton(
                                                onClick = { moveDocOrder(doc.documentId, -1) },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Yukarı al", tint = palette.accentBlue)
                                            }
                                            IconButton(
                                                onClick = { moveDocOrder(doc.documentId, 1) },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Aşağı al", tint = palette.accentBlue)
                                            }
                                        }
                                    } else {
                                        Box {
                                            IconButton(onClick = { menuExpanded = true }) {
                                                Icon(Icons.Default.MoreVert, contentDescription = "Seçenekler", tint = palette.textSecondary)
                                            }
                                            DropdownMenu(
                                                expanded = menuExpanded,
                                                onDismissRequest = { menuExpanded = false }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Klasöre Taşı") },
                                                    onClick = {
                                                        menuExpanded = false
                                                        docToMove = doc
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Çöp Kutusuna Taşı", color = Color(0xFFDC2626)) },
                                                    onClick = {
                                                        menuExpanded = false
                                                        onMoveToTrash(doc)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }

        // ─── FLOATING DRAG GHOST PILL ────────────────────────────────
        draggedItem?.let { item ->
            Surface(
                color = palette.accentBlue,
                contentColor = Color.White,
                shape = RoundedCornerShape(14.dp),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (dragFingerPos.x - 80f).roundToInt(),
                            (dragFingerPos.y - 70f).roundToInt()
                        )
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(
                        if (item.isFolder) Icons.Default.Folder else Icons.Default.Description,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        item.label,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    // ─── NEW BLANK NOTEBOOK WITH TEMPLATE & ORIENTATION PICKER ──────
    if (showCreateNoteDialog) {
        PageTemplatePickerDialog(
            dialogTitle = "Yeni Not Defteri",
            askNoteTitle = true,
            onDismiss = { showCreateNoteDialog = false },
            onConfirm = { title, template, orientation ->
                showCreateNoteDialog = false
                onCreateBlankNote(title, template, orientation)
            }
        )
    }

    // ─── CREATE FOLDER DIALOG (WITH FULL COLOR PICKER!) ──────────────
    // ─── SORTING & CUSTOM ORDER DIALOG (Samsung Notes style) ─────────
    if (showSortDialog) {
        AlertDialog(
            onDismissRequest = { showSortDialog = false },
            title = { Text("Sıralama Ölçütü", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        LibrarySortField.DATE_MODIFIED to "Değiştirilme tarihi",
                        LibrarySortField.TITLE to "Başlık (Alfabetik)",
                        LibrarySortField.FORMAT to "Dosya türü",
                        LibrarySortField.CUSTOM to "Özel sıralama"
                    ).forEach { (field, label) ->
                        val selected = sortField == field
                        Surface(
                            color = if (selected) palette.accentBlueSoft else Color.Transparent,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onChangeSort(field, sortAscending)
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = { onChangeSort(field, sortAscending) }
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    label,
                                    color = if (selected) palette.accentBlue else palette.textPrimary,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }

                    if (sortField != LibrarySortField.CUSTOM) {
                        HorizontalDivider(color = palette.hairline)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FilterChip(
                                selected = !sortAscending,
                                onClick = { onChangeSort(sortField, false) },
                                label = {
                                    Text(
                                        if (sortField == LibrarySortField.DATE_MODIFIED) "Yeniden eskiye" else "Z → A (Azalan)",
                                        fontSize = 12.sp
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = sortAscending,
                                onClick = { onChangeSort(sortField, true) },
                                label = {
                                    Text(
                                        if (sortField == LibrarySortField.DATE_MODIFIED) "Eskiden yeniye" else "A → Z (Artan)",
                                        fontSize = 12.sp
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        HorizontalDivider(color = palette.hairline)
                        FilledTonalButton(
                            onClick = {
                                showSortDialog = false
                                isReorderMode = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Özel Sıralamayı Düzenle")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSortDialog = false }) {
                    Text("Tamam")
                }
            }
        )
    }

    if (showCreateFolderDialog) {
        var name by remember { mutableStateOf("") }
        var selectedColor by remember { mutableIntStateOf(FOLDER_PRESET_COLORS[0]) }
        var showFolderCustomColor by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            title = {
                Text(
                    if (activeFolder == null) "Yeni Klasör" else "${activeFolder.name} İçine Klasör",
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Klasör adı") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        FOLDER_PRESET_COLORS.forEach { c ->
                            Box(
                                modifier = Modifier
                                    .size(if (selectedColor == c) 30.dp else 26.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .border(
                                        width = if (selectedColor == c) 2.5.dp else 0.dp,
                                        color = if (selectedColor == c) palette.textPrimary else Color.Transparent,
                                        shape = CircleShape
                                    )
                                    .clickable { selectedColor = c }
                            )
                        }
                        // Rainbow custom color picker button!
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.sweepGradient(
                                        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                                    )
                                )
                                .border(1.5.dp, Color.White, CircleShape)
                                .clickable { showFolderCustomColor = true }
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Özel Renk", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreateFolder(name, selectedColor, selectedFolderId)
                            showCreateFolderDialog = false
                        }
                    }
                ) { Text("Oluştur") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) { Text("İptal") }
            }
        )

        if (showFolderCustomColor) {
            ColorPickerDialog(
                initialColorArgb = selectedColor,
                onDismiss = { showFolderCustomColor = false },
                onColorSelected = { chosen ->
                    selectedColor = chosen
                    showFolderCustomColor = false
                }
            )
        }
    }

    // ─── RECOLOR EXISTING FOLDER DIALOG ──────────────────────────────
    folderToRecolor?.let { folder ->
        ColorPickerDialog(
            initialColorArgb = folder.colorArgb,
            onDismiss = { folderToRecolor = null },
            onColorSelected = { chosen ->
                onChangeFolderColor(folder.id, chosen)
                folderToRecolor = null
            }
        )
    }

    // ─── RENAME FOLDER DIALOG ────────────────────────────────────────
    folderToRename?.let { folder ->
        var newName by remember(folder.id) { mutableStateOf(folder.name) }
        AlertDialog(
            onDismissRequest = { folderToRename = null },
            title = { Text("Klasörü Yeniden Adlandır") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newName.isNotBlank()) {
                            onRenameFolder(folder.id, newName)
                            folderToRename = null
                        }
                    }
                ) { Text("Kaydet") }
            },
            dismissButton = {
                TextButton(onClick = { folderToRename = null }) { Text("İptal") }
            }
        )
    }

    // ─── BATCH MOVE SELECTED DOCUMENTS DIALOG ────────────────────────
    if (showBatchMoveDialog) {
        AlertDialog(
            onDismissRequest = { showBatchMoveDialog = false },
            title = { Text("${selectedDocIds.size} Belgeyi Klasöre Taşı", fontWeight = FontWeight.SemiBold) },
            text = {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.heightIn(max = 320.dp)
                ) {
                    item {
                        Surface(
                            color = palette.appBg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedDocIds.toList().forEach { id -> onMoveDocument(id, null) }
                                    selectedDocIds.clear()
                                    isSelectionMode = false
                                    showBatchMoveDialog = false
                                }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                                Icon(Icons.Default.Home, contentDescription = null, tint = palette.textSecondary)
                                Spacer(Modifier.width(10.dp))
                                Text("Ana Klasör", color = palette.textPrimary)
                            }
                        }
                    }
                    items(folders, key = { it.id }) { f ->
                        Surface(
                            color = palette.appBg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedDocIds.toList().forEach { id -> onMoveDocument(id, f.id) }
                                    selectedDocIds.clear()
                                    isSelectionMode = false
                                    showBatchMoveDialog = false
                                }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                                Icon(Icons.Default.Folder, contentDescription = null, tint = Color(f.colorArgb))
                                Spacer(Modifier.width(10.dp))
                                Text(f.name, color = palette.textPrimary)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBatchMoveDialog = false }) { Text("Kapat") }
            }
        )
    }

    // ─── MOVE DOCUMENT DIALOG ────────────────────────────────────────
    docToMove?.let { doc ->
        AlertDialog(
            onDismissRequest = { docToMove = null },
            title = { Text("Klasöre Taşı", fontWeight = FontWeight.SemiBold) },
            text = {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.heightIn(max = 320.dp)
                ) {
                    item {
                        Surface(
                            color = if (doc.folderId == null) palette.accentBlueSoft else palette.appBg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onMoveDocument(doc.documentId, null)
                                    docToMove = null
                                }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                                Icon(Icons.Default.Home, contentDescription = null, tint = palette.textSecondary)
                                Spacer(Modifier.width(10.dp))
                                Text("Ana Klasör", color = palette.textPrimary)
                            }
                        }
                    }
                    items(folders, key = { it.id }) { f ->
                        val parentName = folders.firstOrNull { it.id == f.parentFolderId }?.name
                        Surface(
                            color = if (doc.folderId == f.id) palette.accentBlueSoft else palette.appBg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onMoveDocument(doc.documentId, f.id)
                                    docToMove = null
                                }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                                Icon(Icons.Default.Folder, contentDescription = null, tint = Color(f.colorArgb))
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(f.name, color = palette.textPrimary)
                                    if (parentName != null) {
                                        Text("$parentName içinde", color = palette.textSecondary, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { docToMove = null }) { Text("Kapat") }
            }
        )
    }
}

private fun buildDocSubtitle(doc: RecentDocument): String {
    val fmtLabel = when (doc.format) {
        "NOTE" -> "NOT"
        else -> doc.format
    }
    val unit = if (doc.format == "PDF" || doc.format == "NOTE") "sayfa" else "slayt"
    val noteTag = if (doc.hasAnnotations) " • Notlu" else ""
    return "$fmtLabel • ${doc.slideCount} $unit$noteTag"
}

@Composable
private fun rememberCoverBitmap(
    path: String?,
    cache: MutableMap<String, Bitmap?>
): Bitmap? {
    if (path.isNullOrBlank()) return null
    return remember(path) {
        cache.getOrPut(path) {
            try {
                BitmapFactory.decodeFile(path)
            } catch (_: Exception) {
                null
            }
        }
    }
}
