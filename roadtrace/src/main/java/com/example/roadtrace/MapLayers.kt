package com.example.roadtrace

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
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
)

class UnsureGap(val key: String, val seconds: Int, val options: List<List<GeoPoint>>)

/** A direction arrow: where it sits and a point a little further along the drive. */
class Arrow(val at: GeoPoint, val ahead: GeoPoint)

val OPTION_COLORS = intArrayOf(0xFFFF9800.toInt(), 0xFFB388FF.toInt(), 0xFF00E5FF.toInt())
val OPTION_NAMES = listOf("Orange", "Purple", "Blue")
private const val RED = 0xFFFF1744.toInt()

fun loadMapData(ctx: Context): MapData {
    val red = ArrayList<List<GeoPoint>>()
    val waiting = ArrayList<List<GeoPoint>>()
    val unsure = ArrayList<UnsureGap>()
    val choices = Storage.choices(ctx)
    for (d in Storage.drives(ctx)) {
        val m = Storage.matched(ctx, d.id)
        if (m == null) {
            waiting.add(Storage.rawPoints(ctx, d.id).map { GeoPoint(it[0], it[1]) })
            continue
        }
        m.lines.forEach { line -> red.add(line.map { GeoPoint(it[0], it[1]) }) }
        m.gaps.forEachIndexed { i, gap ->
            val key = "${d.id}#$i"
            val pick = choices[key]
            when {
                pick == null -> unsure.add(UnsureGap(key, gap.seconds, gap.options.map { o -> o.map { GeoPoint(it[0], it[1]) } }))
                pick >= 0 && pick < gap.options.size -> red.add(gap.options[pick].map { GeoPoint(it[0], it[1]) })
                else -> {} // Eddy chose to leave it blank
            }
        }
    }
    return MapData(red, waiting, unsure, arrowsFor(red))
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
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(15.0)
            controller.setCenter(GeoPoint(45.5017, -73.5673))
        }
        me = MyLocationNewOverlay(GpsMyLocationProvider(ctx), map)
        map.overlays.add(me)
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
        // Our layers go under the "you are here" dot.
        map.overlays.addAll(0, ours)
        map.invalidate()
    }

    fun showLive(points: List<DoubleArray>) {
        liveLine.setPoints(points.map { GeoPoint(it[0], it[1]) })
        map.invalidate()
    }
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
