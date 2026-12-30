package com.example.approw.allapps

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AllAppsTest {
    private val maps = DrawerApp("com.waze/com.waze.Main", "Waze", "maps")
    private val chat = DrawerApp("com.whatsapp/com.whatsapp.Main", "WhatsApp", "social")
    private val odd = DrawerApp("x.y/x.y.Main", "Oddity", "other")
    private val apps = listOf(maps, chat, odd)

    private fun AllAppsCfg.labels(id: String) = sections(apps).first { it.first.id == id }.second.map { it.label }

    @Test fun sortsByGuessUntilPlaced() {
        val cfg = AllAppsCfg()
        assertEquals(listOf("Waze"), cfg.labels("maps"))
        assertEquals(listOf("Waze"), cfg.place(listOf(maps.key), "work").labels("work"))
        assertEquals(emptyList<String>(), cfg.place(listOf(maps.key), "work").labels("maps"))
    }

    @Test fun deletingMovesAppsToOther() {
        val cfg = AllAppsCfg().place(listOf(chat.key), "maps").delete("maps")
        // One was guessed there, one was placed there: neither is lost, and the placed one doesn't jump back.
        assertEquals(listOf("Waze", "WhatsApp", "Oddity"), cfg.labels("other"))
    }

    @Test fun otherStays() {
        val cfg = AllAppsCfg()
        assertSame(cfg, cfg.delete("other"))
        assertTrue(AllAppsCfg.fromJson("""{"categories":[{"id":"a","name":"A"}]}""").categories.any { it.id == "other" })
    }

    @Test fun newCategoryGoesAboveOther() {
        val cfg = AllAppsCfg().add("mine", "  Mine ")
        assertEquals(listOf("Mine", "Other"), cfg.categories.takeLast(2).map { it.name })
        assertTrue(cfg.nameTaken("mine"))
        assertFalse(cfg.nameTaken("Mine", except = "mine"))
    }

    @Test fun movingStopsAtTheEnds() {
        val cfg = AllAppsCfg()
        assertSame(cfg, cfg.move("social", -1))
        assertSame(cfg, cfg.move("other", 1))
        assertEquals("work", cfg.move("social", 1).categories.first().id)
    }

    @Test fun hiddenAppsLeaveSectionsAndSearch() {
        val cfg = AllAppsCfg().hide(listOf(chat.key))
        assertEquals(emptyList<String>(), cfg.labels("social"))
        assertEquals(emptyList<DrawerApp>(), cfg.search(apps, "what"))
        assertEquals(listOf(chat), cfg.show(chat.key).search(apps, " WHAT "))
    }

    @Test fun survivesSaving() {
        val cfg = AllAppsCfg().add("mine", "Été \"x\"").place(listOf(odd.key), "mine").hide(listOf(maps.key)).delete("news")
        assertEquals(cfg, AllAppsCfg.fromJson(cfg.toJson()))
        assertEquals(AllAppsCfg(), AllAppsCfg.fromJson("broken"))
    }

    @Test fun followsAnAppWhoseStartScreenWasRenamed() {
        val cfg = AllAppsCfg().place(listOf("x.y/x.y.Old"), "work").hide(listOf("x.y/x.y.Old")).adopt(apps)
        assertEquals(mapOf(odd.key to "work"), cfg.placed)
        assertEquals(setOf(odd.key), cfg.hidden)
        // An uninstalled app keeps its place for when it comes back.
        val gone = AllAppsCfg().place(listOf("gone/gone.Main"), "work")
        assertSame(gone, gone.adopt(apps))
    }

    @Test fun guesses() {
        val none = ApplicationInfo.CATEGORY_UNDEFINED
        assertEquals("media", Guess.of("com.google.android.youtube", none))
        assertEquals("music", Guess.of("com.google.android.apps.youtube.music", ApplicationInfo.CATEGORY_VIDEO))
        assertEquals("games", Guess.of("some.game", ApplicationInfo.CATEGORY_GAME))
        assertEquals("other", Guess.of("com.wazelike", none))
        assertTrue(Guess.of("com.waze", none) == "maps")
    }
}
