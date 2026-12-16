package com.example.tournee

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class CloudError(msg: String) : Exception(msg)

/**
 * Tours come from the `tournees/` folder of Eddy's private Claude-apps repo, where Claude
 * saves one file per tournée. Read with the GitHub token RoadTrace already has (RoadTrace
 * only lends it to apps signed with the same key), or one typed in Settings.
 */
object Cloud {
    const val DEFAULT_REPO = "eddybaker016-del/Claude-apps"
    private const val FOLDER = "tournees"

    data class Access(val token: String, val repo: String, val fromRoadTrace: Boolean)

    fun access(ctx: Context): Access? {
        val own = Store.token(ctx)
        if (own.isNotBlank()) return Access(own, DEFAULT_REPO, false)
        return try {
            val b = ctx.contentResolver.call(Uri.parse("content://com.example.roadtrace.token"), "token", null, null)
            val t = b?.getString("token").orEmpty()
            if (t.isBlank()) null else Access(t, b?.getString("repo")?.ifBlank { null } ?: DEFAULT_REPO, true)
        } catch (e: Exception) {
            null
        }
    }

    /** Tour files in the repo, newest first (names start with the tour's first day). */
    suspend fun list(a: Access): List<String> = withContext(Dispatchers.IO) {
        val text = try {
            get(a, "contents/$FOLDER", raw = false)
        } catch (e: NotFound) {
            return@withContext emptyList()
        }
        val arr = JSONArray(text)
        (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("type") == "file" && it.optString("name").endsWith(".json") }
            .map { it.getString("name") }
            .sortedDescending()
    }

    suspend fun fetch(a: Access, name: String): String = withContext(Dispatchers.IO) {
        try {
            get(a, "contents/$FOLDER/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20"), raw = true)
        } catch (e: NotFound) {
            throw CloudError("La tournée $name n'est plus dans le dépôt.")
        }
    }

    private class NotFound : Exception()

    private fun get(a: Access, path: String, raw: Boolean): String {
        val conn = URL("https://api.github.com/repos/${a.repo}/$path").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.setRequestProperty("Authorization", "Bearer ${a.token}")
            conn.setRequestProperty("Accept", if (raw) "application/vnd.github.raw+json" else "application/vnd.github+json")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            when (val code = conn.responseCode) {
                in 200..299 -> return conn.inputStream.bufferedReader().readText()
                401 -> throw CloudError("GitHub refuse le jeton (expiré ou mal copié). Vérifiez-le dans RoadTrace ou les réglages.")
                404 -> {
                    // GitHub also says 404 when the token can't see the repo at all.
                    if (path == "contents/$FOLDER") {
                        val repoOk = try {
                            (URL("https://api.github.com/repos/${a.repo}").openConnection() as HttpURLConnection).run {
                                setRequestProperty("Authorization", "Bearer ${a.token}")
                                connectTimeout = 15000
                                val ok = responseCode == 200
                                disconnect()
                                ok
                            }
                        } catch (e: Exception) { true }
                        if (!repoOk) throw CloudError("Le jeton ne voit pas le dépôt ${a.repo}.")
                    }
                    throw NotFound()
                }
                403 -> throw CloudError("GitHub refuse l'accès pour l'instant (403). Réessayez dans quelques minutes.")
                else -> throw CloudError("GitHub a répondu $code.")
            }
        } catch (e: java.io.IOException) {
            throw CloudError("Pas de connexion. La dernière tournée chargée reste affichée.")
        } finally {
            conn.disconnect()
        }
    }
}
