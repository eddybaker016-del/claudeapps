package com.example.tournee

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

private val PHONE_NUMBER = Regex("""\+?\(?\d[\d\s().\u2010-\u2015-]*""")

/** The number itself, as the phone wants it: without the "poste 22" or second number written after it. */
fun dialable(number: String): String =
    PHONE_NUMBER.find(number)?.value.orEmpty().filter { it in '0'..'9' || it == '+' }

/** Sends a stop (or a whole block) to a real navigation app for the turn-by-turn driving. */
object Handoff {
    /**
     * The receipt's address (with postal code) is what's sent, so TomTom GO and Google Maps find the
     * house with their own address search, never our pin's coordinates. A pin placed from
     * OpenStreetMap can be a few houses off (TomTom then shows the neighbour's number) or, when the
     * address isn't on the map, only roughly placed.
     */
    private fun geo(s: Stop): Uri = when {
        // Address text only: with coordinates in the link, some apps go to the coordinates instead.
        s.street != null -> Uri.parse("geo:0,0?q=" + Uri.encode(s.fullAddress))
        else -> Uri.parse("geo:${s.lat},${s.lon}?q=${s.lat},${s.lon}(" + Uri.encode("Arrêt ${s.n}") + ")")
    }

    /** TomTom GO (any TomTom app that opens map points); otherwise Android asks which app to use. */
    fun tomtom(ctx: Context, s: Stop) {
        if (!s.hasPlace && s.street == null) return toast(ctx, "Pas d'adresse pour cet arrêt.")
        val intent = Intent(Intent.ACTION_VIEW, geo(s)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tomtom = ctx.packageManager.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName }
            .firstOrNull { it.contains("tomtom", ignoreCase = true) }
        if (tomtom != null) {
            start(ctx, Intent(intent).setPackage(tomtom))
        } else {
            toast(ctx, "TomTom GO n'est pas installé : choisissez une autre app.")
            start(ctx, Intent.createChooser(intent, "Naviguer avec").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun place(s: Stop): String = if (s.street != null) s.fullAddress else "${s.lat},${s.lon}"

    fun google(ctx: Context, s: Stop) {
        if (!s.hasPlace && s.street == null) return toast(ctx, "Pas d'adresse pour cet arrêt.")
        googleDir(ctx, listOf(s))
    }

    /** All the given stops in one Google Maps itinerary (Google takes up to 9 stops plus the destination). */
    fun googleBlock(ctx: Context, stops: List<Stop>) {
        val usable = stops.filter { it.hasPlace || it.street != null }
        if (usable.isEmpty()) return toast(ctx, "Aucun arrêt avec adresse dans ce bloc.")
        if (usable.size > 10) toast(ctx, "Google Maps prend 10 arrêts : les 10 premiers sont envoyés.")
        googleDir(ctx, usable.take(10))
    }

    private fun googleDir(ctx: Context, stops: List<Stop>) {
        val dest = Uri.encode(place(stops.last()))
        val via = stops.dropLast(1).joinToString("|") { place(it) }
        val url = "https://www.google.com/maps/dir/?api=1&travelmode=driving&destination=$dest" +
            if (via.isEmpty()) "" else "&waypoints=" + Uri.encode(via)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val withApp = Intent(intent).setPackage("com.google.android.apps.maps")
        if (withApp.resolveActivity(ctx.packageManager) != null) start(ctx, withApp) else start(ctx, intent)
    }

    fun copy(ctx: Context, text: String) {
        if (text.isBlank()) return
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Adresse", text))
        toast(ctx, "Adresse copiée")
    }

    /** Opens the phone's dialer with this number. */
    fun call(ctx: Context, number: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + dialable(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(ctx, "Aucune app pour téléphoner.")
        }
    }

    /** Opens the messages app on a new message to this number. Nothing is sent. */
    fun text(ctx: Context, number: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + dialable(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(ctx, "Aucune app pour les messages.")
        }
    }

    private fun start(ctx: Context, intent: Intent) {
        try {
            ctx.startActivity(intent)
        } catch (e: Exception) {
            toast(ctx, "Aucune app de navigation trouvée.")
        }
    }

    private fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}
