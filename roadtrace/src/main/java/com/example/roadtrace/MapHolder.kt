package com.example.roadtrace

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.Gravity
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolPlacement
import org.maplibre.android.style.layers.PropertyFactory.symbolSpacing
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textMaxWidth
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

val OPTION_COLORS = intArrayOf(0xFFFF9800.toInt(), 0xFF9C27B0.toInt(), 0xFF00ACC1.toInt())
val OPTION_NAMES = listOf("Orange", "Purple", "Blue")
private const val RED = "#E53935"

private class CityLook(val fromZoom: Float, val small: Float, val big: Float)

/** Sizes and zoom levels of the map's own names, so a red name takes the place of the black one exactly. */
private val CITY_LOOKS = mapOf(
    "city" to CityLook(3f, 13f, 18f),
    "town" to CityLook(6f, 12f, 14f),
    "village" to CityLook(9f, 10f, 12f),
)

/**
 * The map: OpenFreeMap's "Positron" style (free, no account, no key, no limits),
 * a quiet grey vector map like Google's, sharp at every zoom, and it can tilt in 3D.
 * The app draws the red streets, arrows, unsure gaps and pins on top.
 */
class MapHolder(ctx: Context) {
    val map: MapView
    private var mapLibre: MapLibreMap? = null
    private var style: Style? = null
    private var pending: MapData? = null
    private var pendingLive: List<DoubleArray>? = null
    private var wantLocation = false
    private var following = false
    private val app = ctx.applicationContext
    private val dp = ctx.resources.displayMetrics.density
    private val pinImages = HashSet<String>()

    var onGapTapped: (UnsureGap) -> Unit = {}
    var onPinTapped: (String) -> Unit = {}
    var onLongPress: (GeoPoint) -> Unit = {}
    var onPinLongPressed: (String) -> Unit = {}
    /** A red city name was tapped (its OpenStreetMap id). */
    var onCityTapped: (Long) -> Unit = {}
    /** Any other city, town or village name on the map was tapped. */
    var onPlaceTapped: (name: String, at: GeoPoint) -> Unit = { _, _ -> }
    /** A tap on the map that hit nothing (closes the pin card). */
    var onEmptyTap: () -> Unit = {}
    /** The camera moved, so anything pinned to a map spot must move too. */
    var onCameraMove: () -> Unit = {}
    private var gapsByKey: Map<String, UnsureGap> = emptyMap()

    init {
        MapLibre.getInstance(ctx)
        map = MapView(ctx)
        map.getMapAsync { m ->
            mapLibre = m
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.attributionGravity = Gravity.TOP or Gravity.START
            m.uiSettings.setAttributionMargins((8 * dp).toInt(), (64 * dp).toInt(), 0, 0)
            m.uiSettings.compassGravity = Gravity.TOP or Gravity.END
            m.uiSettings.setCompassMargins(0, (110 * dp).toInt(), (16 * dp).toInt(), 0)
            m.cameraPosition = CameraPosition.Builder().target(LatLng(45.5017, -73.5673)).zoom(13.0).build()
            m.setStyle(Style.Builder().fromUri(STYLE_URL)) { s -> onStyle(m, s) }
            m.addOnMapClickListener { ll -> tap(m, ll) }
            m.addOnMapLongClickListener { ll ->
                val pin = pinAt(m, ll)
                if (pin != null) onPinLongPressed(pin) else onLongPress(GeoPoint(ll.latitude, ll.longitude))
                true
            }
            m.addOnCameraMoveListener { onCameraMove() }
            m.addOnCameraIdleListener { onCameraMove() }
        }
        try {
            // Keep plenty of the map on the phone, so places already seen show with no signal.
            OfflineManager.getInstance(ctx).setMaximumAmbientCacheSize(
                300L * 1024 * 1024,
                object : OfflineManager.FileSourceCallback {
                    override fun onSuccess() {}
                    override fun onError(message: String) {}
                },
            )
        } catch (e: Exception) {
        }
    }

