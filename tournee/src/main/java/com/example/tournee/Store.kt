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
    /** km/h. */
    val maxSpeed: Int? = null,
) {
    val isEmpty get() = listOf(height, width, length, weight, axleWeight, axles, maxSpeed).all { it == null }

    companion object {
        /** Eddy's truck, as set in his TomTom GO (2026-12-17): 9.15 × 2.60 × 3.60 m, 8.85 t, 6.68 t per axle, 100 km/h. */
        val EDDY = Truck(height = 3.60, width = 2.60, length = 9.15, weight = 8850.0, axleWeight = 6680.0, maxSpeed = 100)
    }
}

/** Everything the app keeps on the phone. The keys stay here, never in the code. */
object Store {
    private fun p(ctx: Context) = ctx.getSharedPreferences("tournee", Context.MODE_PRIVATE)

    fun tourText(ctx: Context): String? = p(ctx).getString("tour", null)
    fun tourName(ctx: Context): String? = p(ctx).getString("tourName", null)
    fun saveTour(ctx: Context, name: String, text: String) {
        p(ctx).edit().putString("tour", text).putString("tourName", name).apply()
    }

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

    fun tomtomKey(ctx: Context): String = p(ctx).getString("tomtomKey", "") ?: ""
    fun setTomtomKey(ctx: Context, k: String) = p(ctx).edit().putString("tomtomKey", k.trim()).apply()

    /** Eddy's truck until the measurements are changed in Réglages. */
    fun truck(ctx: Context): Truck {
        val s = p(ctx)
        if (!s.getBoolean("truckSaved", false)) return Truck.EDDY
        fun d(k: String) = s.getString(k, null)?.toDoubleOrNull()
        return Truck(
            d("tHeight"), d("tWidth"), d("tLength"), d("tWeight"), d("tAxleWeight"),
            s.getString("tAxles", null)?.toIntOrNull(), s.getString("tMaxSpeed", null)?.toIntOrNull(),
        )
    }

    fun setTruck(ctx: Context, t: Truck) {
        p(ctx).edit()
            .putString("tHeight", t.height?.toString())
            .putString("tWidth", t.width?.toString())
            .putString("tLength", t.length?.toString())
            .putString("tWeight", t.weight?.toString())
            .putString("tAxleWeight", t.axleWeight?.toString())
            .putString("tAxles", t.axles?.toString())
            .putString("tMaxSpeed", t.maxSpeed?.toString())
            .putBoolean("truckSaved", true)
            .apply()
    }
}
