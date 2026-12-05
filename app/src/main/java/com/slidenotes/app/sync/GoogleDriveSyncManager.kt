package com.slidenotes.app.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.slidenotes.app.storage.AnnotationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.coroutines.resume

sealed class DriveAuthOutcome {
    data class Authorized(val accessToken: String) : DriveAuthOutcome()
    data class NeedsConsent(val pendingIntent: PendingIntent) : DriveAuthOutcome()
    data class Error(val message: String) : DriveAuthOutcome()
}

data class IncrementalUploadResult(
    val updatedManifest: Map<String, AnnotationStore.SyncedFileEntry>,
    val uploadedCount: Int,
    val deletedCount: Int,
    val skippedCount: Int,
    val uploadedBytes: Long
)

data class IncrementalDownloadResult(
    val appliedCount: Int,
    val manifest: Map<String, AnnotationStore.SyncedFileEntry>,
    val legacyZipBytes: ByteArray? = null
)

/**
 * Direct Google Drive REST API v3 incremental sync manager using Play Services Identity AuthorizationClient.
 * - Uploads ONLY files whose SHA-256 hash changed since the last sync (no re-zipping the whole library!)
 * - Enforces optional "Unmetered Wi-Fi Only" policy (blocks cellular AND mobile-hotspot metered Wi-Fi!)
 * - Uses the privacy-friendly `drive.file` scope inside the user's `SlideNotes Backup` folder.
 */
object GoogleDriveSyncManager {

