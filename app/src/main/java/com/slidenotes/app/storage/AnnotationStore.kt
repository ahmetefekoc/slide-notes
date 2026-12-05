package com.slidenotes.app.storage

import android.content.Context
import android.graphics.Bitmap
import com.slidenotes.app.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Persists per-slide ink annotations, page templates, nested folders, cover thumbnails,
 * PDF cache, user images, and UI preferences in app-private storage.
 */
class AnnotationStore(context: Context) {

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val prefs = context.getSharedPreferences("slidenotes_prefs", Context.MODE_PRIVATE)
    private val annotationsDir = File(context.filesDir, "annotations").apply { mkdirs() }
    val pdfCacheDir: File = File(context.filesDir, "pdf_cache").apply { mkdirs() }
    val importedDocsDir: File = File(context.filesDir, "imported_docs").apply { mkdirs() }
    val pendingImportsDir: File = File(context.cacheDir, "pending_imports").apply { mkdirs() }
    val userImagesDir: File = File(context.filesDir, "user_images").apply { mkdirs() }
    private val docThumbsDir: File = File(context.filesDir, "doc_thumbs").apply { mkdirs() }
    private val recentFile = File(context.filesDir, "recent_documents.json")
    private val foldersFile = File(context.filesDir, "folders.json")
    private val driveManifestFile = File(context.filesDir, "drive_sync_manifest.json")

    /** Monotonic counter incremented on every local data change so real-time Drive sync can debounce & push diffs. */
    val localChangeVersion = MutableStateFlow(0L)

    fun notifyLocalChange() {
        localChangeVersion.value = System.currentTimeMillis()
    }

    fun isDarkMode(defaultValue: Boolean = false): Boolean = prefs.getBoolean("dark_mode", defaultValue)
    fun setDarkMode(enabled: Boolean) = prefs.edit().putBoolean("dark_mode", enabled).apply()

    fun isGridView(): Boolean = prefs.getBoolean("grid_view", true)
    fun setGridView(grid: Boolean) = prefs.edit().putBoolean("grid_view", grid).apply()

    // ─── QUICK TOOLBAR SHORTCUTS (Up to 6 colors & 3 thicknesses) ────

    fun getQuickColorCount(): Int = prefs.getInt("quick_color_count", 4).coerceIn(0, 6)
    fun setQuickColorCount(count: Int) = prefs.edit().putInt("quick_color_count", count.coerceIn(0, 6)).apply()

    fun getQuickColors(): List<Int> {
        val defaults = listOf(
            0xFF111827.toInt(),
            0xFF2563EB.toInt(),
            0xFFDC2626.toInt(),
            0xFF16A34A.toInt(),
            0xFF7C3AED.toInt(),
            0xFFEA580C.toInt()
        )
        val raw = prefs.getString("quick_colors", null) ?: return defaults
        return try {
            val parsed = json.decodeFromString<List<Int>>(raw)
            if (parsed.size == 6) parsed else defaults
        } catch (_: Exception) {
            defaults
        }
    }

    fun setQuickColors(colors: List<Int>) {
        if (colors.size == 6) {
            prefs.edit().putString("quick_colors", json.encodeToString(colors)).apply()
        }
    }

    fun getQuickWidthCount(): Int = prefs.getInt("quick_width_count", 3).coerceIn(0, 3)
    fun setQuickWidthCount(count: Int) = prefs.edit().putInt("quick_width_count", count.coerceIn(0, 3)).apply()

    fun getQuickWidths(): List<Float> {
        val defaults = listOf(0.0022f, 0.0045f, 0.0085f)
        val raw = prefs.getString("quick_widths", null) ?: return defaults
        return try {
            val parsed = json.decodeFromString<List<Float>>(raw)
            if (parsed.size == 3) parsed else defaults
        } catch (_: Exception) {
            defaults
        }
    }

    fun setQuickWidths(widths: List<Float>) {
        if (widths.size == 3) {
            prefs.edit().putString("quick_widths", json.encodeToString(widths)).apply()
        }
    }

