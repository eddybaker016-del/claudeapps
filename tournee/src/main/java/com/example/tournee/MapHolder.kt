package com.example.tournee

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** A stop's pin on the map: its number in a circle of the block's colour (green once delivered). */
data class MapPin(
    val n: Int,
    val lat: Double,
    val lon: Double,
    val color: Int,
    val approx: Boolean,
    val selected: Boolean,
    /** Number shown in the pin: 1, 2, 3… within its time block. */
    val label: String = n.toString(),
)

/** The day's road in three parts, each a list of [lat, lon] lines: already driven, to the next client, and the rest. */
data class RouteLines(val past: List<List<DoubleArray>>, val next: List<List<DoubleArray>>, val rest: List<List<DoubleArray>>)

/**
 * The map. Without a TomTom key it uses OpenFreeMap (free, no key). Once a key is entered
 * in Settings it switches to TomTom's own map. Pins and the route are drawn on top.
 */
class MapHolder(ctx: Context) {
    val map: MapView
    private var m: MapLibreMap? = null
    private var style: Style? = null
    private var tomtomKey: String = ""
    private val dp = ctx.resources.displayMetrics.density
    private val images = HashSet<String>()

    private var pins: List<MapPin> = emptyList()
    private var route: RouteLines? = null
    private var pendingFit: List<MapPin>? = null

    var onPinTapped: (Int) -> Unit = {}

    init {
        MapLibre.getInstance(ctx)
        map = MapView(ctx)
        map.getMapAsync { mm ->
            m = mm
            mm.uiSettings.isLogoEnabled = false
            mm.uiSettings.isRotateGesturesEnabled = false
            mm.uiSettings.isTiltGesturesEnabled = false
            mm.uiSettings.attributionGravity = Gravity.BOTTOM or Gravity.START
            mm.uiSettings.compassGravity = Gravity.TOP or Gravity.END
            // Saguenay–Lac-Saint-Jean until a tour is loaded.
            mm.cameraPosition = CameraPosition.Builder().target(LatLng(48.45, -71.6)).zoom(7.5).build()
            mm.addOnMapClickListener { ll ->
                val pt = mm.projection.toScreenLocation(ll)
                val box = RectF(pt.x - 16 * dp, pt.y - 16 * dp, pt.x + 16 * dp, pt.y + 16 * dp)
                val n = mm.queryRenderedFeatures(box, "pins").firstOrNull()?.getNumberProperty("n")?.toInt()
                if (n != null) onPinTapped(n)
                n != null
            }
            applyStyle()
        }
    }

    /** Switches between the free map and TomTom's map when the key changes. */
    fun setTomtomKey(key: String) {
        if (key == tomtomKey) return
        tomtomKey = key
        applyStyle()
    }

    private fun applyStyle() {
        val mm = m ?: return
        style = null
        images.clear()
        val b = if (tomtomKey.isBlank()) Style.Builder().fromUri(FREE_STYLE) else Style.Builder().fromJson(tomtomStyle(tomtomKey))
        mm.setStyle(b) { s -> onStyle(mm, s) }
    }

    private fun tomtomStyle(key: String): String {
        val tile = "https://api.tomtom.com/map/1/tile/basic/main/{z}/{x}/{y}.png?tileSize=512&key=$key"
        return JSONObject()
            .put("version", 8)
            .put("sources", JSONObject().put("tomtom", JSONObject()
                .put("type", "raster")
                .put("tiles", JSONArray().put(tile))
                .put("tileSize", 512)
                .put("maxzoom", 22)
                .put("attribution", "© TomTom")))
            .put("layers", JSONArray().put(JSONObject().put("id", "tomtom").put("type", "raster").put("source", "tomtom")))
            .toString()
    }

    private fun onStyle(mm: MapLibreMap, s: Style) {
        style = s
        for (id in listOf("past", "rest", "next", "order", "pins")) s.addSource(GeoJsonSource(id, FeatureCollection.fromFeatures(emptyList())))
        // Without a computed truck route: a thin dashed line in stop order (not the real roads).
        s.addLayer(LineLayer("order", "order").withProperties(
            lineColor("#5C6168"), lineWidth(2f), lineOpacity(0.8f), lineDasharray(arrayOf(2f, 2f)),
        ))
        fun road(id: String, color: String, width: Float, casing: Float) {
            s.addLayer(LineLayer("$id-casing", id).withProperties(
                lineColor("#FFFFFF"), lineWidth(casing), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ))
            s.addLayer(LineLayer(id, id).withProperties(
                lineColor(color), lineWidth(width), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ))
        }
        // The road to the next client stands out; what's already driven fades.
        road("past", "#9AA5A0", 3f, 5f)
        road("rest", "#7DA3D6", 4f, 7f)
        road("next", "#1557B0", 7f, 11f)
        s.addLayer(SymbolLayer("pins", "pins").withProperties(
            iconImage(Expression.get("icon")),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            symbolSortKey(Expression.get("z")),
        ))
        draw()
        pendingFit?.let { fit(it) }
    }