    private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val BACKUP_FOLDER_NAME = "SlideNotes Backup"
    private const val LEGACY_ZIP_NAME = "slidenotes_sync_backup.zip"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Verifies network availability and, when [wifiOnly] is true, requires an UNMETERED Wi-Fi connection.
     * Blocks both cellular mobile data AND mobile-hotspot (metered) Wi-Fi networks!
     */
    fun isNetworkAllowedForSync(context: Context, wifiOnly: Boolean): Pair<Boolean, String?> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false to "Ağ durumu okunamadı."
        val activeNetwork = cm.activeNetwork
            ?: return false to "İnternet bağlantısı yok."
        val caps = cm.getNetworkCapabilities(activeNetwork)
            ?: return false to "İnternet bağlantısı yok."

        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return false to "İnternet bağlantısı yok."
        }

        if (wifiOnly) {
            val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val isUnmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                !cm.isActiveNetworkMetered
            if (!isWifi) {
                return false to "Sadece Wi-Fi açık: Mobil veri üzerinde eşitleme yapılmadı."
            }
            if (!isUnmetered) {
                return false to "Sadece Wi-Fi açık: Mobil veriden paylaşılan (tarifeli) Wi-Fi algılandı, eşitleme yapılmadı."
            }
        }
        return true to null
    }

    suspend fun requestAuthorization(context: Context): DriveAuthOutcome =
        suspendCancellableCoroutine { cont ->
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
                .build()

            Identity.getAuthorizationClient(context)
                .authorize(request)
                .addOnSuccessListener { result: AuthorizationResult ->
                    if (!cont.isActive) return@addOnSuccessListener
                    val token = result.accessToken
                    val pending = result.pendingIntent
                    when {
                        result.hasResolution() && pending != null ->
                            cont.resume(DriveAuthOutcome.NeedsConsent(pending))
                        !token.isNullOrBlank() ->
                            cont.resume(DriveAuthOutcome.Authorized(token))
                        else ->
                            cont.resume(DriveAuthOutcome.Error("Google Drive erişim belirteci alınamadı."))
                    }
                }
                .addOnFailureListener { e ->
                    if (!cont.isActive) return@addOnFailureListener
                    val msg = e.localizedMessage ?: "Google yetkilendirme hatası"
                    cont.resume(
                        DriveAuthOutcome.Error(
                            "Google Drive bağlantısı başarısız: $msg\n" +
                                "(Google Cloud Console'da Android OAuth Client ID + SHA-1 kurulu olduğundan emin olun.)"
                        )
                    )
                }
        }

    fun extractTokenFromActivityResult(context: Context, data: Intent?): String? {
        if (data == null) return null
        return try {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            result.accessToken?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Incrementally uploads ONLY new or modified local files (including imported PPT/PPTX/PDF documents)
     * to `SlideNotes Backup` on Google Drive using memory-safe streaming I/O (supports files > 5 MB).
     * Files whose SHA-256 matches [existingManifest] are completely skipped (0 bytes transferred).
     */
    suspend fun syncIncrementalUpload(
        accessToken: String,
        localSources: Map<String, AnnotationStore.LocalSyncSource>,
        existingManifest: Map<String, AnnotationStore.SyncedFileEntry>
    ): Result<IncrementalUploadResult> = withContext(Dispatchers.IO) {
        try {
            val folderId = findOrCreateBackupFolder(accessToken)
                ?: return@withContext Result.failure(IllegalStateException("Drive klasörü oluşturulamadı."))

            // Always reconcile against remote Drive folder so deleted notes, imported docs, thumbnails
            // & orphaned images are removed from Google Drive even if uploaded before this manifest!
            val remoteFiles = listFilesInFolder(accessToken, folderId)
            val updatedManifest = LinkedHashMap<String, AnnotationStore.SyncedFileEntry>(existingManifest)
            var uploadedCount = 0
            var deletedCount = 0
            var skippedCount = 0
            var uploadedBytes = 0L

            for ((remoteName, source) in localSources) {
                val hash = sha256Hex(source)
                val prev = existingManifest[remoteName]
                val remoteId = remoteFiles[remoteName]
                if (prev != null && prev.sha256 == hash && remoteId != null) {
                    if (prev.driveFileId != remoteId) {
                        updatedManifest[remoteName] = prev.copy(driveFileId = remoteId)
                    }
                    skippedCount++
                    continue
                }

                val existingId = remoteId ?: prev?.driveFileId
                val mimeType = mimeTypeForFileName(remoteName)
                val finalId = if (existingId != null) {
                    val patched = patchFileStream(accessToken, existingId, source, mimeType)
                    if (patched) existingId
                    else createAndUploadFileStream(accessToken, folderId, remoteName, source, mimeType)
                } else {
                    createAndUploadFileStream(accessToken, folderId, remoteName, source, mimeType)
                } ?: return@withContext Result.failure(IllegalStateException("\"$remoteName\" yüklenemedi."))

                updatedManifest[remoteName] = AnnotationStore.SyncedFileEntry(
                    sha256 = hash,
                    driveFileId = finalId
                )
                uploadedCount++
                uploadedBytes += source.byteSize()
            }

            // Delete ANY remote file in `SlideNotes Backup` that no longer exists locally
            // (deleted notes' annotations, imported_docs__*, doc_thumbs__*, orphaned user_images__*, legacy zip)
            val deletedIds = HashSet<String>()
            for ((remoteName, remoteId) in remoteFiles) {
                if (remoteName !in localSources && deletedIds.add(remoteId)) {
                    deleteDriveFile(accessToken, remoteId)
                    updatedManifest.remove(remoteName)
                    deletedCount++
                }
            }
            val manifestOrphans = updatedManifest.keys.filter { it !in localSources }
            for (orphanKey in manifestOrphans) {
                val oldId = updatedManifest.remove(orphanKey)?.driveFileId
                if (!oldId.isNullOrBlank() && deletedIds.add(oldId)) {
                    deleteDriveFile(accessToken, oldId)
                    deletedCount++
                }
            }

            Result.success(
                IncrementalUploadResult(
                    updatedManifest = updatedManifest,
                    uploadedCount = uploadedCount,
                    deletedCount = deletedCount,
                    skippedCount = skippedCount,
                    uploadedBytes = uploadedBytes
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Streams all incremental sync files from `SlideNotes Backup` directly to [onFileStream]
     * so large PPT/PPTX/PDF files are written straight to disk without exhausting heap memory.
     * Falls back to legacy `slidenotes_sync_backup.zip` if no individual files exist yet.
     */
    suspend fun downloadAllIncremental(
        accessToken: String,
        onFileStream: (remoteName: String, input: java.io.InputStream) -> String?
    ): Result<IncrementalDownloadResult> =
        withContext(Dispatchers.IO) {
            try {
                val folderId = findFolder(accessToken, BACKUP_FOLDER_NAME)
                    ?: return@withContext Result.success(IncrementalDownloadResult(0, emptyMap(), null))

                val remoteFiles = listFilesInFolder(accessToken, folderId)
                if (remoteFiles.isEmpty()) {
                    return@withContext Result.success(IncrementalDownloadResult(0, emptyMap(), null))
                }

                val incrementalEntries = remoteFiles.filterKeys { it != LEGACY_ZIP_NAME }
                if (incrementalEntries.isEmpty() && remoteFiles.containsKey(LEGACY_ZIP_NAME)) {
                    val zipId = remoteFiles[LEGACY_ZIP_NAME]!!
                    val zipBytes = downloadFileBytes(accessToken, zipId)
                    return@withContext Result.success(IncrementalDownloadResult(0, emptyMap(), zipBytes))
                }

                var appliedCount = 0
                val manifest = LinkedHashMap<String, AnnotationStore.SyncedFileEntry>()
                for ((name, fileId) in incrementalEntries) {
                    val sha = downloadFileStream(accessToken, fileId) { input ->
                        onFileStream(name, input)
                    }
                    if (!sha.isNullOrBlank()) {
                        appliedCount++
                        manifest[name] = AnnotationStore.SyncedFileEntry(
                            sha256 = sha,
                            driveFileId = fileId
                        )
                    }
                }

                Result.success(IncrementalDownloadResult(appliedCount, manifest, null))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun mimeTypeForFileName(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".pptx") -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            lower.endsWith(".ppt") -> "application/vnd.ms-powerpoint"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            else -> "application/octet-stream"
        }
    }

    private fun patchFileStream(
        accessToken: String,
        fileId: String,
        source: AnnotationStore.LocalSyncSource,
        mimeType: String
    ): Boolean {
        val size = source.byteSize()
        val url = URL("https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=media")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 120000
            if (size >= 0L) {
                setFixedLengthStreamingMode(size)
            } else {
                setChunkedStreamingMode(64 * 1024)
            }
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", mimeType)
        }
        return try {
            conn.outputStream.use { out ->
                source.openInputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }
            }
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Two-step streaming upload (metadata POST -> media PATCH) that avoids Google Drive's
     * 5 MB multipart limit and streams arbitrary-size PPT/PPTX/PDF files with constant memory.
     */
    private fun createAndUploadFileStream(
        accessToken: String,
        folderId: String,
        fileName: String,
        source: AnnotationStore.LocalSyncSource,
        mimeType: String
    ): String? {
        val safeName = fileName.replace("\\", "").replace("\"", "")
        val metadata = """{"name":"$safeName","parents":["$folderId"],"mimeType":"$mimeType"}"""
        val metaUrl = URL("https://www.googleapis.com/drive/v3/files?fields=id")
        val metaConn = (metaUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        val createdId = try {
            metaConn.outputStream.use { it.write(metadata.toByteArray(Charsets.UTF_8)) }
            if (metaConn.responseCode in 200..299) {
                val resp = metaConn.inputStream.bufferedReader().use { it.readText() }
                json.parseToJsonElement(resp).jsonObject["id"]?.jsonPrimitive?.content
            } else null
        } finally {
            metaConn.disconnect()
        } ?: return null

        val uploaded = patchFileStream(accessToken, createdId, source, mimeType)
        if (!uploaded) {
            deleteDriveFile(accessToken, createdId)
            return null
        }
        return createdId
    }

    private fun <T> downloadFileStream(
        accessToken: String,
        fileId: String,
        consumer: (java.io.InputStream) -> T
    ): T? {
        val url = URL("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 120000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.buffered(64 * 1024).use { consumer(it) }
            } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFileBytes(accessToken: String, fileId: String): ByteArray? {
        val url = URL("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 120000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        return try {
            if (conn.responseCode in 200..299) conn.inputStream.use { it.readBytes() } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun deleteDriveFile(accessToken: String, fileId: String) {
        try {
            val url = URL("https://www.googleapis.com/drive/v3/files/$fileId")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            conn.responseCode
            conn.disconnect()
        } catch (_: Exception) {
        }
    }

    private fun listFilesInFolder(accessToken: String, folderId: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var pageToken: String? = null
        var guard = 0
        while (guard < 20) {
            guard++
            val q = URLEncoder.encode("'$folderId' in parents and trashed=false", "UTF-8")
            val tokenPart = if (pageToken != null) "&pageToken=${URLEncoder.encode(pageToken, "UTF-8")}" else ""
            val url = URL("https://www.googleapis.com/drive/v3/files?q=$q&fields=nextPageToken,files(id,name)&pageSize=200$tokenPart")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            val resp = try {
                if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
            } finally {
                conn.disconnect()
            } ?: break

            val root = try {
                json.parseToJsonElement(resp).jsonObject
            } catch (_: Exception) {
                break
            }
            root["files"]?.jsonArray?.forEach { item ->
                val obj = item.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content
                val name = obj["name"]?.jsonPrimitive?.content
                if (!id.isNullOrBlank() && !name.isNullOrBlank()) {
                    result[name] = id
                }
            }
            pageToken = root["nextPageToken"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            if (pageToken == null) break
        }
        return result
    }

    private fun findFolder(accessToken: String, folderName: String): String? {
        val q = URLEncoder.encode("name='$folderName' and mimeType='application/vnd.google-apps.folder' and trashed=false", "UTF-8")
        val url = URL("https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id)&pageSize=1")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        val resp = try {
            if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            conn.disconnect()
        } ?: return null

        return try {
            json.parseToJsonElement(resp).jsonObject["files"]?.jsonArray
                ?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
        } catch (_: Exception) {
            null
        }
    }

    private fun findOrCreateBackupFolder(accessToken: String): String? {
        findFolder(accessToken, BACKUP_FOLDER_NAME)?.let { return it }

        val url = URL("https://www.googleapis.com/drive/v3/files?fields=id")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        val payload = """{"name":"$BACKUP_FOLDER_NAME","mimeType":"application/vnd.google-apps.folder"}"""
        val resp = try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            conn.disconnect()
        } ?: return null

        return try {
            json.parseToJsonElement(resp).jsonObject["id"]?.jsonPrimitive?.content
        } catch (_: Exception) {
            null
        }
    }

    private fun sha256Hex(source: AnnotationStore.LocalSyncSource): String {
        val md = MessageDigest.getInstance("SHA-256")
        source.openInputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
