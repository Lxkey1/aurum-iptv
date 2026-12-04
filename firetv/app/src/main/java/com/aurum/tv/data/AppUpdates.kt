package com.aurum.tv.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class AppUpdates(private val context: Context) {
    data class Release(val version: String, val apk: HttpUrl, val bytes: Long, val sha256: String)
    class UpdateError(message: String) : Exception(message)

    val installedVersion: String by lazy {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }

    suspend fun check(): Release? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$REPOSITORY/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        val release = http.newCall(request).execute().use { response ->
            if (response.code == 404) throw UpdateError("No Fire TV release is available on GitHub.")
            if (!response.isSuccessful) throw UpdateError("GitHub couldn’t check for updates. Try again later.")
            JSONObject(response.body?.string().orEmpty())
        }
        val version = release.optString("tag_name").removePrefix("v")
        val latest = versionParts(version) ?: throw UpdateError("GitHub returned an unrecognised release version.")
        val installed = versionParts(installedVersion) ?: throw UpdateError("This build has an unrecognised version.")
        val newer = latest.zip(installed).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b }
        if (newer != true) return@withContext null

        val assets = release.optJSONArray("assets")
        val name = "AurumTV-$version.apk"
        val asset = (0 until (assets?.length() ?: 0))
            .mapNotNull { assets?.optJSONObject(it) }
            .firstOrNull { it.optString("name") == name && it.optString("state") == "uploaded" }
            ?: throw UpdateError("The latest GitHub release has no Fire TV APK.")
        val apk = asset.optString("browser_download_url").toHttpUrlOrNull()
        if (apk == null || !apk.isHttps || apk.host != "github.com" ||
            apk.encodedPath != "/$REPOSITORY/releases/download/${release.optString("tag_name")}/$name"
        ) throw UpdateError("GitHub returned an invalid Fire TV download link.")
        val checksum = asset.optString("digest")
        val digest = checksum.removePrefix("sha256:")
        val bytes = asset.optLong("size")
        if (!checksum.startsWith("sha256:") || !SHA256.matches(digest) || bytes !in 1..MAX_APK_BYTES) {
            throw UpdateError("GitHub didn’t provide a valid checksum and size for this APK.")
        }
        Release(version, apk, bytes, digest)
    }

    suspend fun download(release: Release, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val destination = File(directory, "update.apk")
        val temp = File.createTempFile("aurum-", ".apk", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val request = Request.Builder().url(release.apk).build()
            http.newCall(request).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) throw UpdateError("GitHub couldn’t download the APK. Try again.")
                var received = 0L
                var progress = 0
                body.byteStream().use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val size = input.read(buffer)
                            if (size == -1) break
                            received += size
                            if (received > release.bytes) throw UpdateError("The downloaded APK has the wrong size.")
                            digest.update(buffer, 0, size)
                            output.write(buffer, 0, size)
                            val percent = (received * 100 / release.bytes).toInt()
                            if (percent != progress) {
                                progress = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
                if (received != release.bytes) throw UpdateError("The download was incomplete. Try again.")
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(release.sha256, ignoreCase = true)) throw UpdateError("The APK checksum didn’t match GitHub.")
            verifyUpdate(temp, release)
            ensureActive()
            if (!temp.renameTo(destination)) throw UpdateError("Couldn’t save the downloaded APK.")
            destination
        } finally {
            temp.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyUpdate(apk: File, release: Release) {
        val manager = context.packageManager
        val installed = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        val incoming = manager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNATURES)
            ?: throw UpdateError("The downloaded file isn’t a valid APK.")
        if (incoming.packageName != installed.packageName || incoming.versionName != release.version ||
            PackageInfoCompat.getLongVersionCode(incoming) <= PackageInfoCompat.getLongVersionCode(installed)
        ) throw UpdateError("This APK doesn’t match a newer version of Aurum TV.")
        val signatures = incoming.signatures.orEmpty().toSet()
        if (signatures.isEmpty() || signatures != installed.signatures.orEmpty().toSet()) {
            throw UpdateError("The GitHub APK was signed with a different key from this installation.")
        }
    }

    fun canInstall(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
        context.packageManager.canRequestPackageInstalls()

    fun installationSettings(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")
    )

    @Suppress("DEPRECATION")
    fun installIntent(apk: File): Intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
        data = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object {
        private const val REPOSITORY = "Lxkey1/aurum-iptv"
        private const val MAX_APK_BYTES = 100L * 1024 * 1024
        private val SHA256 = Regex("[0-9a-fA-F]{64}")
        private val VERSION = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
        private val http = OkHttpClient.Builder()
            .followSslRedirects(false)
            .callTimeout(5, TimeUnit.MINUTES)
            .build()

        private fun versionParts(version: String): List<Int>? {
            if (!VERSION.matches(version)) return null
            return version.split('.').map { it.toIntOrNull() ?: return null }
        }
    }
}
