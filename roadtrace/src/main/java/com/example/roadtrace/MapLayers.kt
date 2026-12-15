package com.example.roadtrace

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.MapTileIndex
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import kotlin.math.atan2

/** Everything that gets drawn, worked out off the main thread. */
class MapData(
    val red: List<List<GeoPoint>>,
    val waiting: List<List<GeoPoint>>, // drives Claude hasn't matched yet (raw GPS)
    val unsure: List<UnsureGap>,
    val arrows: List<Arrow>,
    val pins: List<PinMark> = emptyList(),
    val unlockedKm: Double = 0.0,
)

class PinMark(val pin: Pin, val thumb: android.graphics.Bitmap?)

class UnsureGap(val key: String, val seconds: Int, val options: List<List<GeoPoint>>)

/** A direction arrow: where it sits and a point a little further along the drive. */
class Arrow(val at: GeoPoint, val ahead: GeoPoint)

val OPTION_COLORS = intArrayOf(0xFFFF9800.toInt(), 0xFFB388FF.toInt(), 0xFF00E5FF.toInt())
val OPTION_NAMES = listOf("Orange", "Purple", "Blue")
private const val RED = 0xFFFF1744.toInt()

fun loadMapData(ctx: Context): MapData {
    val thumbPx = (46 * ctx.resources.displayMetrics.density).toInt()
    val pins = Pins.all(ctx).map { PinMark(it, Pins.thumbnail(ctx, it, thumbPx)) }
    val red = ArrayList<List<GeoPoint>>()
    val waiting = ArrayList<List<GeoPoint>>()
    val unsure = ArrayList<UnsureGap>()
    val choices = Storage.choices(ctx)

    // A street turns red the first time it's driven and never changes after that:
    // drives are replayed oldest first, and a road segment already unlocked is skipped,
    // whichever way it's driven again. Arrows follow that first drive.
    val unlocked = LinkedHashMap<String, Long>()
    var meters = 0.0
    fun addPath(path: List<Piece>, date: Long) {
        var run = ArrayList<GeoPoint>()
        fun end() {
            if (run.size >= 2) red.add(run)
            run = ArrayList()
        }
        for (pc in path) {
            if (pc.key in unlocked) {
                end()
                continue
            }
            val pts = pc.geo.map { GeoPoint(it[0], it[1]) }
            if (pts.size < 2) continue
            val joins = run.isNotEmpty() &&
                distanceMeters(run.last().latitude, run.last().longitude, pts[0].latitude, pts[0].longitude) < 1.0
            if (!joins) end()
            run.addAll(if (joins) pts.drop(1) else pts)
            for (i in 1 until pts.size) {
                meters += distanceMeters(pts[i - 1].latitude, pts[i - 1].longitude, pts[i].latitude, pts[i].longitude)
            }
            // A bit of a segment (where a drive starts or ends) is drawn, but the
            // segment only counts as unlocked once it's been driven end to end.
            if (pc.cover >= 0.9) unlocked[pc.key] = date
        }
        end()
    }
    fun asPath(line: List<DoubleArray>, tag: String) = listOf(Piece(tag, 0.0, line))

    for (d in Storage.drives(ctx).sortedBy { it.id }) {
        val m = Storage.matched(ctx, d.id)
        if (m == null) {
            waiting.add(Storage.rawPoints(ctx, d.id).map { GeoPoint(it[0], it[1]) })
            continue
        }
        if (m.paths.isNotEmpty()) m.paths.forEach { addPath(it, d.start) }
        else m.lines.forEachIndexed { i, l -> addPath(asPath(l, "${d.id}/$i"), d.start) }
        m.gaps.forEachIndexed { i, gap ->
            val key = "${d.id}#$i"
            val pick = choices[key]
            when {
                pick == null -> unsure.add(UnsureGap(key, gap.seconds, gap.options.map { o -> o.map { GeoPoint(it[0], it[1]) } }))
                pick >= 0 && pick < gap.optionPaths.size -> addPath(gap.optionPaths[pick], d.start)
                pick >= 0 && pick < gap.options.size -> addPath(asPath(gap.options[pick], "$key/$pick"), d.start)
                else -> {} // Eddy chose to leave it blank
            }
        }
    }
    Storage.saveUnlocked(ctx, unlocked)
    return MapData(red, waiting, unsure, arrowsFor(red), pins, meters / 1000)
}

