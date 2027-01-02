package com.example.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import com.example.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Single configurable default GitHub repository (owner/repo) for Mona Releases.
 * Leave empty to configure at runtime in Settings -> About & Updates -> Advanced.
 */
const val APP_VERSION_NAME = "0.9.3"
const val DEFAULT_GITHUB_RELEASES_REPO = "ookutoimasu/mona"

private const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

enum class UpdateDownloadStatus {
    IDLE,
    DOWNLOADING,
    COMPLETED,
    FAILED,
}

data class GitHubReleaseInfo(
    val versionTag: String,
    val releaseName: String,
    val releaseNotes: String,
    val assetName: String,
    val assetSizeBytes: Long,
    val downloadUrl: String,
    val htmlUrl: String,
)

data class AppUpdateUiState(
    val currentVersion: String = APP_VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val isChecking: Boolean = false,
    val availableRelease: GitHubReleaseInfo? = null,
    val isUpToDate: Boolean = false,
    val downloadStatus: UpdateDownloadStatus = UpdateDownloadStatus.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val activeDownloadId: Long = -1L,
    val errorMessage: String? = null,
) {
    val downloadProgressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

/**
 * Zero-permission GitHub Releases update manager.
 *
 * Checks `GET https://api.github.com/repos/<owner>/<repo>/releases/latest` over OkHttp and
 * downloads APK releases via Android's system DownloadManager into Downloads with
 * VISIBILITY_VISIBLE_NOTIFY_COMPLETED (zero REQUEST_INSTALL_PACKAGES permission required).
 */
class AppUpdateManager(
    private val context: Context,
    private val onMessage: (String) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val downloadManager: DownloadManager? =
        runCatching { context.applicationContext.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager }.getOrNull()

    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    private var downloadPollJob: Job? = null

    fun resolveRepo(configuredRepo: String): String =
        configuredRepo.trim().ifBlank { DEFAULT_GITHUB_RELEASES_REPO }.trim('/')

    fun maybeAutoCheck(
        configuredRepo: String,
        autoCheckEnabled: Boolean,
        lastCheckAtMs: Long,
        onTimestampRecorded: (Long) -> Unit,
    ) {
        if (!autoCheckEnabled) return
        val repo = sanitizeRepoSlug(resolveRepo(configuredRepo)) ?: return
        val now = System.currentTimeMillis()
        if (now - lastCheckAtMs < AUTO_CHECK_INTERVAL_MS) return
        scope.launch {
            onTimestampRecorded(now)
            checkForUpdatesInternal(repo, silent = true)
        }
    }

    fun checkForUpdates(
        configuredRepo: String,
        onTimestampRecorded: (Long) -> Unit,
    ) {
        val raw = resolveRepo(configuredRepo)
        val repo = sanitizeRepoSlug(raw)
        if (repo == null) {
            _state.update {
                it.copy(
                    isChecking = false,
                    isUpToDate = false,
                    errorMessage = "Invalid GitHub repository configuration.",
                )
            }
            return
        }
        scope.launch {
            onTimestampRecorded(System.currentTimeMillis())
            checkForUpdatesInternal(repo, silent = false)
        }
    }

    private suspend fun checkForUpdatesInternal(repo: String, silent: Boolean) {
        _state.update { it.copy(isChecking = true, errorMessage = null, isUpToDate = false) }
        val result = fetchLatestRelease(repo)
        result.fold(
            onSuccess = { release ->
                val isNewer = compareSemVer(release.versionTag, APP_VERSION_NAME) > 0
                if (isNewer) {
                    _state.update {
                        it.copy(
                            isChecking = false,
                            availableRelease = release,
                            isUpToDate = false,
                            errorMessage = null,
                        )
                    }
                    if (!silent) {
                        onMessage("Update available: ${release.versionTag}")
                    }
                } else {
                    _state.update {
                        it.copy(
                            isChecking = false,
                            availableRelease = null,
                            isUpToDate = !silent,
                            errorMessage = null,
                        )
                    }
                    if (!silent) {
                        onMessage("You are on the latest version ($APP_VERSION_NAME)")
                    }
                }
            },
            onFailure = { err ->
                val msg = err.message ?: "Could not check GitHub Releases"
                _state.update {
                    it.copy(
                        isChecking = false,
                        errorMessage = if (silent) null else msg,
                    )
                }
                if (!silent) {
                    onMessage(msg)
                }
            },
        )
    }

    private suspend fun fetchLatestRelease(repo: String): Result<GitHubReleaseInfo> = withContext(Dispatchers.IO) {
        val apiResult = runCatching { fetchLatestReleaseFromApi(repo) }
        if (apiResult.isSuccess) return@withContext apiResult

        val apiErr = apiResult.exceptionOrNull()
        // If the repo explicitly has no published releases (404), don't mask it
        if (apiErr is NoReleasesFoundException) {
            return@withContext Result.failure(apiErr)
        }

        // Transparently fall back to github.com web redirect + expanded_assets (immune to 60 req/h API limit / 403 / 429)
        val webResult = runCatching { fetchLatestReleaseViaWebFallback(repo) }
        if (webResult.isSuccess) {
            webResult
        } else {
            apiResult
        }
    }

    private class NoReleasesFoundException(message: String) : IllegalStateException(message)

    private fun fetchLatestReleaseFromApi(repo: String): GitHubReleaseInfo {
        val url = "https://api.github.com/repos/$repo/releases/latest"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Mona/$APP_VERSION_NAME")
            .build()

        okHttp.newCall(req).execute().use { resp ->
            if (resp.code == 404) {
                throw NoReleasesFoundException("No published releases found for $repo")
            }
            if (!resp.isSuccessful) {
                error("GitHub API error (${resp.code})")
            }
            val rawBody = resp.body?.string().orEmpty()
            val json = JSONObject(rawBody)
            val tagName = json.optString("tag_name").trim()
            if (tagName.isBlank()) error("Release tag missing")

            val releaseName = json.optString("name").trim().ifBlank { tagName }
            val releaseNotes = json.optString("body").trim()
            val htmlUrl = json.optString("html_url").trim()
                .takeIf { isAllowedGitHubUrl(it) }
                ?: "https://github.com/$repo/releases/tag/$tagName"

            val assets = json.optJSONArray("assets")
            var apkAsset: JSONObject? = null
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val item = assets.optJSONObject(i) ?: continue
                    val name = item.optString("name").trim()
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkAsset = item
                        break
                    }
                }
            }
            if (apkAsset == null) {
                error("Release $tagName does not contain an APK asset")
            }

            val downloadUrl = apkAsset.optString("browser_download_url").trim()
            if (!isAllowedGitHubUrl(downloadUrl)) {
                error("Blocked untrusted release download URL")
            }

            return GitHubReleaseInfo(
                versionTag = tagName,
                releaseName = releaseName,
                releaseNotes = releaseNotes,
                assetName = apkAsset.optString("name").trim().ifBlank { "Mona-$tagName.apk" },
                assetSizeBytes = apkAsset.optLong("size", 0L).coerceAtLeast(0L),
                downloadUrl = downloadUrl,
                htmlUrl = htmlUrl,
            )
        }
    }

    private fun fetchLatestReleaseViaWebFallback(repo: String): GitHubReleaseInfo {
        val latestUrl = "https://github.com/$repo/releases/latest"
        val latestReq = Request.Builder()
            .url(latestUrl)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", "Mona/$APP_VERSION_NAME")
            .build()

        val tagName = okHttp.newCall(latestReq).execute().use { resp ->
            if (resp.code == 404) {
                throw NoReleasesFoundException("No published releases found for $repo")
            }
            if (!resp.isSuccessful && resp.code !in 300..399) {
                error("GitHub Releases error (${resp.code})")
            }
            val locationOrFinal = resp.header("Location")?.takeIf { it.isNotBlank() }
                ?: resp.request.url.toString()
            extractTagFromReleaseUrl(locationOrFinal)
                ?: error("Could not resolve latest release tag")
        }

        val expandedUrl = "https://github.com/$repo/releases/expanded_assets/$tagName"
        val assetsReq = Request.Builder()
            .url(expandedUrl)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", "Mona/$APP_VERSION_NAME")
            .build()

        val extractedApkUrl = runCatching {
            okHttp.newCall(assetsReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val html = resp.body?.string().orEmpty()
                extractApkDownloadUrlFromHtml(repo, html)
            }
        }.getOrNull()

        val fallbackUrl = "https://github.com/$repo/releases/download/$tagName/Mona-$tagName.apk"
        val downloadUrl = extractedApkUrl?.takeIf { isAllowedGitHubUrl(it) } ?: fallbackUrl
        if (!isAllowedGitHubUrl(downloadUrl)) {
            error("Blocked untrusted release download URL")
        }

        val assetName = downloadUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Mona-$tagName.apk" }
        val htmlUrl = "https://github.com/$repo/releases/tag/$tagName"

        return GitHubReleaseInfo(
            versionTag = tagName,
            releaseName = tagName,
            releaseNotes = "",
            assetName = assetName,
            assetSizeBytes = 0L,
            downloadUrl = downloadUrl,
            htmlUrl = htmlUrl,
        )
    }

    fun startApkDownload(release: GitHubReleaseInfo) {
        if (!isAllowedGitHubUrl(release.downloadUrl)) {
            _state.update { it.copy(errorMessage = "Invalid GitHub release download URL") }
            return
        }
        val dm = downloadManager
        if (dm == null) {
            openExternalUrl(release.htmlUrl)
            return
        }

        cancelDownload()

        val safeFileName = sanitizeApkFileName(release.assetName, release.versionTag)
        val request = DownloadManager.Request(Uri.parse(release.downloadUrl)).apply {
            setTitle("Mona ${release.versionTag}")
            setDescription("Downloading update APK")
            setMimeType("application/vnd.android.package-archive")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeFileName)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
        }

        val downloadId = runCatching { dm.enqueue(request) }.getOrElse { err ->
            _state.update {
                it.copy(
                    downloadStatus = UpdateDownloadStatus.FAILED,
                    errorMessage = err.message ?: "Could not start download",
                )
            }
            return
        }

        _state.update {
            it.copy(
                downloadStatus = UpdateDownloadStatus.DOWNLOADING,
                activeDownloadId = downloadId,
                downloadedBytes = 0L,
                totalBytes = release.assetSizeBytes,
                errorMessage = null,
            )
        }
        onMessage("Downloading Mona ${release.versionTag} to Downloads…")
        startPollingDownload(dm, downloadId, release.assetSizeBytes)
    }

    fun cancelDownload() {
        downloadPollJob?.cancel()
        downloadPollJob = null
        val id = _state.value.activeDownloadId
        if (id >= 0L) {
            runCatching { downloadManager?.remove(id) }
        }
        _state.update {
            it.copy(
                downloadStatus = UpdateDownloadStatus.IDLE,
                activeDownloadId = -1L,
                downloadedBytes = 0L,
                totalBytes = 0L,
            )
        }
    }

    fun openDownloadsFolder() {
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            onMessage("Open your Downloads app to install the downloaded APK")
        }
    }

    fun openReleasesPage(configuredRepo: String) {
        val releaseUrl = _state.value.availableRelease?.htmlUrl
        val target = when {
            !releaseUrl.isNullOrBlank() && isAllowedGitHubUrl(releaseUrl) -> releaseUrl
            else -> {
                val repo = sanitizeRepoSlug(resolveRepo(configuredRepo))
                    ?: sanitizeRepoSlug(DEFAULT_GITHUB_RELEASES_REPO)
                if (repo != null) "https://github.com/$repo/releases" else null
            }
        }
        if (target == null) {
            onMessage("Releases page unavailable")
            return
        }
        openExternalUrl(target)
    }

    private fun openExternalUrl(url: String) {
        if (!isAllowedGitHubUrl(url)) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            onMessage("Could not open browser for Releases")
        }
    }

    private fun startPollingDownload(
        dm: DownloadManager,
        downloadId: Long,
        fallbackTotalBytes: Long,
    ) {
        downloadPollJob?.cancel()
        downloadPollJob = scope.launch {
            val query = DownloadManager.Query().setFilterById(downloadId)
            while (isActive) {
                val snapshot = withContext(Dispatchers.IO) {
                    runCatching {
                        dm.query(query)?.use { cursor ->
                            if (!cursor.moveToFirst()) return@use null
                            val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                            val dlCol = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                            val totCol = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                            val status = if (statusCol >= 0) cursor.getInt(statusCol) else DownloadManager.STATUS_PENDING
                            val dl = if (dlCol >= 0) cursor.getLong(dlCol).coerceAtLeast(0L) else 0L
                            val tot = if (totCol >= 0) cursor.getLong(totCol).coerceAtLeast(0L) else 0L
                            Triple(status, dl, tot)
                        }
                    }.getOrNull()
                }

                if (snapshot == null) {
                    _state.update {
                        it.copy(
                            downloadStatus = UpdateDownloadStatus.IDLE,
                            activeDownloadId = -1L,
                        )
                    }
                    break
                }

                val (status, dlBytes, rawTotal) = snapshot
                val total = if (rawTotal > 0L) rawTotal else fallbackTotalBytes
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        _state.update {
                            it.copy(
                                downloadStatus = UpdateDownloadStatus.COMPLETED,
                                downloadedBytes = total.coerceAtLeast(dlBytes),
                                totalBytes = total.coerceAtLeast(dlBytes),
                            )
                        }
                        onMessage("Update downloaded. Tap the notification or Open Downloads to install.")
                        break
                    }
                    DownloadManager.STATUS_FAILED -> {
                        _state.update {
                            it.copy(
                                downloadStatus = UpdateDownloadStatus.FAILED,
                                activeDownloadId = -1L,
                                errorMessage = "Download failed. Try again or use Open Releases.",
                            )
                        }
                        break
                    }
                    else -> {
                        _state.update {
                            it.copy(
                                downloadStatus = UpdateDownloadStatus.DOWNLOADING,
                                downloadedBytes = dlBytes,
                                totalBytes = total,
                            )
                        }
                    }
                }
                delay(400L)
            }
        }
    }

    fun release() {
        downloadPollJob?.cancel()
        downloadPollJob = null
        scope.cancel()
    }

    companion object {
        private val REPO_SLUG_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

        fun sanitizeRepoSlug(raw: String): String? {
            val cleaned = raw.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removePrefix("github.com/")
                .trim('/')
            return cleaned.takeIf { REPO_SLUG_REGEX.matches(it) }
        }

        fun isAllowedGitHubUrl(raw: String): Boolean {
            val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase(Locale.US) ?: return false
            return host == "github.com" ||
                host == "api.github.com" ||
                host.endsWith(".githubusercontent.com")
        }

        fun sanitizeApkFileName(rawName: String, tag: String): String {
            val clean = rawName.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
            val base = if (clean.isBlank()) "Mona_${tag.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk" else clean
            return if (base.endsWith(".apk", ignoreCase = true)) base else "$base.apk"
        }

        /**
         * Extracts the release tag name from a GitHub redirect URL such as
         * `https://github.com/ookutoimasu/mona/releases/tag/v0.9.3`.
         */
        fun extractTagFromReleaseUrl(url: String): String? {
            val trimmed = url.trim()
            val marker = "/releases/tag/"
            val idx = trimmed.indexOf(marker, ignoreCase = true)
            if (idx < 0) return null
            val rawTag = trimmed.substring(idx + marker.length)
                .substringBefore('?')
                .substringBefore('#')
                .substringBefore('/')
                .trim()
            return rawTag.takeIf { it.isNotBlank() && !it.equals("latest", ignoreCase = true) }
        }

        /**
         * Extracts the first `.apk` download link from GitHub's `expanded_assets` HTML fragment.
         */
        fun extractApkDownloadUrlFromHtml(repo: String, html: String): String? {
            if (html.isBlank()) return null
            val escapedRepo = Regex.escape(repo.trim('/'))
            val hrefRegex = Regex(
                """href=["']((?:https://github\.com)?/$escapedRepo/releases/download/[^"']+\.apk)["']""",
                RegexOption.IGNORE_CASE,
            )
            val match = hrefRegex.find(html)?.groupValues?.getOrNull(1)?.trim() ?: return null
            val fullUrl = if (match.startsWith("https://", ignoreCase = true)) {
                match
            } else {
                "https://github.com$match"
            }
            return fullUrl.takeIf { isAllowedGitHubUrl(it) }
        }

        /**
         * Compares two semantic version strings (e.g. "v1.2.0" vs "1.0.0").
         * Returns > 0 if [remote] is strictly newer than [local].
         */
        fun compareSemVer(remote: String, local: String): Int {
            val rParts = parseSemVer(remote)
            val lParts = parseSemVer(local)
            val maxLen = maxOf(rParts.size, lParts.size)
            for (i in 0 until maxLen) {
                val rv = rParts.getOrElse(i) { 0 }
                val lv = lParts.getOrElse(i) { 0 }
                if (rv != lv) return rv.compareTo(lv)
            }
            return 0
        }

        private fun parseSemVer(version: String): List<Int> {
            val core = version.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore('-')
                .substringBefore('+')
            return core.split('.').map { part ->
                part.filter(Char::isDigit).toIntOrNull() ?: 0
            }
        }
    }
}
