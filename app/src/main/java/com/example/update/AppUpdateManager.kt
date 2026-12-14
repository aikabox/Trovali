package com.example.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class RemoteAppRelease(
    val tagName: String,
    val releaseName: String,
    val versionCode: Int,
    val versionName: String,
    val apkFileName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String,
    val publishedAtIso: String,
    val htmlUrl: String
)

data class LatestApkShareInfo(
    val apkDownloadUrl: String,
    val apkFileName: String,
    val versionName: String,
    val versionCode: Int?,
    val tagName: String
)

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data object Checking : AppUpdateState()
    data class UpToDate(
        val checkedAtMillis: Long,
        val latestVersionName: String,
        val latestVersionCode: Int
    ) : AppUpdateState()

    data class UpdateAvailable(val release: RemoteAppRelease) : AppUpdateState()
    data class Downloading(
        val release: RemoteAppRelease,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState()

    data class Verifying(val release: RemoteAppRelease) : AppUpdateState()
    data class ReadyToInstall(
        val release: RemoteAppRelease,
        val apkFilePath: String,
        val verifiedSha256: String
    ) : AppUpdateState()

    data class Error(
        val message: String,
        val release: RemoteAppRelease? = null
    ) : AppUpdateState()
}

object AppUpdateManager {

    private const val UPDATES_DIR_NAME = "updates"
    private const val UPDATE_APK_FILE_NAME = "trovali-update.apk"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun resolveEffectiveRepo(customUpdateRepo: String): String {
        val candidate = customUpdateRepo.trim().ifBlank { BuildConfig.DEFAULT_UPDATE_REPO.trim() }
        return normalizeGitHubRepoSlug(candidate).orEmpty()
    }