    fun isHighlighterAutoTextSize(): Boolean = prefs.getBoolean("hl_auto_text_size", false)
    fun setHighlighterAutoTextSize(enabled: Boolean) = prefs.edit().putBoolean("hl_auto_text_size", enabled).apply()

    fun isTapeAutoTextSize(): Boolean = prefs.getBoolean("tape_auto_text_size", false)
    fun setTapeAutoTextSize(enabled: Boolean) = prefs.edit().putBoolean("tape_auto_text_size", enabled).apply()

    fun getToolbarDockPosition(): ToolbarDockPosition {
        val raw = prefs.getString("toolbar_dock_pos", ToolbarDockPosition.TOP.name)
        return ToolbarDockPosition.entries.firstOrNull { it.name == raw } ?: ToolbarDockPosition.TOP
    }

    fun setToolbarDockPosition(pos: ToolbarDockPosition) {
        prefs.edit().putString("toolbar_dock_pos", pos.name).apply()
    }

    fun getLibrarySortField(): LibrarySortField {
        val raw = prefs.getString("lib_sort_field", LibrarySortField.DATE_MODIFIED.name)
        return LibrarySortField.entries.firstOrNull { it.name == raw } ?: LibrarySortField.DATE_MODIFIED
    }

    fun setLibrarySortField(field: LibrarySortField) {
        prefs.edit().putString("lib_sort_field", field.name).apply()
    }

    fun isLibrarySortAscending(): Boolean = prefs.getBoolean("lib_sort_asc", false)

    fun setLibrarySortAscending(asc: Boolean) {
        prefs.edit().putBoolean("lib_sort_asc", asc).apply()
    }

