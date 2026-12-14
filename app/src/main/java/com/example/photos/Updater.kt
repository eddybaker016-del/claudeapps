package com.example.photos

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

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
            UpdateInfo(
                versionCode = j.getInt("versionCode"),
                versionName = j.getString("versionName"),
                apkUrl = j.getString("apkUrl"),
                notes = j.optString("notes"),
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
            file
        }

    /** Opens Android's installer. The first time, Android asks you to allow installs from Photos. */
    fun install(ctx: Context, file: File) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
