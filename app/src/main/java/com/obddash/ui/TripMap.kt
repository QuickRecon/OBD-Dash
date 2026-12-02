package com.obddash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Point
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.obddash.trips.TripLog
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import java.io.File

private const val KMH_TO_MPH = 0.621371f

/** Speed bands shared by the time-by-speed bar and the route colours, in display units. */
internal fun speedBandLimits(imperial: Boolean) = if (imperial) listOf(30f, 55f) else listOf(50f, 90f)

internal val SPEED_BAND_COLORS: List<Color> get() = listOf(DashColors.Muted, DashColors.Green, DashColors.Accent, DashColors.Accent2)

/** 0 stopped, 1 slow, 2 medium, 3 fast. [kmh] is always km/h. */
internal fun speedBand(kmh: Float, imperial: Boolean): Int {
    val limits = speedBandLimits(imperial)
    val d = if (imperial) kmh * KMH_TO_MPH else kmh
    return when {
        kmh <= 1f -> 0
        d < limits[0] -> 1
        d < limits[1] -> 2
        else -> 3
    }
}

/**
 * The trip's GPS route on an OpenStreetMap map (dark-inverted tiles to match the app),
 * coloured by speed band, with start and end dots and a marker at [scrub].
 */
@Composable
fun TripMap(log: TripLog, imperial: Boolean, scrub: Int?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    remember { configureOsmdroid(context) }
    val dots = remember { RouteDotsOverlay() }
    // What the map last drew, so recompositions for the scrub marker don't rebuild the route.
    val drawn = remember { arrayOfNulls<Any>(3) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            MapView(ctx).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                isTilesScaledToDpi = true
                minZoomLevel = 3.0
                maxZoomLevel = 19.0
                onResume()
            }
        },
        update = { map ->
            val dark = DashColors.isDark
            if (drawn[0] !== log || drawn[1] != imperial || drawn[2] != dark) {
                drawn[0] = log
                drawn[1] = imperial
                drawn[2] = dark
                // Standard OSM tiles in light mode; darkened to match the app in dark mode.
                map.overlayManager.tilesOverlay.setColorFilter(if (dark) darkTiles() else null)
                map.overlayManager.tilesOverlay.loadingBackgroundColor = DashColors.Surface.toArgb()
                map.overlayManager.tilesOverlay.loadingLineColor = DashColors.Track.toArgb()
                map.setBackgroundColor(DashColors.Surface.toArgb())
                drawRoute(map, log, imperial, dots)
            }
            dots.scrub = scrub?.let { i ->
                // Nearest fix at or before the marker, so the dot doesn't vanish in short GPS gaps.
                (i downTo maxOf(0, i - 10)).firstOrNull { !log.lat[it].isNaN() }?.let { GeoPoint(log.lat[it], log.lon[it]) }
            }
            map.invalidate()
        },
        onRelease = { it.onDetach() },
    )
}

private fun drawRoute(map: MapView, log: TripLog, imperial: Boolean, dots: RouteDotsOverlay) {
    map.overlays.clear()
    val density = map.resources.displayMetrics.density
    var segment = ArrayList<GeoPoint>()
    var band = -1
    var prev: GeoPoint? = null
    val all = ArrayList<GeoPoint>()

    fun flush() {
        if (segment.size >= 2) {
            map.overlays.add(Polyline(map).apply {
                setPoints(segment)
                outlinePaint.color = SPEED_BAND_COLORS[band.coerceAtLeast(0)].toArgb()
                outlinePaint.strokeWidth = 5f * density
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
                outlinePaint.isAntiAlias = true
                infoWindow = null
            })
        }
    }

    for (i in 0 until log.size) {
        val lat = log.lat[i]
        val lon = log.lon[i]
        if (lat.isNaN() || lon.isNaN()) continue
        val p = GeoPoint(lat, lon)
        all += p
        val speed = log.speed[i]
        val b = if (speed.isNaN()) band.coerceAtLeast(0) else speedBand(speed, imperial)
        val jump = prev != null && prev.distanceToAsDouble(p) > 500 // lost fix: don't draw a straight line across
        if (jump) {
            flush()
            segment = ArrayList()
        } else if (b != band && segment.isNotEmpty()) {
            // Start the next colour where this one ends, so the line has no gaps.
            flush()
            segment = arrayListOf(segment.last())
        }
        band = b
        segment += p
        prev = p
    }
    flush()

    dots.start = all.firstOrNull()
    dots.end = all.lastOrNull()
    map.overlays.add(dots)

    if (all.size >= 2) {
        val box = BoundingBox.fromGeoPointsSafe(all)
        val pad = (28 * density).toInt()
        // The map has no size until it's laid out; zoom once it does.
        if (map.width > 0 && map.height > 0) map.zoomToBoundingBox(box.increaseByScale(1.05f), false, pad)
        else map.addOnFirstLayoutListener { _, _, _, _, _ -> map.zoomToBoundingBox(box.increaseByScale(1.05f), false, pad) }
    }
}

/** Start (green) and end (red) dots, and the white-ringed marker that follows the graph cursor. */
private class RouteDotsOverlay : Overlay() {
    var start: GeoPoint? = null
    var end: GeoPoint? = null
    var scrub: GeoPoint? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DashColors.Bg.toArgb() }
    private val pt = Point()

    override fun draw(canvas: Canvas, map: MapView, shadow: Boolean) {
        if (shadow) return
        val d = map.resources.displayMetrics.density
        fun dot(p: GeoPoint?, color: Color, r: Float, ringColor: Int = ring.color) {
            p ?: return
            map.projection.toPixels(p, pt)
            ring.color = ringColor
            canvas.drawCircle(pt.x.toFloat(), pt.y.toFloat(), (r + 2.5f) * d, ring)
            fill.color = color.toArgb()
            canvas.drawCircle(pt.x.toFloat(), pt.y.toFloat(), r * d, fill)
        }
        dot(start, DashColors.Green, 6f)
        dot(end, DashColors.Red, 6f)
        dot(scrub, DashColors.Accent, 6f, DashColors.Text.toArgb())
        ring.color = DashColors.Bg.toArgb()
    }
}

/** Light OSM tiles turned dark: inverted, mostly desaturated, dimmed and tinted toward the app's blue-black. */
private fun darkTiles(): ColorMatrixColorFilter {
    val invert = ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
    val desaturate = ColorMatrix().apply { setSaturation(0.25f) }
    val dim = ColorMatrix(
        floatArrayOf(
            0.62f, 0f, 0f, 0f, 6f,
            0f, 0.66f, 0f, 0f, 9f,
            0f, 0f, 0.74f, 0f, 14f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
    invert.postConcat(desaturate)
    invert.postConcat(dim)
    return ColorMatrixColorFilter(invert)
}

/** osmdroid needs a user agent (OSM's tile policy) and a cache folder; app cache avoids storage permissions. */
private fun configureOsmdroid(context: Context) {
    Configuration.getInstance().apply {
        userAgentValue = context.packageName
        val base = File(context.cacheDir, "osmdroid")
        osmdroidBasePath = base
        osmdroidTileCache = File(base, "tiles")
    }
}
