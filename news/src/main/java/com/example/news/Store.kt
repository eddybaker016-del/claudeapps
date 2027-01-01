package com.example.news

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What the reader chose, kept on the phone only. */
data class Settings(
    val tab: Tab = Tab.Economy,
    val off: Set<String> = emptySet(),
    val mine: List<Feed> = emptyList(),
    val saved: List<Story> = emptyList(),
    val read: List<String> = emptyList(),
) {
    fun toJson(): String = JSONObject()
        .put("tab", tab.name).put("off", JSONArray(off)).put("read", JSONArray(read)).put("saved", saved.toJson())
        .put("mine", JSONArray(mine.map { JSONObject().put("url", it.url).put("name", it.name).put("tab", it.tab.name) }))
        .toString()

    companion object {
        fun from(text: String): Settings {
            val j = JSONObject(text)
            return Settings(
                tab = tabOf(j.optString("tab")),
                off = j.optJSONArray("off").strings().toSet(),
                mine = j.optJSONArray("mine").objects().map { Feed(it.getString("url"), it.getString("name"), "Added by you", tabOf(it.optString("tab")), true) },
                saved = j.optJSONArray("saved").objects().map(::story),
                read = j.optJSONArray("read").strings(),
            )
        }

        private fun tabOf(s: String) = Tab.entries.find { it.name == s } ?: Tab.Economy
    }
}

/** The stories last loaded from one feed, and when. */
data class Loaded(val at: Long, val stories: List<Story>) {
    fun toJson(): String = JSONObject().put("at", at).put("stories", stories.toJson()).toString()

    companion object {
        fun from(text: String) = JSONObject(text).let { Loaded(it.getLong("at"), it.optJSONArray("stories").objects().map(::story)) }
    }
}

private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }
private fun JSONArray?.objects() = if (this == null) emptyList() else List(length()) { getJSONObject(it) }
private fun List<Story>.toJson() = JSONArray(map {
    JSONObject().put("feed", it.feed).put("source", it.source).put("title", it.title).put("link", it.link).putOpt("time", it.time).putOpt("image", it.image)
})
private fun story(j: JSONObject) = Story(
    j.getString("feed"), j.getString("source"), j.getString("title"), j.getString("link"),
    if (j.has("time")) j.getLong("time") else null, if (j.has("image")) j.getString("image") else null,
)

/** Files are replaced whole, so a phone that dies mid-write keeps the old one. */
class Store(ctx: Context) {
    private val settings = File(ctx.filesDir, "settings.json")
    private val feeds = File(ctx.filesDir, "feeds").apply { mkdirs() }
    private fun file(url: String) = File(feeds, Integer.toHexString(url.hashCode()) + "-" + url.length + ".json")

    private fun read(f: File) = runCatching { AtomicFile(f).readFully().decodeToString() }.getOrNull()

    @Synchronized
    private fun write(f: File, text: String) {
        val a = AtomicFile(f)
        val out = runCatching { a.startWrite() }.getOrNull() ?: return
        try { out.write(text.encodeToByteArray()); a.finishWrite(out) } catch (e: Exception) { a.failWrite(out) }
    }

    fun settings(): Settings = read(settings)?.let { runCatching { Settings.from(it) }.getOrNull() } ?: Settings()
    fun keep(s: Settings) = write(settings, s.toJson())
    fun loaded(url: String): Loaded? = read(file(url))?.let { runCatching { Loaded.from(it) }.getOrNull() }
    fun keep(url: String, l: Loaded) = write(file(url), l.toJson())
    fun forget(url: String) { AtomicFile(file(url)).delete() }
}