/** An arrow every ~300 m along each red line, pointing the way it was driven. */
private fun arrowsFor(lines: List<List<GeoPoint>>): List<Arrow> {
    val out = ArrayList<Arrow>()
    for (line in lines) {
        var since = 150.0
        for (i in 1 until line.size) {
            val a = line[i - 1]
            val b = line[i]
            val d = distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            since += d
            if (since >= 300 && d > 1) {
                out.add(Arrow(a, b))
                since = 0.0
            }
        }
    }
    return out
}

/**
 * A light, quiet street map (CARTO "Positron", free, no key) so the red streets
 * stand out. OpenStreetMap's own tile servers don't allow apps like this one.
 * Uses the sharp double-resolution tiles.
 */
private object QuietMap : OnlineTileSourceBase(
    "CartoPositron", 0, 20, 512, ".png",
    arrayOf(
        "https://a.basemaps.cartocdn.com/light_all/",
        "https://b.basemaps.cartocdn.com/light_all/",
        "https://c.basemaps.cartocdn.com/light_all/",
        "https://d.basemaps.cartocdn.com/light_all/",
    ),
    "© OpenStreetMap contributors © CARTO",
) {
    override fun getTileURLString(pMapTileIndex: Long): String =
        baseUrl + MapTileIndex.getZoom(pMapTileIndex) + "/" + MapTileIndex.getX(pMapTileIndex) + "/" +
            MapTileIndex.getY(pMapTileIndex) + "@2x.png"
}

/** The map view and the layers on it. */
class MapHolder(ctx: Context) {
    val map: MapView
    private val dp = ctx.resources.displayMetrics.density

    /** Every red line is drawn exactly the same: one width, one colour, rounded joins. */
    private fun redPaint(p: Paint) {
        p.color = RED
        p.strokeWidth = 5f * dp
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.isAntiAlias = true
    }
    private val me: MyLocationNewOverlay
    private val ours = ArrayList<Overlay>()
    private val liveLine = Polyline().apply {
        outlinePaint.color = 0xFF2979FF.toInt()
        outlinePaint.strokeWidth = 4f * ctx.resources.displayMetrics.density
        outlinePaint.strokeCap = Paint.Cap.ROUND
        outlinePaint.strokeJoin = Paint.Join.ROUND
    }
    var onGapTapped: (UnsureGap) -> Unit = {}
    var onPinTapped: (String) -> Unit = {}
    var onLongPress: (GeoPoint) -> Unit = {}
    private val res = ctx.resources
    private val plainPin: android.graphics.Bitmap by lazy { plainPinBitmap((26 * dp).toInt()) }

