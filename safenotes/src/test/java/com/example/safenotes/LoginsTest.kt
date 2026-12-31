package com.example.safenotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** All sites, names and passwords here are made up. */
class LoginsTest {
    // Same columns, quoting and line ends as Firefox's own LoginExport.
    private val header = "\"url\",\"username\",\"password\",\"httpRealm\",\"formActionOrigin\",\"guid\",\"timeCreated\",\"timeLastUsed\",\"timePasswordChanged\""
    private fun line(url: String, user: String, pw: String, changed: Long = 2000) =
        "\"$url\",\"$user\",\"${pw.replace("\"", "\"\"")}\",,\"$url\",\"{g}\",\"1000\",\"3000\",\"$changed\""
    private fun csv(vararg lines: String) = (listOf(header) + lines).joinToString("\r\n").toByteArray()

    private var ids = 0
    private fun plan(have: List<Note>, file: ByteArray, now: Long = 5000) =
        planImport(have, PasswordCsv.parse(file), now) { "id${ids++}" }

    @Test fun readsFirefoxFile() {
        val got = PasswordCsv.parse(csv(
            line("https://www.example.com", "eva", "a,b\"c\"é\nd"),
            line("https://example.org:8443", "", " spaces "),
            line("chrome://FirefoxAccounts", "x", "{\"key\":1}"),
        ))
        assertEquals(2, got.size)
        assertEquals("a,b\"c\"é\nd", got[0].password)
        assertEquals("example.com", got[0].name)
        assertEquals(1000L, got[0].created)
        assertEquals(2000L, got[0].changed)
        assertEquals("example.org:8443", got[1].name)
        assertEquals(" spaces ", got[1].password)
    }

    @Test fun readsChromeFileAndByteOrderMark() {
        val got = PasswordCsv.parse("\uFEFFname,url,username,password,note\nShop,https://shop.test/,me,pw1,hi\n".toByteArray())
        assertEquals("Shop", got.single().name)
        assertEquals("hi", got.single().notes)
    }

    @Test fun refusesOtherFiles() {
        assertThrows(IllegalArgumentException::class.java) { PasswordCsv.parse("a,b\n1,2".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { PasswordCsv.parse(ByteArray(0)) }
        assertFalse(PasswordCsv.looksLike("{\"type\":\"safenotes-backup\"}".toByteArray()))
        assertTrue(PasswordCsv.looksLike(csv()))
    }

    @Test fun importingTwiceAddsNothing() {
        val file = csv(line("https://a.test", "me", "one"), line("https://a.test", "you", "two"), line("http://a.test", "me", "old"))
        val first = plan(emptyList(), file)
        assertEquals(3, first.added.size)
        val second = plan(first.added, file, now = 9000)
        assertEquals(0, second.toSave.size)
        assertEquals(3, second.same)
    }

    @Test fun newerPasswordInFirefoxUpdatesAndKeepsTheOldOne() {
        val have = plan(emptyList(), csv(line("https://a.test", "me", "one"))).added.map { it.copy(pinned = true, body = "pin 12") }
        val n = plan(have, csv(line("https://a.test", "me", "two", changed = 7000)), now = 8000).updated.single()
        assertEquals("two", n.login!!.password)
        assertEquals("one", n.login!!.previous)
        assertEquals(have[0].id, n.id)
        assertTrue(n.pinned)
        assertEquals("pin 12", n.body)
    }

    @Test fun pinningDoesNotHideANewerPasswordInFirefox() {
        val mine = plan(emptyList(), csv(line("https://a.test", "me", "one"))).added.single() // saved here at 5000
        val pinned = mine.copy(pinned = true).let { it.copy(updated = changedAt(mine, it, now = 8000)) }
        val p = plan(listOf(pinned), csv(line("https://a.test", "me", "two", changed = 7000)), now = 9000)
        assertEquals("two", p.updated.single().login!!.password)
    }

    @Test fun anyOtherChangeMovesTheDate() {
        val mine = Note("x", "Site", "note", 1, 5000, false, Login("https://a.test", "me", "one"))
        assertEquals(8000, changedAt(null, mine, 8000))
        assertEquals(8000, changedAt(mine, mine.copy(body = "new"), 8000))
        assertEquals(8000, changedAt(mine, mine.copy(pinned = true, login = mine.login!!.copy(password = "two")), 8000))
    }

    @Test fun passwordChangedHereIsNotOverwritten() {
        val have = plan(emptyList(), csv(line("https://a.test", "me", "one"))).added
            .map { it.copy(updated = 9000, login = it.login!!.copy(password = "mine")) }
        assertEquals(0, plan(have, csv(line("https://a.test", "me", "one"))).toSave.size)
    }

    @Test fun twoPasswordsForOneUserAreBothKept() {
        val have = plan(emptyList(), csv(line("https://a.test", "me", "one"))).added
        val p = plan(have, csv(line("https://a.test", "me", "one"), line("https://a.test", "me", "two", changed = 9000)))
        assertEquals("two", p.added.single().login!!.password)
        assertEquals(0, p.updated.size)
    }

    @Test fun siteNames() {
        assertEquals("github.com", siteName("https://www.GitHub.com/login?x=1"))
        assertEquals("github.com", siteName(" github.com "))
        assertEquals("192.168.1.1:8080", siteName("http://192.168.1.1:8080/"))
    }

    @Test fun savedFormatKeepsPasswordsAndOldNotes() {
        val n = Note("x", "Site", "note", 1, 2, true, Login("https://a.test", "me", "p\"w", "old"))
        assertEquals(n, decodeNote("x", encodeNote(n)))
        val old = decodeNote("y", """{"t":"Title","b":"Body","c":1,"u":2,"p":true}""".toByteArray())
        assertEquals(Note("y", "Title", "Body", 1, 2, true), old)
        assertNull(old.login)
    }

    @Test fun generatedPasswords() {
        val many = List(200) { generatePassword() }
        assertEquals(200, many.toSet().size)
        assertTrue(many.all { p -> p.length == 20 && p.any(Char::isDigit) && p.any(Char::isUpperCase) && p.any(Char::isLowerCase) && p.any { !it.isLetterOrDigit() } })
    }

    @Test fun passwordsNeverPrint() {
        assertFalse(Note("x", "t", "b", 1, 2, false, Login("u", "n", "hunter22")).toString().contains("hunter22"))
    }
}