    suspend fun checkLatestRelease(repoInput: String): Result<RemoteAppRelease> = withContext(Dispatchers.IO) {
        runCatching {
            val slug = normalizeGitHubRepoSlug(repoInput)
                ?: throw IllegalArgumentException(
                    "Repository GitHub non valida. Usa il formato 'utente/Trovali'."
                )
            val url = "https://api.github.com/repos/$slug/releases/latest"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Trovali-Android/${BuildConfig.VERSION_NAME}")
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                when (response.code) {
                    in 200..299 -> parseGitHubReleaseJson(bodyStr).getOrThrow()
                    404 -> throw IllegalStateException(
                        "Nessuna Release trovata in '$slug'. Verifica che la repository sia pubblica e contenga almeno una Release."
                    )
                    403, 429 -> throw IllegalStateException(
                        "Limite richieste API GitHub raggiunto temporaneamente. Riprova tra qualche minuto."
                    )
                    else -> throw IllegalStateException(
                        "Errore GitHub API (HTTP ${response.code})."
                    )
                }
            }
        }
    }

    suspend fun fetchLatestApkShareInfo(repoInput: String): Result<LatestApkShareInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val slug = normalizeGitHubRepoSlug(repoInput)
                ?: throw IllegalArgumentException(
                    "Repository GitHub non valida. Usa il formato 'utente/Trovali'."
                )
            val url = "https://api.github.com/repos/$slug/releases/latest"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Trovali-Android/${BuildConfig.VERSION_NAME}")
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                when (response.code) {
                    in 200..299 -> parseLatestApkShareJson(bodyStr).getOrThrow()
                    404 -> throw IllegalStateException(
                        "Nessuna Release trovata in '$slug'. Verifica che la repository sia pubblica e contenga almeno una Release."
                    )
                    403, 429 -> throw IllegalStateException(
                        "Limite richieste API GitHub raggiunto temporaneamente. Riprova tra qualche minuto."
                    )
                    else -> throw IllegalStateException(
                        "Errore GitHub API (HTTP ${response.code})."
                    )
                }
            }
        }
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        release: RemoteAppRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onVerifying: () -> Unit
    ): Result<Pair<File, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply {
                if (exists()) {
                    listFiles()?.forEach { runCatching { it.delete() } }
                } else {
                    mkdirs()
                }
            }
            val targetApk = File(updatesDir, UPDATE_APK_FILE_NAME)
            val tempApk = File(updatesDir, "$UPDATE_APK_FILE_NAME.part")

            val request = Request.Builder()
                .url(release.apkDownloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "Trovali-Android/${BuildConfig.VERSION_NAME}")
                .build()

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download APK fallito (HTTP ${response.code}).")
                }
                val body = response.body ?: throw IllegalStateException("Risposta download vuota.")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes

                body.byteStream().use { input ->
                    FileOutputStream(tempApk).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var lastEmit = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                lastEmit = now
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (targetApk.exists()) targetApk.delete()
            if (!tempApk.renameTo(targetApk)) {
                tempApk.delete()
                throw IllegalStateException("Impossibile finalizzare il file APK scaricato.")
            }

            onVerifying()

            // 1. Verifica SHA-256
            val computedSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            if (!computedSha256.equals(release.expectedSha256, ignoreCase = true)) {
                targetApk.delete()
                throw IllegalStateException(
                    "Verifica SHA-256 fallita: il file scaricato non corrisponde alla Release."
                )
            }

            // 2. Verifica pacchetto, versionCode e firma APK rispetto all'app installata
            verifyArchiveCompatibility(context, targetApk, release)

            targetApk to computedSha256
        }.onFailure {
            runCatching {
                File(File(context.cacheDir, UPDATES_DIR_NAME), UPDATE_APK_FILE_NAME).delete()
                File(File(context.cacheDir, UPDATES_DIR_NAME), "$UPDATE_APK_FILE_NAME.part").delete()
            }
        }
    }

    private fun verifyArchiveCompatibility(
        context: Context,
        apkFile: File,
        release: RemoteAppRelease
    ) {
        val pm = context.packageManager
        val archiveInfo = getArchivePackageInfo(pm, apkFile.absolutePath)
            ?: throw IllegalStateException("Il file scaricato non è un pacchetto APK valido.")

        if (archiveInfo.packageName != context.packageName) {
            throw IllegalStateException(
                "Pacchetto APK non corrispondente (${archiveInfo.packageName})."
            )
        }

        val archiveVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        if (archiveVersionCode <= BuildConfig.VERSION_CODE.toLong()) {
            throw IllegalStateException(
                "L'APK scaricato (build $archiveVersionCode) non è più recente della versione installata (build ${BuildConfig.VERSION_CODE})."
            )
        }
        if (archiveVersionCode.toInt() != release.versionCode) {
            throw IllegalStateException(
                "Incongruenza versione nell'APK (build $archiveVersionCode invece di ${release.versionCode})."
            )
        }

        val installedInfo = getInstalledPackageInfo(pm, context.packageName)
        val installedSigners = extractSigningCertSha256Digests(installedInfo)
        val archiveSigners = extractSigningCertSha256Digests(archiveInfo)

        if (archiveSigners.isEmpty()) {
            throw IllegalStateException("Impossibile leggere il certificato di firma dell'APK scaricato.")
        }
        if (installedSigners.isNotEmpty() && installedSigners.none { it in archiveSigners }) {
            throw IllegalStateException(
                "Firma dell'APK diversa dall'app installata: disinstalla questa versione prima di installare la Release GitHub."
            )
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
    }

    fun openUnknownAppSourcesSettings(context: Context): Result<Unit> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
        require(apkFile.exists()) { "File APK non trovato; ripeti il download." }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun cleanupStaleCachedApks(context: Context, currentVersionCode: Int) {
        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME)
        if (!updatesDir.exists()) return
        val apk = File(updatesDir, UPDATE_APK_FILE_NAME)
        if (apk.exists()) {
            val archiveInfo = runCatching {
                getArchivePackageInfo(context.packageManager, apk.absolutePath)
            }.getOrNull()
            val archiveCode = archiveInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
            if (archiveCode <= currentVersionCode.toLong()) {
                runCatching { apk.delete() }
            }
        }
        File(updatesDir, "$UPDATE_APK_FILE_NAME.part").takeIf { it.exists() }?.let {
            runCatching { it.delete() }
        }
    }

    private fun getArchivePackageInfo(pm: PackageManager, apkPath: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkPath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
        }
    }

    private fun getInstalledPackageInfo(pm: PackageManager, packageName: String): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    private fun extractSigningCertSha256Digests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val certBytesList: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            val signers = if (signingInfo?.hasMultipleSigners() == true) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo?.signingCertificateHistory ?: signingInfo?.apkContentsSigners
            }
            signers?.map { it.toByteArray() }.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        if (certBytesList.isEmpty()) return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return certBytesList.map { bytes ->
            md.digest(bytes).joinToString("") { "%02x".format(it) }
        }.toSet()
    }
}

