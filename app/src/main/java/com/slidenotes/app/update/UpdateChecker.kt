package com.slidenotes.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val latestTag: String,
    val latestVersion: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val downloadUrl: String
)

/**
 * Lightweight GitHub Releases version checker.
 * Checks https://api.github.com/repos/ahmetefekoc/spen-notes/releases/latest
 * asynchronously on startup; fails silently when offline.
 */
object UpdateChecker {

    const val GITHUB_OWNER = "ahmetefekoc"
    const val GITHUB_REPO = "slide-notes"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkLatestRelease(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val url = URL(LATEST_RELEASE_API)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "SlideNotes-Android/$currentVersion")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext null

            val bodyText = conn.inputStream.bufferedReader().use { it.readText() }
            val root = json.parseToJsonElement(bodyText).jsonObject
            val tagName = root["tag_name"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (tagName.isBlank()) return@withContext null

            val remoteVersion = tagName.removePrefix("v").removePrefix("V").trim()
            if (!isNewerVersion(remoteVersion, currentVersion)) return@withContext null

            val releaseTitle = root["name"]?.jsonPrimitive?.content?.trim().takeIf { !it.isNullOrBlank() } ?: tagName
            val releaseNotes = root["body"]?.jsonPrimitive?.content?.trim().orEmpty()
            val htmlUrl = root["html_url"]?.jsonPrimitive?.content?.trim()
                ?: "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

            // Prefer direct .apk asset URL if attached to the GitHub Release
            val apkAssetUrl = root["assets"]?.jsonArray
                ?.mapNotNull { it.jsonObject }
                ?.firstOrNull { asset ->
                    asset["name"]?.jsonPrimitive?.content?.endsWith(".apk", ignoreCase = true) == true
                }
                ?.get("browser_download_url")?.jsonPrimitive?.content?.trim()

            UpdateInfo(
                latestTag = tagName,
                latestVersion = remoteVersion,
                releaseTitle = releaseTitle,
                releaseNotes = releaseNotes,
                downloadUrl = apkAssetUrl ?: htmlUrl
            )
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Semantic version comparator (e.g. "1.2.0" > "1.1.9", "v2.0" > "1.9.5").
     */
    fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = parseVersionParts(remote)
        val cParts = parseVersionParts(current)
        if (rParts.isEmpty() || cParts.isEmpty()) return false
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val cv = cParts.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        return cleaned.split('.').mapNotNull { it.trim().toIntOrNull() }
    }
}
