package com.example.news

enum class Tab(val label: String) { Economy("Economy"), Canada("Canada & Québec"), Usa("USA"), Global("Global") }

/** [url] has no https:// in front; it also identifies the feed in what the app saves. */
data class Feed(val url: String, val name: String, val note: String, val tab: Tab, val mine: Boolean = false)

private fun tab(t: Tab, vararg f: Triple<String, String, String>) = f.map { Feed(it.third, it.first, it.second, t) }

/** Every address here was opened and read on January 1, 2027. */
val BUILT_IN: List<Feed> =
    tab(
        Tab.Economy,
        Triple("WSJ Markets", "Full articles need a subscription", "feeds.content.dowjones.io/public/rss/RSSMarketsMain"),
        Triple("Financial Post", "Canadian business", "financialpost.com/feed"),
        Triple("CNBC", "Markets and business, no pictures", "www.cnbc.com/id/100003114/device/rss/rss.html"),
        Triple("MarketWatch", "Markets and personal money", "feeds.content.dowjones.io/public/rss/mw_topstories"),
        Triple("Business Insider", "Business and work life", "feeds.businessinsider.com/custom/all"),
        Triple("BBC Business", "World business", "feeds.bbci.co.uk/news/business/rss.xml"),
        Triple("La Presse Économie", "In French", "www.lapresse.ca/affaires/economie/rss"),
    ) + tab(
        Tab.Canada,
        Triple("La Presse", "In French", "www.lapresse.ca/actualites/rss"),
        Triple("Radio-Canada", "In French", "ici.radio-canada.ca/info/rss/info"),
        Triple("Journal de Montréal", "In French", "www.journaldemontreal.com/actualite/rss.xml"),
        Triple("Global News Montréal", "Montréal and Québec", "globalnews.ca/montreal/feed/"),
        Triple("CBC News", "Canada", "www.cbc.ca/webfeed/rss/rss-canada"),
        Triple("Global News", "Canada and world", "globalnews.ca/feed/"),
        Triple("CTV News", "Canada", "www.ctvnews.ca/arc/outboundfeeds/rss/category/canada/?outputType=xml"),
    ) + tab(
        Tab.Usa,
        Triple("NBC News", "Top stories", "feeds.nbcnews.com/nbcnews/public/news"),
        Triple("CBS News", "Top stories", "www.cbsnews.com/feeds/rss/main.rss"),
        Triple("ABC News", "Top stories", "abcnews.com/abcnews/topstories"),
        Triple("Fox News", "Latest stories", "moxie.foxnews.com/google-publisher/latest.xml"),
        Triple("NPR", "Public radio", "feeds.npr.org/1001/rss.xml"),
        Triple("PBS News", "Public television", "www.pbs.org/newshour/feeds/rss/headlines"),
        Triple("New York Times", "Full articles need a subscription", "rss.nytimes.com/services/xml/rss/nyt/HomePage.xml"),
    ) + tab(
        Tab.Global,
        Triple("BBC World", "World news", "feeds.bbci.co.uk/news/world/rss.xml"),
        Triple("Al Jazeera", "World news, no pictures", "www.aljazeera.com/xml/rss/all.xml"),
        Triple("Sky News World", "World news", "feeds.skynews.com/feeds/rss/world.xml"),
        Triple("The Guardian World", "World news", "www.theguardian.com/world/rss"),
        Triple("DW News", "World news, no pictures", "rss.dw.com/rdf/rss-en-top"),
        Triple("France 24", "World news in English", "www.france24.com/en/rss"),
        Triple("NYT World", "Full articles need a subscription", "rss.nytimes.com/services/xml/rss/nyt/World.xml"),
    )
