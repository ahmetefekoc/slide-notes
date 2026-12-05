package com.slidenotes.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.slidenotes.app.BuildConfig
import com.slidenotes.app.IncomingDocumentRequest
import com.slidenotes.app.model.*
import com.slidenotes.app.parser.PresentationLoader
import com.slidenotes.app.renderer.SlideBitmapCache
import com.slidenotes.app.renderer.SlideCanvasRenderer
import com.slidenotes.app.storage.AnnotationStore
import com.slidenotes.app.sync.DriveAuthOutcome
import com.slidenotes.app.sync.GoogleDriveSyncManager
import com.slidenotes.app.update.UpdateChecker
import com.slidenotes.app.update.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

// Dynamic Samsung Notes One UI Light / Dark Palette
internal data class SlideUiPalette(
    val appBg: Color,
    val stageBg: Color,
    val cardBg: Color,
    val hairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accentBlue: Color,
    val accentBlueSoft: Color
)

internal val LightUiPalette = SlideUiPalette(
    appBg = Color(0xFFF5F6F8),
    stageBg = Color(0xFFEAECEF),
    cardBg = Color(0xFFFFFFFF),
    hairline = Color(0xFFE5E7EB),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF6B7280),
    accentBlue = Color(0xFF2563EB),
    accentBlueSoft = Color(0xFFEFF6FF)
)

internal val DarkUiPalette = SlideUiPalette(
    appBg = Color(0xFF0E0E11),
    stageBg = Color(0xFF16161A),
    cardBg = Color(0xFF1C1C21),
    hairline = Color(0xFF2D2D35),
    textPrimary = Color(0xFFF3F4F6),
    textSecondary = Color(0xFF9CA3AF),
    accentBlue = Color(0xFF60A5FA),
    accentBlueSoft = Color(0xFF1E293B)
)

internal val LocalUiPalette = staticCompositionLocalOf { LightUiPalette }

private val AppBg: Color @Composable get() = LocalUiPalette.current.appBg
private val StageBg: Color @Composable get() = LocalUiPalette.current.stageBg
private val CardBg: Color @Composable get() = LocalUiPalette.current.cardBg
private val Hairline: Color @Composable get() = LocalUiPalette.current.hairline
private val TextPrimary: Color @Composable get() = LocalUiPalette.current.textPrimary
private val TextSecondary: Color @Composable get() = LocalUiPalette.current.textSecondary
private val AccentBlue: Color @Composable get() = LocalUiPalette.current.accentBlue
private val AccentBlueSoft: Color @Composable get() = LocalUiPalette.current.accentBlueSoft

private val PEN_COLORS = listOf(
    0xFF111827.toInt(),
    0xFF2563EB.toInt(),
    0xFFDC2626.toInt(),
    0xFF16A34A.toInt(),
    0xFF7C3AED.toInt(),
    0xFFEA580C.toInt(),
    0xFFFFFFFF.toInt()
)

private val HIGHLIGHTER_COLORS = listOf(
    0xFFFFEB3B.toInt(),
    0xFF4ADE80.toInt(),
    0xFF60A5FA.toInt(),
    0xFFF472B6.toInt(),
    0xFFFB923C.toInt()
)

private val TAPE_COLORS = listOf(
    0xFF3B82F6.toInt(), // Study Blue
    0xFFEC4899.toInt(), // Study Pink
    0xFF10B981.toInt(), // Study Green
    0xFFF59E0B.toInt(), // Study Amber
    0xFF8B5CF6.toInt(), // Study Purple
    0xFF334155.toInt()  // Slate Dark
)

private data class PendingExternalImport(
    val documentId: String,
    val defaultTitle: String,
    val format: PresentationFormat,
    val slideCount: Int,
    val pendingFilePath: String,
    val sourceUriString: String,
    val suggestedFolderId: String?
)

private data class PendingBatchExternalImport(
    val batchId: Long,
    val items: List<PendingExternalImport>,
    val skippedCount: Int,
    val suggestedFolderId: String?
)