    init {
        val conf = Configuration.getInstance()
        conf.load(ctx, ctx.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        conf.userAgentValue = "RoadTrace/${BuildConfig.VERSION_NAME} (com.example.roadtrace)"
        // Keep map tiles already seen, so the map still shows with no signal.
        // The red lines are drawn by the app itself and always show.
        conf.tileFileSystemCacheMaxBytes = 800L * 1024 * 1024
        conf.tileFileSystemCacheTrimBytes = 600L * 1024 * 1024
        conf.expirationOverrideDuration = 30L * 24 * 60 * 60 * 1000
        map = MapView(ctx).apply {
            setTileSource(QuietMap)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(15.0)
            controller.setCenter(GeoPoint(45.5017, -73.5673))
            setHorizontalMapRepetitionEnabled(false)
        }
        // The map data's required credit, small and out of the way.
        map.overlays.add(CopyrightOverlay(ctx).apply {
            setTextSize(9)
            setTextColor(0x99000000.toInt())
            setAlignBottom(false)
            setAlignRight(true)
            setOffset((12 * dp).toInt(), (78 * dp).toInt())
        })
        me = MyLocationNewOverlay(GpsMyLocationProvider(ctx), map)
        map.overlays.add(me)
        // Long-press anywhere on the map to drop a pin there.
        map.overlays.add(0, MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false
            override fun longPressHelper(p: GeoPoint?): Boolean {
                if (p != null) onLongPress(p)
                return p != null
            }
        }))
    }

    private var centered = false

    fun startLocation() {
        try {
            me.enableMyLocation()
            if (!centered) {
                centered = true
                me.runOnFirstFix { map.post { me.myLocation?.let { map.controller.animateTo(it) } } }
            }
        } catch (e: Exception) {
        }
    }

    /** Where you are, or the middle of the map if the GPS has no fix yet. */
    fun here(): GeoPoint = me.myLocation?.let { GeoPoint(it.latitude, it.longitude) }
        ?: GeoPoint(map.mapCenter.latitude, map.mapCenter.longitude)

    fun flyTo(lat: Double, lon: Double) {
        follow(false)
        if (map.zoomLevelDouble < 16.0) map.controller.setZoom(16.0)
        map.controller.animateTo(GeoPoint(lat, lon))
    }

    fun centerOnMe() {
        me.myLocation?.let { map.controller.animateTo(it) }
    }

    fun follow(on: Boolean) {
        if (on) me.enableFollowLocation() else me.disableFollowLocation()
    }

    fun show(data: MapData) {
        map.overlays.removeAll(ours)
        ours.clear()
        for (line in data.waiting) {
            if (line.size < 2) continue
            ours.add(Polyline().apply {
                setPoints(line)
                outlinePaint.color = 0x996E8BA8.toInt()
                outlinePaint.strokeWidth = 2f * dp
            })
        }
        for (line in data.red) {
            if (line.size < 2) continue
            ours.add(Polyline().apply {
                setPoints(line)
                redPaint(outlinePaint)
            })
        }
        ours.add(ArrowOverlay(data.arrows, dp))
        for (gap in data.unsure) {
            gap.options.forEachIndexed { i, opt ->
                if (opt.size < 2) return@forEachIndexed
                ours.add(Polyline().apply {
                    setPoints(opt)
                    outlinePaint.color = OPTION_COLORS[i % OPTION_COLORS.size]
                    outlinePaint.strokeWidth = 5f * dp
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(8f * dp, 6f * dp), 0f)
                    setOnClickListener { _, _, _ ->
                        onGapTapped(gap)
                        true
                    }
                })
            }
        }
        ours.add(liveLine)
        for (pm in data.pins.sortedBy { it.pin.time }) {
            ours.add(Marker(map).apply {
                position = GeoPoint(pm.pin.lat, pm.pin.lon)
                icon = android.graphics.drawable.BitmapDrawable(res, pm.thumb ?: plainPin)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                title = pm.pin.title
                setOnMarkerClickListener { _, _ ->
                    onPinTapped(pm.pin.id)
                    true
                }
            })
        }
        // Our layers go under the "you are here" dot.
        map.overlays.addAll(0, ours)
        map.invalidate()
    }

    fun showLive(points: List<DoubleArray>) {
        liveLine.setPoints(points.map { GeoPoint(it[0], it[1]) })
        map.invalidate()
    }
}

/** A red dot with a white ring, for pins without a photo. */
private fun plainPinBitmap(size: Int): android.graphics.Bitmap {
    val b = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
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

/** Draws small white-edged chevrons on the red lines showing which way you drove. */
private class ArrowOverlay(private val arrows: List<Arrow>, private val dp: Float) : Overlay() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val p1 = android.graphics.Point()
    private val p2 = android.graphics.Point()

    override fun draw(c: Canvas, osmv: MapView, shadow: Boolean) {
        if (shadow || osmv.zoomLevelDouble < 14.0) return
        val box = osmv.boundingBox
        val proj = osmv.projection
        for (a in arrows) {
            if (!box.contains(a.at)) continue
            proj.toPixels(a.at, p1)
            proj.toPixels(a.ahead, p2)
            val angle = atan2((p2.y - p1.y).toDouble(), (p2.x - p1.x).toDouble())
            c.save()
            c.translate(p1.x.toFloat(), p1.y.toFloat())
            c.rotate(Math.toDegrees(angle).toFloat())
            path.reset()
            path.moveTo(-2.5f * dp, -3.2f * dp)
            path.lineTo(1.8f * dp, 0f)
            path.lineTo(-2.5f * dp, 3.2f * dp)
            c.drawPath(path, fill)
            c.restore()
        }
    }
}