    fun getCustomFolderOrder(): List<String> {
        val raw = prefs.getString("custom_folder_order", null) ?: return emptyList()
        return try {
            json.decodeFromString<List<String>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setCustomFolderOrder(ids: List<String>) {
        prefs.edit().putString("custom_folder_order", json.encodeToString(ids)).apply()
    }

    fun getCustomDocOrder(): List<String> {
        val raw = prefs.getString("custom_doc_order", null) ?: return emptyList()
        return try {
            json.decodeFromString<List<String>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setCustomDocOrder(ids: List<String>) {
        prefs.edit().putString("custom_doc_order", json.encodeToString(ids)).apply()
    }

    fun getSkippedUpdateTag(): String? = prefs.getString("skipped_update_tag", null)

    fun setSkippedUpdateTag(tag: String) {
        prefs.edit().putString("skipped_update_tag", tag).apply()
    }

    fun getLastToolState(): DocumentToolState {
        val raw = prefs.getString("last_global_tool_state", null) ?: return DocumentToolState()
        return try {
            json.decodeFromString<DocumentToolState>(raw)
        } catch (_: Exception) {
            DocumentToolState()
        }
    }

    fun setLastToolState(state: DocumentToolState) {
        try {
            prefs.edit().putString("last_global_tool_state", json.encodeToString(state)).apply()
        } catch (_: Exception) {
        }
    }

    // ─── GOOGLE DRIVE SYNC PREFERENCES & INCREMENTAL DIFF ENGINE ─────

    @Serializable
    data class SyncedFileEntry(
        val sha256: String,
        val driveFileId: String
    )

    fun isDriveConnected(): Boolean = prefs.getBoolean("drive_connected", false)
    fun setDriveConnected(connected: Boolean) = prefs.edit().putBoolean("drive_connected", connected).apply()

    fun isDriveAutoSyncEnabled(): Boolean = prefs.getBoolean("drive_auto_sync", true)
    fun setDriveAutoSyncEnabled(enabled: Boolean) = prefs.edit().putBoolean("drive_auto_sync", enabled).apply()

    /** When true (default), Drive sync runs ONLY on unmetered Wi-Fi (blocks cellular AND mobile hotspot Wi-Fi!). */
    fun isDriveWifiOnly(): Boolean = prefs.getBoolean("drive_wifi_only", true)
    fun setDriveWifiOnly(wifiOnly: Boolean) = prefs.edit().putBoolean("drive_wifi_only", wifiOnly).apply()

    fun getLastDriveSyncEpochMs(): Long = prefs.getLong("drive_last_sync_ms", 0L)
    fun setLastDriveSyncEpochMs(ts: Long) = prefs.edit().putLong("drive_last_sync_ms", ts).apply()

    fun loadDriveManifest(): Map<String, SyncedFileEntry> {
        if (!driveManifestFile.exists()) return emptyMap()
        return try {
            json.decodeFromString<Map<String, SyncedFileEntry>>(driveManifestFile.readText())
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveDriveManifest(manifest: Map<String, SyncedFileEntry>) {
        try {
            driveManifestFile.writeText(json.encodeToString(manifest))
        } catch (_: Exception) {
        }
    }

    fun clearDriveManifest() {
        try {
            if (driveManifestFile.exists()) driveManifestFile.delete()
        } catch (_: Exception) {
        }
    }

    sealed class LocalSyncSource {
        data class DiskFile(val file: File) : LocalSyncSource()
        data class InMemory(val bytes: ByteArray) : LocalSyncSource()

        fun byteSize(): Long = when (this) {
            is DiskFile -> file.length()
            is InMemory -> bytes.size.toLong()
        }

        fun openInputStream(): java.io.InputStream = when (this) {
            is DiskFile -> file.inputStream().buffered(64 * 1024)
            is InMemory -> bytes.inputStream()
        }
    }

    /**
     * Collects all local syncable files (including imported PPT/PPTX/PDF files!) keyed by Drive-safe
     * flat names so incremental sync can stream-hash and upload ONLY changed files without OOM.
     */
    fun collectLocalSyncSources(): Map<String, LocalSyncSource> {
        val result = LinkedHashMap<String, LocalSyncSource>()
        if (recentFile.exists() && recentFile.isFile) {
            result["recent_documents.json"] = LocalSyncSource.DiskFile(recentFile)
        }
        if (foldersFile.exists() && foldersFile.isFile) {
            result["folders.json"] = LocalSyncSource.DiskFile(foldersFile)
        }
        annotationsDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".json")) {
                result["annotations__${f.name}"] = LocalSyncSource.DiskFile(f)
            }
        }
        userImagesDir.listFiles()?.forEach { f ->
            if (f.isFile) {
                result["user_images__${f.name}"] = LocalSyncSource.DiskFile(f)
            }
        }
        docThumbsDir.listFiles()?.forEach { f ->
            if (f.isFile) {
                result["doc_thumbs__${f.name}"] = LocalSyncSource.DiskFile(f)
            }
        }
        importedDocsDir.listFiles()?.forEach { f ->
            if (f.isFile && f.length() > 0L) {
                result["imported_docs__${f.name}"] = LocalSyncSource.DiskFile(f)
            }
        }

        val prefsMap = LinkedHashMap<String, String>()
        prefs.all.forEach { (k, v) ->
            if (v != null && !k.startsWith("drive_")) {
                val typed = when (v) {
                    is Boolean -> "B:$v"
                    is Int -> "I:$v"
                    is Long -> "L:$v"
                    is String -> "S:$v"
                    else -> null
                }
                if (typed != null) prefsMap[k] = typed
            }
        }
        result["prefs.json"] = LocalSyncSource.InMemory(
            json.encodeToString(prefsMap).toByteArray(Charsets.UTF_8)
        )
        return result
    }

    /**
     * Streams a single downloaded incremental sync file directly to disk while computing its SHA-256.
     * Returns the lowercase SHA-256 hex string if applied, or null if skipped/invalid.
     */
    fun applyDownloadedSyncStream(remoteName: String, input: java.io.InputStream): String? {
        if (remoteName.contains("..") || remoteName.contains("/")) return null
        val md = java.security.MessageDigest.getInstance("SHA-256")
        if (remoteName == "prefs.json") {
            val data = input.readBytes()
            md.update(data)
            val ok = try {
                val prefsMap = json.decodeFromString<Map<String, String>>(String(data, Charsets.UTF_8))
                val editor = prefs.edit()
                prefsMap.forEach { (k, rawVal) ->
                    when {
                        rawVal.startsWith("B:") -> editor.putBoolean(k, rawVal.substring(2).toBoolean())
                        rawVal.startsWith("I:") -> rawVal.substring(2).toIntOrNull()?.let { editor.putInt(k, it) }
                        rawVal.startsWith("L:") -> rawVal.substring(2).toLongOrNull()?.let { editor.putLong(k, it) }
                        rawVal.startsWith("S:") -> editor.putString(k, rawVal.substring(2))
                    }
                }
                editor.apply()
                true
            } catch (_: Exception) {
                false
            }
            return if (ok) md.digest().joinToString("") { "%02x".format(it) } else null
        }

        val targetFile: File = when {
            remoteName == "recent_documents.json" -> recentFile
            remoteName == "folders.json" -> foldersFile
            remoteName.startsWith("annotations__") -> {
                val fName = remoteName.removePrefix("annotations__")
                if (fName.isBlank()) return null
                annotationsDir.mkdirs()
                File(annotationsDir, fName)
            }
            remoteName.startsWith("user_images__") -> {
                val fName = remoteName.removePrefix("user_images__")
                if (fName.isBlank()) return null
                userImagesDir.mkdirs()
                File(userImagesDir, fName)
            }
            remoteName.startsWith("doc_thumbs__") -> {
                val fName = remoteName.removePrefix("doc_thumbs__")
                if (fName.isBlank()) return null
                docThumbsDir.mkdirs()
                File(docThumbsDir, fName)
            }
            remoteName.startsWith("imported_docs__") -> {
                val fName = remoteName.removePrefix("imported_docs__")
                if (fName.isBlank()) return null
                importedDocsDir.mkdirs()
                File(importedDocsDir, fName)
            }
            else -> return null
        }

        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.sync_tmp")
        return try {
            FileOutputStream(tmpFile).buffered(64 * 1024).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                    out.write(buf, 0, read)
                }
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            tmpFile.delete()
            null
        }
    }

    /**
     * Packages all local SlideNotes data (folders, recent docs, annotations, user images,
     * thumbnails, and user preferences) into a single ZIP archive for Google Drive sync.
     */
    fun exportBackupZipBytes(): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun addFile(entryName: String, file: File) {
                if (!file.exists() || !file.isFile) return
                zos.putNextEntry(ZipEntry(entryName))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
            addFile("recent_documents.json", recentFile)
            addFile("folders.json", foldersFile)

            annotationsDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".json")) {
                    addFile("annotations/${f.name}", f)
                }
            }
            userImagesDir.listFiles()?.forEach { f ->
                if (f.isFile) {
                    addFile("user_images/${f.name}", f)
                }
            }
            docThumbsDir.listFiles()?.forEach { f ->
                if (f.isFile) {
                    addFile("doc_thumbs/${f.name}", f)
                }
            }

