package com.example.tournee

import android.content.Context
import org.json.JSONObject

/** The truck, for TomTom's truck route. Metres and kilograms; blank = not given. */
data class Truck(
    val height: Double? = null,
    val width: Double? = null,
    val length: Double? = null,
    val weight: Double? = null,
    val axleWeight: Double? = null,
    val axles: Int? = null,
) {
    val isEmpty get() = listOf(height, width, length, weight, axleWeight, axles).all { it == null }
}

/** Everything the app keeps on the phone. The keys stay here, never in the code. */
object Store {
    private fun p(ctx: Context) = ctx.getSharedPreferences("tournee", Context.MODE_PRIVATE)

    fun tourText(ctx: Context): String? = p(ctx).getString("tour", null)
    fun tourName(ctx: Context): String? = p(ctx).getString("tourName", null)
    fun saveTour(ctx: Context, name: String, text: String) {
        p(ctx).edit().putString("tour", text).putString("tourName", name).apply()
    }

    /** The newest tour file seen in the repo; a newer one opens by itself. */
    fun newestSeen(ctx: Context): String? = p(ctx).getString("newestSeen", null)
    fun setNewestSeen(ctx: Context, name: String) = p(ctx).edit().putString("newestSeen", name).apply()

    /** Delivered stops of a tour: stop n° -> time it was marked delivered. */
    fun done(ctx: Context, tourId: String): Map<Int, Long> {
        val j = try { JSONObject(p(ctx).getString("done_$tourId", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        return j.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to j.getLong(k) } }.toMap()
    }

    fun setDone(ctx: Context, tourId: String, n: Int, at: Long?): Map<Int, Long> {
        val m = done(ctx, tourId).toMutableMap()
        if (at == null) m.remove(n) else m[n] = at
        val j = JSONObject()
        m.forEach { (k, v) -> j.put(k.toString(), v) }
        p(ctx).edit().putString("done_$tourId", j.toString()).apply()
        return m
    }

    /** A GitHub token typed here; normally empty because RoadTrace lends its own. */
    fun token(ctx: Context): String = p(ctx).getString("token", "") ?: ""
    fun setToken(ctx: Context, t: String) = p(ctx).edit().putString("token", t.trim()).apply()

    fun tomtomKey(ctx: Context): String = p(ctx).getString("tomtomKey", "") ?: ""
    fun setTomtomKey(ctx: Context, k: String) = p(ctx).edit().putString("tomtomKey", k.trim()).apply()

    fun truck(ctx: Context): Truck {
        val s = p(ctx)
        fun d(k: String) = s.getString(k, null)?.toDoubleOrNull()
        return Truck(d("tHeight"), d("tWidth"), d("tLength"), d("tWeight"), d("tAxleWeight"), s.getString("tAxles", null)?.toIntOrNull())
    }

    fun setTruck(ctx: Context, t: Truck) {
        p(ctx).edit()
            .putString("tHeight", t.height?.toString())
            .putString("tWidth", t.width?.toString())
            .putString("tLength", t.length?.toString())
            .putString("tWeight", t.weight?.toString())
            .putString("tAxleWeight", t.axleWeight?.toString())
            .putString("tAxles", t.axles?.toString())
            .apply()
    }
}