@Composable
fun SlideNotesApp(
    incomingRequest: IncomingDocumentRequest? = null,
    onConsumeIncomingRequest: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { AnnotationStore(context) }

    // Multi-document Tabs state! activeTabIndex == -1 means Home Library screen
    val openTabs = remember { mutableStateListOf<Presentation>() }
    var activeTabIndex by remember { mutableIntStateOf(-1) }

    // Tracks external files (e.g. from Samsung Notes / WhatsApp) opened in preview before "Nota Ekle"
    val unsavedExternalDocs = remember { mutableStateMapOf<String, PendingExternalImport>() }
    var importDialogTarget by remember { mutableStateOf<PendingExternalImport?>(null) }
    var batchImportDialogTarget by remember { mutableStateOf<PendingBatchExternalImport?>(null) }
    var importNoticeMessage by remember { mutableStateOf<String?>(null) }

    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var recentDocs by remember { mutableStateOf(store.loadRecentDocuments()) }
    var folders by remember { mutableStateOf(store.loadFolders()) }
    var selectedFolderId by remember { mutableStateOf<String?>(null) }
    var isGridView by remember { mutableStateOf(store.isGridView()) }
    var librarySortField by remember { mutableStateOf(store.getLibrarySortField()) }
    var librarySortAscending by remember { mutableStateOf(store.isLibrarySortAscending()) }
    var customFolderOrder by remember { mutableStateOf(store.getCustomFolderOrder()) }
    var customDocOrder by remember { mutableStateOf(store.getCustomDocOrder()) }
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }

    // Google Drive Incremental Sync state
    var driveConnected by remember { mutableStateOf(store.isDriveConnected()) }
    var driveAutoSync by remember { mutableStateOf(store.isDriveAutoSyncEnabled()) }
    var driveWifiOnly by remember { mutableStateOf(store.isDriveWifiOnly()) }
    var lastDriveSyncMs by remember { mutableLongStateOf(store.getLastDriveSyncEpochMs()) }
    var driveSyncing by remember { mutableStateOf(false) }
    var driveStatusMsg by remember { mutableStateOf<String?>(null) }
    var showDriveDialog by remember { mutableStateOf(false) }
    var pendingDriveAction by remember { mutableStateOf<String?>(null) }
    val localChangeVersion by store.localChangeVersion.collectAsState()

    fun executeDriveWithToken(action: String, token: String, silent: Boolean = false) {
        scope.launch {
            if (driveSyncing) return@launch
            val (allowed, reason) = GoogleDriveSyncManager.isNetworkAllowedForSync(context, driveWifiOnly)
            if (!allowed) {
                if (!silent) driveStatusMsg = reason
                return@launch
            }
            driveSyncing = true
            if (!silent) {
                driveStatusMsg = if (action == "DOWNLOAD") "Drive'dan indiriliyor..." else "Değişen dosyalar eşitleniyor..."
            }
            try {
                when (action) {
                    "UPLOAD" -> {
                        val (localSources, manifest) = withContext(Dispatchers.IO) {
                            store.collectLocalSyncSources() to store.loadDriveManifest()
                        }
                        val res = GoogleDriveSyncManager.syncIncrementalUpload(token, localSources, manifest)
                        res.onSuccess { outcome ->
                            withContext(Dispatchers.IO) { store.saveDriveManifest(outcome.updatedManifest) }
                            val now = System.currentTimeMillis()
                            lastDriveSyncMs = now
                            store.setLastDriveSyncEpochMs(now)
                            fun formatSize(bytes: Long): String {
                                return if (bytes >= 1024L * 1024L) {
                                    String.format("%.1f MB", bytes / (1024.0 * 1024.0))
                                } else {
                                    "${(bytes / 1024L).coerceAtLeast(1L)} KB"
                                }
                            }
                            driveStatusMsg = when {
                                outcome.uploadedCount == 0 && outcome.deletedCount == 0 ->
                                    "Tüm dosyalar zaten güncel (${outcome.skippedCount} dosya)."
                                outcome.deletedCount > 0 && outcome.uploadedCount == 0 ->
                                    "${outcome.deletedCount} silinen dosya Drive'dan temizlendi."
                                outcome.deletedCount > 0 ->
                                    "${outcome.uploadedCount} güncellendi (${formatSize(outcome.uploadedBytes)}), ${outcome.deletedCount} Drive'dan silindi."
                                else ->
                                    "${outcome.uploadedCount} değişen dosya eşitlendi (${formatSize(outcome.uploadedBytes)}, ${outcome.skippedCount} değişmedi)."
                            }
                        }.onFailure { err ->
                            if (!silent) {
                                driveStatusMsg = "Hata: ${err.localizedMessage ?: "Yüklenemedi"}"
                            }
                        }
                    }
                    "DOWNLOAD" -> {
                        val res = GoogleDriveSyncManager.downloadAllIncremental(token) { name, stream ->
                            store.applyDownloadedSyncStream(name, stream)
                        }
                        res.onSuccess { outcome ->
                            when {
                                outcome.appliedCount > 0 -> {
                                    withContext(Dispatchers.IO) {
                                        store.saveDriveManifest(outcome.manifest)
                                    }
                                    val now = System.currentTimeMillis()
                                    lastDriveSyncMs = now
                                    store.setLastDriveSyncEpochMs(now)
                                    recentDocs = store.loadRecentDocuments()
                                    folders = store.loadFolders()
                                    librarySortField = store.getLibrarySortField()
                                    librarySortAscending = store.isLibrarySortAscending()
                                    customFolderOrder = store.getCustomFolderOrder()
                                    customDocOrder = store.getCustomDocOrder()
                                    driveStatusMsg = "Google Drive'dan geri yüklendi (${outcome.appliedCount} dosya)."
                                }
                                outcome.legacyZipBytes != null -> {
                                    val count = withContext(Dispatchers.IO) { store.importBackupZipBytes(outcome.legacyZipBytes) }
                                    val now = System.currentTimeMillis()
                                    lastDriveSyncMs = now
                                    store.setLastDriveSyncEpochMs(now)
                                    recentDocs = store.loadRecentDocuments()
                                    folders = store.loadFolders()
                                    librarySortField = store.getLibrarySortField()
                                    librarySortAscending = store.isLibrarySortAscending()
                                    customFolderOrder = store.getCustomFolderOrder()
                                    customDocOrder = store.getCustomDocOrder()
                                    driveStatusMsg = "Google Drive yedeğinden geri yüklendi ($count öğe)."
                                }
                                else -> {
                                    driveStatusMsg = "Google Drive'da henüz yedek bulunamadı."
                                }
                            }
                        }.onFailure { err ->
                            driveStatusMsg = "Hata: ${err.localizedMessage ?: "İndirilemedi"}"
                        }
                    }
                    else -> {
                        driveStatusMsg = "Google Drive bağlı!"
                    }
                }
            } finally {
                driveSyncing = false
            }
        }
    }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val token = GoogleDriveSyncManager.extractTokenFromActivityResult(context, result.data)
        val act = pendingDriveAction ?: "UPLOAD"
        pendingDriveAction = null
        if (token != null) {
            driveConnected = true
            store.setDriveConnected(true)
            executeDriveWithToken(act, token, silent = false)
        } else {
            driveSyncing = false
            driveStatusMsg = "Google Drive izni iptal edildi."
        }
    }

    fun triggerDriveAction(action: String) {
        if (driveSyncing) return
        val (allowed, reason) = GoogleDriveSyncManager.isNetworkAllowedForSync(context, driveWifiOnly)
        if (!allowed) {
            driveStatusMsg = reason
            return
        }
        scope.launch {
            driveSyncing = true
            driveStatusMsg = "Google hesabı doğrulanıyor..."
            when (val outcome = GoogleDriveSyncManager.requestAuthorization(context)) {
                is DriveAuthOutcome.Authorized -> {
                    driveConnected = true
                    store.setDriveConnected(true)
                    driveSyncing = false
                    executeDriveWithToken(action, outcome.accessToken, silent = false)
                }
                is DriveAuthOutcome.NeedsConsent -> {
                    pendingDriveAction = action
                    driveSyncing = false
                    try {
                        driveConsentLauncher.launch(
                            IntentSenderRequest.Builder(outcome.pendingIntent).build()
                        )
                    } catch (e: Exception) {
                        driveStatusMsg = "İzin ekranı açılamadı: ${e.localizedMessage}"
                    }
                }
                is DriveAuthOutcome.Error -> {
                    driveSyncing = false
                    driveStatusMsg = outcome.message
                }
            }
        }
    }

    // Check GitHub Releases & silent incremental Drive sync on startup
    LaunchedEffect(Unit) {
        val update = UpdateChecker.checkLatestRelease(BuildConfig.VERSION_NAME)
        if (update != null && update.latestTag != store.getSkippedUpdateTag()) {
            availableUpdate = update
        }
        if (driveConnected && driveAutoSync) {
            val (allowed, _) = GoogleDriveSyncManager.isNetworkAllowedForSync(context, driveWifiOnly)
            if (allowed) {
                val outcome = GoogleDriveSyncManager.requestAuthorization(context)
                if (outcome is DriveAuthOutcome.Authorized) {
                    executeDriveWithToken("UPLOAD", outcome.accessToken, silent = true)
                }
            }
        }
    }

    // Debounced real-time incremental auto-sync on EVERY local change (strokes, folders, notes, settings)
    LaunchedEffect(localChangeVersion, driveConnected, driveAutoSync, driveWifiOnly) {
        if (localChangeVersion == 0L || !driveConnected || !driveAutoSync) return@LaunchedEffect
        delay(2500L)
        val (allowed, _) = GoogleDriveSyncManager.isNetworkAllowedForSync(context, driveWifiOnly)
        if (!allowed || driveSyncing) return@LaunchedEffect
        val outcome = GoogleDriveSyncManager.requestAuthorization(context)
        if (outcome is DriveAuthOutcome.Authorized) {
            executeDriveWithToken("UPLOAD", outcome.accessToken, silent = true)
        }
    }

    fun refreshLibrary() {
        recentDocs = store.loadRecentDocuments()
        folders = store.loadFolders()
    }

    // Refresh library whenever app resumes (e.g. after adding a file from another task)
    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshLibrary()
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
        }
    }

    LaunchedEffect(importNoticeMessage) {
        if (importNoticeMessage != null) {
            delay(3000)
            importNoticeMessage = null
        }
    }

    fun generateAndSaveCoverThumb(pres: Presentation) {
        val firstSlide = pres.slides.firstOrNull() ?: return
        val firstImages = store.loadAnnotations(pres.id)?.imagesBySlide?.get(0).orEmpty()
        scope.launch(Dispatchers.Default) {
            val cache = SlideBitmapCache(pres.media, pres.pdfCachePath)
            try {
                val thumb = SlideCanvasRenderer.renderThumbnail(
                    slide = firstSlide,
                    aspectRatio = pres.aspectRatio,
                    slideWidthPt = pres.slideWidthPt,
                    bitmapCache = cache,
                    thumbWidthPx = 320,
                    userImages = firstImages
                )
                store.saveDocumentThumbnail(pres.id, thumb)
                thumb.recycle()
                withContext(Dispatchers.Main) { refreshLibrary() }
            } catch (_: Exception) {
            } finally {
                cache.clear()
            }
        }
    }

    fun openPresentationInTab(pres: Presentation, saveCoverThumb: Boolean = true) {
        val existingIdx = openTabs.indexOfFirst { it.id == pres.id }
        if (existingIdx >= 0) {
            if (openTabs[existingIdx].title != pres.title) {
                openTabs[existingIdx] = openTabs[existingIdx].copy(title = pres.title)
            }
            activeTabIndex = existingIdx
        } else {
            openTabs.add(pres)
            activeTabIndex = openTabs.lastIndex
        }
        if (saveCoverThumb) {
            generateAndSaveCoverThumb(pres)
        }
    }

    fun closeTab(index: Int) {
        if (index !in openTabs.indices) return
        val removed = openTabs.removeAt(index)
        unsavedExternalDocs.remove(removed.id)?.let { pending ->
            scope.launch(Dispatchers.IO) {
                store.deletePendingImportFile(pending.pendingFilePath)
            }
        }
        activeTabIndex = when {
            openTabs.isEmpty() -> -1
            activeTabIndex == index -> (index - 1).coerceAtLeast(0)
            activeTabIndex > index -> activeTabIndex - 1
            else -> activeTabIndex
        }
        refreshLibrary()
    }

    fun commitExternalImport(
        pending: PendingExternalImport,
        chosenTitle: String,
        chosenFolderId: String?
    ) {
        val cleanTitle = chosenTitle.trim().ifBlank { pending.defaultTitle }
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                val savedFile = withContext(Dispatchers.IO) {
                    store.commitPendingImportFile(
                        documentId = pending.documentId,
                        format = pending.format,
                        pendingFilePath = pending.pendingFilePath
                    )
                } ?: throw IllegalStateException("Dosya uygulama içine kopyalanamadı.")

                val savedUriString = Uri.fromFile(savedFile).toString()
                store.recordRecentDocument(
                    doc = RecentDocument(
                        documentId = pending.documentId,
                        title = cleanTitle,
                        uriString = savedUriString,
                        format = pending.format.name,
                        slideCount = pending.slideCount,
                        lastOpenedEpochMs = System.currentTimeMillis(),
                        hasAnnotations = store.hasAnnotations(pending.documentId),
                        folderId = chosenFolderId,
                        localFilePath = savedFile.absolutePath,
                        isTrashed = false,
                        trashedAtEpochMs = null
                    ),
                    preserveFolderIfNull = false
                )

                unsavedExternalDocs.remove(pending.documentId)
                importDialogTarget = null

                val tabIdx = openTabs.indexOfFirst { it.id == pending.documentId }
                if (tabIdx >= 0) {
                    val updatedTab = openTabs[tabIdx].copy(
                        title = cleanTitle,
                        sourceUri = savedUriString
                    )
                    openTabs[tabIdx] = updatedTab
                    generateAndSaveCoverThumb(updatedTab)
                }
                refreshLibrary()
                importNoticeMessage = "\"$cleanTitle\" notlarınıza eklendi."
            } catch (e: Exception) {
                errorMessage = e.message ?: "Belge notlara eklenirken bir hata oluştu."
            } finally {
                isLoading = false
            }
        }
    }

    /**
     * Opens a file coming from an external app (e.g. WhatsApp, Telegram, Files via ACTION_VIEW / ACTION_SEND).
     * Stages the bytes locally and prompts "Nota Ekle" if not yet saved permanently in SlideNotes.
     */
    fun openExternalIncomingUri(uri: Uri) {
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                val fileName = resolveDisplayName(context, uri)
                val uniqueDocId = "doc_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                val (loaded, rawBytes) = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Dosya açılamadı.")
                    val pres = PresentationLoader.loadFromBytes(
                        bytes = bytes,
                        fileName = fileName,
                        sourceUri = uri.toString(),
                        pdfCacheDir = store.pdfCacheDir,
                        overrideDocumentId = uniqueDocId
                    )
                    pres to bytes
                }

                // Every external import gets its own unique documentId so importing the same file
                // into another folder never moves or overwrites an existing copy!
                val stagedFile = withContext(Dispatchers.IO) {
                    store.stagePendingImportFile(loaded.id, loaded.format, rawBytes)
                }
                val defaultTitle = loaded.title
                val pending = PendingExternalImport(
                    documentId = loaded.id,
                    defaultTitle = defaultTitle,
                    format = loaded.format,
                    slideCount = loaded.slides.size,
                    pendingFilePath = stagedFile.absolutePath,
                    sourceUriString = uri.toString(),
                    suggestedFolderId = selectedFolderId
                )
                unsavedExternalDocs[loaded.id] = pending
                openPresentationInTab(loaded.copy(title = defaultTitle), saveCoverThumb = false)
                importDialogTarget = pending
            } catch (e: Exception) {
                errorMessage = e.message ?: "Harici belge açılırken bir hata oluştu."
            } finally {
                isLoading = false
            }
        }
    }

    /**
     * Handles single or multiple shared documents (e.g. Samsung Notes batch PDF share via ACTION_SEND_MULTIPLE).
     * Stages every readable file into pending_imports immediately while content:// URI permissions are valid.
     */
    fun openExternalIncomingUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (uris.size == 1) {
            openExternalIncomingUri(uris.first())
            return
        }
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                val (stagedItems, skippedCount) = withContext(Dispatchers.IO) {
                    val items = mutableListOf<PendingExternalImport>()
                    var skipped = 0
                    for (uri in uris) {
                        try {
                            val fileName = resolveDisplayName(context, uri)
                            val uniqueDocId = "doc_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            if (bytes == null || bytes.isEmpty()) {
                                skipped++
                                continue
                            }
                            val pres = PresentationLoader.loadFromBytes(
                                bytes = bytes,
                                fileName = fileName,
                                sourceUri = uri.toString(),
                                pdfCacheDir = store.pdfCacheDir,
                                overrideDocumentId = uniqueDocId
                            )
                            val stagedFile = store.stagePendingImportFile(pres.id, pres.format, bytes)
                            items.add(
                                PendingExternalImport(
                                    documentId = pres.id,
                                    defaultTitle = pres.title,
                                    format = pres.format,
                                    slideCount = pres.slides.size,
                                    pendingFilePath = stagedFile.absolutePath,
                                    sourceUriString = uri.toString(),
                                    suggestedFolderId = selectedFolderId
                                )
                            )
                        } catch (_: Exception) {
                            skipped++
                        }
                    }
                    items to skipped
                }

                if (stagedItems.isEmpty()) {
                    errorMessage = "Paylaşılan dosyalar okunamadı veya desteklenmeyen formatta."
                } else {
                    batchImportDialogTarget = PendingBatchExternalImport(
                        batchId = System.currentTimeMillis(),
                        items = stagedItems,
                        skippedCount = skippedCount,
                        suggestedFolderId = selectedFolderId
                    )
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: "Paylaşılan belgeler hazırlanırken bir hata oluştu."
            } finally {
                isLoading = false
            }
        }
    }

    fun cancelBatchExternalImport(items: List<PendingExternalImport>) {
        batchImportDialogTarget = null
        scope.launch(Dispatchers.IO) {
            items.forEach { store.deletePendingImportFile(it.pendingFilePath) }
        }
    }

    fun commitBatchExternalImport(
        items: List<PendingExternalImport>,
        removedItems: List<PendingExternalImport>,
        chosenFolderId: String?
    ) {
        if (items.isEmpty()) {
            cancelBatchExternalImport(removedItems)
            return
        }
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                val savedPairs = withContext(Dispatchers.IO) {
                    removedItems.forEach { store.deletePendingImportFile(it.pendingFilePath) }
                    val committed = mutableListOf<Pair<PendingExternalImport, File>>()
                    val baseTime = System.currentTimeMillis()
                    items.forEachIndexed { idx, pending ->
                        val savedFile = store.commitPendingImportFile(
                            documentId = pending.documentId,
                            format = pending.format,
                            pendingFilePath = pending.pendingFilePath
                        )
                        if (savedFile != null) {
                            val savedUriString = Uri.fromFile(savedFile).toString()
                            store.recordRecentDocument(
                                doc = RecentDocument(
                                    documentId = pending.documentId,
                                    title = pending.defaultTitle,
                                    uriString = savedUriString,
                                    format = pending.format.name,
                                    slideCount = pending.slideCount,
                                    lastOpenedEpochMs = baseTime + idx,
                                    hasAnnotations = store.hasAnnotations(pending.documentId),
                                    folderId = chosenFolderId,
                                    localFilePath = savedFile.absolutePath,
                                    isTrashed = false,
                                    trashedAtEpochMs = null
                                ),
                                preserveFolderIfNull = false
                            )
                            committed.add(pending to savedFile)
                        }
                    }
                    committed
                }

                batchImportDialogTarget = null
                selectedFolderId = chosenFolderId
                activeTabIndex = -1
                refreshLibrary()
                importNoticeMessage = "${savedPairs.size} belge notlarınıza eklendi."

                // Generate cover thumbnails sequentially in background without hogging RAM
                scope.launch(Dispatchers.IO) {
                    for ((pending, savedFile) in savedPairs) {
                        try {
                            val pres = PresentationLoader.loadFromFile(
                                file = savedFile,
                                displayTitle = pending.defaultTitle,
                                sourceUri = Uri.fromFile(savedFile).toString(),
                                pdfCacheDir = store.pdfCacheDir,
                                overrideDocumentId = pending.documentId
                            )
                            val firstSlide = pres.slides.firstOrNull() ?: continue
                            val cache = SlideBitmapCache(pres.media, pres.pdfCachePath)
                            try {
                                val thumb = SlideCanvasRenderer.renderThumbnail(
                                    slide = firstSlide,
                                    aspectRatio = pres.aspectRatio,
                                    slideWidthPt = pres.slideWidthPt,
                                    bitmapCache = cache,
                                    thumbWidthPx = 320,
                                    userImages = emptyList()
                                )
                                store.saveDocumentThumbnail(pres.id, thumb)
                                thumb.recycle()
                            } finally {
                                cache.clear()
                            }
                            withContext(Dispatchers.Main) { refreshLibrary() }
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: "Belgeler notlara eklenirken bir hata oluştu."
            } finally {
                isLoading = false
            }
        }
    }

    /**
     * Opens a document chosen via the in-app "Dosya Aç" picker and saves a permanent local copy
     * inside app-private storage so it always opens directly from SlideNotes.
     */
    fun openFromInAppPicker(uri: Uri, targetFolderId: String? = selectedFolderId) {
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
                val uniqueDocId = "doc_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                val (loaded, savedFile) = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Dosya açılamadı.")
                    val pres = PresentationLoader.loadFromBytes(
                        bytes = bytes,
                        fileName = fileName,
                        sourceUri = uri.toString(),
                        pdfCacheDir = store.pdfCacheDir,
                        overrideDocumentId = uniqueDocId
                    )
                    val importedFile = store.saveImportedDocumentFile(pres.id, pres.format, bytes)
                    val finalPres = if (pres.format == PresentationFormat.PDF) {
                        pres.copy(
                            sourceUri = Uri.fromFile(importedFile).toString(),
                            pdfCachePath = importedFile.absolutePath
                        )
                    } else {
                        pres.copy(sourceUri = Uri.fromFile(importedFile).toString())
                    }
                    finalPres to importedFile
                }
                unsavedExternalDocs.remove(loaded.id)?.let { pending ->
                    scope.launch(Dispatchers.IO) { store.deletePendingImportFile(pending.pendingFilePath) }
                }
                store.recordRecentDocument(
                    RecentDocument(
                        documentId = loaded.id,
                        title = loaded.title,
                        uriString = Uri.fromFile(savedFile).toString(),
                        format = loaded.format.name,
                        slideCount = loaded.slides.size,
                        lastOpenedEpochMs = System.currentTimeMillis(),
                        hasAnnotations = store.hasAnnotations(loaded.id),
                        folderId = targetFolderId,
                        localFilePath = savedFile.absolutePath,
                        isTrashed = false,
                        trashedAtEpochMs = null
                    )
                )
                refreshLibrary()
                openPresentationInTab(loaded)
            } catch (e: Exception) {
                errorMessage = e.message ?: "Belge açılırken bir hata oluştu."
            } finally {
                isLoading = false
            }
        }
    }

    /**
     * Opens a saved document from the Home Library. Prefers the app-local imported copy so
     * files originally received on WhatsApp open directly without external permissions.
     */
    fun openRecentDocument(doc: RecentDocument) {
        when {
            doc.uriString == "demo://builtin" -> {
                openPresentationInTab(PresentationLoader.createDemoPresentation())
            }
            doc.uriString.startsWith("blank://") -> {
                val saved = store.loadAnnotations(doc.documentId)
                val savedPages = saved?.totalNotePages ?: doc.slideCount
                val templates = saved?.notePageTemplates.orEmpty()
                val orient = saved?.noteOrientation ?: PageOrientation.PORTRAIT
                openPresentationInTab(
                    PresentationLoader.createBlankNotebook(
                        documentId = doc.documentId,
                        title = doc.title,
                        pageCount = savedPages.coerceAtLeast(1),
                        pageTemplates = templates,
                        orientation = orient
                    )
                )
            }
            else -> {
                scope.launch {
                    isLoading = true
                    errorMessage = null
                    try {
                        val (loaded, resolvedLocalFile) = withContext(Dispatchers.IO) {
                            val localFile = store.getReadableLocalFile(doc)
                            if (localFile != null && localFile.exists()) {
                                // Migrate legacy pdf_cache files into permanent imported_docs
                                val effectiveFile = if (localFile.parentFile?.canonicalPath == store.pdfCacheDir.canonicalPath) {
                                    store.saveImportedDocumentFile(
                                        documentId = doc.documentId,
                                        format = PresentationFormat.PDF,
                                        bytes = localFile.readBytes()
                                    )
                                } else {
                                    localFile
                                }
                                val pres = PresentationLoader.loadFromFile(
                                    file = effectiveFile,
                                    displayTitle = doc.title,
                                    sourceUri = Uri.fromFile(effectiveFile).toString(),
                                    pdfCacheDir = store.pdfCacheDir,
                                    overrideDocumentId = doc.documentId
                                )
                                pres to effectiveFile
                            } else {
                                // Legacy entry from before local-copy support: try original URI & migrate if readable
                                val parsedUri = Uri.parse(doc.uriString)
                                val bytes = context.contentResolver.openInputStream(parsedUri)?.use { it.readBytes() }
                                    ?: throw SecurityException("Dosya erişim izni yok.")
                                val pres = PresentationLoader.loadFromBytes(
                                    bytes = bytes,
                                    fileName = doc.title,
                                    sourceUri = doc.uriString,
                                    pdfCacheDir = store.pdfCacheDir,
                                    overrideTitle = doc.title,
                                    overrideDocumentId = doc.documentId
                                )
                                val importedFile = store.saveImportedDocumentFile(pres.id, pres.format, bytes)
                                val finalPres = if (pres.format == PresentationFormat.PDF) {
                                    pres.copy(
                                        sourceUri = Uri.fromFile(importedFile).toString(),
                                        pdfCachePath = importedFile.absolutePath
                                    )
                                } else {
                                    pres.copy(sourceUri = Uri.fromFile(importedFile).toString())
                                }
                                finalPres to importedFile
                            }
                        }

                        store.recordRecentDocument(
                            doc.copy(
                                uriString = Uri.fromFile(resolvedLocalFile).toString(),
                                localFilePath = resolvedLocalFile.absolutePath,
                                slideCount = loaded.slides.size,
                                lastOpenedEpochMs = System.currentTimeMillis(),
                                hasAnnotations = store.hasAnnotations(loaded.id)
                            )
                        )
                        refreshLibrary()
                        openPresentationInTab(loaded)
                    } catch (e: SecurityException) {
                        errorMessage = "Bu dosyanın erişim izni sona ermiş. Dosyayı WhatsApp veya Dosyalar'dan tekrar SlideNotes ile açıp 'Nota Ekle' seçeneğine dokunun."
                    } catch (e: Exception) {
                        val msg = e.message.orEmpty()
                        errorMessage = if (msg.contains("Permission", ignoreCase = true) || msg.contains("ENOENT", ignoreCase = true)) {
                            "Bu dosyaya erişilemiyor. Dosyayı WhatsApp veya Dosyalar'dan tekrar SlideNotes ile açıp 'Nota Ekle' seçeneğine dokunun."
                        } else {
                            msg.ifBlank { "Belge açılırken bir hata oluştu." }
                        }
                    } finally {
                        isLoading = false
                    }
                }
            }
        }
    }

    LaunchedEffect(incomingRequest?.requestId) {
        val req = incomingRequest ?: return@LaunchedEffect
        onConsumeIncomingRequest(req.requestId)
        openExternalIncomingUris(req.uris)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            openFromInAppPicker(uri, selectedFolderId)
        }
    }

    val systemDark = isSystemInDarkTheme()
    var isDarkMode by remember { mutableStateOf(store.isDarkMode(defaultValue = systemDark)) }
    val palette = if (isDarkMode) DarkUiPalette else LightUiPalette

    val colorScheme = if (isDarkMode) {
        darkColorScheme(
            primary = palette.accentBlue,
            onPrimary = Color(0xFF0B1120),
            secondary = Color(0xFF94A3B8),
            background = palette.appBg,
            surface = palette.cardBg,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            surfaceVariant = Color(0xFF26262D),
            onSurfaceVariant = palette.textSecondary,
            outline = palette.hairline
        )
    } else {
        lightColorScheme(
            primary = palette.accentBlue,
            onPrimary = Color.White,
            secondary = Color(0xFF475569),
            background = palette.appBg,
            surface = palette.cardBg,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            surfaceVariant = Color(0xFFF1F5F9),
            onSurfaceVariant = palette.textSecondary,
            outline = palette.hairline
        )
    }

    CompositionLocalProvider(LocalUiPalette provides palette) {
        MaterialTheme(colorScheme = colorScheme) {
            Surface(modifier = Modifier.fillMaxSize(), color = AppBg) {
                Box(modifier = Modifier.fillMaxSize()) {
                val activePres = openTabs.getOrNull(activeTabIndex)
                if (activePres == null) {
                    HomeLibraryScreen(
                        isDarkMode = isDarkMode,
                        onToggleDarkMode = {
                            isDarkMode = !isDarkMode
                            store.setDarkMode(isDarkMode)
                        },
                        isGridView = isGridView,
                        onToggleGridView = {
                            isGridView = !isGridView
                            store.setGridView(isGridView)
                        },
                        openTabCount = openTabs.size,
                        onReturnToTabs = {
                            if (openTabs.isNotEmpty()) activeTabIndex = 0
                        },
                        folders = folders,
                        selectedFolderId = selectedFolderId,
                        recentDocs = recentDocs,
                        isLoading = isLoading,
                        errorMessage = errorMessage,
                        onSelectFolder = { selectedFolderId = it },
                        onCreateFolder = { name, color, parentId ->
                            store.createFolder(name, color, parentId)
                            refreshLibrary()
                        },
                        onRenameFolder = { id, newName ->
                            store.renameFolder(id, newName)
                            refreshLibrary()
                        },
                        onChangeFolderColor = { id, colorArgb ->
                            store.updateFolderColor(id, colorArgb)
                            refreshLibrary()
                        },
                        onMoveFolder = { folderId, newParentId ->
                            store.moveFolder(folderId, newParentId)
                            refreshLibrary()
                        },
                        onDeleteFolder = { id ->
                            if (selectedFolderId == id) {
                                selectedFolderId = folders.firstOrNull { it.id == id }?.parentFolderId
                            }
                            store.deleteFolder(id)
                            refreshLibrary()
                        },
                        onMoveDocument = { docId, folderId ->
                            store.moveDocumentToFolder(docId, folderId)
                            refreshLibrary()
                        },
                        onPickFile = {
                            filePicker.launch(
                                arrayOf(
                                    "application/pdf",
                                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                                    "application/vnd.ms-powerpoint",
                                    "*/*"
                                )
                            )
                        },
                        onCreateBlankNote = { noteTitle, template, orientation ->
                            val docId = "note_${UUID.randomUUID().toString().take(10)}"
                            val notebook = PresentationLoader.createBlankNotebook(
                                documentId = docId,
                                title = noteTitle,
                                pageCount = 1,
                                defaultTemplate = template,
                                pageTemplates = mapOf(0 to template),
                                orientation = orientation
                            )
                            store.saveAnnotations(
                                documentId = docId,
                                title = noteTitle,
                                lastSlideIndex = 0,
                                slides = emptyMap(),
                                totalNotePages = 1,
                                notePageTemplates = mapOf(0 to template),
                                noteOrientation = orientation
                            )
                            store.recordRecentDocument(
                                RecentDocument(
                                    documentId = docId,
                                    title = noteTitle,
                                    uriString = notebook.sourceUri,
                                    format = PresentationFormat.NOTE.name,
                                    slideCount = 1,
                                    lastOpenedEpochMs = System.currentTimeMillis(),
                                    hasAnnotations = false,
                                    folderId = selectedFolderId
                                )
                            )
                            refreshLibrary()
                            openPresentationInTab(notebook)
                        },
                        onOpenDemo = {
                            openPresentationInTab(PresentationLoader.createDemoPresentation())
                        },
                        onOpenRecent = { doc ->
                            openRecentDocument(doc)
                        },
                        onMoveToTrash = { doc ->
                            val openIdx = openTabs.indexOfFirst { it.id == doc.documentId }
                            if (openIdx >= 0) closeTab(openIdx)
                            store.moveDocumentToTrash(doc.documentId)
                            refreshLibrary()
                        },
                        onRestoreFromTrash = { doc ->
                            store.restoreDocumentFromTrash(doc.documentId)
                            refreshLibrary()
                        },
                        onPermanentDelete = { doc ->
                            store.permanentlyDeleteDocument(doc.documentId)
                            refreshLibrary()
                        },
                        onEmptyTrash = {
                            store.emptyTrash()
                            refreshLibrary()
                        },
                        sortField = librarySortField,
                        sortAscending = librarySortAscending,
                        customFolderOrder = customFolderOrder,
                        customDocOrder = customDocOrder,
                        onChangeSort = { field, asc ->
                            librarySortField = field
                            librarySortAscending = asc
                            store.setLibrarySortField(field)
                            store.setLibrarySortAscending(asc)
                        },
                        onUpdateCustomFolderOrder = { order ->
                            customFolderOrder = order
                            store.setCustomFolderOrder(order)
                        },
                        onUpdateCustomDocOrder = { order ->
                            customDocOrder = order
                            store.setCustomDocOrder(order)
                        },
                        driveConnected = driveConnected,
                        driveSyncing = driveSyncing,
                        onOpenDriveSync = { showDriveDialog = true }
                    )
                } else {
                    val pendingForActive = unsavedExternalDocs[activePres.id]
                    key(activePres.id) {
                        PresentationEditorScreen(
                            presentation = activePres,
                            openTabs = openTabs,
                            activeTabIndex = activeTabIndex,
                            onSelectTab = { idx -> activeTabIndex = idx },
                            onCloseTab = { idx -> closeTab(idx) },
                            onOpenHomeLibrary = {
                                refreshLibrary()
                                activeTabIndex = -1
                            },
                            store = store,
                            isDarkMode = isDarkMode,
                            onToggleDarkMode = {
                                isDarkMode = !isDarkMode
                                store.setDarkMode(isDarkMode)
                            },
                            isUnsavedExternalDoc = pendingForActive != null,
                            onRequestAddToNotes = {
                                pendingForActive?.let { importDialogTarget = it }
                            }
                        )
                    }
                }

                // Loading indicator when opening a document while already in Editor
                if (isLoading && activePres != null) {
                    Surface(
                        color = palette.cardBg,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.hairline),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 56.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Belge açılıyor...", color = palette.textPrimary, fontSize = 13.sp)
                        }
                    }
                }

                // Dismissible error banner when an external open fails while in Editor
                if (errorMessage != null && activePres != null) {
                    Surface(
                        color = Color(0xFFFEF2F2),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 56.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                        ) {
                            Text(
                                text = errorMessage!!,
                                color = Color(0xFFB91C1C),
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            IconButton(
                                onClick = { errorMessage = null },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Kapat", tint = Color(0xFFB91C1C), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                // Brief confirmation toast when a document is added to notes
                importNoticeMessage?.let { notice ->
                    Surface(
                        color = Color(0xFF111827),
                        contentColor = Color.White,
                        shape = RoundedCornerShape(24.dp),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 22.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF4ADE80),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(notice, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                }
            }

            if (showDriveDialog) {
                val lastSyncText = remember(lastDriveSyncMs) {
                    if (lastDriveSyncMs <= 0L) "Henüz eşitlenmedi"
                    else SimpleDateFormat("dd MMM yyyy HH:mm", Locale("tr", "TR")).format(Date(lastDriveSyncMs))
                }
                AlertDialog(
                    onDismissRequest = { if (!driveSyncing) showDriveDialog = false },
                    icon = {
                        Icon(
                            if (driveConnected) Icons.Default.CloudDone else Icons.Default.CloudQueue,
                            contentDescription = null,
                            tint = palette.accentBlue
                        )
                    },
                    title = { Text("Google Drive Eşitleme", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (driveConnected) "Durum: Bağlı" else "Durum: Bağlı değil",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = if (driveConnected) Color(0xFF16A34A) else palette.textSecondary
                            )
                            Text(
                                text = "Son eşitleme: $lastSyncText",
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                            Text(
                                text = "Yalnızca değişen dosyalar (çizimler, klasörler, görseller, ayarlar) Drive'daki \"SlideNotes Backup\" klasörüne artımlı olarak eşitlenir.",
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text("Her değişiklikte otomatik eşitle", fontSize = 13.sp, color = palette.textPrimary)
                                    Text("Çizim, not ve klasör değişikliklerinde anlık yedekler", fontSize = 11.sp, color = palette.textSecondary)
                                }
                                Switch(
                                    checked = driveAutoSync,
                                    onCheckedChange = { enabled ->
                                        driveAutoSync = enabled
                                        store.setDriveAutoSyncEnabled(enabled)
                                    }
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text("Sadece sınırsız Wi-Fi", fontSize = 13.sp, color = palette.textPrimary)
                                    Text("Mobil veri ve paylaşılan Wi-Fi (hotspot) hariç", fontSize = 11.sp, color = palette.textSecondary)
                                }
                                Switch(
                                    checked = driveWifiOnly,
                                    onCheckedChange = { enabled ->
                                        driveWifiOnly = enabled
                                        store.setDriveWifiOnly(enabled)
                                    }
                                )
                            }

                            if (driveSyncing) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(driveStatusMsg ?: "Eşitleniyor...", fontSize = 12.sp, color = palette.accentBlue)
                                }
                            } else if (!driveStatusMsg.isNullOrBlank()) {
                                Surface(
                                    color = palette.appBg,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, palette.hairline),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = driveStatusMsg!!,
                                        fontSize = 12.sp,
                                        color = palette.textPrimary,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }

                            HorizontalDivider(color = palette.hairline)

                            Button(
                                onClick = { triggerDriveAction("UPLOAD") },
                                enabled = !driveSyncing,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.accentBlue),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (driveConnected) "Drive'a Şimdi Yedekle" else "Google ile Bağlan ve Yedekle")
                            }

                            OutlinedButton(
                                onClick = { triggerDriveAction("DOWNLOAD") },
                                enabled = !driveSyncing,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Drive'dan Geri Yükle")
                            }

                            if (driveConnected) {
                                TextButton(
                                    onClick = {
                                        driveConnected = false
                                        store.setDriveConnected(false)
                                        store.clearDriveManifest()
                                        driveStatusMsg = "Google Drive bağlantısı kesildi."
                                    },
                                    enabled = !driveSyncing,
                                    modifier = Modifier.align(Alignment.End)
                                ) {
                                    Text("Bağlantıyı Kes", color = Color(0xFFDC2626), fontSize = 12.sp)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = { showDriveDialog = false },
                            enabled = !driveSyncing
                        ) {
                            Text("Kapat")
                        }
                    }
                )
            }

            availableUpdate?.let { info ->
                AlertDialog(
                    onDismissRequest = { availableUpdate = null },
                    icon = { Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = palette.accentBlue) },
                    title = {
                        Text("Yeni Sürüm Mevcut!", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Mevcut: v${BuildConfig.VERSION_NAME}  →  Yeni: ${info.latestTag}",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = palette.accentBlue
                            )
                            if (info.releaseNotes.isNotBlank()) {
                                Surface(
                                    color = palette.appBg,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, palette.hairline),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 220.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .verticalScroll(rememberScrollState())
                                            .padding(10.dp)
                                    ) {
                                        Text(
                                            text = info.releaseNotes,
                                            fontSize = 12.sp,
                                            color = palette.textPrimary,
                                            lineHeight = 18.sp
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "İsterseniz şimdi güncelleyebilir veya mevcut sürümü kullanmaya devam edebilirsiniz.",
                                    fontSize = 13.sp,
                                    color = palette.textSecondary
                                )
                            }
                            TextButton(
                                onClick = {
                                    store.setSkippedUpdateTag(info.latestTag)
                                    availableUpdate = null
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                            ) {
                                Text("Bu sürümü atla", fontSize = 12.sp, color = palette.textSecondary)
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                try {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(info.downloadUrl))
                                    )
                                } catch (_: Exception) {
                                }
                                availableUpdate = null
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accentBlue)
                        ) {
                            Text("Güncelle / İndir")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { availableUpdate = null }) {
                            Text("Şimdi Değil")
                        }
                    }
                )
            }

            importDialogTarget?.let { pending ->
                AddExternalDocumentDialog(
                    pending = pending,
                    folders = folders,
                    onCreateFolder = { name, colorArgb, parentId ->
                        val created = store.createFolder(name, colorArgb, parentId)
                        refreshLibrary()
                        created
                    },
                    onConfirmAdd = { chosenTitle, chosenFolderId ->
                        commitExternalImport(pending, chosenTitle, chosenFolderId)
                    },
                    onViewOnly = {
                        importDialogTarget = null
                    }
                )
            }

            batchImportDialogTarget?.let { batch ->
                BatchExternalImportDialog(
                    batch = batch,
                    folders = folders,
                    onCreateFolder = { name, colorArgb, parentId ->
                        val created = store.createFolder(name, colorArgb, parentId)
                        refreshLibrary()
                        created
                    },
                    onConfirmAddAll = { selectedItems, removedItems, chosenFolderId ->
                        commitBatchExternalImport(selectedItems, removedItems, chosenFolderId)
                    },
                    onCancel = {
                        cancelBatchExternalImport(batch.items)
                    }
                )
            }
        }
    }
}