            // Export relevant preferences as a JSON map
            val prefsMap = LinkedHashMap<String, String>()
            prefs.all.forEach { (k, v) ->
                if (v != null && !k.startsWith("drive_")) {
                    val typed = when (v) {
                        is Boolean -> "B:$v"
                        is Int -> "I:$v"
                        is Long -> "L:$v"
                        is String -> "S:$v"
                        else -> null
                    }
                    if (typed != null) prefsMap[k] = typed
                }
            }
            zos.putNextEntry(ZipEntry("prefs.json"))
            zos.write(json.encodeToString(prefsMap).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    /**
     * Restores all folders, recent documents, annotations, user images, thumbnails,
     * and preferences from a Google Drive backup ZIP archive.
     */
    fun importBackupZipBytes(zipBytes: ByteArray): Int {
        var restoredCount = 0
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (!name.contains("..")) {
                        val data = zis.readBytes()
                        when {
                            name == "recent_documents.json" -> {
                                recentFile.writeBytes(data)
                                restoredCount++
                            }
                            name == "folders.json" -> {
                                foldersFile.writeBytes(data)
                                restoredCount++
                            }
                            name == "prefs.json" -> {
                                try {
                                    val prefsMap = json.decodeFromString<Map<String, String>>(String(data, Charsets.UTF_8))
                                    val editor = prefs.edit()
                                    prefsMap.forEach { (k, rawVal) ->
                                        when {
                                            rawVal.startsWith("B:") -> editor.putBoolean(k, rawVal.substring(2).toBoolean())
                                            rawVal.startsWith("I:") -> rawVal.substring(2).toIntOrNull()?.let { editor.putInt(k, it) }
                                            rawVal.startsWith("L:") -> rawVal.substring(2).toLongOrNull()?.let { editor.putLong(k, it) }
                                            rawVal.startsWith("S:") -> editor.putString(k, rawVal.substring(2))
                                        }
                                    }
                                    editor.apply()
                                } catch (_: Exception) {
                                }
                            }
                            name.startsWith("annotations/") -> {
                                val fileName = name.removePrefix("annotations/").substringAfterLast('/')
                                if (fileName.isNotBlank()) {
                                    File(annotationsDir, fileName).writeBytes(data)
                                    restoredCount++
                                }
                            }
                            name.startsWith("user_images/") -> {
                                val fileName = name.removePrefix("user_images/").substringAfterLast('/')
                                if (fileName.isNotBlank()) {
                                    File(userImagesDir, fileName).writeBytes(data)
                                    restoredCount++
                                }
                            }
                            name.startsWith("doc_thumbs/") -> {
                                val fileName = name.removePrefix("doc_thumbs/").substringAfterLast('/')
                                if (fileName.isNotBlank()) {
                                    File(docThumbsDir, fileName).writeBytes(data)
                                    restoredCount++
                                }
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return restoredCount
    }

    fun saveDocumentThumbnail(documentId: String, bitmap: Bitmap): String? {
        return try {
            val outFile = File(docThumbsDir, "$documentId.png")
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, fos)
            }
            // Also update RecentDocument entry with thumbnail path
            val docs = loadRecentDocuments()
            val updated = docs.map { d ->
                if (d.documentId == documentId) d.copy(thumbnailPath = outFile.absolutePath) else d
            }
            recentFile.writeText(json.encodeToString(updated))
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun getDocumentThumbnailPath(documentId: String): String? {
        val f = File(docThumbsDir, "$documentId.png")
        return if (f.exists()) f.absolutePath else null
    }

    fun loadAnnotations(documentId: String): DocumentAnnotations? {
        val file = File(annotationsDir, "$documentId.json")
        if (!file.exists()) return null
        return try {
            json.decodeFromString<DocumentAnnotations>(file.readText())
        } catch (_: Exception) {
            null
        }
    }

    fun saveAnnotations(
        documentId: String,
        title: String,
        lastSlideIndex: Int,
        slides: Map<Int, List<InkStroke>>,
        imagesBySlide: Map<Int, List<UserImageOverlay>> = emptyMap(),
        insertedBlankPages: List<InsertedBlankPage> = emptyList(),
        deletedOriginalSlideIndices: List<Int> = emptyList(),
        totalNotePages: Int = 1,
        notePageTemplates: Map<Int, PageTemplate> = emptyMap(),
        noteOrientation: PageOrientation = PageOrientation.PORTRAIT,
        pageScrollMode: PageScrollMode = PageScrollMode.PAGED,
        animationProgressBySlide: Map<Int, Int> = emptyMap(),
        toolState: DocumentToolState? = null
    ) {
        try {
            val cleanedStrokes = slides.filterValues { it.isNotEmpty() }
            val cleanedImages = imagesBySlide.filterValues { it.isNotEmpty() }
            val cleanedAnimProgress = animationProgressBySlide.filterValues { it > 0 }
            val payload = DocumentAnnotations(
                documentId = documentId,
                title = title,
                lastOpenedEpochMs = System.currentTimeMillis(),
                lastSlideIndex = lastSlideIndex,
                slides = cleanedStrokes,
                imagesBySlide = cleanedImages,
                insertedBlankSlidePositions = insertedBlankPages.map { it.position },
                insertedBlankPages = insertedBlankPages,
                deletedOriginalSlideIndices = deletedOriginalSlideIndices,
                totalNotePages = totalNotePages,
                notePageTemplates = notePageTemplates,
                noteOrientation = noteOrientation,
                pageScrollMode = pageScrollMode,
                animationProgressBySlide = cleanedAnimProgress,
                toolState = toolState
            )
            val file = File(annotationsDir, "$documentId.json")
            file.writeText(json.encodeToString(payload))

            val hasContent = cleanedStrokes.isNotEmpty() || cleanedImages.isNotEmpty()
            val docs = loadRecentDocuments()
            val updated = docs.map { doc ->
                if (doc.documentId == documentId) {
                    doc.copy(
                        hasAnnotations = hasContent,
                        slideCount = totalNotePages.coerceAtLeast(1)
                    )
                } else doc
            }
            recentFile.writeText(json.encodeToString(updated))
            notifyLocalChange()
        } catch (_: Exception) {
        }
    }

    fun hasAnnotations(documentId: String): Boolean {
        val ann = loadAnnotations(documentId) ?: return false
        return ann.slides.values.any { it.isNotEmpty() } || ann.imagesBySlide.values.any { it.isNotEmpty() }
    }

    fun loadRecentDocuments(): List<RecentDocument> {
        if (!recentFile.exists()) return emptyList()
        return try {
            json.decodeFromString<List<RecentDocument>>(recentFile.readText())
                .sortedByDescending { it.lastOpenedEpochMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ─── LOCAL IMPORTED DOCUMENT STORAGE (OFFLINE / WHATSAPP SAFE) ───

    fun fileExtensionFor(format: PresentationFormat): String = when (format) {
        PresentationFormat.PDF -> "pdf"
        PresentationFormat.PPT -> "ppt"
        PresentationFormat.PPTX -> "pptx"
        PresentationFormat.NOTE -> "note"
    }

    private fun fileExtensionForName(formatName: String?): String? = when (formatName?.uppercase()) {
        "PDF" -> "pdf"
        "PPT" -> "ppt"
        "PPTX" -> "pptx"
        else -> null
    }

    /**
     * Stages bytes from a temporary external URI (e.g. WhatsApp ACTION_VIEW / ACTION_SEND)
     * in cacheDir so the user can still choose "Nota Ekle" later even after the external
     * ContentProvider permission expires.
     */
    fun stagePendingImportFile(documentId: String, format: PresentationFormat, bytes: ByteArray): File {
        pendingImportsDir.mkdirs()
        val ext = fileExtensionFor(format)
        val outFile = File(pendingImportsDir, "$documentId.$ext")
        if (!outFile.exists() || outFile.length() != bytes.size.toLong()) {
            outFile.writeBytes(bytes)
        }
        return outFile
    }

    fun deletePendingImportFile(filePath: String?) {
        if (filePath.isNullOrBlank()) return
        try {
            val file = File(filePath)
            if (file.parentFile?.canonicalPath == pendingImportsDir.canonicalPath) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Permanently saves a local copy of a PPTX/PPT/PDF inside app-private storage so the
     * document can always be opened directly from SlideNotes without external URI permissions.
     */
    fun saveImportedDocumentFile(documentId: String, format: PresentationFormat, bytes: ByteArray): File {
        importedDocsDir.mkdirs()
        val ext = fileExtensionFor(format)
        val outFile = File(importedDocsDir, "$documentId.$ext")
        if (!outFile.exists() || outFile.length() != bytes.size.toLong()) {
            outFile.writeBytes(bytes)
        }
        return outFile
    }

    /**
     * Moves/copies a staged external file into permanent app-private imported_docs storage.
     */
    fun commitPendingImportFile(documentId: String, format: PresentationFormat, pendingFilePath: String): File? {
        return try {
            importedDocsDir.mkdirs()
            val source = File(pendingFilePath)
            if (!source.exists() || !source.isFile) {
                return getImportedDocumentFile(documentId, format.name)
            }
            val ext = fileExtensionFor(format)
            val dest = File(importedDocsDir, "$documentId.$ext")
            if (source.canonicalPath != dest.canonicalPath) {
                source.inputStream().use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
                deletePendingImportFile(pendingFilePath)
            }
            dest
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Returns the permanently imported local file in `imported_docs` (does NOT check temporary `pdf_cache`).
     */
    fun getImportedDocumentFile(documentId: String, formatName: String? = null): File? {
        val preferredExt = fileExtensionForName(formatName)
        if (preferredExt != null) {
            val f = File(importedDocsDir, "$documentId.$preferredExt")
            if (f.exists() && f.isFile && f.length() > 0L) return f
        }
        for (ext in listOf("pptx", "ppt", "pdf")) {
            val f = File(importedDocsDir, "$documentId.$ext")
            if (f.exists() && f.isFile && f.length() > 0L) return f
        }
        return null
    }

    fun hasImportedDocumentFile(documentId: String, formatName: String? = null): Boolean {
        return getImportedDocumentFile(documentId, formatName) != null
    }

    /**
     * Resolves a readable local copy for a saved RecentDocument (explicit localFilePath,
     * `imported_docs`, or legacy `pdf_cache` for previously opened PDFs).
     */
    fun getReadableLocalFile(doc: RecentDocument): File? {
        if (!doc.localFilePath.isNullOrBlank()) {
            val explicit = File(doc.localFilePath)
            if (explicit.exists() && explicit.isFile && explicit.length() > 0L) return explicit
        }
        getImportedDocumentFile(doc.documentId, doc.format)?.let { return it }
        if (doc.format.equals("PDF", ignoreCase = true)) {
            val legacyPdf = File(pdfCacheDir, "${doc.documentId}.pdf")
            if (legacyPdf.exists() && legacyPdf.isFile && legacyPdf.length() > 0L) return legacyPdf
        }
        return null
    }

    private fun deleteImportedDocumentFiles(documentId: String) {
        for (ext in listOf("pptx", "ppt", "pdf")) {
            File(importedDocsDir, "$documentId.$ext").delete()
            File(pendingImportsDir, "$documentId.$ext").delete()
        }
        File(pdfCacheDir, "$documentId.pdf").delete()
    }

    fun recordRecentDocument(doc: RecentDocument, preserveFolderIfNull: Boolean = true) {
        try {
            val existingList = loadRecentDocuments()
            val existingDoc = existingList.firstOrNull { it.documentId == doc.documentId }
            val merged = doc.copy(
                folderId = if (preserveFolderIfNull) (doc.folderId ?: existingDoc?.folderId) else doc.folderId,
                thumbnailPath = doc.thumbnailPath ?: existingDoc?.thumbnailPath ?: getDocumentThumbnailPath(doc.documentId),
                localFilePath = doc.localFilePath ?: existingDoc?.localFilePath
            )
            val updated = (listOf(merged) + existingList.filterNot { it.documentId == doc.documentId }).take(80)
            recentFile.writeText(json.encodeToString(updated))
            notifyLocalChange()
        } catch (_: Exception) {
        }
    }

    fun moveDocumentToTrash(documentId: String) {
        try {
            val updated = loadRecentDocuments().map { doc ->
                if (doc.documentId == documentId) {
                    doc.copy(isTrashed = true, trashedAtEpochMs = System.currentTimeMillis())
                } else doc
            }
            recentFile.writeText(json.encodeToString(updated))
            notifyLocalChange()
        } catch (_: Exception) {
        }
    }

    fun restoreDocumentFromTrash(documentId: String) {
        try {
            val updated = loadRecentDocuments().map { doc ->
                if (doc.documentId == documentId) {
                    doc.copy(isTrashed = false, trashedAtEpochMs = null)
                } else doc
            }
            recentFile.writeText(json.encodeToString(updated))
            notifyLocalChange()
        } catch (_: Exception) {
        }
    }

    private fun deleteDocumentAssets(documentId: String) {
        // Delete user_images referenced ONLY by this document
        try {
            val ann = loadAnnotations(documentId)
            val candidatePaths = ann?.imagesBySlide?.values
                ?.flatten()
                ?.map { it.filePath }
                ?.toSet()
                .orEmpty()
            if (candidatePaths.isNotEmpty()) {
                val otherReferenced = HashSet<String>()
                annotationsDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".json") && f.name != "$documentId.json") {
                        try {
                            val otherAnn = json.decodeFromString<DocumentAnnotations>(f.readText())
                            otherAnn.imagesBySlide.values.flatten().forEach { otherReferenced.add(it.filePath) }
                        } catch (_: Exception) {
                        }
                    }
                }
                for (path in candidatePaths) {
                    if (path !in otherReferenced) {
                        try { File(path).delete() } catch (_: Exception) {}
                    }
                }
            }
        } catch (_: Exception) {
        }
        File(annotationsDir, "$documentId.json").delete()
        File(docThumbsDir, "$documentId.png").delete()
        deleteImportedDocumentFiles(documentId)
    }

    fun permanentlyDeleteDocument(documentId: String) {
        try {
            val updated = loadRecentDocuments().filterNot { it.documentId == documentId }
            recentFile.writeText(json.encodeToString(updated))
            deleteDocumentAssets(documentId)
            notifyLocalChange()
        } catch (_: Exception) {
        }
    }

    fun emptyTrash() {
        try {
            val all = loadRecentDocuments()
            val trashed = all.filter { it.isTrashed }
            trashed.forEach { doc ->
                deleteDocumentAssets(doc.documentId)
            }
            val remaining = all.filterNot { it.isTrashed }
            recentFile.writeText(json.encodeToString(remaining))
            notifyLocalChange()
        } catch (_: Exception) {
        }
    }

    fun moveDocumentToFolder(documentId: String, folderId: String?) {
        try {
            val updated = loadRecentDocuments().map { doc ->
                if (doc.documentId == documentId) doc.copy(folderId = folderId) else doc
            }
            recentFile.writeText(json.encodeToString(updated))
            notifyLocalChange()
        } catch (_: Exception) {
        }
    }

    // ─── NESTED FOLDER MANAGEMENT ────────────────────────────────────

    fun loadFolders(): List<NoteFolder> {
        if (!foldersFile.exists()) return emptyList()
        return try {
            json.decodeFromString<List<NoteFolder>>(foldersFile.readText())
                .sortedBy { it.name.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun createFolder(name: String, colorArgb: Int, parentFolderId: String? = null): NoteFolder {
        val trimmed = name.trim().ifBlank { "Yeni Klasör" }
        val folder = NoteFolder(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            colorArgb = colorArgb,
            createdAtEpochMs = System.currentTimeMillis(),
            parentFolderId = parentFolderId
        )
        val updated = loadFolders() + folder
        foldersFile.writeText(json.encodeToString(updated))
        notifyLocalChange()
        return folder
    }

    fun renameFolder(folderId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val updated = loadFolders().map { f ->
            if (f.id == folderId) f.copy(name = trimmed) else f
        }
        foldersFile.writeText(json.encodeToString(updated))
        notifyLocalChange()
    }

    fun updateFolderColor(folderId: String, colorArgb: Int) {
        val updated = loadFolders().map { f ->
            if (f.id == folderId) f.copy(colorArgb = colorArgb) else f
        }
        foldersFile.writeText(json.encodeToString(updated))
        notifyLocalChange()
    }

    fun moveFolder(folderId: String, newParentId: String?) {
        if (folderId == newParentId) return
        val all = loadFolders()
        // Prevent moving a folder into its own descendant
        var cur = newParentId
        while (cur != null) {
            if (cur == folderId) return
            cur = all.firstOrNull { it.id == cur }?.parentFolderId
        }
        val updated = all.map { f ->
            if (f.id == folderId) f.copy(parentFolderId = newParentId) else f
        }
        foldersFile.writeText(json.encodeToString(updated))
        notifyLocalChange()
    }

    fun deleteFolder(folderId: String) {
        val all = loadFolders()
        val deleted = all.firstOrNull { it.id == folderId } ?: return
        val fallbackParent = deleted.parentFolderId
        val updatedFolders = all
            .filterNot { it.id == folderId }
            .map { f -> if (f.parentFolderId == folderId) f.copy(parentFolderId = fallbackParent) else f }
        foldersFile.writeText(json.encodeToString(updatedFolders))

        val updatedDocs = loadRecentDocuments().map { doc ->
            if (doc.folderId == folderId) doc.copy(folderId = fallbackParent) else doc
        }
        recentFile.writeText(json.encodeToString(updatedDocs))
        notifyLocalChange()
    }
}