private val GITHUB_SEGMENT_REGEX = Regex("^[A-Za-z0-9_.-]+$")
private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
private val BODY_VERSION_CODE_REGEX = Regex("""(?i)versionCode[^0-9]{1,16}(\d+)""")
private val TAG_VERSION_CODE_REGEX = Regex("""-b(\d+)$""")
private val BODY_VERSION_NAME_REGEX = Regex("""(?i)Versione[^0-9A-Za-z.+-]{1,16}v?([0-9]+\.[0-9]+[^\s`*]*)""")
private val BODY_SHA256_REGEX = Regex("""(?im)SHA-?256[^\r\n]{0,40}?\b([0-9a-fA-F]{64})\b""")

internal fun normalizeGitHubRepoSlug(raw: String): String? {
    var cleaned = raw.trim()
    if (cleaned.isEmpty()) return null
    cleaned = cleaned
        .removePrefix("https://")
        .removePrefix("http://")
    val hasGitHubPrefix = cleaned.startsWith("github.com/", ignoreCase = true)
    if (hasGitHubPrefix) {
        cleaned = cleaned.substring("github.com/".length)
    }
    cleaned = cleaned.trim('/')
    if (cleaned.endsWith(".git", ignoreCase = true)) {
        cleaned = cleaned.dropLast(4)
    }
    val parts = cleaned.split('/').filter { it.isNotBlank() }
    val slugParts = if (hasGitHubPrefix && parts.size >= 2) {
        parts.take(2)
    } else if (parts.size == 2) {
        parts
    } else {
        return null
    }
    val (owner, repo) = slugParts
    if (!GITHUB_SEGMENT_REGEX.matches(owner) || !GITHUB_SEGMENT_REGEX.matches(repo)) {
        return null
    }
    return "$owner/$repo"
}

