package com.mrx.music.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.mrx.music.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * MRX Music ships as a sideloaded APK off GitHub Releases rather than through
 * a store, so there's nothing to push an update notice on its own — this
 * polls the repo's "latest release" once per launch and compares its tag
 * against the running build.
 *
 * The update itself is also handled here: the release's `.apk` asset is
 * downloaded into the app's cache and handed to the system package installer,
 * so the whole round trip stays inside the app instead of bouncing out to a
 * browser.
 */
object AppUpdateChecker {

    data class UpdateInfo(
        val version: String,
        val releaseUrl: String,
        val apkUrl: String?,
        /** SHA-256 GitHub published for the asset, without the `sha256:` prefix. */
        val apkSha256: String? = null,
        val apkSize: Long? = null,
        /** The release's own Markdown body, shown as this update's "what's new". */
        val notes: String?,
        val versionCode: Int? = null,
        val isRequired: Boolean = false,
    )

    internal data class UpdateAsset(
        val name: String,
        val url: String,
        val sha256: String?,
        val size: Long?,
    )

    private const val CACHE_SUBDIR = "updates"

    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/idzamshah79-gif/mrx/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    val available = _available.asStateFlow()

    /** Where this update's APK download currently stands, for the dialog's progress row. */
    sealed interface DownloadState {
        data object Idle : DownloadState
        data class Downloading(val fraction: Float) : DownloadState
        data class Ready(val file: File) : DownloadState
        data class Failed(val message: String) : DownloadState
    }

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download = _download.asStateFlow()

    /** Set from the UI thread when the user cancels; polled between network reads. */
    @Volatile
    private var downloadCancelled = false

    suspend fun checkNow(@Suppress("UNUSED_PARAMETER") context: Context): Boolean {
        check()
        return _available.value != null
    }

