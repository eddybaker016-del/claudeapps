package com.example.tournee

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class RouteError(msg: String) : Exception(msg)

data class TruckRoute(
    /** One line per leg (stop to stop), as [lat, lon] points. */
    val legs: List<List<DoubleArray>>,
    val meters: Int,
    val seconds: Int,
    /** Driving time of each leg (stop to next stop), in seconds. */
    val legSeconds: List<Int>,
)

/**
 * TomTom's truck route (Routing API, travelMode=truck): the road a truck of this size and
 * weight may take through the stops, in order. Only the app calls it, with the key typed in Settings.
 */
object Routing {
    /** With [live], the drive starts now and counts the traffic TomTom sees at this moment. */
    suspend fun truckRoute(key: String, truck: Truck, points: List<DoubleArray>, live: Boolean = false): TruckRoute = withContext(Dispatchers.IO) {
        require(points.size >= 2) { "Il faut au moins deux arrêts placés sur la carte." }
        val locs = points.take(150).joinToString(":") { "${it[0]},${it[1]}" }
        val q = StringBuilder("key=" + URLEncoder.encode(key, "UTF-8"))
        q.append("&travelMode=truck&vehicleCommercial=true&routeType=fastest&traffic=$live&computeBestOrder=false")
        truck.height?.let { q.append("&vehicleHeight=$it") }
        truck.width?.let { q.append("&vehicleWidth=$it") }
        truck.length?.let { q.append("&vehicleLength=$it") }
        truck.weight?.let { q.append("&vehicleWeight=${it.toInt()}") }
        truck.axleWeight?.let { q.append("&vehicleAxleWeight=${it.toInt()}") }
        truck.axles?.let { q.append("&vehicleNumberOfAxles=$it") }
        truck.maxSpeed?.let { q.append("&vehicleMaxSpeed=$it") }
        val conn = URL("https://api.tomtom.com/routing/1/calculateRoute/$locs/json?$q").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            val code = try { conn.responseCode } catch (e: java.io.IOException) { throw RouteError("Pas de connexion pour calculer le trajet.") }
            if (code == 403 || code == 401) throw RouteError("TomTom refuse la clé. Vérifiez-la dans les réglages.")
            if (code !in 200..299) {
                val why = try { JSONObject(conn.errorStream.bufferedReader().readText()).optJSONObject("error")?.optString("description") } catch (e: Exception) { null }
                throw RouteError("TomTom n'a pas trouvé de trajet camion" + (why?.let { " : $it" } ?: " ($code)."))
            }
            val route = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("routes").getJSONObject(0)
            val sum = route.getJSONObject("summary")
            val legsJ = route.getJSONArray("legs")
            val legs = (0 until legsJ.length()).map { i ->
                val pts = legsJ.getJSONObject(i).getJSONArray("points")
                (0 until pts.length()).map { k ->
                    val p = pts.getJSONObject(k)
                    doubleArrayOf(p.getDouble("latitude"), p.getDouble("longitude"))
                }
            }
            val legSeconds = (0 until legsJ.length()).map { i ->
                legsJ.getJSONObject(i).optJSONObject("summary")?.optInt("travelTimeInSeconds") ?: 0
            }
            TruckRoute(legs, sum.optInt("lengthInMeters"), sum.optInt("travelTimeInSeconds"), legSeconds)
        } finally {
            conn.disconnect()
        }
    }
}