    private fun onStyle(m: MapLibreMap, s: Style) {
        style = s
        s.addImage("arrow", arrowBitmap((14 * dp).toInt()))
        s.addImage("pin-search", searchPinBitmap((44 * dp).toInt()))
        s.addImage("pin-plain", plainPinBitmap((26 * dp).toInt()))
        // The map's own name layers, to know when one of those names is tapped.
        placeLayers = s.layers.filterIsInstance<SymbolLayer>().filter { it.sourceLayer == "place" }.map { it.id }.toTypedArray()
        for (id in listOf("city-edge", "waiting", "red", "gaps", "live", "cities", "pins", "search-pin")) {
            s.addSource(GeoJsonSource(id, FeatureCollection.fromFeatures(emptyList())))
        }
        // The border of the tapped city, under the streets.
        s.addLayer(LineLayer("city-edge", "city-edge").withProperties(
            lineColor("#8E1B1B"), lineWidth(2.5f), lineDasharray(arrayOf(2.5f, 1.5f)),
            lineJoin(Property.LINE_JOIN_ROUND),
        ))
        s.addLayer(LineLayer("waiting", "waiting").withProperties(
            lineColor("#7A8A99"), lineWidth(2f), lineOpacity(0.7f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ))
        // Every red street is drawn the same: one colour, one width, rounded corners.
        s.addLayer(LineLayer("red", "red").withProperties(
            lineColor(RED), lineWidth(5f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ))
        // Small white arrows along the red streets, pointing the way they were first driven.
        s.addLayer(SymbolLayer("arrows", "red").withProperties(
            symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
            symbolSpacing(140f),
            iconImage("arrow"),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
        ).apply { minZoom = 14f })
        s.addLayer(LineLayer("gaps", "gaps").withProperties(
            lineColor(Expression.get("color")), lineWidth(5f), lineDasharray(arrayOf(1.5f, 1.2f)),
            lineCap(Property.LINE_CAP_BUTT),
        ))
        s.addLayer(LineLayer("live", "live").withProperties(
            lineColor("#2979FF"), lineWidth(4f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ))
        // Visited cities: the same name in red, on top of the map's black one. The map places
        // names from the top layer down and hides any that would overlap, so the black one goes.
        for ((kind, look) in CITY_LOOKS) {
            s.addLayer(SymbolLayer("cities-$kind", "cities").withProperties(
                textField(Expression.get("name")),
                textFont(arrayOf("Noto Sans Bold")),
                textSize(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(7, look.small), Expression.stop(11, look.big),
                    ),
                ),
                textMaxWidth(8f),
                textAnchor(Property.TEXT_ANCHOR_BOTTOM),
                textColor("#D50000"),
                textHaloColor("#FFFFFF"),
                textHaloWidth(1.5f),
            ).withFilter(Expression.eq(Expression.get("kind"), kind)).apply { minZoom = look.fromZoom })
        }
        s.addLayer(SymbolLayer("pins", "pins").withProperties(
            iconImage(Expression.get("icon")),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            // Small when zoomed out, full size up close.
            iconSize(
                Expression.interpolate(
                    Expression.linear(), Expression.zoom(),
                    Expression.stop(4, 0.5f), Expression.stop(10, 0.6f),
                    Expression.stop(14, 0.8f), Expression.stop(17, 1f),
                ),
            ),
        ))
        // The city picked in the search: a red pin with the name under it. It takes up room on the
        // map, so the city's ordinary name makes way for it.
        s.addLayer(SymbolLayer("search-pin", "search-pin").withProperties(
            iconImage("pin-search"),
            iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            iconAllowOverlap(true),
            textField(Expression.get("name")),
            textFont(arrayOf("Noto Sans Bold")),
            textSize(16f),
            textMaxWidth(8f),
            textAnchor(Property.TEXT_ANCHOR_TOP),
            textAllowOverlap(true),
            textColor("#D50000"),
            textHaloColor("#FFFFFF"),
            textHaloWidth(1.5f),
        ))
        pending?.let { show(it) }
        pendingLive?.let { showLive(it) }
        showCities(cities)
        showEdge(edge)
        showSearchPin(searchPin)
        if (wantLocation) startLocation()
    }

    private fun pinAt(m: MapLibreMap, ll: LatLng): String? {
        val pt = m.projection.toScreenLocation(ll)
        val box = android.graphics.RectF(pt.x - 14 * dp, pt.y - 14 * dp, pt.x + 14 * dp, pt.y + 14 * dp)
        return m.queryRenderedFeatures(box, "pins").firstOrNull()?.getStringProperty("id")
    }

    /** Where a map spot is on the screen right now, in pixels; null before the map is ready. */
    fun screenOf(lat: Double, lon: Double): android.graphics.PointF? =
        mapLibre?.projection?.toScreenLocation(LatLng(lat, lon))

    private fun tap(m: MapLibreMap, ll: LatLng): Boolean {
        val pt = m.projection.toScreenLocation(ll)
        val box = android.graphics.RectF(pt.x - 14 * dp, pt.y - 14 * dp, pt.x + 14 * dp, pt.y + 14 * dp)
        pinAt(m, ll)?.let {
            onPinTapped(it)
            return true
        }
        m.queryRenderedFeatures(box, "gaps").firstOrNull()?.getStringProperty("key")?.let { key ->
            gapsByKey[key]?.let {
                onGapTapped(it)
                return true
            }
        }
        if (m.queryRenderedFeatures(box, "search-pin").isNotEmpty()) return true // its card is already open
        val cityLayers = CITY_LOOKS.keys.map { "cities-$it" }.toTypedArray()
        m.queryRenderedFeatures(box, *cityLayers).firstOrNull()?.getStringProperty("id")?.toLongOrNull()?.let {
            onCityTapped(it)
            return true
        }
        if (placeLayers.isNotEmpty()) {
            m.queryRenderedFeatures(box, *placeLayers).firstOrNull {
                it.hasProperty("name") && it.hasProperty("class") && it.getStringProperty("class") in CityBorders.KINDS
            }?.let { f ->
                val at = f.geometry() as? Point ?: return@let
                onPlaceTapped(f.getStringProperty("name"), GeoPoint(at.latitude(), at.longitude()))
                return true
            }
        }
        onEmptyTap()
        return false
    }

    private fun line(points: List<GeoPoint>): LineString =
        LineString.fromLngLats(points.map { Point.fromLngLat(it.longitude, it.latitude) })

    private fun source(id: String): GeoJsonSource? = style?.getSourceAs(id)

    fun show(data: MapData) {
        val s = style
        if (s == null) {
            pending = data
            return
        }
        pending = null
        source("waiting")?.setGeoJson(FeatureCollection.fromFeatures(
            data.waiting.filter { it.size >= 2 }.map { Feature.fromGeometry(line(it)) },
        ))
        source("red")?.setGeoJson(FeatureCollection.fromFeatures(
            data.red.filter { it.size >= 2 }.map { Feature.fromGeometry(line(it)) },
        ))
        gapsByKey = data.unsure.associateBy { it.key }
        source("gaps")?.setGeoJson(FeatureCollection.fromFeatures(
            data.unsure.flatMap { gap ->
                gap.options.mapIndexedNotNull { i, opt ->
                    if (opt.size < 2) return@mapIndexedNotNull null
                    Feature.fromGeometry(line(opt)).apply {
                        addStringProperty("key", gap.key)
                        addStringProperty("color", "#%06X".format(OPTION_COLORS[i % OPTION_COLORS.size] and 0xFFFFFF))
                    }
                }
            },
        ))
        // Pins: a round photo thumbnail, or a plain blue dot.
        for (old in pinImages) s.removeImage(old)
        pinImages.clear()
        source("pins")?.setGeoJson(FeatureCollection.fromFeatures(
            data.pins.sortedBy { it.pin.time }.map { pm ->
                val icon = pm.thumb?.let { bmp ->
                    val name = "pin-${pm.pin.id}"
                    s.addImage(name, bmp)
                    pinImages.add(name)
                    name
                } ?: "pin-plain"
                Feature.fromGeometry(Point.fromLngLat(pm.pin.lon, pm.pin.lat)).apply {
                    addStringProperty("id", pm.pin.id)
                    addStringProperty("icon", icon)
                }
            },
        ))
    }

    private var cities: List<City> = emptyList()
    private var edge: City? = null
    private var searchPin: City? = null
    private var placeLayers: Array<String> = emptyArray()

    /** Writes the names of the visited cities in red. */
    fun showCities(visited: List<City>) {
        cities = visited
        source("cities")?.setGeoJson(FeatureCollection.fromFeatures(
            visited.map { c ->
                Feature.fromGeometry(Point.fromLngLat(c.lon, c.lat)).apply {
                    addStringProperty("id", c.id.toString())
                    addStringProperty("name", c.name)
                    addStringProperty("kind", c.kind)
                }
            },
        ))
    }

    /** Draws one city's border, or none. */
    fun showEdge(city: City?) {
        edge = city
        source("city-edge")?.setGeoJson(FeatureCollection.fromFeatures(
            city?.border.orEmpty().map { b ->
                Feature.fromGeometry(LineString.fromLngLats((0 until b.size / 2).map { Point.fromLngLat(b[2 * it + 1], b[2 * it]) }))
            },
        ))
    }

    /** A temporary pin on the city picked in the search, or none. Never saved with Eddy's own pins. */
    fun showSearchPin(city: City?) {
        searchPin = city
        source("search-pin")?.setGeoJson(FeatureCollection.fromFeatures(
            listOfNotNull(city).map { c ->
                Feature.fromGeometry(Point.fromLngLat(c.lon, c.lat)).apply { addStringProperty("name", c.name) }
            },
        ))
    }

    /** Zooms so the whole city fits on the screen. */
    fun fit(city: City) {
        follow(false)
        val b = LatLngBounds.from(city.box.north, city.box.east, city.box.south, city.box.west)
        val side = (32 * dp).toInt()
        mapLibre?.animateCamera(CameraUpdateFactory.newLatLngBounds(b, side, (96 * dp).toInt(), side, (260 * dp).toInt()))
    }

    fun showLive(points: List<DoubleArray>) {
        if (style == null) {
            pendingLive = points
            return
        }
        val feats = if (points.size >= 2) {
            listOf(Feature.fromGeometry(LineString.fromLngLats(points.map { Point.fromLngLat(it[1], it[0]) })))
        } else {
            emptyList()
        }
        source("live")?.setGeoJson(FeatureCollection.fromFeatures(feats))
    }

    private var centered = false

    @SuppressLint("MissingPermission")
    fun startLocation() {
        wantLocation = true
        val m = mapLibre ?: return
        val s = style ?: return
        try {
            val lc = m.locationComponent
            if (!lc.isLocationComponentActivated) {
                lc.activateLocationComponent(LocationComponentActivationOptions.builder(app, s).build())
            }
            lc.isLocationComponentEnabled = true
            lc.renderMode = RenderMode.COMPASS
            lc.cameraMode = if (following) CameraMode.TRACKING_GPS else CameraMode.NONE
            if (!centered) {
                lc.lastKnownLocation?.let {
                    centered = true
                    m.cameraPosition = CameraPosition.Builder().target(LatLng(it.latitude, it.longitude)).zoom(15.0).build()
                }
            }
        } catch (e: Exception) {
        }
    }

    /** Where you are, or the middle of the map if the GPS has no fix yet. */
    fun here(): GeoPoint {
        val m = mapLibre ?: return GeoPoint(45.5017, -73.5673)
        val loc = try {
            if (m.locationComponent.isLocationComponentActivated) m.locationComponent.lastKnownLocation else null
        } catch (e: Exception) {
            null
        }
        if (loc != null) return GeoPoint(loc.latitude, loc.longitude)
        val c = m.cameraPosition.target ?: return GeoPoint(45.5017, -73.5673)
        return GeoPoint(c.latitude, c.longitude)
    }

    fun flyTo(lat: Double, lon: Double) {
        follow(false)
        val m = mapLibre ?: return
        m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), maxOf(16.0, m.cameraPosition.zoom)))
    }

    fun centerOnMe() {
        val p = here()
        mapLibre?.animateCamera(CameraUpdateFactory.newLatLng(LatLng(p.latitude, p.longitude)))
    }

    fun follow(on: Boolean) {
        following = on
        val m = mapLibre ?: return
        try {
            if (m.locationComponent.isLocationComponentActivated) {
                m.locationComponent.cameraMode = if (on) CameraMode.TRACKING_GPS else CameraMode.NONE
            }
        } catch (e: Exception) {
        }
    }

    // The map view needs to hear about the screen's life cycle.
    fun onCreate(b: Bundle?) = map.onCreate(b)
    fun onStart() = map.onStart()
    fun onResume() = map.onResume()
    fun onPause() = map.onPause()
    fun onStop() = map.onStop()
    fun onLowMemory() = map.onLowMemory()
    fun onDestroy() = map.onDestroy()
    fun onSaveInstanceState(b: Bundle) = map.onSaveInstanceState(b)

    companion object {
        const val STYLE_URL = "https://tiles.openfreemap.org/styles/positron"
    }
}

