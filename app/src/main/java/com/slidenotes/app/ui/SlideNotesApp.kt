package com.slidenotes.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.slidenotes.app.model.*
import com.slidenotes.app.parser.PresentationLoader
import com.slidenotes.app.renderer.SlideBitmapCache
import com.slidenotes.app.storage.AnnotationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PEN_COLORS = listOf(
    0xFF0F172A.toInt(), // Black/Slate
    0xFF1D4ED8.toInt(), // Blue
    0xFFDC2626.toInt(), // Red
    0xFF15803D.toInt(), // Green
    0xFF7C3AED.toInt(), // Purple
    0xFFEA580C.toInt(), // Orange
    0xFFFFFFFF.toInt()  // White (for dark slides)
)

private val HIGHLIGHTER_COLORS = listOf(
    0xFFFDE047.toInt(), // Yellow
    0xFF86EFAC.toInt(), // Green
    0xFF93C5FD.toInt(), // Blue
    0xFFF9A8D4.toInt(), // Pink
    0xFFFDBA74.toInt()  // Orange
)

@Composable
fun SlideNotesApp(incomingUri: Uri?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { AnnotationStore(context) }

    var presentation by remember { mutableStateOf<Presentation?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var recentDocs by remember { mutableStateOf(store.loadRecentDocuments()) }

    fun openFromUri(uri: Uri) {
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                val fileName = resolveDisplayName(context, uri)
                val loaded = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        PresentationLoader.load(stream, fileName, uri.toString())
                    } ?: throw IllegalStateException("Dosya açılamadı.")
                }
                store.recordRecentDocument(
                    RecentDocument(
                        documentId = loaded.id,
                        title = loaded.title,
                        uriString = uri.toString(),
                        format = loaded.format.name,
                        slideCount = loaded.slides.size,
                        lastOpenedEpochMs = System.currentTimeMillis(),
                        hasAnnotations = store.hasAnnotations(loaded.id)
                    )
                )
                recentDocs = store.loadRecentDocuments()
                presentation = loaded
            } catch (e: Exception) {
                errorMessage = e.message ?: "Sunum açılırken bir hata oluştu."
            } finally {
                isLoading = false
            }
        }
    }

    // Open file if launched via ACTION_VIEW intent
    LaunchedEffect(incomingUri) {
        if (incomingUri != null) {
            openFromUri(incomingUri)
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            openFromUri(uri)
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF38BDF8),
            secondary = Color(0xFFF97316),
            background = Color(0xFF0B1120),
            surface = Color(0xFF111827),
            surfaceVariant = Color(0xFF1E293B)
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val activePres = presentation
            if (activePres == null) {
                HomeScreen(
                    recentDocs = recentDocs,
                    isLoading = isLoading,
                    errorMessage = errorMessage,
                    onPickFile = {
                        filePicker.launch(
                            arrayOf(
                                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                                "application/vnd.ms-powerpoint",
                                "*/*"
                            )
                        )
                    },
                    onOpenDemo = {
                        val demo = PresentationLoader.createDemoPresentation()
                        presentation = demo
                    },
                    onOpenRecent = { doc ->
                        if (doc.uriString == "demo://builtin") {
                            presentation = PresentationLoader.createDemoPresentation()
                        } else {
                            openFromUri(Uri.parse(doc.uriString))
                        }
                    },
                    onRemoveRecent = { doc ->
                        store.removeRecentDocument(doc.documentId)
                        recentDocs = store.loadRecentDocuments()
                    }
                )
            } else {
                PresentationEditorScreen(
                    presentation = activePres,
                    store = store,
                    onBack = {
                        recentDocs = store.loadRecentDocuments()
                        presentation = null
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    recentDocs: List<RecentDocument>,
    isLoading: Boolean,
    errorMessage: String?,
    onPickFile: () -> Unit,
    onOpenDemo: () -> Unit,
    onOpenRecent: (RecentDocument) -> Unit,
    onRemoveRecent: (RecentDocument) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Draw,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("SlideNotes", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                            Text(
                                "PPT / PPTX Animasyon & S Pen Not Defteri",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF111827))
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp)
        ) {
            // Hero Action Card
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        "Sunumları PDF'e Çevirmeden Açın",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "PPTX ve PPT dosyalarındaki animasyonları adım adım oynatın, S Pen veya kalemle üzerine not alın, fosforlu kalemle işaretleyin.",
                        fontSize = 13.sp,
                        color = Color(0xFFCBD5E1)
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = onPickFile,
                            enabled = !isLoading,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("PPT / PPTX Aç", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onOpenDemo,
                            enabled = !isLoading,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.PlayCircleOutline, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Örnek Sunum")
                        }
                    }
                }
            }

            if (isLoading) {
                Spacer(Modifier.height(16.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Sunum ayrıştırılıyor...", color = Color(0xFFCBD5E1))
                }
            }

            if (errorMessage != null) {
                Spacer(Modifier.height(12.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF450A0A)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        color = Color(0xFFFCA5A5),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            Spacer(Modifier.height(22.dp))
            Text(
                "Son Açılan Sunumlar",
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = Color(0xFFE2E8F0)
            )
            Spacer(Modifier.height(10.dp))

            if (recentDocs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Henüz sunum açılmadı.\nYukarıdan bir .pptx veya .ppt dosyası seçin.",
                        color = Color(0xFF64748B),
                        fontSize = 14.sp
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(recentDocs, key = { it.documentId }) { doc ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenRecent(doc) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (doc.format == "PPTX") Color(0xFFEA580C) else Color(0xFFD97706)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        doc.format,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        doc.title,
                                        color = Color.White,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "${doc.slideCount} slayt",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 12.sp
                                        )
                                        if (doc.hasAnnotations) {
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                "• Notlu",
                                                color = Color(0xFF38BDF8),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                                IconButton(onClick = { onRemoveRecent(doc) }) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = "Listeden kaldır",
                                        tint = Color(0xFF64748B)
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

@Composable
private fun PresentationEditorScreen(
    presentation: Presentation,
    store: AnnotationStore,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val bitmapCache = remember(presentation.id) { SlideBitmapCache(presentation.media) }
    DisposableEffect(presentation.id) {
        onDispose { bitmapCache.clear() }
    }

    // Load saved annotations for this presentation
    val savedData = remember(presentation.id) { store.loadAnnotations(presentation.id) }
    var currentSlideIndex by remember(presentation.id) {
        mutableIntStateOf((savedData?.lastSlideIndex ?: 0).coerceIn(0, (presentation.slides.size - 1).coerceAtLeast(0)))
    }

    // Strokes per slide + Undo/Redo stacks per slide
    val strokesBySlide = remember(presentation.id) {
        mutableStateMapOf<Int, List<InkStroke>>().apply {
            savedData?.slides?.forEach { (idx, list) -> put(idx, list) }
        }
    }
    val undoStack = remember(presentation.id) { mutableStateMapOf<Int, List<List<InkStroke>>>() }
    val redoStack = remember(presentation.id) { mutableStateMapOf<Int, List<List<InkStroke>>>() }

    // Animation state
    var animationModeEnabled by remember { mutableStateOf(true) }
    var completedSteps by remember(currentSlideIndex) { mutableIntStateOf(0) }
    var activeStepIndex by remember(currentSlideIndex) { mutableIntStateOf(-1) }
    val animProgress = remember { Animatable(1f) }

    // Tool & S Pen state
    var currentTool by remember { mutableStateOf(DrawingTool.PEN) }
    var penColor by remember { mutableIntStateOf(PEN_COLORS[1]) }
    var highlighterColor by remember { mutableIntStateOf(HIGHLIGHTER_COLORS[0]) }
    var penWidthRatio by remember { mutableFloatStateOf(0.0042f) }
    var highlighterWidthRatio by remember { mutableFloatStateOf(0.024f) }
    var stylusOnlyMode by remember { mutableStateOf(false) } // False by default so works with both finger & S Pen immediately; 1-tap toggle to S Pen Palm Rejection!
    var showStyleSheet by remember { mutableStateOf(false) }
    var showSlideList by remember { mutableStateOf(false) }
    var currentZoom by remember { mutableFloatStateOf(1f) }
    var stageViewRef by remember { mutableStateOf<SlideStageView?>(null) }

    val currentSlide = presentation.slides.getOrNull(currentSlideIndex) ?: return
    val currentStrokes = strokesBySlide[currentSlideIndex].orEmpty()
    val totalAnimSteps = currentSlide.animationSteps.size

    fun persistNow() {
        scope.launch(Dispatchers.IO) {
            store.saveAnnotations(
                documentId = presentation.id,
                title = presentation.title,
                lastSlideIndex = currentSlideIndex,
                slides = strokesBySlide.toMap()
            )
        }
    }

    fun updateCurrentSlideStrokes(newStrokes: List<InkStroke>) {
        val prev = strokesBySlide[currentSlideIndex].orEmpty()
        undoStack[currentSlideIndex] = (undoStack[currentSlideIndex].orEmpty() + listOf(prev)).takeLast(40)
        redoStack[currentSlideIndex] = emptyList()
        strokesBySlide[currentSlideIndex] = newStrokes
        persistNow()
    }

    fun undo() {
        val stack = undoStack[currentSlideIndex].orEmpty()
        if (stack.isEmpty()) return
        val cur = strokesBySlide[currentSlideIndex].orEmpty()
        redoStack[currentSlideIndex] = redoStack[currentSlideIndex].orEmpty() + listOf(cur)
        strokesBySlide[currentSlideIndex] = stack.last()
        undoStack[currentSlideIndex] = stack.dropLast(1)
        persistNow()
    }

    fun redo() {
        val stack = redoStack[currentSlideIndex].orEmpty()
        if (stack.isEmpty()) return
        val cur = strokesBySlide[currentSlideIndex].orEmpty()
        undoStack[currentSlideIndex] = undoStack[currentSlideIndex].orEmpty() + listOf(cur)
        strokesBySlide[currentSlideIndex] = stack.last()
        redoStack[currentSlideIndex] = stack.dropLast(1)
        persistNow()
    }

    fun playNextAnimationOrSlide() {
        if (animationModeEnabled && completedSteps < totalAnimSteps) {
            val stepToPlay = completedSteps
            val duration = currentSlide.animationSteps.getOrNull(stepToPlay)
                ?.effects?.maxOfOrNull { it.durationMs } ?: 450
            activeStepIndex = stepToPlay
            completedSteps = stepToPlay + 1
            scope.launch {
                animProgress.snapTo(0f)
                animProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = duration, easing = LinearEasing)
                )
                activeStepIndex = -1
            }
        } else if (currentSlideIndex < presentation.slides.lastIndex) {
            currentSlideIndex++
            stageViewRef?.resetZoom()
            persistNow()
        }
    }

    fun playPrevAnimationOrSlide() {
        if (animationModeEnabled && completedSteps > 0) {
            activeStepIndex = -1
            completedSteps = (completedSteps - 1).coerceAtLeast(0)
        } else if (currentSlideIndex > 0) {
            currentSlideIndex--
            stageViewRef?.resetZoom()
            persistNow()
        }
    }

    val activeColor = if (currentTool == DrawingTool.HIGHLIGHTER) highlighterColor else penColor

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1120))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // ─── TOP SAMSUNG NOTES-STYLE TOOLBAR ─────────────────────────────
        Surface(
            color = Color(0xFF111827),
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                IconButton(onClick = {
                    persistNow()
                    onBack()
                }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri", tint = Color.White)
                }

                IconButton(onClick = { showSlideList = !showSlideList }) {
                    Icon(Icons.Default.ViewList, contentDescription = "Slaytlar", tint = Color(0xFF94A3B8))
                }

                // Divider
                Box(
                    Modifier
                        .height(24.dp)
                        .width(1.dp)
                        .background(Color(0xFF334155))
                )
                Spacer(Modifier.width(6.dp))

                // Drawing tools
                ToolButton(
                    icon = Icons.Default.Edit,
                    label = "Kalem",
                    selected = currentTool == DrawingTool.PEN,
                    tint = if (currentTool == DrawingTool.PEN) Color(penColor) else Color(0xFFCBD5E1),
                    onClick = {
                        if (currentTool == DrawingTool.PEN) showStyleSheet = !showStyleSheet
                        else currentTool = DrawingTool.PEN
                    }
                )
                ToolButton(
                    icon = Icons.Default.Brush,
                    label = "Dolma",
                    selected = currentTool == DrawingTool.FOUNTAIN_PEN,
                    tint = if (currentTool == DrawingTool.FOUNTAIN_PEN) Color(penColor) else Color(0xFFCBD5E1),
                    onClick = {
                        if (currentTool == DrawingTool.FOUNTAIN_PEN) showStyleSheet = !showStyleSheet
                        else currentTool = DrawingTool.FOUNTAIN_PEN
                    }
                )
                ToolButton(
                    icon = Icons.Default.BorderColor,
                    label = "Fosforlu",
                    selected = currentTool == DrawingTool.HIGHLIGHTER,
                    tint = if (currentTool == DrawingTool.HIGHLIGHTER) Color(highlighterColor) else Color(0xFFCBD5E1),
                    onClick = {
                        if (currentTool == DrawingTool.HIGHLIGHTER) showStyleSheet = !showStyleSheet
                        else currentTool = DrawingTool.HIGHLIGHTER
                    }
                )
                ToolButton(
                    icon = Icons.Default.AutoFixNormal,
                    label = "Silgi",
                    selected = currentTool == DrawingTool.ERASER,
                    tint = if (currentTool == DrawingTool.ERASER) Color(0xFFFCA5A5) else Color(0xFFCBD5E1),
                    onClick = { currentTool = DrawingTool.ERASER }
                )
                ToolButton(
                    icon = Icons.Default.Highlight,
                    label = "Lazer",
                    selected = currentTool == DrawingTool.LASER,
                    tint = if (currentTool == DrawingTool.LASER) Color(0xFFEF4444) else Color(0xFFCBD5E1),
                    onClick = { currentTool = DrawingTool.LASER }
                )

                Spacer(Modifier.width(6.dp))
                // Color dot shortcut
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(activeColor))
                        .border(2.dp, Color.White, CircleShape)
                        .clickable { showStyleSheet = !showStyleSheet }
                )

                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .height(24.dp)
                        .width(1.dp)
                        .background(Color(0xFF334155))
                )
                Spacer(Modifier.width(4.dp))

                // Undo / Redo
                IconButton(
                    onClick = { undo() },
                    enabled = undoStack[currentSlideIndex].orEmpty().isNotEmpty()
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Undo,
                        contentDescription = "Geri al",
                        tint = if (undoStack[currentSlideIndex].orEmpty().isNotEmpty()) Color.White else Color(0xFF475569)
                    )
                }
                IconButton(
                    onClick = { redo() },
                    enabled = redoStack[currentSlideIndex].orEmpty().isNotEmpty()
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Redo,
                        contentDescription = "İleri al",
                        tint = if (redoStack[currentSlideIndex].orEmpty().isNotEmpty()) Color.White else Color(0xFF475569)
                    )
                }

                // S Pen Palm Rejection toggle chip
                FilterChip(
                    selected = stylusOnlyMode,
                    onClick = { stylusOnlyMode = !stylusOnlyMode },
                    label = {
                        Text(
                            if (stylusOnlyMode) "S Pen Modu" else "Parmak+Kalem",
                            fontSize = 11.sp
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (stylusOnlyMode) Icons.Default.Draw else Icons.Default.TouchApp,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                // Zoom reset pill
                if (currentZoom > 1.05f) {
                    AssistChip(
                        onClick = { stageViewRef?.resetZoom() },
                        label = { Text("${(currentZoom * 100).toInt()}%", fontSize = 11.sp) }
                    )
                }
            }
        }

        // ─── COLOR & THICKNESS POPOVER BAR ───────────────────────────────
        if (showStyleSheet) {
            Surface(
                color = Color(0xFF1E293B),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val palette = if (currentTool == DrawingTool.HIGHLIGHTER) HIGHLIGHTER_COLORS else PEN_COLORS
                        palette.forEach { c ->
                            val isSelected = activeColor == c
                            Box(
                                modifier = Modifier
                                    .size(if (isSelected) 32.dp else 26.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .border(
                                        width = if (isSelected) 3.dp else 1.dp,
                                        color = if (isSelected) Color(0xFF38BDF8) else Color(0xFF64748B),
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        if (currentTool == DrawingTool.HIGHLIGHTER) highlighterColor = c
                                        else penColor = c
                                    }
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                if (currentStrokes.isNotEmpty()) {
                                    updateCurrentSlideStrokes(emptyList())
                                }
                                showStyleSheet = false
                            }
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = Color(0xFFF87171))
                            Spacer(Modifier.width(4.dp))
                            Text("Slaytı Temizle", color = Color(0xFFF87171), fontSize = 12.sp)
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (currentTool == DrawingTool.HIGHLIGHTER) "Fosforlu Kalınlık" else "Kalem Kalınlığı",
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            modifier = Modifier.width(115.dp)
                        )
                        if (currentTool == DrawingTool.HIGHLIGHTER) {
                            Slider(
                                value = highlighterWidthRatio,
                                onValueChange = { highlighterWidthRatio = it },
                                valueRange = 0.012f..0.055f,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Slider(
                                value = penWidthRatio,
                                onValueChange = { penWidthRatio = it },
                                valueRange = 0.0018f..0.014f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // ─── MAIN CONTENT: OPTIONAL SLIDE DRAWER + SLIDE STAGE ──────────
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (showSlideList) {
                Surface(
                    color = Color(0xFF111827),
                    modifier = Modifier
                        .width(210.dp)
                        .fillMaxHeight()
                ) {
                    LazyColumn(
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(presentation.slides, key = { it.index }) { sl ->
                            val selected = sl.index == currentSlideIndex
                            val strokeCount = strokesBySlide[sl.index]?.size ?: 0
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = if (selected) Color(0xFF1E3A5F) else Color(0xFF1E293B)
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        currentSlideIndex = sl.index
                                        stageViewRef?.resetZoom()
                                        persistNow()
                                    }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "${sl.index + 1}.",
                                            color = Color(0xFF38BDF8),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            sl.title,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(top = 4.dp)
                                    ) {
                                        if (sl.animationSteps.isNotEmpty()) {
                                            Text(
                                                "▶ ${sl.animationSteps.size} anim",
                                                color = Color(0xFFFBBF24),
                                                fontSize = 10.sp
                                            )
                                        }
                                        if (strokeCount > 0) {
                                            Text(
                                                "✎ $strokeCount çizim",
                                                color = Color(0xFF34D399),
                                                fontSize = 10.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Unified Slide + Animation + S Pen Ink Canvas
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                AndroidView(
                    factory = { ctx ->
                        SlideStageView(ctx).also { view ->
                            stageViewRef = view
                            view.onZoomChanged = { z -> currentZoom = z }
                        }
                    },
                    update = { view ->
                        view.slide = currentSlide
                        view.slideAspectRatio = presentation.aspectRatio
                        view.bitmapCache = bitmapCache
                        view.animationModeEnabled = animationModeEnabled
                        view.completedStepCount = completedSteps
                        view.activeStepIndex = activeStepIndex
                        view.activeStepProgress = animProgress.value
                        view.strokes = currentStrokes
                        view.currentTool = currentTool
                        view.currentColorArgb = activeColor
                        view.penWidthRatio = penWidthRatio
                        view.highlighterWidthRatio = highlighterWidthRatio
                        view.stylusOnlyMode = stylusOnlyMode
                        view.onStrokeCommitted = { newStroke ->
                            updateCurrentSlideStrokes(currentStrokes + newStroke)
                        }
                        view.onStrokeErased = { erasedId ->
                            val filtered = currentStrokes.filterNot { it.id == erasedId }
                            if (filtered.size != currentStrokes.size) {
                                updateCurrentSlideStrokes(filtered)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // ─── BOTTOM SLIDE & ANIMATION PLAYBACK BAR ──────────────────────
        Surface(
            color = Color(0xFF111827),
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                // Prev button
                FilledTonalButton(
                    onClick = { playPrevAnimationOrSlide() },
                    enabled = currentSlideIndex > 0 || (animationModeEnabled && completedSteps > 0),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Önceki", modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Geri", fontSize = 13.sp)
                }

                // Center status: Slide count + Animation controls
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Slayt ${currentSlideIndex + 1} / ${presentation.slides.size}",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )

                    if (totalAnimSteps > 0) {
                        FilterChip(
                            selected = animationModeEnabled,
                            onClick = {
                                animationModeEnabled = !animationModeEnabled
                                completedSteps = 0
                                activeStepIndex = -1
                            },
                            label = {
                                Text(
                                    if (animationModeEnabled) "Animasyon $completedSteps/$totalAnimSteps" else "Tümü Açık",
                                    fontSize = 11.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    if (animationModeEnabled) Icons.Default.PlayArrow else Icons.Default.Visibility,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        )

                        if (animationModeEnabled && completedSteps > 0) {
                            IconButton(
                                onClick = {
                                    completedSteps = 0
                                    activeStepIndex = -1
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Replay,
                                    contentDescription = "Animasyonu başa sar",
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // Next button (advances animation step first, then next slide)
                Button(
                    onClick = { playNextAnimationOrSlide() },
                    enabled = (animationModeEnabled && completedSteps < totalAnimSteps) ||
                        currentSlideIndex < presentation.slides.lastIndex,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        if (animationModeEnabled && completedSteps < totalAnimSteps) "Animasyon" else "İleri",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Sonraki", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0xFF1E3A5F) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            label,
            fontSize = 10.sp,
            color = if (selected) Color.White else Color(0xFF94A3B8)
        )
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    if (uri.scheme == "content") {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0)
                if (!name.isNullOrBlank()) return name
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Sunum.pptx"
}