    fun show(pins: List<MapPin>, route: RouteLines?) {
        this.pins = pins
        this.route = route
        draw()
    }

    private fun draw() {
        val s = style ?: return
        val features = pins.map { p ->
            val key = "pin-${p.label}-${Integer.toHexString(p.color)}-${p.approx}-${p.selected}"
            if (images.add(key)) s.addImage(key, pinBitmap(p.label, p.color, p.approx, p.selected))
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                addStringProperty("icon", key)
                addNumberProperty("n", p.n)
                // The stop in the card is drawn on top of the others.
                addNumberProperty("z", if (p.selected) 1000 else p.n)
            }
        }
        s.getSourceAs<GeoJsonSource>("pins")?.setGeoJson(FeatureCollection.fromFeatures(features))
        val r = route
        fun lines(id: String, legs: List<List<DoubleArray>>?) {
            s.getSourceAs<GeoJsonSource>(id)?.setGeoJson(FeatureCollection.fromFeatures(
                legs.orEmpty().filter { it.size >= 2 }.map { leg ->
                    Feature.fromGeometry(LineString.fromLngLats(leg.map { Point.fromLngLat(it[1], it[0]) }))
                },
            ))
        }
        lines("past", r?.past)
        lines("rest", r?.rest)
        lines("next", r?.next)
        val order = if (r == null && pins.size >= 2) {
            listOf(Feature.fromGeometry(LineString.fromLngLats(pins.map { Point.fromLngLat(it.lon, it.lat) })))
        } else emptyList()
        s.getSourceAs<GeoJsonSource>("order")?.setGeoJson(FeatureCollection.fromFeatures(order))
    }

    /** Frames these pins on screen. */
    fun fit(pins: List<MapPin>) {
        val mm = m
        if (mm == null || style == null) {
            pendingFit = pins
            return
        }
        pendingFit = null
        if (pins.isEmpty()) return
        if (pins.size == 1) {
            mm.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(pins[0].lat, pins[0].lon), 14.0), 600)
            return
        }
        val b = LatLngBounds.Builder()
        pins.forEach { b.include(LatLng(it.lat, it.lon)) }
        val pad = (48 * dp).toInt()
        try {
            mm.easeCamera(CameraUpdateFactory.newLatLngBounds(b.build(), pad, pad, pad, pad), 600)
        } catch (e: Exception) {
            // All pins on the same spot.
            mm.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(pins[0].lat, pins[0].lon), 14.0), 600)
        }
    }

    fun flyTo(lat: Double, lon: Double) {
        val mm = m ?: return
        val zoom = maxOf(mm.cameraPosition.zoom, 13.0)
        mm.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), zoom), 500)
    }

    /** Moves the map to a stop without changing the zoom. */
    fun panTo(lat: Double, lon: Double) {
        m?.easeCamera(CameraUpdateFactory.newLatLng(LatLng(lat, lon)), 400)
    }

    private fun pinBitmap(label: String, color: Int, approx: Boolean, selected: Boolean): Bitmap {
        val size = ((if (selected) 40 else 30) * dp).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (selected) {
            // The stop in the card: a dark ring around a bigger pin.
            paint.color = 0xFF15171A.toInt()
            c.drawCircle(r, r, r - 1, paint)
            paint.color = 0xFFFFFFFF.toInt()
            c.drawCircle(r, r, r - 3.5f * dp, paint)
            paint.color = color
            c.drawCircle(r, r, r - 6f * dp, paint)
        } else {
            paint.color = if (approx) 0xFF15171A.toInt() else 0xFFFFFFFF.toInt()
            c.drawCircle(r, r, r - 1, paint)
            paint.color = color
            c.drawCircle(r, r, r - 3.5f * dp, paint)
        }
        paint.color = if (color == ORANGE_PIN) 0xFF1B1200.toInt() else 0xFFFFFFFF.toInt() // white on orange is hard to read
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = (if (label.length > 2) 10.5f else 12.5f) * dp * (if (selected) 1.25f else 1f)
        val y = r - (paint.descent() + paint.ascent()) / 2
        c.drawText(label, r, y, paint)
        return bmp
    }

    fun onCreate(b: Bundle?) = map.onCreate(b)
    fun onStart() = map.onStart()
    fun onResume() = map.onResume()
    fun onPause() = map.onPause()
    fun onStop() = map.onStop()
    fun onLowMemory() = map.onLowMemory()
    fun onDestroy() = map.onDestroy()
    fun onSaveInstanceState(b: Bundle) = map.onSaveInstanceState(b)

    companion object {
        private const val ORANGE_PIN = 0xFFF28C28.toInt()
        const val FREE_STYLE = "https://tiles.openfreemap.org/styles/liberty"
    }
}
