package com.example.tournee

import android.content.Context
import org.json.JSONArray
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

    /** Takes the open tour off the phone. Its Livré times stay, in case it is opened again. */
    fun removeTour(ctx: Context) {
        p(ctx).edit().remove("tour").remove("tourName").apply()
    }

    /** Tours removed by hand: they don't come back by themselves, only from "Tournées en ligne" or a file. */
    fun removed(ctx: Context): Set<String> = p(ctx).getStringSet("removed", null)?.toSet() ?: emptySet()
    fun setRemoved(ctx: Context, tourId: String, on: Boolean) {
        val ids = removed(ctx)
        p(ctx).edit().putStringSet("removed", if (on) ids + tourId else ids - tourId).apply()
    }

    /** Delivered stops of a tour: stop n° -> time it was marked delivered. */
    fun done(ctx: Context, tourId: String): Map<Int, Long> {
        val j = try { JSONObject(p(ctx).getString("done_$tourId", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        return j.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to j.getLong(k) } }.toMap()
    }

    /** Every stop of this tour was delivered, as it was when last opened here. */
    fun isFinished(ctx: Context, tourId: String): Boolean {
        val stops = stopKeys(ctx, tourId)?.keys ?: return false
        return stops.isNotEmpty() && done(ctx, tourId).keys.containsAll(stops)
    }

    fun setDone(ctx: Context, tourId: String, n: Int, at: Long?): Map<Int, Long> {
        val m = done(ctx, tourId).toMutableMap()
        if (at == null) m.remove(n) else m[n] = at
        val j = JSONObject()
        m.forEach { (k, v) -> j.put(k.toString(), v) }
        p(ctx).edit().putString("done_$tourId", j.toString()).apply()
        return m
    }

    /** Replaces all the Livré times of a tour (after a correction moved its stop numbers). */
    fun setAllDone(ctx: Context, tourId: String, done: Map<Int, Long>) {
        val j = JSONObject()
        done.forEach { (k, v) -> j.put(k.toString(), v) }
        p(ctx).edit().putString("done_$tourId", j.toString()).apply()
    }

    /** Which client each stop n° was when the tour was last opened, to carry Livré over to a corrected version. */
    fun stopKeys(ctx: Context, tourId: String): Map<Int, StopKey>? = try {
        p(ctx).getString("stops_$tourId", null)?.let { JSONObject(it) }?.let { j ->
            j.keys().asSequence().associate { n ->
                val a = j.getJSONArray(n)
                n.toInt() to StopKey(a.getString(0), if (a.isNull(1)) null else a.getString(1), a.getString(2))
            }
        }
    } catch (e: Exception) {
        null
    }

    fun saveStopKeys(ctx: Context, tourId: String, keys: Map<Int, StopKey>) {
        val j = JSONObject()
        keys.forEach { (n, k) -> j.put(n.toString(), JSONArray().put(k.client).put(k.street ?: JSONObject.NULL).put(k.day)) }
        p(ctx).edit().putString("stops_$tourId", j.toString()).apply()
    }

    /** The GitHub key (the same as the gallery's), to get tours and ask for one. */
    fun githubKey(ctx: Context): String = p(ctx).getString("githubKey", "") ?: ""
    fun setGithubKey(ctx: Context, k: String) = p(ctx).edit().putString("githubKey", Cloud.cleanKey(k)).apply()

    /** contacts.json as last downloaded, so the phone button works without network. */
    fun contacts(ctx: Context): String? = p(ctx).getString("contacts", null)
    fun setContacts(ctx: Context, text: String?) = p(ctx).edit().putString("contacts", text).apply()

    /** The tour or expense report request Claude hasn't answered yet: its tag and when it was sent. */
    fun request(ctx: Context): Pair<String, Long>? =
        p(ctx).getString("request", null)?.let { it to p(ctx).getLong("requestAt", 0) }
    fun setRequest(ctx: Context, tag: String?) =
        p(ctx).edit().putString("request", tag).putLong("requestAt", System.currentTimeMillis()).apply()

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