internal fun parseGitHubReleaseJson(jsonBody: String): Result<RemoteAppRelease> = runCatching {
    val obj = JSONObject(jsonBody)
    val tagName = obj.optString("tag_name", "").trim()
    val releaseName = obj.optString("name", "").trim().ifBlank { tagName }
    val body = obj.optString("body", "")
    val publishedAt = obj.optString("published_at", "").trim()
    val htmlUrl = obj.optString("html_url", "").trim()

    val assets = obj.optJSONArray("assets")
        ?: throw IllegalStateException("La Release non contiene alcun file allegato.")

    var apkAssetName = ""
    var apkDownloadUrl = ""
    var apkSize = 0L
    var assetDigestSha256 = ""

    for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val name = asset.optString("name", "").trim()
        val downloadUrl = asset.optString("browser_download_url", "").trim()
        if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
            apkAssetName = name
            apkDownloadUrl = downloadUrl
            apkSize = asset.optLong("size", 0L)
            val digestField = asset.optString("digest", "").trim()
            if (digestField.startsWith("sha256:", ignoreCase = true)) {
                val candidate = digestField.substringAfter(':').trim()
                if (SHA256_HEX_REGEX.matches(candidate)) {
                    assetDigestSha256 = candidate.lowercase()
                }
            }
            break
        }
    }

    require(apkDownloadUrl.isNotBlank()) {
        "La Release '$tagName' non contiene alcun file .apk scaricabile."
    }

    val versionCode = BODY_VERSION_CODE_REGEX.find(body)?.groupValues?.get(1)?.toIntOrNull()
        ?: TAG_VERSION_CODE_REGEX.find(tagName)?.groupValues?.get(1)?.toIntOrNull()
        ?: throw IllegalStateException("versionCode non trovato nei metadati della Release '$tagName'.")
    require(versionCode > 0) { "versionCode non valido nella Release '$tagName'." }

    val versionNameFromTag = tagName
        .removePrefix("v")
        .removePrefix("V")
        .replace(TAG_VERSION_CODE_REGEX, "")
        .trim()
        .takeIf { it.isNotBlank() }

    val versionName = versionNameFromTag
        ?: BODY_VERSION_NAME_REGEX.find(body)?.groupValues?.get(1)?.trim()
        ?: "build $versionCode"

    val sha256FromBody = BODY_SHA256_REGEX.find(body)?.groupValues?.get(1)?.lowercase().orEmpty()
    val expectedSha256 = assetDigestSha256.ifBlank { sha256FromBody }
    require(SHA256_HEX_REGEX.matches(expectedSha256)) {
        "Checksum SHA-256 mancante o non valido nella Release '$tagName'."
    }

    RemoteAppRelease(
        tagName = tagName,
        releaseName = releaseName,
        versionCode = versionCode,
        versionName = versionName,
        apkFileName = apkAssetName,
        apkDownloadUrl = apkDownloadUrl,
        apkSizeBytes = apkSize,
        expectedSha256 = expectedSha256,
        publishedAtIso = publishedAt,
        htmlUrl = htmlUrl
    )
}

internal fun parseLatestApkShareJson(jsonBody: String): Result<LatestApkShareInfo> = runCatching {
    val strict = parseGitHubReleaseJson(jsonBody).getOrNull()
    if (strict != null) {
        return@runCatching LatestApkShareInfo(
            apkDownloadUrl = strict.apkDownloadUrl,
            apkFileName = strict.apkFileName,
            versionName = strict.versionName,
            versionCode = strict.versionCode,
            tagName = strict.tagName
        )
    }

    val obj = JSONObject(jsonBody)
    val tagName = obj.optString("tag_name", "").trim()
    val body = obj.optString("body", "")
    val assets = obj.optJSONArray("assets")
        ?: throw IllegalStateException("La Release non contiene alcun file allegato.")

    var apkAssetName = ""
    var apkDownloadUrl = ""
    for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val name = asset.optString("name", "").trim()
        val downloadUrl = asset.optString("browser_download_url", "").trim()
        if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
            apkAssetName = name
            apkDownloadUrl = downloadUrl
            break
        }
    }

    require(apkDownloadUrl.isNotBlank()) {
        "La Release '$tagName' non contiene alcun file .apk scaricabile."
    }

    val versionCode = BODY_VERSION_CODE_REGEX.find(body)?.groupValues?.get(1)?.toIntOrNull()
        ?: TAG_VERSION_CODE_REGEX.find(tagName)?.groupValues?.get(1)?.toIntOrNull()

    val versionName = tagName
        .removePrefix("v")
        .removePrefix("V")
        .replace(TAG_VERSION_CODE_REGEX, "")
        .trim()
        .takeIf { it.isNotBlank() }
        ?: BODY_VERSION_NAME_REGEX.find(body)?.groupValues?.get(1)?.trim()
        ?: versionCode?.let { "build $it" }
        ?: tagName

    LatestApkShareInfo(
        apkDownloadUrl = apkDownloadUrl,
        apkFileName = apkAssetName,
        versionName = versionName,
        versionCode = versionCode,
        tagName = tagName
    )
}
