package com.example.approw.allapps

import android.content.pm.ApplicationInfo

/** First guess at where an app belongs: well-known apps by name, then what the app tells Android about itself. */
object Guess {
    private val KNOWN = listOf(
        "social" to listOf(
            "com.whatsapp", "com.facebook.", "com.instagram.", "org.telegram.", "com.snapchat.", "com.discord",
            "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.google.android.dialer",
            "com.samsung.android.dialer", "com.samsung.android.app.contacts", "com.google.android.contacts",
            "com.google.android.gm", "com.samsung.android.email.", "com.microsoft.office.outlook", "org.thoughtcrime.securesms",
            "com.viber.", "com.skype.", "com.twitter.android", "com.linkedin.", "com.reddit.", "com.zhiliaoapp.musically",
        ),
        "work" to listOf(
            "com.google.android.apps.docs", "com.google.android.calendar", "com.samsung.android.calendar",
            "com.google.android.keep", "com.samsung.android.app.notes", "com.sec.android.app.myfiles",
            "com.google.android.apps.nbu.files", "com.microsoft.", "com.adobe.reader", "com.anthropic.claude",
            "com.openai.chatgpt", "com.geotab.", "com.example.tournee", "com.example.safenotes",
        ),
        "media" to listOf(
            "com.google.android.apps.photos", "com.sec.android.gallery3d", "com.sec.android.app.camera",
            "com.google.android.youtube", "com.netflix.", "com.amazon.avod", "com.disney.", "com.samsung.android.video",
            "com.example.photos", "com.example.dashcam",
        ),
        "music" to listOf(
            "com.google.android.apps.youtube.music", "com.spotify.", "com.sec.android.app.music", "com.sec.android.app.voicenote",
        ),
        "maps" to listOf("com.google.android.apps.maps", "com.waze", "com.ubercab", "com.example.roadtrace"),
        "tools" to listOf(
            "com.android.settings", "com.android.vending", "com.sec.android.app.samsungapps", "com.sec.android.app.clockpackage",
            "com.google.android.deskclock", "com.sec.android.app.popupcalculator", "com.google.android.calculator",
            "com.samsung.android.lool", "com.samsung.android.goodlock", "com.sec.android.easyMover", "com.example.approw",
            "com.samsung.android.app.tips", "com.google.android.apps.chromecast.app",
        ),
    )

    // The longest match wins, so YouTube Music isn't taken for YouTube.
    private val byLength = KNOWN.flatMap { (id, list) -> list.map { it to id } }.sortedByDescending { it.first.length }

    fun of(pkg: String, androidCategory: Int): String =
        byLength.firstOrNull { (p, _) -> if (p.endsWith(".")) pkg.startsWith(p) else pkg == p || pkg.startsWith("$p.") }?.second
            ?: when (androidCategory) {
                ApplicationInfo.CATEGORY_GAME -> "games"
                ApplicationInfo.CATEGORY_AUDIO -> "music"
                ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> "media"
                ApplicationInfo.CATEGORY_SOCIAL -> "social"
                ApplicationInfo.CATEGORY_NEWS -> "news"
                ApplicationInfo.CATEGORY_MAPS -> "maps"
                ApplicationInfo.CATEGORY_PRODUCTIVITY -> "work"
                else -> AllAppsCfg.OTHER
            }
}
