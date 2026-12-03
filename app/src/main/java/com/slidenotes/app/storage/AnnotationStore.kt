package com.slidenotes.app.storage

import android.content.Context
import android.graphics.Bitmap
import com.slidenotes.app.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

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
    val userImagesDir: File = File(context.filesDir, "user_images").apply { mkdirs() }
    private val docThumbsDir: File = File(context.filesDir, "doc_thumbs").apply { mkdirs() }
    private val recentFile = File(context.filesDir, "recent_documents.json")
    private val foldersFile = File(context.filesDir, "folders.json")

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
        animationProgressBySlide: Map<Int, Int> = emptyMap()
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
                animationProgressBySlide = cleanedAnimProgress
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

    fun recordRecentDocument(doc: RecentDocument) {
        try {
            val existingList = loadRecentDocuments()
            val existingDoc = existingList.firstOrNull { it.documentId == doc.documentId }
            val merged = doc.copy(
                folderId = doc.folderId ?: existingDoc?.folderId,
                thumbnailPath = doc.thumbnailPath ?: existingDoc?.thumbnailPath ?: getDocumentThumbnailPath(doc.documentId)
            )
            val updated = (listOf(merged) + existingList.filterNot { it.documentId == doc.documentId }).take(80)
            recentFile.writeText(json.encodeToString(updated))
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
        } catch (_: Exception) {
        }
    }

    fun permanentlyDeleteDocument(documentId: String) {
        try {
            val updated = loadRecentDocuments().filterNot { it.documentId == documentId }
            recentFile.writeText(json.encodeToString(updated))
            File(annotationsDir, "$documentId.json").delete()
            File(docThumbsDir, "$documentId.png").delete()
        } catch (_: Exception) {
        }
    }

    fun emptyTrash() {
        try {
            val all = loadRecentDocuments()
            val trashed = all.filter { it.isTrashed }
            trashed.forEach { doc ->
                File(annotationsDir, "${doc.documentId}.json").delete()
                File(docThumbsDir, "${doc.documentId}.png").delete()
            }
            val remaining = all.filterNot { it.isTrashed }
            recentFile.writeText(json.encodeToString(remaining))
        } catch (_: Exception) {
        }
    }

    fun moveDocumentToFolder(documentId: String, folderId: String?) {
        try {
            val updated = loadRecentDocuments().map { doc ->
                if (doc.documentId == documentId) doc.copy(folderId = folderId) else doc
            }
            recentFile.writeText(json.encodeToString(updated))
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
        return folder
    }

    fun renameFolder(folderId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val updated = loadFolders().map { f ->
            if (f.id == folderId) f.copy(name = trimmed) else f
        }
        foldersFile.writeText(json.encodeToString(updated))
    }

    fun updateFolderColor(folderId: String, colorArgb: Int) {
        val updated = loadFolders().map { f ->
            if (f.id == folderId) f.copy(colorArgb = colorArgb) else f
        }
        foldersFile.writeText(json.encodeToString(updated))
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
    }
}
