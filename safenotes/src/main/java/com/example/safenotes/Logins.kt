package com.example.safenotes

import java.security.SecureRandom

/**
 * The saved-password part of an entry. An entry with a [Login] shows in the Passwords tab: its title
 * is the site's name and its body holds any extra notes. It's encrypted, backed up and restored
 * exactly like a note.
 */
data class Login(
    val url: String,
    val username: String,
    val password: String,
    /** The password before the last change, in case the change was a mistake. */
    val previous: String = "",
) {
    /** Never print a password by accident (logs, error messages). */
    override fun toString() = "Login(hidden)"
}

/** "https://www.github.com/login" -> "github.com". A port is kept, since it's a different site. */
fun siteName(url: String): String = url.trim()
    .substringAfter("://")
    .takeWhile { it != '/' && it != '?' && it != '#' }
    .substringAfterLast('@')
    .lowercase()
    .removePrefix("www.")

/** A strong random password, always with a small letter, a capital, a digit and a symbol. */
fun generatePassword(length: Int = 20): String {
    // Without look-alikes (l I 1 O 0), so it can be typed by hand on another device.
    val sets = listOf("abcdefghijkmnopqrstuvwxyz", "ABCDEFGHJKLMNPQRSTUVWXYZ", "23456789", "!@#%*-_=+?")
    val all = sets.joinToString("")
    val rng = SecureRandom()
    while (true) {
        val p = String(CharArray(length) { all[rng.nextInt(all.length)] })
        if (sets.all { set -> p.any { it in set } }) return p
    }
}

/** One line of a browser's password file. */
data class ImportedLogin(
    val name: String,
    val url: String,
    val username: String,
    val password: String,
    val notes: String,
    val created: Long,
    /** When the password was last changed in the browser. 0 if the file doesn't say. */
    val changed: Long,
) {
    override fun toString() = "ImportedLogin(hidden)"
}

/**
 * Reads the passwords.csv that Firefox exports. Columns are found by their name in the first line,
 * so the files of Chrome and other browsers that use "url", "username" and "password" work too.
 */
object PasswordCsv {
    fun looksLike(bytes: ByteArray): Boolean = runCatching {
        val first = rows(String(bytes, 0, minOf(bytes.size, 2000))).first()
        columns(first) != null
    }.getOrDefault(false)

    fun parse(bytes: ByteArray): List<ImportedLogin> {
        val rows = rows(String(bytes))
        val cols = rows.firstOrNull()?.let(::columns)
        requireNotNull(cols) { "That isn't a passwords file from Firefox." }
        return rows.drop(1).mapNotNull { row ->
            fun get(name: String) = cols[name]?.let(row::getOrNull).orEmpty()
            val url = get("url").trim()
            val password = get("password")
            // Firefox keeps its own account key in the list as chrome://FirefoxAccounts: not a password.
            if (password.isEmpty() || url.startsWith("chrome://")) return@mapNotNull null
            ImportedLogin(
                name = get("name").ifBlank { siteName(url) },
                url = url,
                username = get("username"),
                password = password,
                notes = get("note"),
                created = get("timecreated").toLongOrNull() ?: 0,
                changed = get("timepasswordchanged").toLongOrNull() ?: 0,
            )
        }
    }

    private fun columns(header: List<String>): Map<String, Int>? {
        val m = header.withIndex().associate { (i, name) -> name.trim().lowercase() to i }
        return m.takeIf { "url" in it && "username" in it && "password" in it }
    }

    /** Splits CSV text into lines of fields. Handles quotes, "" inside quotes, and line breaks inside quotes. */
    internal fun rows(csv: String): List<List<String>> {
        val text = csv.removePrefix("\uFEFF")
        val out = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        fun endField() { row.add(field.toString()); field.setLength(0) }
        fun endRow() {
            endField()
            if (row.size > 1 || row[0].isNotEmpty()) out.add(row)
            row = mutableListOf()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                quoted && c == '"' -> quoted = false
                quoted -> field.append(c)
                c == '"' && field.isEmpty() -> quoted = true
                c == ',' -> endField()
                c == '\n' -> endRow()
                c == '\r' -> if (text.getOrNull(i + 1) != '\n') endRow()
                else -> field.append(c)
            }
            i++
        }
        endRow()
        return out
    }
}

/** What an import would do, worked out before anything is saved. */
class ImportPlan(val added: List<Note>, val updated: List<Note>, val same: Int) {
    val toSave get() = added + updated
}

/**
 * Compares a browser's passwords with the ones already saved, so importing the same file twice adds
 * nothing. If the password changed in the browser after the entry was last touched here, the entry is
 * updated and the old password kept as "previous". A password that is newer here is left alone.
 */
fun planImport(existing: List<Note>, incoming: List<ImportedLogin>, now: Long, newId: () -> String): ImportPlan {
    fun key(url: String, user: String) = siteName(url) to user.trim()
    val saved = existing.filter { it.login != null }.groupBy { key(it.login!!.url, it.login.username) }
    val rows = incoming.distinctBy { Triple(siteName(it.url), it.username.trim(), it.password) }
    val passwordsInFile = rows.groupBy({ key(it.url, it.username) }, { it.password })
    val added = mutableListOf<Note>()
    val updated = mutableListOf<Note>()
    var same = 0
    for (r in rows) {
        val k = key(r.url, r.username)
        val have = saved[k].orEmpty()
        if (have.any { it.login!!.password == r.password }) { same++; continue }
        // Only touch a saved entry when it's clear which one this line is about.
        val old = have.singleOrNull()?.takeIf { passwordsInFile.getValue(k).size == 1 }
        if (old != null) {
            if (r.changed > old.updated) {
                updated += old.copy(updated = now, login = old.login!!.copy(password = r.password, previous = old.login.password))
            } else same++
            continue
        }
        added += Note(
            id = newId(), title = r.name, body = r.notes,
            created = r.created.takeIf { it > 0 } ?: now, updated = now, pinned = false,
            login = Login(r.url, r.username, r.password),
        )
    }
    return ImportPlan(added, updated, same)
}
