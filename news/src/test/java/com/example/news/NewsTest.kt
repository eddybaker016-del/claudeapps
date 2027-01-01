package com.example.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pieces copied from the real feeds on January 1, 2027. */
class NewsTest {
    private val feed = Feed("x.com/rss", "X", "", Tab.Usa)
    private fun rss(item: String) = "<?xml version=\"1.0\"?><rss xmlns:media=\"m\"><channel><title>My &amp; paper</title><item>$item</item></channel></rss>"
    private fun one(item: String) = Parser.parse(rss(item), feed).stories.single()
    private val base = "<title>T</title><link>https://a.com/1</link>"

    @Test fun cdataEnclosureAndAmpersands() {
        val s = one(
            "<title><![CDATA[Guerre commerciale | Trump serre la vis aux véhicules canadiens]]></title>" +
                "<enclosure length=\"222324\" type=\"image/jpeg\" url=\"https://mobile-img.lpcdn.ca/v2/924x/a.jpg\" />" +
                "<link>https://www.lapresse.ca/a.php?utm_source=rss&amp;utm_medium=fil</link><pubDate>Thu, 31 Dec 2026 17:00:43 -0500</pubDate>",
        )
        assertEquals("Guerre commerciale | Trump serre la vis aux véhicules canadiens", s.title)
        assertEquals("https://www.lapresse.ca/a.php?utm_source=rss&utm_medium=fil", s.link)
        assertEquals("https://mobile-img.lpcdn.ca/v2/924x/a.jpg", s.image)
        assertEquals(1798754443000, s.time)
    }

    @Test fun titlesAreClean() {
        assertEquals("Ja'Marr Chase’s day", Parser.text("Ja&amp;apos;Marr Chase&#x2019;s&nbsp;day"))
        assertEquals("Utah’s big day", Parser.text("Utah&#8217;s <b>big</b>\n day"))
        assertEquals("AT&T up 5%", Parser.text("AT&T up 5%"))
        assertEquals("My & paper", Parser.parse(rss(base), feed).title)
    }

    @Test fun datesInEveryStyle() {
        val t = Parser.time("Thu, 31 Dec 2026 21:22:00 +0000")
        for (s in listOf("Thu, 31 Dec 2026 21:22:00 GMT", "Thu, 31 Dec 2026 16:22:00 EST", "2026-12-31T21:22:00Z", "2026-12-31T16:22:00-05:00", "31 Dec 2026 21:22 Z")) assertEquals(s, t, Parser.time(s))
        assertNull(Parser.time("soon"))
        assertNull(Parser.time(""))
    }

    @Test fun atom() {
        val x = "<feed xmlns=\"a\"><title>BI</title><entry><title>Hi &#39;you&#39;</title><updated>2027-01-01T05:00:01Z</updated><id>https://b.com/id</id>" +
            "<link rel=\"replies\" href=\"https://b.com/no\"/><link href=\"https://b.com/story\"/>" +
            "<content type=\"html\">&lt;title&gt;no&lt;/title&gt;&lt;img src=&quot;https://i.b.com/p.jpg&quot;&gt;</content></entry></feed>"
        val s = Parser.parse(x, feed).stories.single()
        assertEquals("Hi 'you'", s.title)
        assertEquals("https://b.com/story", s.link)
        assertEquals("https://i.b.com/p.jpg", s.image)
    }

    @Test fun picksAUsefulPicture() {
        val thumbs = listOf(384, 144, 992, 608, 1600).joinToString("") { "<media:thumbnail url=\"https://s.com/$it.jpg\" width=\"$it\"/>" }
        assertEquals("https://s.com/608.jpg", one(base + thumbs).image)
        assertEquals("https://g.com/460", one("$base<media:content width=\"140\" type=\"image/jpeg\" url=\"https://g.com/140\"/><media:content width=\"460\" type=\"image/jpeg\" url=\"https://g.com/460\"/>").image)
    }

    @Test fun ignoresVideoAndTrackingPixels() {
        assertNull(one("$base<media:content medium=\"video\" url=\"https://v.com/a.m3u8\"/><enclosure type=\"audio/mpeg\" url=\"https://v.com/a.mp3\"/>").image)
        assertNull(one("$base<media:content url=\"https://link.theplatform.com/s/rksNhC\"/>").image)
        assertNull(one("$base<content:encoded><![CDATA[<img src='https://media.npr.org/include/images/tracking/npr-rss-pixel.png?story=1' />]]></content:encoded>").image)
    }

