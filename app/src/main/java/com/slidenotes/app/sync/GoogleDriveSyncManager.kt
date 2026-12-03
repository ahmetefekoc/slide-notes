package com.slidenotes.app.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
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
import kotlin.coroutines.resume

sealed class DriveAuthOutcome {
    data class Authorized(val accessToken: String) : DriveAuthOutcome()
    data class NeedsConsent(val pendingIntent: PendingIntent) : DriveAuthOutcome()
    data class Error(val message: String) : DriveAuthOutcome()
}

/**
 * Direct Google Drive REST API v3 sync manager using Play Services Identity AuthorizationClient.
 * Stores a single clean backup archive (`slidenotes_sync_backup.zip`) inside a `SlideNotes Backup`
 * folder in the user's Google Drive using the privacy-friendly `drive.file` scope.
 */
object GoogleDriveSyncManager {

    private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val BACKUP_FOLDER_NAME = "SlideNotes Backup"
    private const val BACKUP_FILE_NAME = "slidenotes_sync_backup.zip"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Requests a Google Drive OAuth access token via Google Play Services AuthorizationClient.
     * - If already granted, returns [DriveAuthOutcome.Authorized] silently.
     * - If first time, returns [DriveAuthOutcome.NeedsConsent] with a [PendingIntent] to launch.
     */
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
     * Uploads (or updates) `slidenotes_sync_backup.zip` inside `SlideNotes Backup` on Google Drive.
     */
    suspend fun uploadBackup(accessToken: String, zipBytes: ByteArray): Result<String> = withContext(Dispatchers.IO) {
        try {
            val folderId = findOrCreateBackupFolder(accessToken)
                ?: return@withContext Result.failure(IllegalStateException("Drive klasörü oluşturulamadı."))

            val existingFileId = findFileInFolder(accessToken, folderId, BACKUP_FILE_NAME)
            if (existingFileId != null) {
                // Update existing backup file content in place
                val url = URL("https://www.googleapis.com/upload/drive/v3/files/$existingFileId?uploadType=media")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("Authorization", "Bearer $accessToken")
                    setRequestProperty("Content-Type", "application/zip")
                }
                conn.outputStream.use { it.write(zipBytes) }
                val code = conn.responseCode
                conn.disconnect()
                if (code in 200..299) {
                    Result.success("Google Drive yedeği güncellendi (${zipBytes.size / 1024} KB).")
                } else {
                    Result.failure(IllegalStateException("Drive güncelleme hatası (HTTP $code)."))
                }
            } else {
                // Create new backup file via multipart upload
                val boundary = "slidenotes_boundary_${System.currentTimeMillis()}"
                val metadata = """{"name":"$BACKUP_FILE_NAME","parents":["$folderId"]}"""
                val body = ByteArrayOutputStream().apply {
                    write("--$boundary\r\n".toByteArray())
                    write("Content-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray())
                    write(metadata.toByteArray(Charsets.UTF_8))
                    write("\r\n--$boundary\r\n".toByteArray())
                    write("Content-Type: application/zip\r\n\r\n".toByteArray())
                    write(zipBytes)
                    write("\r\n--$boundary--\r\n".toByteArray())
                }.toByteArray()

                val url = URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("Authorization", "Bearer $accessToken")
                    setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
                }
                conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                conn.disconnect()
                if (code in 200..299) {
                    Result.success("Google Drive'a yedeklendi (${zipBytes.size / 1024} KB).")
                } else {
                    Result.failure(IllegalStateException("Drive yükleme hatası (HTTP $code)."))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Downloads `slidenotes_sync_backup.zip` from Google Drive if present.
     */
    suspend fun downloadBackup(accessToken: String): Result<ByteArray?> = withContext(Dispatchers.IO) {
        try {
            val folderId = findFolder(accessToken, BACKUP_FOLDER_NAME)
                ?: return@withContext Result.success(null)
            val fileId = findFileInFolder(accessToken, folderId, BACKUP_FILE_NAME)
                ?: return@withContext Result.success(null)

            val url = URL("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                Result.success(bytes)
            } else {
                conn.disconnect()
                Result.failure(IllegalStateException("Drive indirme hatası (HTTP $code)."))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun findFolder(accessToken: String, folderName: String): String? {
        val q = "name='$folderName' and mimeType='application/vnd.google-apps.folder' and trashed=false"
        return queryFirstFileId(accessToken, q)
    }

    private fun findOrCreateBackupFolder(accessToken: String): String? {
        findFolder(accessToken, BACKUP_FOLDER_NAME)?.let { return it }

        val url = URL("https://www.googleapis.com/drive/v3/files")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        val payload = """{"name":"$BACKUP_FOLDER_NAME","mimeType":"application/vnd.google-apps.folder"}"""
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val resp = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
        conn.disconnect()
        if (resp == null) return null
        return try {
            json.parseToJsonElement(resp).jsonObject["id"]?.jsonPrimitive?.content
        } catch (_: Exception) {
            null
        }
    }

    private fun findFileInFolder(accessToken: String, folderId: String, fileName: String): String? {
        val q = "name='$fileName' and '$folderId' in parents and trashed=false"
        return queryFirstFileId(accessToken, q)
    }

    private fun queryFirstFileId(accessToken: String, query: String): String? {
        val encodedQ = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://www.googleapis.com/drive/v3/files?q=$encodedQ&fields=files(id,name)&pageSize=1")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        val code = conn.responseCode
        val resp = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
        conn.disconnect()
        if (resp == null) return null
        return try {
            val files = json.parseToJsonElement(resp).jsonObject["files"]?.jsonArray
            files?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
        } catch (_: Exception) {
            null
        }
    }
}
