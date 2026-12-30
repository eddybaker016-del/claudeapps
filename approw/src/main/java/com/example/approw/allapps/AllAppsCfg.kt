package com.example.approw.allapps

import org.json.JSONArray
import org.json.JSONObject

/** A heading on the all apps screen. The id never changes, so a category can be renamed freely. */
data class Category(val id: String, val name: String)

/** One app on the all apps screen, with the category id it would get if you never placed it. */
data class DrawerApp(val key: String, val label: String, val guess: String) {
    val pkg get() = key.substringBefore('/')
}

/** Everything the all apps screen remembers. */
data class AllAppsCfg(
    val categories: List<Category> = DEFAULTS,
    /** Apps you placed yourself: app key to category id. The others are sorted automatically. */
    val placed: Map<String, String> = emptyMap(),
    val hidden: Set<String> = emptySet(),
) {
    fun nameTaken(name: String, except: String? = null) =
        categories.any { it.id != except && it.name.equals(name.trim(), ignoreCase = true) }

    /** Adds a category just above Other when Other is last, else at the end. */
    fun add(id: String, name: String): AllAppsCfg {
        val list = categories.toMutableList()
        val at = if (list.lastOrNull()?.id == OTHER) list.size - 1 else list.size
        list.add(at, Category(id, name.trim()))
        return copy(categories = list)
    }

    fun rename(id: String, name: String) =
        copy(categories = categories.map { if (it.id == id) it.copy(name = name.trim()) else it })

    fun move(id: String, by: Int): AllAppsCfg {
        val i = categories.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j !in categories.indices) return this
        return copy(categories = categories.toMutableList().also { java.util.Collections.swap(it, i, j) })
    }

    /** Removes a category; its apps go to Other. Other itself always stays. */
    fun delete(id: String): AllAppsCfg {
        if (id == OTHER) return this
        return copy(
            categories = categories.filter { it.id != id },
            placed = placed.mapValues { (_, c) -> if (c == id) OTHER else c },
        )
    }

    fun place(keys: Collection<String>, id: String) = copy(placed = placed + keys.associateWith { id })
    fun hide(keys: Collection<String>) = copy(hidden = hidden + keys)
    fun show(key: String) = copy(hidden = hidden - key)

    /**
     * An app update can rename the app's start screen, which changes its key. When an app isn't known
     * by its key, use what was saved for the same app under a key that no longer exists.
     */
    fun adopt(apps: List<DrawerApp>): AllAppsCfg {
        val now = apps.mapTo(HashSet()) { it.key }
        val perPkg = apps.groupBy { it.pkg }
        var p = placed
        var h = hidden
        (placed.keys + hidden).filter { it !in now }.forEach { old ->
            val new = perPkg[old.substringBefore('/')]?.singleOrNull()?.key ?: return@forEach
            p[old]?.let { c -> p = (p - old).let { m -> if (new in m) m else m + (new to c) } }
            if (old in h) h = h - old + new
        }
        return if (p == placed && h == hidden) this else copy(placed = p, hidden = h)
    }

    fun categoryOf(app: DrawerApp): String {
        val ids = categories.mapTo(HashSet()) { it.id }
        return placed[app.key]?.takeIf { it in ids } ?: app.guess.takeIf { it in ids } ?: OTHER
    }

    /** Every category in order with its visible apps, empty ones included. */
    fun sections(apps: List<DrawerApp>): List<Pair<Category, List<DrawerApp>>> {
        val by = apps.filter { it.key !in hidden }.groupBy { categoryOf(it) }
        return categories.map { it to (by[it.id] ?: emptyList()) }
    }

    fun search(apps: List<DrawerApp>, query: String): List<DrawerApp> {
        val q = query.trim()
        return apps.filter { it.key !in hidden && it.label.contains(q, ignoreCase = true) }
            .sortedBy { !it.label.startsWith(q, ignoreCase = true) }
    }

    fun toJson(): String = JSONObject()
        .put("categories", JSONArray().apply {
            categories.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) }
        })
        .put("placed", JSONObject().apply { placed.forEach { (k, v) -> put(k, v) } })
        .put("hidden", JSONArray(hidden.toList()))
        .toString()

    companion object {
        const val OTHER = "other"

        val DEFAULTS = listOf(
            Category("social", "Chat and social"),
            Category("work", "Work and files"),
            Category("media", "Photos and video"),
            Category("music", "Music and sound"),
            Category("maps", "Maps and travel"),
            Category("games", "Games"),
            Category("news", "News and reading"),
            Category("tools", "Phone tools"),
            Category(OTHER, "Other"),
        )

        fun fromJson(s: String): AllAppsCfg = try {
            val j = JSONObject(s)
            val c = j.getJSONArray("categories")
            var cats = (0 until c.length()).map { c.getJSONObject(it).let { o -> Category(o.getString("id"), o.getString("name")) } }
                .distinctBy { it.id }
            if (cats.none { it.id == OTHER }) cats = cats + Category(OTHER, "Other")
            val p = j.optJSONObject("placed") ?: JSONObject()
            val h = j.optJSONArray("hidden") ?: JSONArray()
            AllAppsCfg(
                categories = cats,
                placed = p.keys().asSequence().associateWith { p.getString(it) },
                hidden = (0 until h.length()).mapTo(LinkedHashSet()) { h.getString(it) },
            )
        } catch (e: Exception) {
            AllAppsCfg()
        }
    }
}