    @Test fun pictureInsideTheText() {
        val s = one("$base<description><![CDATA[<img src='https://i.cbc.ca/ais/1,2/full/max/0/default.jpg?im=Crop%2Crect' alt='x' width='620'/><p>a</p>]]></description>")
        assertEquals("https://i.cbc.ca/ais/1,2/full/780,/0/default.jpg?im=Crop%2Crect", Pictures.small(s.image!!))
        assertEquals("https://i.cbc.ca/ais/1,2/full/max/0/default.jpg?im=Crop%2Crect", Pictures.full(s.image!!))
    }

    @Test fun lighterCopies() {
        fun small(u: String) = Pictures.small(Pictures.lighter(u))
        assertEquals("https://ichef.bbci.co.uk/ace/standard/800/a.jpg", small("https://ichef.bbci.co.uk/ace/standard/240/a.jpg"))
        assertEquals("https://assets1.cbsnewsstatic.com/hub/i/r/2027/b6-59c8/x.jpg", small("https://assets1.cbsnewsstatic.com/hub/i/r/2027/b6-59c8/thumbnail/50x40/cf184d1c/x.jpg"))
        assertEquals("https://npr.brightspotcdn.com/dims3/crop/48x32+0+0/resize/800/quality/85/?url=a", small("https://npr.brightspotcdn.com/dims3/crop/48x32+0+0/resize/48x32!/quality/85/?url=a"))
        assertEquals("https://other.com/a.jpg", Pictures.lighter("https://other.com/a.jpg"))
        assertEquals("https://other.com/a.jpg", Pictures.full("https://other.com/a.jpg"))
    }

    @Test fun brokenStoriesAndPages() {
        assertTrue(Parser.parse(rss("<title>No link</title>"), feed).stories.isEmpty())
        assertEquals("https://a.com/g", one("<title>T</title><guid>https://a.com/g</guid>").link)
        assertTrue(Parser.parse(rss("<title>T</title><link>javascript:alert(1)</link>"), feed).stories.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { Parser.parse("<!doctype html><html><title>x</title></html>", feed) }
        assertEquals(2, Parser.parse("<rdf:RDF><channel><title>D</title></channel><item rdf:about=\"u\">$base</item><item rdf:about=\"v\">$base</item></rdf:RDF>", feed).stories.size)
    }

    @Test fun findsTheFeedOfASite() {
        val page = "<html><head><link rel=\"stylesheet\" href=\"/a.css\"><link rel='alternate' type='application/rss+xml' href='/feed/'></head></html>"
        assertEquals("https://site.com/feed/", Parser.feedIn(page, "https://site.com/news/"))
        assertNull(Parser.feedIn("<html></html>", "https://site.com/"))
    }

    @Test fun mergesNewestFirstWithoutCopies() {
        fun s(t: String, l: String, at: Long?, img: String? = null) = Story("f", "F", t, l, at, img)
        val list = merge(listOf(listOf(s("Old", "https://a/1", 10), s("Same title!", "https://a/2", 30)), listOf(s("Same title", "https://b/9", 20), s("Other", "https://a/1?utm=1", 5), s("Future", "https://a/3", 999, "p"))), 100)
        assertEquals(listOf("Future", "Same title!", "Old"), list.map { it.title })
        assertEquals(100L, list[0].time)
        assertEquals("p", lead(list.reversed())!!.image)
        assertEquals("Future", lead(list) { it == "p" }!!.title)
    }

    @Test fun settingsSurviveARestart() {
        val st = Story("f", "F", "T «é»", "https://a/1", 5, null)
        val s = Settings(Tab.Canada, setOf("a"), listOf(Feed("x.com/rss", "X", "Added by you", Tab.Global, true)), listOf(st), listOf("https://a/1"))
        assertEquals(s, Settings.from(s.toJson()))
        assertEquals(Loaded(7, listOf(st.copy(image = "i"))), Loaded.from(Loaded(7, listOf(st.copy(image = "i"))).toJson()))
        assertEquals(Settings(), Settings.from("{}"))
    }

    @Test fun builtInFeeds() {
        assertEquals(BUILT_IN.size, BUILT_IN.map { it.url }.toSet().size)
        for (t in Tab.entries) assertEquals(7, BUILT_IN.count { it.tab == t })
    }

    @Test fun ages() {
        val h = 3_600_000L
        assertEquals(listOf("Now", "5 min ago", "3 h ago", "Yesterday", "3 days ago"), listOf(0L, h / 12, 3 * h, 30 * h, 80 * h).map { age(0, it) })
    }
}