private data class FolderTreeRow(
    val folder: NoteFolder,
    val depth: Int,
    val hasChildren: Boolean
)

@Composable
private fun AddExternalDocumentDialog(
    pending: PendingExternalImport,
    folders: List<NoteFolder>,
    onCreateFolder: (name: String, colorArgb: Int, parentId: String?) -> NoteFolder,
    onConfirmAdd: (title: String, folderId: String?) -> Unit,
    onViewOnly: () -> Unit
) {
    val palette = LocalUiPalette.current
    var title by remember(pending.documentId) { mutableStateOf(pending.defaultTitle) }
    var chosenFolderId by remember(pending.documentId) { mutableStateOf(pending.suggestedFolderId) }
    var showNewFolderRow by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    // Expandable tree state: auto-expand ancestors of suggestedFolderId if it's nested
    val expandedFolderIds = remember(pending.documentId) {
        mutableStateListOf<String>().apply {
            var cur = folders.firstOrNull { it.id == pending.suggestedFolderId }?.parentFolderId
            val visited = HashSet<String>()
            while (cur != null && visited.add(cur)) {
                add(cur)
                cur = folders.firstOrNull { it.id == cur }?.parentFolderId
            }
        }
    }

    val visibleFolderRows = remember(folders, expandedFolderIds.toList()) {
        val folderById = folders.associateBy { it.id }
        val childrenByParent = folders.groupBy { f ->
            val p = f.parentFolderId
            if (p != null && folderById.containsKey(p)) p else null
        }
        val rows = mutableListOf<FolderTreeRow>()
        val visited = HashSet<String>()
        fun appendChildren(parentId: String?, depth: Int) {
            val children = childrenByParent[parentId].orEmpty()
            for (f in children) {
                if (!visited.add(f.id)) continue
                val hasKids = !childrenByParent[f.id].isNullOrEmpty()
                rows.add(FolderTreeRow(folder = f, depth = depth, hasChildren = hasKids))
                if (hasKids && f.id in expandedFolderIds) {
                    appendChildren(f.id, depth + 1)
                }
            }
        }
        appendChildren(null, 0)
        rows
    }

    val formatLabel = pending.format.name
    val pageUnit = if (pending.format == PresentationFormat.PDF) "sayfa" else "slayt"

    AlertDialog(
        onDismissRequest = onViewOnly,
        icon = {
            Icon(
                Icons.Default.LibraryAdd,
                contentDescription = null,
                tint = palette.accentBlue
            )
        },
        title = {
            Text(
                text = "Nota Ekle",
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = palette.accentBlueSoft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            Icons.Default.Description,
                            contentDescription = null,
                            tint = palette.accentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "$formatLabel • ${pending.slideCount} $pageUnit",
                            color = palette.accentBlue,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    }
                }

                Text(
                    text = "Dosya SlideNotes içine kopyalanır; artık başka uygulamaya dönmeden doğrudan SlideNotes'tan açabilirsiniz.",
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    lineHeight = 17.sp
                )

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Belge adı") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Klasör seçin",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = palette.textPrimary
                    )
                    TextButton(
                        onClick = { showNewFolderRow = !showNewFolderRow },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text(
                            if (showNewFolderRow) "Vazgeç" else "+ Yeni Klasör",
                            fontSize = 12.sp
                        )
                    }
                }

                if (showNewFolderRow) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newFolderName,
                            onValueChange = { newFolderName = it },
                            placeholder = { Text("Klasör adı", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = {
                                if (newFolderName.isNotBlank()) {
                                    val parentId = chosenFolderId
                                    val created = onCreateFolder(newFolderName.trim(), 0xFF2563EB.toInt(), parentId)
                                    if (parentId != null && parentId !in expandedFolderIds) {
                                        expandedFolderIds.add(parentId)
                                    }
                                    chosenFolderId = created.id
                                    newFolderName = ""
                                    showNewFolderRow = false
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text("Ekle", fontSize = 12.sp)
                        }
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 210.dp)
                ) {
                    item {
                        val isRootSelected = chosenFolderId == null
                        Surface(
                            color = if (isRootSelected) palette.accentBlueSoft else palette.appBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                width = if (isRootSelected) 1.5.dp else 1.dp,
                                color = if (isRootSelected) palette.accentBlue else palette.hairline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { chosenFolderId = null }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    Icons.Default.Home,
                                    contentDescription = null,
                                    tint = if (isRootSelected) palette.accentBlue else palette.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Ana Klasör",
                                    color = if (isRootSelected) palette.accentBlue else palette.textPrimary,
                                    fontWeight = if (isRootSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isRootSelected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = palette.accentBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    items(visibleFolderRows, key = { it.folder.id }) { row ->
                        val folder = row.folder
                        val isSelected = chosenFolderId == folder.id
                        val isExpanded = folder.id in expandedFolderIds
                        Surface(
                            color = if (isSelected) palette.accentBlueSoft else palette.appBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) palette.accentBlue else palette.hairline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (row.depth * 18).dp)
                                .clickable { chosenFolderId = folder.id }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                if (row.hasChildren) {
                                    IconButton(
                                        onClick = {
                                            if (isExpanded) expandedFolderIds.remove(folder.id)
                                            else expandedFolderIds.add(folder.id)
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                                            contentDescription = if (isExpanded) "Alt klasörleri gizle" else "Alt klasörleri göster",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else {
                                    Spacer(Modifier.width(8.dp))
                                }
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = Color(folder.colorArgb),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = folder.name,
                                    color = if (isSelected) palette.accentBlue else palette.textPrimary,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = palette.accentBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmAdd(title, chosenFolderId) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accentBlue)
            ) {
                Icon(Icons.Default.LibraryAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Nota Ekle")
            }
        },
        dismissButton = {
            TextButton(onClick = onViewOnly) {
                Text("Sadece Görüntüle")
            }
        }
    )
}

@Composable
private fun BatchExternalImportDialog(
    batch: PendingBatchExternalImport,
    folders: List<NoteFolder>,
    onCreateFolder: (name: String, colorArgb: Int, parentId: String?) -> NoteFolder,
    onConfirmAddAll: (selectedItems: List<PendingExternalImport>, removedItems: List<PendingExternalImport>, folderId: String?) -> Unit,
    onCancel: () -> Unit
) {
    val palette = LocalUiPalette.current
    val selectedItems = remember(batch.batchId) {
        mutableStateListOf<PendingExternalImport>().apply { addAll(batch.items) }
    }
    val removedItems = remember(batch.batchId) {
        mutableStateListOf<PendingExternalImport>()
    }
    var chosenFolderId by remember(batch.batchId) { mutableStateOf(batch.suggestedFolderId) }
    var showNewFolderRow by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    val expandedFolderIds = remember(batch.batchId) {
        mutableStateListOf<String>().apply {
            var cur = folders.firstOrNull { it.id == batch.suggestedFolderId }?.parentFolderId
            val visited = HashSet<String>()
            while (cur != null && visited.add(cur)) {
                add(cur)
                cur = folders.firstOrNull { it.id == cur }?.parentFolderId
            }
        }
    }

    val visibleFolderRows = remember(folders, expandedFolderIds.toList()) {
        val folderById = folders.associateBy { it.id }
        val childrenByParent = folders.groupBy { f ->
            val p = f.parentFolderId
            if (p != null && folderById.containsKey(p)) p else null
        }
        val rows = mutableListOf<FolderTreeRow>()
        val visited = HashSet<String>()
        fun appendChildren(parentId: String?, depth: Int) {
            val children = childrenByParent[parentId].orEmpty()
            for (f in children) {
                if (!visited.add(f.id)) continue
                val hasKids = !childrenByParent[f.id].isNullOrEmpty()
                rows.add(FolderTreeRow(folder = f, depth = depth, hasChildren = hasKids))
                if (hasKids && f.id in expandedFolderIds) {
                    appendChildren(f.id, depth + 1)
                }
            }
        }
        appendChildren(null, 0)
        rows
    }

    val totalPages = selectedItems.sumOf { it.slideCount }

    AlertDialog(
        onDismissRequest = onCancel,
        icon = {
            Icon(
                Icons.Default.LibraryAdd,
                contentDescription = null,
                tint = palette.accentBlue
            )
        },
        title = {
            Text(
                text = "Notlara Ekle (${selectedItems.size} belge)",
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = palette.accentBlueSoft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            Icons.Default.Description,
                            contentDescription = null,
                            tint = palette.accentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${selectedItems.size} belge • Toplam $totalPages sayfa",
                            color = palette.accentBlue,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    }
                }

                if (batch.skippedCount > 0) {
                    Text(
                        text = "${batch.skippedCount} dosya okunamadı veya desteklenmeyen formatta olduğu için atlandı.",
                        fontSize = 11.sp,
                        color = Color(0xFFDC2626),
                        lineHeight = 15.sp
                    )
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 135.dp)
                ) {
                    items(selectedItems, key = { it.documentId }) { item ->
                        val unit = if (item.format == PresentationFormat.PDF) "sayfa" else "slayt"
                        Surface(
                            color = palette.appBg,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, palette.hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp)
                            ) {
                                Icon(
                                    Icons.Default.Description,
                                    contentDescription = null,
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.defaultTitle,
                                        color = palette.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${item.format.name} • ${item.slideCount} $unit",
                                        color = palette.textSecondary,
                                        fontSize = 10.sp
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        selectedItems.remove(item)
                                        removedItems.add(item)
                                    },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Listeden çıkar",
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Klasör seçin",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = palette.textPrimary
                    )
                    TextButton(
                        onClick = { showNewFolderRow = !showNewFolderRow },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text(
                            if (showNewFolderRow) "Vazgeç" else "+ Yeni Klasör",
                            fontSize = 12.sp
                        )
                    }
                }

                if (showNewFolderRow) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newFolderName,
                            onValueChange = { newFolderName = it },
                            placeholder = { Text("Klasör adı", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = {
                                if (newFolderName.isNotBlank()) {
                                    val parentId = chosenFolderId
                                    val created = onCreateFolder(newFolderName.trim(), 0xFF2563EB.toInt(), parentId)
                                    if (parentId != null && parentId !in expandedFolderIds) {
                                        expandedFolderIds.add(parentId)
                                    }
                                    chosenFolderId = created.id
                                    newFolderName = ""
                                    showNewFolderRow = false
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text("Ekle", fontSize = 12.sp)
                        }
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 170.dp)
                ) {
                    item {
                        val isRootSelected = chosenFolderId == null
                        Surface(
                            color = if (isRootSelected) palette.accentBlueSoft else palette.appBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                width = if (isRootSelected) 1.5.dp else 1.dp,
                                color = if (isRootSelected) palette.accentBlue else palette.hairline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { chosenFolderId = null }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    Icons.Default.Home,
                                    contentDescription = null,
                                    tint = if (isRootSelected) palette.accentBlue else palette.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Ana Klasör",
                                    color = if (isRootSelected) palette.accentBlue else palette.textPrimary,
                                    fontWeight = if (isRootSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isRootSelected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = palette.accentBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    items(visibleFolderRows, key = { it.folder.id }) { row ->
                        val folder = row.folder
                        val isSelected = chosenFolderId == folder.id
                        val isExpanded = folder.id in expandedFolderIds
                        Surface(
                            color = if (isSelected) palette.accentBlueSoft else palette.appBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) palette.accentBlue else palette.hairline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (row.depth * 18).dp)
                                .clickable { chosenFolderId = folder.id }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                if (row.hasChildren) {
                                    IconButton(
                                        onClick = {
                                            if (isExpanded) expandedFolderIds.remove(folder.id)
                                            else expandedFolderIds.add(folder.id)
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                                            contentDescription = if (isExpanded) "Alt klasörleri gizle" else "Alt klasörleri göster",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else {
                                    Spacer(Modifier.width(8.dp))
                                }
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = Color(folder.colorArgb),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = folder.name,
                                    color = if (isSelected) palette.accentBlue else palette.textPrimary,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = palette.accentBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmAddAll(selectedItems.toList(), removedItems.toList(), chosenFolderId) },
                enabled = selectedItems.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.accentBlue)
            ) {
                Icon(Icons.Default.LibraryAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Tümünü Ekle (${selectedItems.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("İptal")
            }
        }
    )
}

private data class EditorSnapshot(
    val slides: List<Slide>,
    val originIndices: List<Int>,
    val strokesBySlide: Map<Int, List<InkStroke>>,
    val imagesBySlide: Map<Int, List<UserImageOverlay>>,
    val insertedBlankPages: List<InsertedBlankPage>,
    val deletedOriginalSlideIndices: List<Int>,
    val notePageTemplates: Map<Int, PageTemplate>,
    val currentSlideIndex: Int
)

@Composable
private fun PresentationEditorScreen(
    presentation: Presentation,
    openTabs: List<Presentation>,
    activeTabIndex: Int,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
    onOpenHomeLibrary: () -> Unit,
    store: AnnotationStore,
    isDarkMode: Boolean,
    onToggleDarkMode: () -> Unit,
    isUnsavedExternalDoc: Boolean = false,
    onRequestAddToNotes: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bitmapCache = remember(presentation.id) {
        SlideBitmapCache(presentation.media, presentation.pdfCachePath)
    }
    DisposableEffect(presentation.id) {
        onDispose { bitmapCache.clear() }
    }

    val savedData = remember(presentation.id) { store.loadAnnotations(presentation.id) }

    // Restore inserted blank pages (with their templates!)
    val insertedBlankPages = remember(presentation.id) {
        mutableStateListOf<InsertedBlankPage>().apply {
            val savedPages = savedData?.insertedBlankPages.orEmpty()
            if (savedPages.isNotEmpty()) {
                addAll(savedPages)
            } else {
                savedData?.insertedBlankSlidePositions?.forEach { pos ->
                    add(InsertedBlankPage(pos, PageTemplate.BLANK))
                }
            }
        }
    }

    val notePageTemplates = remember(presentation.id) {
        mutableStateMapOf<Int, PageTemplate>().apply {
            savedData?.notePageTemplates?.forEach { (idx, tmpl) -> put(idx, tmpl) }
        }
    }

    val deletedOriginalSlideIndices = remember(presentation.id) {
        mutableStateListOf<Int>().apply {
            savedData?.deletedOriginalSlideIndices?.let { addAll(it) }
        }
    }

    // Track whether each active slide is an original slide (originalIdx >= 0) or an inserted blank page (-1)
    val slideOriginIndices = remember(presentation.id) {
        mutableStateListOf<Int>()
    }

    val activeSlides = remember(presentation.id) {
        mutableStateListOf<Slide>().apply {
            slideOriginIndices.clear()
            val deletedSet = deletedOriginalSlideIndices.toSet()
            val basePairs = presentation.slides
                .mapIndexedNotNull { origIdx, sl ->
                    if (presentation.format != PresentationFormat.NOTE && origIdx in deletedSet) null
                    else origIdx to sl
                }
                .toMutableList()

            if (presentation.format != PresentationFormat.NOTE) {
                for (bp in insertedBlankPages.sortedBy { it.position }) {
                    val safePos = bp.position.coerceIn(0, basePairs.size)
                    basePairs.add(
                        safePos,
                        -1 to Slide(
                            index = safePos,
                            title = bp.template.displayName,
                            background = SlideBackground.Solid(ColorUtil.WHITE),
                            pageTemplate = bp.template
                        )
                    )
                }
            } else {
                for (i in basePairs.indices) {
                    val tmpl = notePageTemplates[i] ?: basePairs[i].second.pageTemplate
                    basePairs[i] = i to basePairs[i].second.copy(pageTemplate = tmpl)
                }
            }
            if (basePairs.isEmpty()) {
                basePairs.add(
                    -1 to Slide(
                        index = 0,
                        title = "Boş Sayfa",
                        background = SlideBackground.Solid(ColorUtil.WHITE)
                    )
                )
            }
            basePairs.forEachIndexed { idx, (origIdx, sl) ->
                slideOriginIndices.add(origIdx)
                add(sl.copy(index = idx))
            }
        }
    }

    var currentSlideIndex by remember(presentation.id) {
        mutableIntStateOf((savedData?.lastSlideIndex ?: 0).coerceIn(0, (activeSlides.size - 1).coerceAtLeast(0)))
    }

    val strokesBySlide = remember(presentation.id) {
        mutableStateMapOf<Int, List<InkStroke>>().apply {
            savedData?.slides?.forEach { (idx, list) -> put(idx, list) }
        }
    }
    val imagesBySlide = remember(presentation.id) {
        mutableStateMapOf<Int, List<UserImageOverlay>>().apply {
            savedData?.imagesBySlide?.forEach { (idx, list) -> put(idx, list) }
        }
    }
    var selectedImageId by remember(currentSlideIndex) { mutableStateOf<String?>(null) }

    val undoHistory = remember(presentation.id) { mutableStateListOf<EditorSnapshot>() }
    val redoHistory = remember(presentation.id) { mutableStateListOf<EditorSnapshot>() }
    var slideIndexPendingDelete by remember { mutableStateOf<Int?>(null) }

    val thumbnailCache = remember(presentation.id) { mutableStateMapOf<Int, Bitmap>() }
    DisposableEffect(presentation.id) {
        onDispose {
            thumbnailCache.values.forEach { if (!it.isRecycled) it.recycle() }
            thumbnailCache.clear()
        }
    }

    var animationModeEnabled by remember { mutableStateOf(true) }
    val completedStepsBySlide = remember(presentation.id) {
        mutableStateMapOf<Int, Int>().apply {
            savedData?.animationProgressBySlide?.forEach { (idx, step) -> put(idx, step) }
        }
    }
    var activeStepIndex by remember(currentSlideIndex) { mutableIntStateOf(-1) }
    val animProgress = remember { Animatable(1f) }
    var textSelectionPopup by remember { mutableStateOf<Pair<String, String>?>(null) }
    val clipboardManager = LocalClipboardManager.current

    // Per-document tool state: restores this note's saved pen/color/size; new notes inherit last-used note's tools!
    val initTools = remember(presentation.id) {
        savedData?.toolState ?: store.getLastToolState()
    }
    var currentTool by remember(presentation.id) { mutableStateOf(initTools.currentTool) }
    var eraserMode by remember(presentation.id) { mutableStateOf(initTools.eraserMode) }
    var pixelEraserRadiusRatio by remember(presentation.id) { mutableFloatStateOf(initTools.pixelEraserRadiusRatio) }
    var penColor by remember(presentation.id) { mutableIntStateOf(initTools.penColor) }
    var highlighterColor by remember(presentation.id) { mutableIntStateOf(initTools.highlighterColor) }
    var tapeColor by remember(presentation.id) { mutableIntStateOf(initTools.tapeColor) }
    var penWidthRatio by remember(presentation.id) { mutableFloatStateOf(initTools.penWidthRatio) }
    var highlighterWidthRatio by remember(presentation.id) { mutableFloatStateOf(initTools.highlighterWidthRatio) }
    var tapeWidthRatio by remember(presentation.id) { mutableFloatStateOf(initTools.tapeWidthRatio) }
    var highlighterAlpha by remember(presentation.id) { mutableFloatStateOf(initTools.highlighterAlpha) }
    var highlighterAutoTextSize by remember { mutableStateOf(store.isHighlighterAutoTextSize()) }
    var tapeAutoTextSize by remember { mutableStateOf(store.isTapeAutoTextSize()) }
    var stylusOnlyMode by remember { mutableStateOf(true) }
    var lassoRecolorTarget by remember { mutableStateOf<Pair<Int, Set<String>>?>(null) }

    // Customizable Samsung Notes-style quick color (0..6) & thickness (0..3) toolbar shortcuts
    var quickColorCount by remember { mutableIntStateOf(store.getQuickColorCount()) }
    val quickColors = remember { mutableStateListOf<Int>().apply { addAll(store.getQuickColors()) } }
    var quickWidthCount by remember { mutableIntStateOf(store.getQuickWidthCount()) }
    val quickWidths = remember { mutableStateListOf<Float>().apply { addAll(store.getQuickWidths()) } }
    var toolbarDock by remember { mutableStateOf(store.getToolbarDockPosition()) }
    var showToolbarSettings by remember { mutableStateOf(false) }
    var editingQuickColorSlot by remember { mutableStateOf<Int?>(null) }
    var scrollMode by remember(presentation.id) {
        mutableStateOf(savedData?.pageScrollMode ?: PageScrollMode.PAGED)
    }
    val noteOrientation = remember(presentation.id) {
        savedData?.noteOrientation ?: if (presentation.slideWidthPx > presentation.slideHeightPx) {
            PageOrientation.LANDSCAPE
        } else {
            PageOrientation.PORTRAIT
        }
    }
    val verticalListState = rememberLazyListState(initialFirstVisibleItemIndex = currentSlideIndex)
    var openPopupTool by remember { mutableStateOf<DrawingTool?>(null) }
    var showColorPicker by remember { mutableStateOf(false) }
    var showAddPageDialog by remember { mutableStateOf(false) }
    var showSlideList by remember { mutableStateOf(false) }
    var currentZoom by remember { mutableFloatStateOf(1f) }
    var verticalZoomScale by remember(presentation.id) { mutableFloatStateOf(1f) }
    var verticalPanXPx by remember(presentation.id) { mutableFloatStateOf(0f) }
    var isStylusHoveringStage by remember { mutableStateOf(false) }
    var lastStylusStageMs by remember { mutableLongStateOf(0L) }
    var stageViewRef by remember { mutableStateOf<SlideStageView?>(null) }

    val currentSlide = activeSlides.getOrNull(currentSlideIndex) ?: return
    val currentStrokes = strokesBySlide[currentSlideIndex].orEmpty()
    val currentImages = imagesBySlide[currentSlideIndex].orEmpty()
    val totalAnimSteps = currentSlide.animationSteps.size
    val completedSteps = (completedStepsBySlide[currentSlideIndex] ?: 0).coerceIn(0, totalAnimSteps)
    val isPdfOrNote = presentation.format == PresentationFormat.PDF || presentation.format == PresentationFormat.NOTE

    fun currentToolStateSnapshot(): DocumentToolState = DocumentToolState(
        currentTool = currentTool,
        penColor = penColor,
        highlighterColor = highlighterColor,
        tapeColor = tapeColor,
        penWidthRatio = penWidthRatio,
        highlighterWidthRatio = highlighterWidthRatio,
        tapeWidthRatio = tapeWidthRatio,
        highlighterAlpha = highlighterAlpha,
        eraserMode = eraserMode,
        pixelEraserRadiusRatio = pixelEraserRadiusRatio
    )

    fun persistNow() {
        val strokesSnapshot = strokesBySlide.toMap()
        val imagesSnapshot = imagesBySlide.toMap()
        val blanksSnapshot = insertedBlankPages.toList()
        val deletedSnapshot = deletedOriginalSlideIndices.toList()
        val templatesSnapshot = notePageTemplates.toMap()
        val animProgressSnapshot = completedStepsBySlide.toMap()
        val totalPages = activeSlides.size
        val modeSnapshot = scrollMode
        val toolSnapshot = currentToolStateSnapshot()
        store.setLastToolState(toolSnapshot)
        scope.launch(Dispatchers.IO) {
            store.saveAnnotations(
                documentId = presentation.id,
                title = presentation.title,
                lastSlideIndex = currentSlideIndex,
                slides = strokesSnapshot,
                imagesBySlide = imagesSnapshot,
                insertedBlankPages = blanksSnapshot,
                deletedOriginalSlideIndices = deletedSnapshot,
                totalNotePages = totalPages,
                notePageTemplates = templatesSnapshot,
                noteOrientation = noteOrientation,
                pageScrollMode = modeSnapshot,
                animationProgressBySlide = animProgressSnapshot,
                toolState = toolSnapshot
            )
        }
    }

    // Auto-save per-document & last-used global tool settings (debounced so dragging sliders stays 120fps!)
    LaunchedEffect(
        presentation.id,
        currentTool,
        penColor,
        highlighterColor,
        tapeColor,
        penWidthRatio,
        highlighterWidthRatio,
        tapeWidthRatio,
        highlighterAlpha,
        eraserMode,
        pixelEraserRadiusRatio
    ) {
        delay(500L)
        persistNow()
    }

    fun refreshSlideThumbAndCover(slideIdx: Int) {
        thumbnailCache.remove(slideIdx)
        if (slideIdx == 0) {
            val sl = activeSlides.firstOrNull() ?: return
            val imgs = imagesBySlide[0].orEmpty()
            scope.launch(Dispatchers.Default) {
                try {
                    val thumb = SlideCanvasRenderer.renderThumbnail(
                        slide = sl,
                        aspectRatio = presentation.aspectRatio,
                        slideWidthPt = presentation.slideWidthPt,
                        bitmapCache = bitmapCache,
                        thumbWidthPx = 320,
                        userImages = imgs
                    )
                    store.saveDocumentThumbnail(presentation.id, thumb)
                    thumb.recycle()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun captureSnapshot(): EditorSnapshot = EditorSnapshot(
        slides = activeSlides.toList(),
        originIndices = slideOriginIndices.toList(),
        strokesBySlide = strokesBySlide.mapValues { it.value.toList() },
        imagesBySlide = imagesBySlide.mapValues { it.value.toList() },
        insertedBlankPages = insertedBlankPages.toList(),
        deletedOriginalSlideIndices = deletedOriginalSlideIndices.toList(),
        notePageTemplates = notePageTemplates.toMap(),
        currentSlideIndex = currentSlideIndex
    )

    fun pushUndoSnapshot() {
        undoHistory.add(captureSnapshot())
        if (undoHistory.size > 40) undoHistory.removeAt(0)
        redoHistory.clear()
    }

    fun applySnapshot(snap: EditorSnapshot) {
        activeSlides.clear()
        activeSlides.addAll(snap.slides)
        slideOriginIndices.clear()
        slideOriginIndices.addAll(snap.originIndices)
        strokesBySlide.clear()
        strokesBySlide.putAll(snap.strokesBySlide)
        imagesBySlide.clear()
        imagesBySlide.putAll(snap.imagesBySlide)
        insertedBlankPages.clear()
        insertedBlankPages.addAll(snap.insertedBlankPages)
        deletedOriginalSlideIndices.clear()
        deletedOriginalSlideIndices.addAll(snap.deletedOriginalSlideIndices)
        notePageTemplates.clear()
        notePageTemplates.putAll(snap.notePageTemplates)
        currentSlideIndex = snap.currentSlideIndex.coerceIn(0, (activeSlides.size - 1).coerceAtLeast(0))
        selectedImageId = null
        thumbnailCache.clear()
        persistNow()
        refreshSlideThumbAndCover(0)
    }

    fun deleteSlideAt(pos: Int) {
        if (activeSlides.size <= 1 || pos !in activeSlides.indices) return
        pushUndoSnapshot()
        val origIdx = slideOriginIndices.getOrNull(pos) ?: -1

        activeSlides.removeAt(pos)
        if (pos in slideOriginIndices.indices) slideOriginIndices.removeAt(pos)
        for (i in activeSlides.indices) {
            activeSlides[i] = activeSlides[i].copy(index = i)
        }

        // Shift strokes & images down for indices > pos
        val newStrokes = strokesBySlide.entries.mapNotNull { (k, v) ->
            when {
                k == pos -> null
                k > pos -> (k - 1) to v
                else -> k to v
            }
        }.toMap()
        strokesBySlide.clear()
        strokesBySlide.putAll(newStrokes)

        val newImages = imagesBySlide.entries.mapNotNull { (k, v) ->
            when {
                k == pos -> null
                k > pos -> (k - 1) to v
                else -> k to v
            }
        }.toMap()
        imagesBySlide.clear()
        imagesBySlide.putAll(newImages)

        if (presentation.format == PresentationFormat.NOTE) {
            val newTmpls = notePageTemplates.entries.mapNotNull { (k, v) ->
                when {
                    k == pos -> null
                    k > pos -> (k - 1) to v
                    else -> k to v
                }
            }.toMap()
            notePageTemplates.clear()
            notePageTemplates.putAll(newTmpls)
        } else {
            if (origIdx >= 0) {
                if (!deletedOriginalSlideIndices.contains(origIdx)) {
                    deletedOriginalSlideIndices.add(origIdx)
                }
            }
            val updatedBlanks = insertedBlankPages.mapNotNull { bp ->
                when {
                    bp.position == pos -> null
                    bp.position > pos -> bp.copy(position = bp.position - 1)
                    else -> bp
                }
            }
            insertedBlankPages.clear()
            insertedBlankPages.addAll(updatedBlanks)
        }

        thumbnailCache.keys.filter { it >= pos }.forEach { thumbnailCache.remove(it) }
        selectedImageId = null
        currentSlideIndex = currentSlideIndex.coerceIn(0, activeSlides.lastIndex)
        stageViewRef?.resetZoom()
        persistNow()
        if (pos == 0) refreshSlideThumbAndCover(0)
    }

    fun insertBlankPageAfterCurrent(template: PageTemplate) {
        pushUndoSnapshot()
        val insertPos = (currentSlideIndex + 1).coerceIn(0, activeSlides.size)
        val newSlide = Slide(
            index = insertPos,
            title = if (presentation.format == PresentationFormat.NOTE) "Sayfa ${insertPos + 1}" else template.displayName,
            background = SlideBackground.Solid(ColorUtil.WHITE),
            pageTemplate = template
        )
        activeSlides.add(insertPos, newSlide)
        slideOriginIndices.add(insertPos, -1)
        for (i in activeSlides.indices) {
            activeSlides[i] = activeSlides[i].copy(index = i)
        }

        val shiftedStrokes = strokesBySlide.entries.associate { (k, v) -> (if (k >= insertPos) k + 1 else k) to v }
        strokesBySlide.clear()
        strokesBySlide.putAll(shiftedStrokes)

        val shiftedImages = imagesBySlide.entries.associate { (k, v) -> (if (k >= insertPos) k + 1 else k) to v }
        imagesBySlide.clear()
        imagesBySlide.putAll(shiftedImages)

        if (presentation.format == PresentationFormat.NOTE) {
            val shiftedTmpls = notePageTemplates.entries.associate { (k, v) -> (if (k >= insertPos) k + 1 else k) to v }.toMutableMap()
            shiftedTmpls[insertPos] = template
            notePageTemplates.clear()
            notePageTemplates.putAll(shiftedTmpls)
        } else {
            val shiftedBlanks = insertedBlankPages.map {
                if (it.position >= insertPos) it.copy(position = it.position + 1) else it
            } + InsertedBlankPage(insertPos, template)
            insertedBlankPages.clear()
            insertedBlankPages.addAll(shiftedBlanks.sortedBy { it.position })
        }

        thumbnailCache.keys.filter { it >= insertPos }.forEach { thumbnailCache.remove(it) }
        currentSlideIndex = insertPos
        stageViewRef?.resetZoom()
        persistNow()
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val overlay = withContext(Dispatchers.IO) {
                    try {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: return@withContext null
                        val outFile = File(store.userImagesDir, "img_${UUID.randomUUID()}.bin")
                        outFile.writeBytes(bytes)
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(outFile.absolutePath, opts)
                        val imgW = opts.outWidth.coerceAtLeast(1).toFloat()
                        val imgH = opts.outHeight.coerceAtLeast(1).toFloat()
                        val imgAspect = imgW / imgH
                        val normW = 0.42f
                        val normH = (normW * presentation.aspectRatio / imgAspect).coerceIn(0.12f, 0.72f)
                        UserImageOverlay(
                            id = UUID.randomUUID().toString(),
                            filePath = outFile.absolutePath,
                            left = ((1f - normW) / 2f).coerceIn(0.04f, 0.55f),
                            top = ((1f - normH) / 2f).coerceIn(0.04f, 0.55f),
                            width = normW,
                            height = normH
                        )
                    } catch (_: Exception) {
                        null
                    }
                }
                if (overlay != null) {
                    pushUndoSnapshot()
                    imagesBySlide[currentSlideIndex] = currentImages + overlay
                    selectedImageId = overlay.id
                    refreshSlideThumbAndCover(currentSlideIndex)
                    persistNow()
                }
            }
        }
    }

    fun updateCurrentSlideStrokes(newStrokes: List<InkStroke>) {
        pushUndoSnapshot()
        strokesBySlide[currentSlideIndex] = newStrokes
        persistNow()
    }

    fun updateSlideImages(slideIdx: Int, updatedImgs: List<UserImageOverlay>) {
        pushUndoSnapshot()
        imagesBySlide[slideIdx] = updatedImgs
        refreshSlideThumbAndCover(slideIdx)
        persistNow()
    }

    fun toggleTapeOnSlide(slideIdx: Int, tapeId: String) {
        val list = strokesBySlide[slideIdx].orEmpty()
        val updated = list.map { st ->
            if (st.id == tapeId && st.tool == DrawingTool.TAPE) st.copy(revealed = !st.revealed) else st
        }
        strokesBySlide[slideIdx] = updated
        persistNow()
    }

    fun setAllTapesRevealed(revealed: Boolean) {
        val list = strokesBySlide[currentSlideIndex].orEmpty()
        if (list.none { it.tool == DrawingTool.TAPE }) return
        strokesBySlide[currentSlideIndex] = list.map { st ->
            if (st.tool == DrawingTool.TAPE) st.copy(revealed = revealed) else st
        }
        persistNow()
    }

    fun undo() {
        if (undoHistory.isEmpty()) return
        redoHistory.add(captureSnapshot())
        val prev = undoHistory.removeAt(undoHistory.lastIndex)
        applySnapshot(prev)
    }

    fun redo() {
        if (redoHistory.isEmpty()) return
        undoHistory.add(captureSnapshot())
        val next = redoHistory.removeAt(redoHistory.lastIndex)
        applySnapshot(next)
    }

    fun playNextAnimationOrSlide() {
        if (animationModeEnabled && completedSteps < totalAnimSteps) {
            val stepToPlay = completedSteps
            val duration = currentSlide.animationSteps.getOrNull(stepToPlay)
                ?.effects?.maxOfOrNull { it.durationMs } ?: 450
            activeStepIndex = stepToPlay
            completedStepsBySlide[currentSlideIndex] = stepToPlay + 1
            persistNow()
            scope.launch {
                animProgress.snapTo(0f)
                animProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = duration, easing = LinearEasing)
                )
                activeStepIndex = -1
            }
        } else if (currentSlideIndex < activeSlides.lastIndex) {
            currentSlideIndex++
            if (scrollMode == PageScrollMode.VERTICAL_SCROLL) {
                scope.launch { verticalListState.animateScrollToItem(currentSlideIndex) }
            } else {
                stageViewRef?.resetZoom()
            }
            persistNow()
        }
    }

    fun playPrevAnimationOrSlide() {
        if (animationModeEnabled && completedSteps > 0) {
            activeStepIndex = -1
            completedStepsBySlide[currentSlideIndex] = (completedSteps - 1).coerceAtLeast(0)
            persistNow()
        } else if (currentSlideIndex > 0) {
            currentSlideIndex--
            if (scrollMode == PageScrollMode.VERTICAL_SCROLL) {
                scope.launch { verticalListState.animateScrollToItem(currentSlideIndex) }
            } else {
                stageViewRef?.resetZoom()
            }
            persistNow()
        }
    }

    val activeColor = when (currentTool) {
        DrawingTool.HIGHLIGHTER -> highlighterColor
        DrawingTool.TAPE -> tapeColor
        else -> penColor
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StageBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // ─── MULTI-DOCUMENT TAB STRIP ────────────────────────────────
        Surface(
            color = AppBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    // Home button (keeps all tabs open!)
                    IconButton(
                        onClick = {
                            persistNow()
                            onOpenHomeLibrary()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Default.Home, contentDescription = "Kütüphane", tint = TextPrimary, modifier = Modifier.size(20.dp))
                    }

                    openTabs.forEachIndexed { idx, tab ->
                        val isActive = idx == activeTabIndex
                        Surface(
                            color = if (isActive) CardBg else Color.Transparent,
                            shape = RoundedCornerShape(10.dp),
                            border = if (isActive) BorderStroke(1.dp, Hairline) else null,
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .clickable {
                                    if (!isActive) {
                                        persistNow()
                                        onSelectTab(idx)
                                    }
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp)
                            ) {
                                Text(
                                    text = tab.title,
                                    color = if (isActive) AccentBlue else TextSecondary,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 135.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                IconButton(
                                    onClick = {
                                        persistNow()
                                        onCloseTab(idx)
                                    },
                                    modifier = Modifier.size(20.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Sekmeyi Kapat",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }

                    // "+" button to open another document in a new tab
                    IconButton(
                        onClick = {
                            persistNow()
                            onOpenHomeLibrary()
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Yeni Sekme", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
                HorizontalDivider(color = Hairline, thickness = 1.dp)
            }
        }

        if (isUnsavedExternalDoc) {
            Surface(
                color = AccentBlueSoft,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.Default.LibraryAdd,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Bu dosya henüz notlarınıza eklenmedi — kalıcı erişim için kaydedin",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                persistNow()
                                onRequestAddToNotes()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Nota Ekle", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    HorizontalDivider(color = Hairline, thickness = 1.dp)
                }
            }
        }

        // ─── REUSABLE DOCKABLE DRAWING TOOLBAR (TOP / LEFT / RIGHT) ─
        val toolbarItems: @Composable (Boolean) -> Unit = { isVertical ->
            @Composable
            fun ToolbarSep() {
                if (isVertical) {
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.width(34.dp).height(1.dp).background(Hairline))
                    Spacer(Modifier.height(4.dp))
                } else {
                    Spacer(Modifier.width(4.dp))
                    Box(Modifier.height(22.dp).width(1.dp).background(Hairline))
                    Spacer(Modifier.width(4.dp))
                }
            }

            IconButton(
                onClick = { showSlideList = !showSlideList },
                modifier = if (isVertical) Modifier.size(40.dp) else Modifier
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ViewList,
                    contentDescription = "Sayfalar",
                    tint = if (showSlideList) AccentBlue else TextSecondary
                )
            }

            ToolbarSep()

                    // KALEM + ANCHORED POPUP
                    Box {
                        ToolButton(
                            icon = Icons.Default.Edit,
                            label = "Kalem",
                            selected = currentTool == DrawingTool.PEN,
                            iconTint = if (currentTool == DrawingTool.PEN) Color(penColor) else TextSecondary,
                            onClick = {
                                if (currentTool == DrawingTool.PEN) {
                                    openPopupTool = if (openPopupTool == DrawingTool.PEN) null else DrawingTool.PEN
                                } else {
                                    currentTool = DrawingTool.PEN
                                    openPopupTool = null
                                }
                            }
                        )
                        DropdownMenu(
                            expanded = openPopupTool == DrawingTool.PEN,
                            onDismissRequest = { openPopupTool = null },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = CardBg,
                            shadowElevation = 8.dp
                        ) {
                            PenStylePopupContent(
                                title = "Kalem Ayarları",
                                palette = PEN_COLORS,
                                selectedColor = penColor,
                                onSelectColor = { penColor = it },
                                onOpenFullColorPicker = {
                                    openPopupTool = null
                                    showColorPicker = true
                                },
                                widthValue = penWidthRatio,
                                widthRange = 0.0008f..0.030f,
                                onWidthChange = { penWidthRatio = it },
                                onClearSlide = {
                                    if (currentStrokes.isNotEmpty()) updateCurrentSlideStrokes(emptyList())
                                    openPopupTool = null
                                }
                            )
                        }
                    }

                    // DOLMA KALEM + ANCHORED POPUP
                    Box {
                        ToolButton(
                            icon = Icons.Default.Brush,
                            label = "Dolma",
                            selected = currentTool == DrawingTool.FOUNTAIN_PEN,
                            iconTint = if (currentTool == DrawingTool.FOUNTAIN_PEN) Color(penColor) else TextSecondary,
                            onClick = {
                                if (currentTool == DrawingTool.FOUNTAIN_PEN) {
                                    openPopupTool = if (openPopupTool == DrawingTool.FOUNTAIN_PEN) null else DrawingTool.FOUNTAIN_PEN
                                } else {
                                    currentTool = DrawingTool.FOUNTAIN_PEN
                                    openPopupTool = null
                                }
                            }
                        )
                        DropdownMenu(
                            expanded = openPopupTool == DrawingTool.FOUNTAIN_PEN,
                            onDismissRequest = { openPopupTool = null },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = CardBg,
                            shadowElevation = 8.dp
                        ) {
                            PenStylePopupContent(
                                title = "Dolma Kalem Ayarları",
                                palette = PEN_COLORS,
                                selectedColor = penColor,
                                onSelectColor = { penColor = it },
                                onOpenFullColorPicker = {
                                    openPopupTool = null
                                    showColorPicker = true
                                },
                                widthValue = penWidthRatio,
                                widthRange = 0.0008f..0.030f,
                                onWidthChange = { penWidthRatio = it },
                                onClearSlide = {
                                    if (currentStrokes.isNotEmpty()) updateCurrentSlideStrokes(emptyList())
                                    openPopupTool = null
                                }
                            )
                        }
                    }

                    // FOSFORLU + ANCHORED POPUP
                    Box {
                        ToolButton(
                            icon = Icons.Default.BorderColor,
                            label = "Fosforlu",
                            selected = currentTool == DrawingTool.HIGHLIGHTER,
                            iconTint = if (currentTool == DrawingTool.HIGHLIGHTER) Color(0xFFCA8A04) else TextSecondary,
                            onClick = {
                                if (currentTool == DrawingTool.HIGHLIGHTER) {
                                    openPopupTool = if (openPopupTool == DrawingTool.HIGHLIGHTER) null else DrawingTool.HIGHLIGHTER
                                } else {
                                    currentTool = DrawingTool.HIGHLIGHTER
                                    openPopupTool = null
                                }
                            }
                        )
                        DropdownMenu(
                            expanded = openPopupTool == DrawingTool.HIGHLIGHTER,
                            onDismissRequest = { openPopupTool = null },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = CardBg,
                            shadowElevation = 8.dp
                        ) {
                            PenStylePopupContent(
                                title = "Fosforlu Kalem",
                                palette = HIGHLIGHTER_COLORS,
                                selectedColor = highlighterColor,
                                onSelectColor = { highlighterColor = it },
                                onOpenFullColorPicker = {
                                    openPopupTool = null
                                    showColorPicker = true
                                },
                                widthValue = highlighterWidthRatio,
                                widthRange = 0.008f..0.080f,
                                onWidthChange = { highlighterWidthRatio = it },
                                opacityValue = highlighterAlpha,
                                onOpacityChange = { highlighterAlpha = it },
                                autoTextSize = highlighterAutoTextSize,
                                onAutoTextSizeChange = { enabled ->
                                    highlighterAutoTextSize = enabled
                                    store.setHighlighterAutoTextSize(enabled)
                                },
                                onClearSlide = {
                                    if (currentStrokes.isNotEmpty()) updateCurrentSlideStrokes(emptyList())
                                    openPopupTool = null
                                }
                            )
                        }
                    }

                    // BANT (STUDY TAPE) + ANCHORED POPUP
                    Box {
                        ToolButton(
                            icon = Icons.Default.ViewHeadline,
                            label = "Bant",
                            selected = currentTool == DrawingTool.TAPE,
                            iconTint = if (currentTool == DrawingTool.TAPE) Color(tapeColor) else TextSecondary,
                            onClick = {
                                if (currentTool == DrawingTool.TAPE) {
                                    openPopupTool = if (openPopupTool == DrawingTool.TAPE) null else DrawingTool.TAPE
                                } else {
                                    currentTool = DrawingTool.TAPE
                                    openPopupTool = null
                                }
                            }
                        )
                        DropdownMenu(
                            expanded = openPopupTool == DrawingTool.TAPE,
                            onDismissRequest = { openPopupTool = null },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = CardBg,
                            shadowElevation = 8.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .width(290.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("Çalışma Bandı", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextPrimary)
                                Text(
                                    "Yazıların üstünü kapatın, dokununca saydamlaşır.",
                                    fontSize = 11.sp,
                                    color = TextSecondary
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    TAPE_COLORS.forEach { c ->
                                        val isSel = tapeColor == c
                                        Box(
                                            modifier = Modifier
                                                .size(if (isSel) 28.dp else 24.dp)
                                                .clip(CircleShape)
                                                .background(Color(c))
                                                .border(
                                                    width = if (isSel) 2.5.dp else 1.dp,
                                                    color = if (isSel) AccentBlue else Color(0xFFCBD5E1),
                                                    shape = CircleShape
                                                )
                                                .clickable { tapeColor = c }
                                        )
                                    }
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.sweepGradient(
                                                    listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                                                )
                                            )
                                            .border(1.5.dp, Color.White, CircleShape)
                                            .clickable {
                                                openPopupTool = null
                                                showColorPicker = true
                                            }
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "Özel Renk", tint = Color.White, modifier = Modifier.size(15.dp))
                                    }
                                }
                                val tapeRange = 0.010f..0.090f
                                ThicknessSliderRow(
                                    label = "Kalınlık",
                                    value = tapeWidthRatio,
                                    range = tapeRange,
                                    onValueChange = { tapeWidthRatio = it },
                                    enabled = !tapeAutoTextSize,
                                    autoBadgeText = if (tapeAutoTextSize) "Oto" else null
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Yazı boyutuna uydur", color = TextPrimary, fontSize = 12.sp)
                                    Switch(
                                        checked = tapeAutoTextSize,
                                        onCheckedChange = { enabled ->
                                            tapeAutoTextSize = enabled
                                            store.setTapeAutoTextSize(enabled)
                                        }
                                    )
                                }
                                HorizontalDivider(color = Hairline)
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            setAllTapesRevealed(false)
                                            openPopupTool = null
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Tümünü Kapat", fontSize = 11.sp)
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            setAllTapesRevealed(true)
                                            openPopupTool = null
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Tümünü Aç", fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }

                    // SİLGİ + ANCHORED POPUP
                    Box {
                        ToolButton(
                            icon = Icons.Default.AutoFixNormal,
                            label = if (eraserMode == EraserMode.PIXEL) "Piksel Sil" else "Silgi",
                            selected = currentTool == DrawingTool.ERASER,
                            iconTint = if (currentTool == DrawingTool.ERASER) Color(0xFFDC2626) else TextSecondary,
                            onClick = {
                                if (currentTool == DrawingTool.ERASER) {
                                    openPopupTool = if (openPopupTool == DrawingTool.ERASER) null else DrawingTool.ERASER
                                } else {
                                    currentTool = DrawingTool.ERASER
                                    openPopupTool = null
                                }
                            }
                        )
                        DropdownMenu(
                            expanded = openPopupTool == DrawingTool.ERASER,
                            onDismissRequest = { openPopupTool = null },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = CardBg,
                            shadowElevation = 8.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .width(270.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("Silgi Türü", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextPrimary)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = eraserMode == EraserMode.OBJECT,
                                        onClick = { eraserMode = EraserMode.OBJECT },
                                        label = { Text("Nesne Silgisi", fontSize = 12.sp) }
                                    )
                                    FilterChip(
                                        selected = eraserMode == EraserMode.PIXEL,
                                        onClick = { eraserMode = EraserMode.PIXEL },
                                        label = { Text("Piksel Silgisi", fontSize = 12.sp) }
                                    )
                                }
                                if (eraserMode == EraserMode.PIXEL) {
                                    val eraserRange = 0.005f..0.100f
                                    ThicknessSliderRow(
                                        label = "Boyut",
                                        value = pixelEraserRadiusRatio,
                                        range = eraserRange,
                                        onValueChange = { pixelEraserRadiusRatio = it },
                                        accentColor = Color(0xFFDC2626),
                                        accentSoftColor = Color(0xFFFEF2F2)
                                    )
                                }
                                HorizontalDivider(color = Hairline)
                                TextButton(
                                    onClick = {
                                        if (currentStrokes.isNotEmpty()) updateCurrentSlideStrokes(emptyList())
                                        openPopupTool = null
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = Color(0xFFDC2626))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Slayttaki Tüm Çizimleri Sil", color = Color(0xFFDC2626), fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    ToolButton(
                        icon = Icons.Default.Highlight,
                        label = "Lazer",
                        selected = currentTool == DrawingTool.LASER,
                        iconTint = if (currentTool == DrawingTool.LASER) Color(0xFFEF4444) else TextSecondary,
                        onClick = {
                            openPopupTool = null
                            currentTool = DrawingTool.LASER
                        }
                    )

                    ToolButton(
                        icon = Icons.Default.OpenWith,
                        label = "Seç",
                        selected = currentTool == DrawingTool.SELECT,
                        iconTint = if (currentTool == DrawingTool.SELECT) AccentBlue else TextSecondary,
                        onClick = {
                            openPopupTool = null
                            currentTool = DrawingTool.SELECT
                        }
                    )

                    ToolButton(
                        icon = Icons.Default.AddPhotoAlternate,
                        label = "Görsel",
                        selected = false,
                        iconTint = TextSecondary,
                        onClick = {
                            openPopupTool = null
                            imagePicker.launch("image/*")
                        }
                    )

                    ToolButton(
                        icon = Icons.Default.NoteAdd,
                        label = "Sayfa +",
                        selected = false,
                        iconTint = TextSecondary,
                        onClick = {
                            openPopupTool = null
                            showAddPageDialog = true
                        }
                    )

                    // ─── QUICK COLOR SHORTCUTS (0..6 customizable slots) ───
                    if (quickColorCount > 0) {
                        ToolbarSep()
                        val colorDots: @Composable () -> Unit = {
                            quickColors.take(quickColorCount).forEach { c ->
                                val isSel = activeColor == c
                                Box(
                                    modifier = Modifier
                                        .size(if (isSel) 26.dp else 22.dp)
                                        .clip(CircleShape)
                                        .background(Color(c))
                                        .border(
                                            width = if (isSel) 2.5.dp else 1.dp,
                                            color = if (isSel) AccentBlue else Color(0xFFCBD5E1),
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            openPopupTool = null
                                            when (currentTool) {
                                                DrawingTool.HIGHLIGHTER -> highlighterColor = c
                                                DrawingTool.TAPE -> tapeColor = c
                                                else -> penColor = c
                                            }
                                        }
                                )
                            }
                        }
                        if (isVertical) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) { colorDots() }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) { colorDots() }
                        }
                    }

                    // ─── QUICK THICKNESS SHORTCUTS (0..3 customizable slots) ─
                    if (quickWidthCount > 0) {
                        ToolbarSep()
                        val widthDots: @Composable () -> Unit = {
                            quickWidths.take(quickWidthCount).forEach { wVal ->
                                val isSel = kotlin.math.abs(penWidthRatio - wVal) < 0.0005f
                                val dotSizeDp = (5f + (wVal / 0.030f) * 12f).coerceIn(5f, 17f).dp
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(if (isSel) AccentBlueSoft else Color.Transparent)
                                        .border(
                                            width = if (isSel) 1.5.dp else 1.dp,
                                            color = if (isSel) AccentBlue else Hairline,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            openPopupTool = null
                                            penWidthRatio = wVal
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(dotSizeDp)
                                            .clip(CircleShape)
                                            .background(if (isSel) AccentBlue else TextPrimary)
                                    )
                                }
                            }
                        }
                        if (isVertical) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) { widthDots() }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) { widthDots() }
                        }
                    }

                    // Toolbar shortcut & dock settings button
                    IconButton(
                        onClick = {
                            openPopupTool = null
                            showToolbarSettings = true
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "Çubuk Ayarları", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }

                    ToolbarSep()

                    IconButton(
                        onClick = { undo() },
                        enabled = undoHistory.isNotEmpty(),
                        modifier = if (isVertical) Modifier.size(38.dp) else Modifier
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "Geri al",
                            tint = if (undoHistory.isNotEmpty()) TextPrimary else Color(0xFFD1D5DB)
                        )
                    }
                    IconButton(
                        onClick = { redo() },
                        enabled = redoHistory.isNotEmpty(),
                        modifier = if (isVertical) Modifier.size(38.dp) else Modifier
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Redo,
                            contentDescription = "İleri al",
                            tint = if (redoHistory.isNotEmpty()) TextPrimary else Color(0xFFD1D5DB)
                        )
                    }

                    if (isVertical) {
                        ToolButton(
                            icon = if (scrollMode == PageScrollMode.VERTICAL_SCROLL) Icons.Default.ViewStream else Icons.Default.ViewCarousel,
                            label = if (scrollMode == PageScrollMode.VERTICAL_SCROLL) "Dikey" else "Sayfa",
                            selected = scrollMode == PageScrollMode.VERTICAL_SCROLL,
                            iconTint = if (scrollMode == PageScrollMode.VERTICAL_SCROLL) AccentBlue else TextSecondary,
                            onClick = {
                                scrollMode = if (scrollMode == PageScrollMode.PAGED) PageScrollMode.VERTICAL_SCROLL else PageScrollMode.PAGED
                                persistNow()
                            }
                        )
                        ToolButton(
                            icon = if (stylusOnlyMode) Icons.Default.Draw else Icons.Default.TouchApp,
                            label = if (stylusOnlyMode) "S Pen" else "El",
                            selected = stylusOnlyMode,
                            iconTint = if (stylusOnlyMode) AccentBlue else TextSecondary,
                            onClick = { stylusOnlyMode = !stylusOnlyMode }
                        )
                    } else {
                        FilterChip(
                            selected = scrollMode == PageScrollMode.VERTICAL_SCROLL,
                            onClick = {
                                scrollMode = if (scrollMode == PageScrollMode.PAGED) {
                                    PageScrollMode.VERTICAL_SCROLL
                                } else {
                                    PageScrollMode.PAGED
                                }
                                persistNow()
                            },
                            label = {
                                Text(
                                    if (scrollMode == PageScrollMode.VERTICAL_SCROLL) "Dikey Kaydır" else "Sayfa Sayfa",
                                    fontSize = 11.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    if (scrollMode == PageScrollMode.VERTICAL_SCROLL) Icons.Default.ViewStream else Icons.Default.ViewCarousel,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )

                        FilterChip(
                            selected = stylusOnlyMode,
                            onClick = { stylusOnlyMode = !stylusOnlyMode },
                            label = {
                                Text(if (stylusOnlyMode) "S Pen" else "Parmak+Kalem", fontSize = 11.sp)
                            },
                            leadingIcon = {
                                Icon(
                                    if (stylusOnlyMode) Icons.Default.Draw else Icons.Default.TouchApp,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }

                    val shownZoom = if (scrollMode == PageScrollMode.VERTICAL_SCROLL) verticalZoomScale else currentZoom
                    if (kotlin.math.abs(shownZoom - 1f) > 0.04f) {
                        if (isVertical) {
                            Surface(
                                color = AccentBlueSoft,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .padding(vertical = 2.dp)
                                    .clickable {
                                        if (scrollMode == PageScrollMode.VERTICAL_SCROLL) {
                                            verticalZoomScale = 1f
                                            verticalPanXPx = 0f
                                        } else {
                                            stageViewRef?.resetZoom()
                                        }
                                    }
                            ) {
                                Text(
                                    "${(shownZoom * 100).toInt()}%",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AccentBlue,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        } else {
                            AssistChip(
                                onClick = {
                                    if (scrollMode == PageScrollMode.VERTICAL_SCROLL) {
                                        verticalZoomScale = 1f
                                        verticalPanXPx = 0f
                                    } else {
                                        stageViewRef?.resetZoom()
                                    }
                                },
                                label = { Text("${(shownZoom * 100).toInt()}%", fontSize = 11.sp) }
                            )
                        }
                    }

                    IconButton(
                        onClick = onToggleDarkMode,
                        modifier = if (isVertical) Modifier.size(38.dp) else Modifier
                    ) {
                        Icon(
                            imageVector = if (isDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = "Tema Değiştir",
                            tint = TextSecondary
                        )
                    }
        }

        @Composable
        fun DockedDrawingToolbar(dock: ToolbarDockPosition) {
            if (dock == ToolbarDockPosition.TOP) {
                Surface(color = CardBg, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            toolbarItems(false)
                        }
                        HorizontalDivider(color = Hairline, thickness = 1.dp)
                    }
                }
            } else {
                Surface(color = CardBg, modifier = Modifier.width(74.dp).fillMaxHeight()) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (dock == ToolbarDockPosition.RIGHT) {
                            Box(Modifier.fillMaxHeight().width(1.dp).background(Hairline))
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 6.dp, horizontal = 3.dp)
                        ) {
                            toolbarItems(true)
                        }
                        if (dock == ToolbarDockPosition.LEFT) {
                            Box(Modifier.fillMaxHeight().width(1.dp).background(Hairline))
                        }
                    }
                }
            }
        }

        if (toolbarDock == ToolbarDockPosition.TOP) {
            DockedDrawingToolbar(ToolbarDockPosition.TOP)
        }

        // ─── MAIN STAGE: [LEFT TOOLBAR?] + SLIDE DRAWER + CANVAS + [RIGHT TOOLBAR?] ─
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (toolbarDock == ToolbarDockPosition.LEFT) {
                DockedDrawingToolbar(ToolbarDockPosition.LEFT)
            }
            if (showSlideList) {
                Surface(
                    color = CardBg,
                    modifier = Modifier
                        .width(186.dp)
                        .fillMaxHeight()
                ) {
                    Row {
                        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            LazyColumn(
                                contentPadding = PaddingValues(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                items(activeSlides, key = { "${it.index}_${it.title}_${it.pageTemplate}" }) { sl ->
                                    val selected = sl.index == currentSlideIndex
                                    val strokeCount = strokesBySlide[sl.index]?.size ?: 0
                                    val slideImages = imagesBySlide[sl.index].orEmpty()
                                    val imgCount = slideImages.size
                                    val thumbBmp = thumbnailCache[sl.index]

                                    LaunchedEffect(sl.index, sl.title, sl.pageTemplate, activeSlides.size, slideImages) {
                                        val generated = withContext(Dispatchers.Default) {
                                            SlideCanvasRenderer.renderThumbnail(
                                                slide = sl,
                                                aspectRatio = presentation.aspectRatio,
                                                slideWidthPt = presentation.slideWidthPt,
                                                bitmapCache = bitmapCache,
                                                thumbWidthPx = 280,
                                                userImages = slideImages
                                            )
                                        }
                                        thumbnailCache[sl.index] = generated
                                    }

                                    Surface(
                                        color = if (selected) AccentBlueSoft else AppBg,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) AccentBlue else Hairline
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                currentSlideIndex = sl.index
                                                if (scrollMode == PageScrollMode.VERTICAL_SCROLL) {
                                                    scope.launch { verticalListState.animateScrollToItem(sl.index) }
                                                } else {
                                                    stageViewRef?.resetZoom()
                                                }
                                                persistNow()
                                            }
                                    ) {
                                        Column(modifier = Modifier.padding(6.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(presentation.aspectRatio.coerceIn(0.65f, 1.95f))
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color.White)
                                                    .border(0.5.dp, Hairline, RoundedCornerShape(6.dp)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (thumbBmp != null && !thumbBmp.isRecycled) {
                                                    Image(
                                                        bitmap = thumbBmp.asImageBitmap(),
                                                        contentDescription = sl.title,
                                                        contentScale = ContentScale.Fit,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                                }
                                            }
                                            Spacer(Modifier.height(5.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    "${sl.index + 1}",
                                                    color = if (selected) AccentBlue else TextPrimary,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 11.sp
                                                )
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    if (sl.animationSteps.isNotEmpty()) {
                                                        Text("▶${sl.animationSteps.size}", color = Color(0xFFD97706), fontSize = 10.sp)
                                                    }
                                                    if (strokeCount > 0) {
                                                        Text("✎$strokeCount", color = AccentBlue, fontSize = 10.sp)
                                                    }
                                                    if (imgCount > 0) {
                                                        Text("🖼$imgCount", color = Color(0xFF16A34A), fontSize = 10.sp)
                                                    }
                                                    if (activeSlides.size > 1) {
                                                        IconButton(
                                                            onClick = { slideIndexPendingDelete = sl.index },
                                                            modifier = Modifier.size(20.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Default.DeleteOutline,
                                                                contentDescription = "Sayfayı Sil",
                                                                tint = Color(0xFFDC2626),
                                                                modifier = Modifier.size(15.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = Hairline)
                            TextButton(
                                onClick = { showAddPageDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Sayfa Ekle", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Box(Modifier.fillMaxHeight().width(1.dp).background(Hairline))
                    }
                }
            }

            // Sync currentSlideIndex to the slide occupying the most viewport area in Vertical Scroll mode
            val dominantVerticalSlideIdx by remember {
                derivedStateOf {
                    val info = verticalListState.layoutInfo
                    val vpStart = info.viewportStartOffset
                    val vpEnd = info.viewportEndOffset
                    val best = info.visibleItemsInfo.maxByOrNull { item ->
                        val top = item.offset.coerceAtLeast(vpStart)
                        val bot = (item.offset + item.size).coerceAtMost(vpEnd)
                        (bot - top).coerceAtLeast(0)
                    }
                    best?.index ?: verticalListState.firstVisibleItemIndex
                }
            }
            LaunchedEffect(dominantVerticalSlideIdx, scrollMode) {
                if (scrollMode == PageScrollMode.VERTICAL_SCROLL) {
                    val visIdx = dominantVerticalSlideIdx.coerceIn(0, (activeSlides.size - 1).coerceAtLeast(0))
                    if (visIdx != currentSlideIndex) {
                        currentSlideIndex = visIdx
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clipToBounds()
                    // Observe S Pen hover/touch WITHOUT calling change.consume()!
                    // Calling change.consume() on Initial pass causes Compose's AndroidView
                    // PointerInteropFilter to send ACTION_CANCEL and kill the first S Pen stroke!
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val now = System.currentTimeMillis()
                                val hasStylus = event.changes.any {
                                    it.type == PointerType.Stylus || it.type == PointerType.Eraser
                                }
                                if (hasStylus) {
                                    lastStylusStageMs = now
                                    isStylusHoveringStage = event.type != PointerEventType.Exit
                                }
                            }
                        }
                    }
            ) {
                if (scrollMode == PageScrollMode.VERTICAL_SCROLL) {
                    // Match Paged mode's exact 100% fit-to-viewport page size AND scale ALL pages together synchronously!
                    val density = LocalDensity.current
                    val viewportW = maxWidth
                    val viewportWPx = with(density) { viewportW.toPx() }
                    val availW = (viewportW - 28.dp).coerceAtLeast(160.dp)
                    val availH = (maxHeight - 28.dp).coerceAtLeast(160.dp)
                    val ratio = presentation.aspectRatio.coerceIn(0.45f, 2.2f)
                    val basePageW = if (availW / availH > ratio) availH * ratio else availW
                    val basePageH = basePageW / ratio

                    val zoomedPageW = basePageW * verticalZoomScale
                    val zoomedPageH = basePageH * verticalZoomScale
                    val maxPanXPx = with(density) {
                        ((zoomedPageW - viewportW).toPx() * 0.5f + 24.dp.toPx()).coerceAtLeast(0f)
                    }
                    var stageOriginWinX by remember { mutableFloatStateOf(0f) }
                    var stageOriginWinY by remember { mutableFloatStateOf(0f) }
                    var verticalFlingJob by remember { mutableStateOf<Job?>(null) }

                    // Zero PointerEventPass.Initial consume() above AndroidView!
                    // SlideStageView handles 1-finger scroll/fling & 2-finger focal-point pinch-zoom directly
                    // and NEVER returns false on ACTION_DOWN, so resting a palm NEVER cancels the 1st S Pen stroke!
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coords ->
                                val pos = coords.positionInWindow()
                                stageOriginWinX = pos.x
                                stageOriginWinY = pos.y
                            }
                    ) {
                        LazyColumn(
                            state = verticalListState,
                            userScrollEnabled = !isStylusHoveringStage,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(vertical = 14.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(activeSlides, key = { "v_${it.index}_${it.title}_${it.pageTemplate}" }) { pageSlide ->
                                val pageIdx = pageSlide.index
                                val pageStrokes = strokesBySlide[pageIdx].orEmpty()
                                val pageImages = imagesBySlide[pageIdx].orEmpty()

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(verticalPanXPx.coerceIn(-maxPanXPx, maxPanXPx).roundToInt(), 0) }
                                        .requiredSize(width = zoomedPageW, height = zoomedPageH)
                                        .clipToBounds()
                                ) {
                                    AndroidView(
                                        factory = { ctx -> SlideStageView(ctx) },
                                        update = { view ->
                                            view.slide = pageSlide
                                            view.slideAspectRatio = presentation.aspectRatio
                                            view.slideWidthPt = presentation.slideWidthPt
                                            view.bitmapCache = bitmapCache
                                            val isCurrentPage = (pageIdx == currentSlideIndex)
                                            val savedPageSteps = (completedStepsBySlide[pageIdx] ?: 0).coerceIn(0, pageSlide.animationSteps.size)
                                            view.animationModeEnabled = animationModeEnabled
                                            view.completedStepCount = savedPageSteps
                                            view.activeStepIndex = if (isCurrentPage) activeStepIndex else -1
                                            view.activeStepProgress = if (isCurrentPage) animProgress.value else 1f
                                            view.strokes = pageStrokes
                                            view.userImages = pageImages
                                            view.selectedImageId = if (currentSlideIndex == pageIdx) selectedImageId else null
                                            view.currentTool = currentTool
                                            view.eraserMode = eraserMode
                                            view.pixelEraserRadiusRatio = pixelEraserRadiusRatio
                                            view.currentColorArgb = activeColor
                                            view.penWidthRatio = penWidthRatio
                                            view.highlighterWidthRatio = highlighterWidthRatio
                                            view.tapeWidthRatio = tapeWidthRatio
                                            view.highlighterAlpha = highlighterAlpha
                                            view.highlighterAutoTextSize = highlighterAutoTextSize
                                            view.tapeAutoTextSize = tapeAutoTextSize
                                            view.stylusOnlyMode = stylusOnlyMode
                                            view.externalStylusHovering = isStylusHoveringStage
                                            view.allowParentScrollOnFinger = true
                                            view.useExternalZoom = true
                                            view.onExternalScrollDelta = { dx, dy ->
                                                verticalFlingJob?.cancel()
                                                if (dy != 0f) {
                                                    verticalListState.dispatchRawDelta(-dy)
                                                }
                                                if (verticalZoomScale > 1.02f && dx != 0f) {
                                                    verticalPanXPx = (verticalPanXPx + dx).coerceIn(-maxPanXPx, maxPanXPx)
                                                }
                                            }
                                            view.onExternalFling = { velocityY ->
                                                verticalFlingJob?.cancel()
                                                verticalFlingJob = scope.launch {
                                                    var prev = 0f
                                                    animateDecay(
                                                        initialValue = 0f,
                                                        initialVelocity = velocityY,
                                                        animationSpec = FloatExponentialDecaySpec(frictionMultiplier = 1.6f)
                                                    ) { value, _ ->
                                                        val delta = value - prev
                                                        prev = value
                                                        if (delta != 0f) {
                                                            verticalListState.dispatchRawDelta(delta)
                                                        }
                                                    }
                                                }
                                            }
                                            view.onExternalZoomPan = { scaleFactor, panDx, panDy, focusWinX, focusWinY ->
                                                verticalFlingJob?.cancel()
                                                val centroidX = focusWinX - stageOriginWinX
                                                val centroidY = focusWinY - stageOriginWinY
                                                val prevZoom = verticalZoomScale
                                                val nextZoom = (prevZoom * scaleFactor).coerceIn(0.75f, 4f)
                                                val factor = nextZoom / prevZoom

                                                if (nextZoom <= 1.02f) {
                                                    verticalPanXPx = 0f
                                                } else {
                                                    val newZoomW = basePageW * nextZoom
                                                    val limX = with(density) {
                                                        ((newZoomW - viewportW).toPx() * 0.5f + 24.dp.toPx()).coerceAtLeast(0f)
                                                    }
                                                    val focalFromCenterX = centroidX - viewportWPx * 0.5f
                                                    val newPanX = (verticalPanXPx - focalFromCenterX) * factor + focalFromCenterX + panDx
                                                    verticalPanXPx = newPanX.coerceIn(-limX, limX)
                                                }

                                                verticalZoomScale = nextZoom

                                                val localY = verticalListState.firstVisibleItemScrollOffset + centroidY
                                                val scrollDeltaY = localY * (factor - 1f) - panDy
                                                if (scrollDeltaY != 0f) {
                                                    verticalListState.dispatchRawDelta(scrollDeltaY)
                                                }
                                            }
                                            view.onStrokeCommitted = { newStroke ->
                                                currentSlideIndex = pageIdx
                                                pushUndoSnapshot()
                                                strokesBySlide[pageIdx] = strokesBySlide[pageIdx].orEmpty() + newStroke
                                                persistNow()
                                            }
                                            view.onStrokesReplaced = { updatedStrokes ->
                                                currentSlideIndex = pageIdx
                                                pushUndoSnapshot()
                                                strokesBySlide[pageIdx] = updatedStrokes
                                                persistNow()
                                            }
                                            view.onTapeToggled = { tapeId ->
                                                toggleTapeOnSlide(pageIdx, tapeId)
                                            }
                                            view.onImagesChanged = { updatedImgs ->
                                                currentSlideIndex = pageIdx
                                                updateSlideImages(pageIdx, updatedImgs)
                                            }
                                            view.onSelectedImageChanged = { selId ->
                                                currentSlideIndex = pageIdx
                                                selectedImageId = selId
                                            }
                                            view.onRequestLassoRecolor = { ids ->
                                                lassoRecolorTarget = pageIdx to ids
                                            }
                                            view.onStylusHoverActiveChanged = { hovering ->
                                                if (hovering) verticalFlingJob?.cancel()
                                                lastStylusStageMs = System.currentTimeMillis()
                                                isStylusHoveringStage = hovering
                                            }
                                            view.onTextLongPressed = { hitTxt, allTxt ->
                                                textSelectionPopup = hitTxt to allTxt
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize().clipToBounds()
                                    )
                                }
                            }
                        }
                    }
                } else {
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
                            view.slideWidthPt = presentation.slideWidthPt
                            view.bitmapCache = bitmapCache
                            view.animationModeEnabled = animationModeEnabled
                            view.completedStepCount = completedSteps
                            view.activeStepIndex = activeStepIndex
                            view.activeStepProgress = animProgress.value
                            view.strokes = currentStrokes
                            view.userImages = currentImages
                            view.selectedImageId = selectedImageId
                            view.currentTool = currentTool
                            view.eraserMode = eraserMode
                            view.pixelEraserRadiusRatio = pixelEraserRadiusRatio
                            view.currentColorArgb = activeColor
                            view.penWidthRatio = penWidthRatio
                            view.highlighterWidthRatio = highlighterWidthRatio
                            view.tapeWidthRatio = tapeWidthRatio
                            view.highlighterAlpha = highlighterAlpha
                            view.highlighterAutoTextSize = highlighterAutoTextSize
                            view.tapeAutoTextSize = tapeAutoTextSize
                            view.stylusOnlyMode = stylusOnlyMode
                            view.externalStylusHovering = isStylusHoveringStage
                            view.allowParentScrollOnFinger = false
                            view.useExternalZoom = false
                            view.onStrokeCommitted = { newStroke ->
                                updateCurrentSlideStrokes(currentStrokes + newStroke)
                            }
                            view.onStrokesReplaced = { updatedStrokes ->
                                updateCurrentSlideStrokes(updatedStrokes)
                            }
                            view.onTapeToggled = { tapeId ->
                                toggleTapeOnSlide(currentSlideIndex, tapeId)
                            }
                            view.onImagesChanged = { updatedImgs ->
                                updateSlideImages(currentSlideIndex, updatedImgs)
                            }
                            view.onSelectedImageChanged = { selId ->
                                selectedImageId = selId
                            }
                            view.onRequestLassoRecolor = { ids ->
                                lassoRecolorTarget = currentSlideIndex to ids
                            }
                            view.onStylusHoverActiveChanged = { hovering ->
                                lastStylusStageMs = System.currentTimeMillis()
                                isStylusHoveringStage = hovering
                            }
                            view.onTextLongPressed = { hitTxt, allTxt ->
                                textSelectionPopup = hitTxt to allTxt
                            }
                        },
                        modifier = Modifier.fillMaxSize().clipToBounds()
                    )
                }

                // ─── COMPACT FLOATING NAVIGATION & ANIMATION PILL ────────────
                Surface(
                    color = CardBg.copy(alpha = 0.94f),
                    shape = RoundedCornerShape(24.dp),
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, Hairline),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp, start = 12.dp, end = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        IconButton(
                            onClick = { playPrevAnimationOrSlide() },
                            enabled = currentSlideIndex > 0 || (animationModeEnabled && completedSteps > 0),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Önceki",
                                tint = if (currentSlideIndex > 0 || (animationModeEnabled && completedSteps > 0)) TextPrimary else TextSecondary.copy(alpha = 0.35f),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Text(
                            text = "${currentSlideIndex + 1} / ${activeSlides.size}",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )

                        if (totalAnimSteps > 0) {
                            FilterChip(
                                selected = animationModeEnabled,
                                onClick = {
                                    animationModeEnabled = !animationModeEnabled
                                    activeStepIndex = -1
                                },
                                label = {
                                    Text(
                                        if (animationModeEnabled) "$completedSteps/$totalAnimSteps" else "Tümü",
                                        fontSize = 11.sp
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        if (animationModeEnabled) Icons.Default.PlayArrow else Icons.Default.Visibility,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                modifier = Modifier.height(30.dp)
                            )

                            if (animationModeEnabled && completedSteps > 0) {
                                IconButton(
                                    onClick = {
                                        completedStepsBySlide[currentSlideIndex] = 0
                                        activeStepIndex = -1
                                        persistNow()
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Replay,
                                        contentDescription = "Başa sar",
                                        tint = AccentBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        val canGoNext = (animationModeEnabled && completedSteps < totalAnimSteps) ||
                            currentSlideIndex < activeSlides.lastIndex
                        FilledIconButton(
                            onClick = { playNextAnimationOrSlide() },
                            enabled = canGoNext,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = AccentBlue,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                if (animationModeEnabled && completedSteps < totalAnimSteps) Icons.Default.PlayArrow
                                else Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Sonraki",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (toolbarDock == ToolbarDockPosition.RIGHT) {
                DockedDrawingToolbar(ToolbarDockPosition.RIGHT)
            }
        }
    }

    textSelectionPopup?.let { (hitText, allSlideText) ->
        var showAllSlideText by remember(hitText, allSlideText) { mutableStateOf(false) }
        val displayedText = if (showAllSlideText) allSlideText else hitText
        val hasMoreTextOnSlide = allSlideText.length > hitText.length + 4
        var copiedBanner by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { textSelectionPopup = null },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Metni Seç / Kopyala", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    if (hasMoreTextOnSlide) {
                        FilterChip(
                            selected = showAllSlideText,
                            onClick = { showAllSlideText = !showAllSlideText },
                            label = { Text(if (showAllSlideText) "Tüm Slayt" else "Bu Kutu", fontSize = 11.sp) },
                            modifier = Modifier.height(28.dp)
                        )
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (copiedBanner) "Panoya kopyalandı!" else "İstediğiniz kelimeyi seçmek için metnin üzerine basılı tutun veya sürükleyin.",
                        fontSize = 12.sp,
                        color = if (copiedBanner) AccentBlue else TextSecondary
                    )
                    Surface(
                        color = AppBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp, max = 320.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            SelectionContainer {
                                Text(
                                    text = displayedText,
                                    color = TextPrimary,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(displayedText))
                        copiedBanner = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Tümünü Kopyala")
                }
            },
            dismissButton = {
                TextButton(onClick = { textSelectionPopup = null }) {
                    Text("Kapat")
                }
            }
        )
    }

    if (showColorPicker) {
        ColorPickerDialog(
            initialColorArgb = activeColor,
            onDismiss = { showColorPicker = false },
            onColorSelected = { chosen ->
                when (currentTool) {
                    DrawingTool.HIGHLIGHTER -> highlighterColor = chosen
                    DrawingTool.TAPE -> tapeColor = chosen
                    else -> penColor = chosen
                }
                showColorPicker = false
            }
        )
    }

    // ─── TOOLBAR QUICK SHORTCUTS & DOCK SETTINGS DIALOG ──────────────
    if (showToolbarSettings) {
        AlertDialog(
            onDismissRequest = { showToolbarSettings = false },
            title = { Text("Çizim Çubuğu Ayarları", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    // Dock Position: TOP / LEFT / RIGHT
                    Text("Çubuk Konumu", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            ToolbarDockPosition.TOP to "Yukarı",
                            ToolbarDockPosition.LEFT to "Sol",
                            ToolbarDockPosition.RIGHT to "Sağ"
                        ).forEach { (pos, label) ->
                            FilterChip(
                                selected = toolbarDock == pos,
                                onClick = {
                                    toolbarDock = pos
                                    store.setToolbarDockPosition(pos)
                                },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }

                    HorizontalDivider(color = Hairline)

                    // Quick Color Count (0..6)
                    Text("Hızlı Renk Sayısı (En fazla 6)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextPrimary)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    ) {
                        (0..6).forEach { count ->
                            FilterChip(
                                selected = quickColorCount == count,
                                onClick = {
                                    quickColorCount = count
                                    store.setQuickColorCount(count)
                                },
                                label = { Text("$count", fontSize = 12.sp) }
                            )
                        }
                    }

                    if (quickColorCount > 0) {
                        Text("Düzenlemek için bir renge dokunun:", fontSize = 11.sp, color = TextSecondary)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            quickColors.take(quickColorCount).forEachIndexed { idx, c ->
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(Color(c))
                                        .border(1.5.dp, Hairline, CircleShape)
                                        .clickable { editingQuickColorSlot = idx }
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = Hairline)

                    // Quick Thickness Count (0..3)
                    Text("Hızlı Kalınlık Sayısı (En fazla 3)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (0..3).forEach { count ->
                            FilterChip(
                                selected = quickWidthCount == count,
                                onClick = {
                                    quickWidthCount = count
                                    store.setQuickWidthCount(count)
                                },
                                label = { Text("$count", fontSize = 12.sp) }
                            )
                        }
                    }

                    if (quickWidthCount > 0) {
                        val quickPenRange = 0.0008f..0.030f
                        (0 until quickWidthCount).forEach { idx ->
                            val wVal = quickWidths[idx]
                            ThicknessSliderRow(
                                label = "${idx + 1}. Kalınlık",
                                value = wVal,
                                range = quickPenRange,
                                onValueChange = { newVal ->
                                    quickWidths[idx] = newVal
                                    store.setQuickWidths(quickWidths.toList())
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showToolbarSettings = false }) { Text("Tamam") }
            }
        )
    }

    editingQuickColorSlot?.let { slotIdx ->
        ColorPickerDialog(
            initialColorArgb = quickColors[slotIdx],
            onDismiss = { editingQuickColorSlot = null },
            onColorSelected = { chosen ->
                quickColors[slotIdx] = chosen
                store.setQuickColors(quickColors.toList())
                editingQuickColorSlot = null
            }
        )
    }

    lassoRecolorTarget?.let { (slideIdx, targetIds) ->
        ColorPickerDialog(
            initialColorArgb = penColor,
            onDismiss = { lassoRecolorTarget = null },
            onColorSelected = { chosen ->
                pushUndoSnapshot()
                strokesBySlide[slideIdx] = strokesBySlide[slideIdx].orEmpty().map { st ->
                    if (st.id in targetIds) st.copy(colorArgb = chosen) else st
                }
                persistNow()
                lassoRecolorTarget = null
            }
        )
    }

    slideIndexPendingDelete?.let { delIdx ->
        AlertDialog(
            onDismissRequest = { slideIndexPendingDelete = null },
            title = { Text("Sayfayı Sil", fontWeight = FontWeight.SemiBold) },
            text = {
                Text("${delIdx + 1}. sayfayı silmek istediğinize emin misiniz? İsterseniz üst çubuktan Geri Al ile geri getirebilirsiniz.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteSlideAt(delIdx)
                        slideIndexPendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) {
                    Text("Sil", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { slideIndexPendingDelete = null }) {
                    Text("İptal")
                }
            }
        )
    }

    if (showAddPageDialog) {
        PageTemplatePickerDialog(
            dialogTitle = "Yeni Sayfa Şablonu",
            askNoteTitle = false,
            onDismiss = { showAddPageDialog = false },
            onConfirm = { _, template, _ ->
                showAddPageDialog = false
                insertBlankPageAfterCurrent(template)
            }
        )
    }
}

private fun widthToScale100(value: Float, range: ClosedFloatingPointRange<Float>): Int {
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    val norm = ((value - range.start) / span).coerceIn(0f, 1f)
    return (1 + (norm * 99f).roundToInt()).coerceIn(1, 100)
}

private fun scale100ToWidth(step: Int, range: ClosedFloatingPointRange<Float>): Float {
    val clamped = step.coerceIn(1, 100)
    val norm = (clamped - 1) / 99f
    return range.start + norm * (range.endInclusive - range.start)
}

@Composable
private fun ThicknessSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    enabled: Boolean = true,
    autoBadgeText: String? = null,
    accentColor: Color = AccentBlue,
    accentSoftColor: Color = AccentBlueSoft
) {
    val step = widthToScale100(value, range)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(label, color = TextSecondary, fontSize = 12.sp)
            Surface(color = accentSoftColor, shape = RoundedCornerShape(8.dp)) {
                Text(
                    text = autoBadgeText ?: "$step",
                    color = accentColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                color = if (enabled && step > 1) AppBg else Color.Transparent,
                shape = CircleShape,
                border = BorderStroke(1.dp, Hairline),
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(enabled = enabled && step > 1) {
                        onValueChange(scale100ToWidth(step - 1, range))
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Remove,
                        contentDescription = "Azalt",
                        tint = if (enabled && step > 1) TextPrimary else TextSecondary.copy(alpha = 0.35f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onValueChange,
                valueRange = range,
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            Surface(
                color = if (enabled && step < 100) AppBg else Color.Transparent,
                shape = CircleShape,
                border = BorderStroke(1.dp, Hairline),
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(enabled = enabled && step < 100) {
                        onValueChange(scale100ToWidth(step + 1, range))
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = "Artır",
                        tint = if (enabled && step < 100) TextPrimary else TextSecondary.copy(alpha = 0.35f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PenStylePopupContent(
    title: String,
    palette: List<Int>,
    selectedColor: Int,
    onSelectColor: (Int) -> Unit,
    onOpenFullColorPicker: () -> Unit,
    widthValue: Float,
    widthRange: ClosedFloatingPointRange<Float>,
    onWidthChange: (Float) -> Unit,
    opacityValue: Float? = null,
    onOpacityChange: ((Float) -> Unit)? = null,
    autoTextSize: Boolean? = null,
    onAutoTextSizeChange: ((Boolean) -> Unit)? = null,
    onClearSlide: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(290.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextPrimary)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            palette.forEach { c ->
                val isSelected = selectedColor == c
                Box(
                    modifier = Modifier
                        .size(if (isSelected) 28.dp else 24.dp)
                        .clip(CircleShape)
                        .background(Color(c))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) AccentBlue else Color(0xFFCBD5E1),
                            shape = CircleShape
                        )
                        .clickable { onSelectColor(c) }
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.sweepGradient(
                            listOf(
                                Color.Red, Color.Yellow, Color.Green,
                                Color.Cyan, Color.Blue, Color.Magenta, Color.Red
                            )
                        )
                    )
                    .border(1.5.dp, Color.White, CircleShape)
                    .clickable(onClick = onOpenFullColorPicker)
            ) {
                Icon(Icons.Default.Add, contentDescription = "Özel Renk", tint = Color.White, modifier = Modifier.size(15.dp))
            }
        }

        val isAutoActive = autoTextSize == true
        ThicknessSliderRow(
            label = "Kalınlık",
            value = widthValue,
            range = widthRange,
            onValueChange = onWidthChange,
            enabled = !isAutoActive,
            autoBadgeText = if (isAutoActive) "Oto" else null
        )

        if (autoTextSize != null && onAutoTextSizeChange != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Yazı boyutuna uydur", color = TextPrimary, fontSize = 12.sp)
                Switch(
                    checked = autoTextSize,
                    onCheckedChange = onAutoTextSizeChange
                )
            }
        }

        if (opacityValue != null && onOpacityChange != null) {
            val pct = (opacityValue * 100f).toInt()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Opaklık", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.width(54.dp))
                Slider(
                    value = opacityValue,
                    onValueChange = onOpacityChange,
                    valueRange = 0.15f..0.85f,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                Surface(color = Color(0xFFFEF9C3), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        "%$pct",
                        color = Color(0xFFA16207),
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = Hairline)
        TextButton(
            onClick = onClearSlide,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = Color(0xFFDC2626))
            Spacer(Modifier.width(6.dp))
            Text("Slayttaki Çizimleri Temizle", color = Color(0xFFDC2626), fontSize = 12.sp)
        }
    }
}

@Composable
private fun ToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    iconTint: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) AccentBlueSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp)
    ) {
        Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(20.dp))
        Text(
            label,
            fontSize = 10.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) AccentBlue else TextSecondary
        )
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    if (uri.scheme == "content") {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (_: Exception) {
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Belge.pptx"
}