/** A white chevron pointing right; the map turns it along each street. */
private fun arrowBitmap(size: Int): Bitmap {
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = size * 0.16f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val path = Path()
    path.moveTo(size * 0.32f, size * 0.22f)
    path.lineTo(size * 0.68f, size * 0.5f)
    path.lineTo(size * 0.32f, size * 0.78f)
    c.drawPath(path, p)
    return b
}

/** A red map pin whose tip is the bottom middle of the picture. */
private fun searchPinBitmap(height: Int): Bitmap {
    val w = height * 0.7f
    val b = Bitmap.createBitmap(w.toInt(), height, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val edge = height * 0.04f
    val r = w / 2 - edge
    val head = android.graphics.RectF(edge, edge, edge + 2 * r, edge + 2 * r)
    val shape = Path()
    shape.moveTo(w / 2, height - edge)
    shape.arcTo(head, 155f, 230f)
    shape.close()
    p.color = 0xFFE53935.toInt()
    c.drawPath(shape, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = edge
    p.strokeJoin = Paint.Join.ROUND
    p.color = 0xFFFFFFFF.toInt()
    c.drawPath(shape, p)
    p.style = Paint.Style.FILL
    c.drawCircle(w / 2, edge + r, r * 0.38f, p)
    return b
}

/** A blue dot with a white ring, for pins without a photo. */
private fun plainPinBitmap(size: Int): Bitmap {
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = 0xFFFFFFFF.toInt()
    c.drawCircle(size / 2f, size / 2f, size / 2f, p)
    p.color = 0xFF2962FF.toInt()
    c.drawCircle(size / 2f, size / 2f, size / 2f * 0.72f, p)
    p.color = 0xFFFFFFFF.toInt()
    c.drawCircle(size / 2f, size / 2f, size / 2f * 0.25f, p)
    return b
}
