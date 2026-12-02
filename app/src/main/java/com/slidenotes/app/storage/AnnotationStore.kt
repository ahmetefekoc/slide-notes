package com.slidenotes.app.storage

import android.content.Context
import com.slidenotes.app.model.DocumentAnnotations
import com.slidenotes.app.model.InkStroke
import com.slidenotes.app.model.RecentDocument
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persists per-slide ink annotations and recent presentations in app-private storage.
 */
class AnnotationStore(context: Context) {

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val annotationsDir = File(context.filesDir, "annotations").apply { mkdirs() }
    private val recentFile = File(context.filesDir, "recent_documents.json")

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
        slides: Map<Int, List<InkStroke>>
    ) {
        try {
            val cleaned = slides.filterValues { it.isNotEmpty() }
            val payload = DocumentAnnotations(
                documentId = documentId,
                title = title,
                lastOpenedEpochMs = System.currentTimeMillis(),
                lastSlideIndex = lastSlideIndex,
                slides = cleaned
            )
            val file = File(annotationsDir, "$documentId.json")
            file.writeText(json.encodeToString(payload))
        } catch (_: Exception) {
        }
    }

    fun hasAnnotations(documentId: String): Boolean {
        val ann = loadAnnotations(documentId) ?: return false
        return ann.slides.values.any { it.isNotEmpty() }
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
            val existing = loadRecentDocuments().filterNot { it.documentId == doc.documentId }
            val updated = (listOf(doc) + existing).take(20)
            recentFile.writeText(json.encodeToString(updated))
        } catch (_: Exception) {
        }
    }

    fun removeRecentDocument(documentId: String) {
        try {
            val updated = loadRecentDocuments().filterNot { it.documentId == documentId }
            recentFile.writeText(json.encodeToString(updated))
        } catch (_: Exception) {
        }
    }
}