    suspend fun check() = withContext(Dispatchers.IO) {
        if (checkFromBackend()) return@withContext
        runCatching {
            val request = Request.Builder().url(LATEST_RELEASE_URL).build()
            val body = Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            } ?: return@runCatching
            val release = json.parseToJsonElement(body) as? JsonObject ?: return@runCatching
            val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@runCatching
            val url = release["html_url"]?.jsonPrimitive?.contentOrNull ?: return@runCatching
            val asset = selectUpdateApk(release, Build.SUPPORTED_ABIS.toList(), BuildConfig.UPDATE_APK_PREFIX)
            val notes = release["body"]?.jsonPrimitive?.contentOrNull
            val latest = tag.removePrefix("v")
            if (isNewer(latest, BuildConfig.VERSION_NAME)) {
                _available.value = UpdateInfo(
                    version = latest,
                    releaseUrl = url,
                    apkUrl = asset?.url,
                    apkSha256 = asset?.sha256,
                    apkSize = asset?.size,
                    notes = notes,
                )
            }
        }
    }

    private fun checkFromBackend(): Boolean {
        val baseUrl = BackendManager.sanitizeEndpointUrl(
            BackendManager.currentBaseUrl().ifBlank { BuildConfig.LISTEN_TOGETHER_SERVER },
            allowLocalhostHttp = true,
        ) ?: return false
        return runCatching {
            val body = kotlinx.coroutines.runBlocking {
                if (BackendManager.currentBaseUrl() != baseUrl) {
                    BackendManager.configure(primaryUrl = baseUrl, failoverEnabled = false, allowLocalhostHttp = true)
                }
                BackendManager.get(
                    path = "/api/v1/app/version",
                    maxAttempts = 2,
                    initialBackoffMs = 300L,
                    timeoutMs = 8_000L,
                ).body
            }
            val parsed = parseBackendUpdatePayload(
                rawJson = body,
                currentVersionName = BuildConfig.VERSION_NAME,
                currentVersionCode = BuildConfig.VERSION_CODE,
                expectedPackageId = BuildConfig.APPLICATION_ID,
            ) ?: return false
            _available.value = parsed
            true
        }.getOrDefault(false)
    }

    /**
     * Parses `/api/v1/app/version` responses using MRX Backend v1's canonical
     * schema (`latestVersionName`, `latestVersionCode`, `apkDownloadUrl`, ...)
     * while remaining compatible with flat legacy keys (`version`, `apkUrl`).
     */
    internal fun parseBackendUpdatePayload(
        rawJson: String,
        currentVersionName: String,
        currentVersionCode: Int,
        expectedPackageId: String = "com.mrx.music",
    ): UpdateInfo? {
        val obj = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val packageId = obj["packageId"]?.jsonPrimitive?.contentOrNull?.trim()
        if (!packageId.isNullOrEmpty() && !isExpectedPackage(packageId, expectedPackageId)) {
            return null
        }

        val versionName = (
            obj["latestVersionName"]?.jsonPrimitive?.contentOrNull
                ?: obj["version"]?.jsonPrimitive?.contentOrNull
            )?.removePrefix("v")?.trim() ?: return null

        val remoteCode = obj["latestVersionCode"]?.jsonPrimitive?.intOrNull
            ?: obj["versionCode"]?.jsonPrimitive?.intOrNull
        val minSupportedCode = obj["minSupportedVersionCode"]?.jsonPrimitive?.intOrNull
        val explicitRequired = obj["requiredUpdate"]?.jsonPrimitive?.booleanOrNull ?: false
        val isNewerByCode = remoteCode != null && remoteCode > currentVersionCode
        val isNewerByName = isNewer(versionName, currentVersionName)
        if (!isNewerByCode && !isNewerByName) return null

        val releaseUrl = obj["releasesUrl"]?.jsonPrimitive?.contentOrNull
            ?: obj["releaseUrl"]?.jsonPrimitive?.contentOrNull
            ?: "https://github.com/idzamshah79-gif/mrx/releases/latest"
        val apkUrl = obj["apkDownloadUrl"]?.jsonPrimitive?.contentOrNull
            ?: obj["apkUrl"]?.jsonPrimitive?.contentOrNull
        val apkSha256 = (
            obj["apkSha256"]?.jsonPrimitive?.contentOrNull
                ?: obj["sha256"]?.jsonPrimitive?.contentOrNull
            )?.removePrefix("sha256:")?.takeIf { it.length == 64 }
        val apkSize = obj["apkFileSize"]?.jsonPrimitive?.longOrNull
            ?: obj["size"]?.jsonPrimitive?.longOrNull
        val notes = obj["releaseNotes"]?.jsonPrimitive?.contentOrNull
            ?: obj["notes"]?.jsonPrimitive?.contentOrNull
        val required = explicitRequired || (minSupportedCode != null && currentVersionCode < minSupportedCode)

        return UpdateInfo(
            version = versionName,
            releaseUrl = releaseUrl,
            apkUrl = apkUrl?.takeIf { it.isNotBlank() },
            apkSha256 = apkSha256,
            apkSize = apkSize?.takeIf { it > 0L },
            notes = notes,
            versionCode = remoteCode,
            isRequired = required,
        )
    }

    /**
     * Wipes any APK left over from a previous run. Called once at cold start
     * so a downloaded update is only ever "Install Now" for the session that
     * downloaded it — the next launch starts clean rather than trying to work
     * out whether a leftover file is still good.
     */
    suspend fun clearCache(context: Context) = withContext(Dispatchers.IO) {
        File(context.cacheDir, CACHE_SUBDIR).listFiles()?.forEach { it.delete() }
    }

    /**
     * One release carries the phone app and the TV app, each as a universal
     * APK plus per-ABI splits:
     *
     *     MrxMusic-v1.8.apk     MrxMusic-v1.8_arm64-v8a.apk     ...
     *     MrxMusicTV-v1.8.apk   MrxMusicTV-v1.8_arm64-v8a.apk   ...
     *
     * so this app's APKs are the ones named with its own
     * [BuildConfig.UPDATE_APK_PREFIX] — "MrxMusic-" never matches a TV file,
     * since the prefix ends at the hyphen. The universal build (no `_ABI`
     * suffix) is taken first, as it installs anywhere; failing that, the split
     * for this device's ABI. A release with neither leaves
     * [UpdateInfo.apkUrl] null and the UI falls back to opening the releases
     * page.
     */
    /**
     * Pick this device's APK: its own ABI split first, then the universal file.
     * Every asset's published digest and size travel with it so the download
     * can be verified before the installer sees it.
     */
    internal fun selectUpdateApk(
        release: JsonObject,
        supportedAbis: List<String>,
        prefix: String,
    ): UpdateAsset? {
        val apks = release["assets"]?.jsonArray
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { asset ->
                val name = asset["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val ours = name.startsWith(prefix, ignoreCase = true) &&
                    name.endsWith(".apk", ignoreCase = true) &&
                    asset["state"]?.jsonPrimitive?.contentOrNull == "uploaded"
                if (!ours) return@mapNotNull null
                val digest = asset["digest"]?.jsonPrimitive?.contentOrNull
                    ?.removePrefix("sha256:")
                    ?.takeIf { it.length == 64 }
                val size = asset["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                UpdateAsset(name, url, digest, size)
            }
            .orEmpty()

        supportedAbis.forEach { abi ->
            apks.firstOrNull { it.name.substringBeforeLast('.').endsWith("_$abi", ignoreCase = true) }
                ?.let { return it }
        }
        return apks.firstOrNull { asset ->
            asset.name.substringBeforeLast('.').substringAfter(prefix).none { it == '_' }
        }
    }

    /**
     * Streams the current update's APK into the app cache, reporting progress
     * through [download]. A finished file survives a cancelled dialog: until
     * the state is reset, "Install Now" comes straight back without a second
     * download.
     */
    suspend fun downloadApk(context: Context): Unit = withContext(Dispatchers.IO) {
        val info = _available.value ?: return@withContext
        val url = info.apkUrl ?: return@withContext
        downloadCancelled = false
        _download.value = DownloadState.Downloading(0f)

        runCatching {
            val dir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
            val targetName = "mrx-music-${info.version}.apk"
            val partName = "$targetName.part"
            dir.listFiles()?.forEach { existing ->
                if (existing.name != partName) existing.delete()
            }
            val partial = File(dir, partName)
            val target = File(dir, targetName)
            val resumeOffset = partial.takeIf { it.isFile }?.length() ?: 0L

            val reqBuilder = Request.Builder().url(url)
            if (resumeOffset > 0L) {
                reqBuilder.header("Range", "bytes=$resumeOffset-")
            }
            var readTotal = 0L
            Http.client.newCall(reqBuilder.build()).execute().use { response ->
                check(response.isSuccessful || response.code == 206) { "Download failed: HTTP ${response.code}" }
                val body = response.body ?: error("Empty download body")
                val appending = response.code == 206 && resumeOffset > 0L
                val total = if (appending) {
                    body.contentLength().takeIf { it > 0 }?.let { it + resumeOffset } ?: info.apkSize
                } else {
                    body.contentLength().takeIf { it > 0 } ?: info.apkSize
                }
                readTotal = if (appending) resumeOffset else 0L

                body.byteStream().use { input ->
                    FileOutputStream(partial, appending).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (downloadCancelled) {
                                partial.delete()
                                target.delete()
                                _download.value = DownloadState.Idle
                                return@withContext
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            readTotal += read
                            total?.let {
                                _download.value =
                                    DownloadState.Downloading((readTotal.toFloat() / it).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
            val actual = sha256Hex(partial)
            val expectedSize = info.apkSize
            val failure = when {
                expectedSize != null && partial.length() != expectedSize -> "Downloaded APK size does not match the release"
                info.apkSha256 != null && !info.apkSha256.equals(actual, ignoreCase = true) ->
                    "Downloaded APK failed its SHA-256 check"
                else -> null
            }
            if (failure != null) {
                // Never leave a file that failed verification where a later
                // install could pick it up.
                partial.delete()
                target.delete()
                error(failure)
            }
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            _download.value = DownloadState.Ready(target)
        }.onFailure { error ->
            _download.value = if (downloadCancelled) {
                DownloadState.Idle
            } else {
                DownloadState.Failed(error.message ?: "Download failed")
            }
        }
    }

    /** Stops an in-flight download; the next read loop sees this and bails. */
    fun cancelDownload() {
        downloadCancelled = true
    }

    /** Back to square one after a failure, so the dialog offers Download again. */
    fun resetDownload() {
        _download.value = DownloadState.Idle
    }

    /**
     * Hands a downloaded APK to the system installer.
     *
     * Sideloaded apps need the user's blessing per app ("install unknown apps");
     * without it the installer intent silently does nothing on most ROMs, so
     * the user is sent to that one switch first and taps Install again after.
     * Some TV builds have no such settings screen; there the installer is
     * launched anyway and shows its own "not allowed" prompt with a way in.
     */
    fun installApk(context: Context, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val opened = runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.isSuccess
            if (opened) return
        }
        // Digest and size are checked before this point; also refuse an APK
        // that is a different package, which would otherwise hand the user a
        // silent failed install after a 100 MB download.
        //
        // Reported through the download state, never thrown: both the phone
        // and TV dialogs call this straight from a click handler, so an
        // exception here would crash the app (e.g. a dev build offered the
        // release package).
        val archiveFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            0
        }
        val archive = runCatching { context.packageManager.getPackageArchiveInfo(file.absolutePath, archiveFlags) }.getOrNull()
        if (!isExpectedPackage(archive?.packageName, context.packageName)) {
            file.delete()
            _download.value = DownloadState.Failed("Downloaded APK is not ${context.packageName}")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val archiveSigners = archive?.signingInfo?.apkContentsSigners
                ?.map { sha256Bytes(it.toByteArray()) }
                .orEmpty()
            val installedSigners = runCatching {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                ).signingInfo?.apkContentsSigners?.map { sha256Bytes(it.toByteArray()) }.orEmpty()
            }.getOrDefault(emptyList())
            if (!hasCompatibleSigner(archiveSigners, installedSigners)) {
                file.delete()
                _download.value = DownloadState.Failed("Downloaded APK signing certificate does not match the installed app")
                return
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
                .addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_ACTIVITY_NEW_TASK,
                ),
        )
    }

    /** Whether a downloaded APK's package is the one installed; an unreadable archive is not. */
    internal fun isExpectedPackage(archivePackage: String?, ownPackage: String): Boolean =
        archivePackage != null && archivePackage == ownPackage

    /** Verifies that an archive shares at least one signing certificate digest with the installed app. */
    internal fun hasCompatibleSigner(archiveDigests: List<String>, installedDigests: List<String>): Boolean {
        if (installedDigests.isEmpty()) return true
        if (archiveDigests.isEmpty()) return false
        return archiveDigests.any { candidate -> installedDigests.any { it.equals(candidate, ignoreCase = true) } }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
    }

    private fun sha256Bytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }

    /** A version split into its numeric dotted parts and whether it carries a "-suffix" (e.g. "-beta2"). */
    private data class ParsedVersion(val parts: List<Int>, val isPreRelease: Boolean)

    private fun parseVersion(raw: String): ParsedVersion {
        val dash = raw.indexOf('-')
        val base = if (dash >= 0) raw.substring(0, dash) else raw
        return ParsedVersion(base.split(".").map { it.toIntOrNull() ?: 0 }, dash >= 0)
    }

    /**
     * Numeric, dot-separated comparison — "1.10" outranks "1.9" — with one
     * extra rule: a "-betaN" build (see the debug build type's
     * `versionNameSuffix` in app/build.gradle.kts) is treated as older than a
     * plain release of the same numbers, since the beta by definition predates
     * the tag it was testing toward. Without this, a beta and the release it
     * matches compare equal and testers never get nudged onto the real build.
     */
    private fun isNewer(latest: String, current: String): Boolean {
        val l = parseVersion(latest)
        val c = parseVersion(current)
        for (i in 0 until maxOf(l.parts.size, c.parts.size)) {
            val a = l.parts.getOrElse(i) { 0 }
            val b = c.parts.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return c.isPreRelease && !l.isPreRelease
    }
}
