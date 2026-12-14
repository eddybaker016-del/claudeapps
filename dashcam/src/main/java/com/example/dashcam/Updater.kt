package com.example.dashcam

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String,
)

/**
 * The only networking in the app. It reads version.json from the newest GitHub release,
 * and if that build is newer it downloads the APK and hands it to Android's installer.
 */
object Updater {
    private fun open(url: String, readTimeout: Int): HttpURLConnection {
        // GitHub answers release downloads with redirects; follow them by hand (https only).
        var current = url
        repeat(5) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 10000
            conn.readTimeout = readTimeout
            val code = conn.responseCode
            if (code in 300..399) {
                val next = conn.getHeaderField("Location") ?: error("Redirect without location")
                conn.disconnect()
                current = URL(URL(current), next).toString()
                require(current.startsWith("https://")) { "Refusing a non-https download" }
            } else {
                if (code !in 200..299) {
                    conn.disconnect()
                    error("Server answered $code")
                }
                return conn
            }
        }
        error("Too many redirects")
    }

    suspend fun check(): UpdateInfo = withContext(Dispatchers.IO) {
        val conn = open(BuildConfig.UPDATE_URL, 10000)
        try {
            val j = JSONObject(conn.inputStream.bufferedReader().readText())
            val apkUrl = j.getString("apkUrl")
            // Only ever download from this app's own GitHub releases.
            require(apkUrl.startsWith(RELEASES_PREFIX) && ".." !in apkUrl) { "Unexpected download address" }
            UpdateInfo(
                versionCode = j.getInt("versionCode"),
                versionName = j.getString("versionName"),
                apkUrl = apkUrl,
                notes = j.optString("notes").take(500),
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun download(ctx: Context, info: UpdateInfo, onProgress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "updates")
            dir.deleteRecursively()
            dir.mkdirs()
            val file = File(dir, "update.apk")
            val conn = open(info.apkUrl, 30000)
            try {
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var last = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != last) {
                                    last = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (!isGenuine(ctx, file, info.versionCode)) {
                file.delete()
                throw SecurityException("The download isn't a genuine Dashcam update")
            }
            file
        }

    /**
     * Checks the downloaded file before it's offered for install: it must be this same app
     * (same package name), signed with the same key as the copy already installed, and the
     * version the update server announced.
     */
    private fun isGenuine(ctx: Context, file: File, expectedVersion: Int): Boolean {
        val pm = ctx.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                val flags = PackageManager.GET_SIGNING_CERTIFICATES
                val apk = pm.getPackageArchiveInfo(file.path, flags) ?: return false
                val mine = pm.getPackageInfo(ctx.packageName, flags)
                apk.packageName == ctx.packageName &&
                    apk.longVersionCode == expectedVersion.toLong() &&
                    certs(apk.signingInfo) == certs(mine.signingInfo) &&
                    certs(mine.signingInfo).isNotEmpty()
            } else {
                @Suppress("DEPRECATION")
                val flags = PackageManager.GET_SIGNATURES
                @Suppress("DEPRECATION")
                val apk = pm.getPackageArchiveInfo(file.path, flags) ?: return false
                @Suppress("DEPRECATION")
                val mine = pm.getPackageInfo(ctx.packageName, flags)
                @Suppress("DEPRECATION")
                val a = apk.signatures?.map { digest(it.toByteArray()) }?.toSet().orEmpty()
                @Suppress("DEPRECATION")
                val b = mine.signatures?.map { digest(it.toByteArray()) }?.toSet().orEmpty()
                @Suppress("DEPRECATION")
                val code = apk.versionCode
                apk.packageName == ctx.packageName && code == expectedVersion && a == b && b.isNotEmpty()
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun certs(info: SigningInfo?): Set<String> {
        if (info == null) return emptySet()
        val list = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        return list?.map { digest(it.toByteArray()) }?.toSet().orEmpty()
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * Opens Android's installer. The first time, Android asks you to allow installs from Dashcam.
     * Returns false if the phone has no installer screen to open.
     */
    fun install(ctx: Context, file: File): Boolean = try {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } else {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        true
    } catch (e: Exception) {
        false
    }

    private const val RELEASES_PREFIX = "https://github.com/eddybaker016-del/claudeapps/releases/download/"
}
