package com.obddash.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obddash.FuelType
import com.obddash.Profile
import com.obddash.trips.DrivingEvent
import com.obddash.trips.DrivingScore
import com.obddash.trips.ScoreCalc
import com.obddash.trips.Trip
import com.obddash.trips.TripLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private const val KM_TO_MI = 0.621371f
private const val MAX_DRAW_POINTS = 600

/** One plotted channel, already converted to display units. */
private class Series(
    val title: String,
    val unit: String,
    val color: Color,
    val decimals: Int,
    /** Smallest y range the axis will show, so a steady value doesn't look jagged. */
    val minSpan: Float,
    val values: FloatArray,
    /** Pin the axis floor at zero (speed, rpm, percentages). */
    val fromZero: Boolean = true,
    /** Driving-score events marked on this graph. */
    val events: List<DrivingEvent> = emptyList(),
) {
    val finite = values.filter { !it.isNaN() }
    val hasData get() = finite.size >= 2
    val min get() = finite.minOrNull() ?: Float.NaN
    val max get() = finite.maxOrNull() ?: Float.NaN
    val avg get() = if (finite.isEmpty()) Float.NaN else finite.average().toFloat()
}

@Composable
fun TripDetailScreen(
    trip: Trip,
    logFile: File,
    profile: Profile,
    imperial: Boolean,
    recording: Boolean,
    liveDistanceKm: Double,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    BackHandler(onBack = onBack)

    // Reload when the trip summary changes, so a trip that's still recording keeps growing.
    // The previous log stays on screen while a reload runs. null = still loading.
    var result by remember(logFile) { mutableStateOf<Result<TripLog?>?>(null) }
    LaunchedEffect(logFile, trip.endMs) {
        val loaded = withContext(Dispatchers.IO) { TripLog.read(logFile) }
        result = Result.success(loaded)
    }
    val log = result?.getOrNull()
    // Scored fresh from the log for the event list; the saved score is used while it loads.
    val scored = remember(log, profile.redlineRpm) { log?.let { DrivingScore.from(it, profile.redlineRpm) } }
    val score = scored?.first ?: trip.score
    val events = scored?.second.orEmpty()

    var scrub by remember { mutableStateOf<Int?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Header(trip, recording, onBack)
            Summary(trip, log, profile, imperial, recording, liveDistanceKm)

            val l = log
            if (l != null) RouteCard(l, imperial, scrub)
            if (score != null) ScoreCard(score, profile.redlineRpm)
            when {
                l != null -> {
                    SpeedBreakdown(l, imperial)
                    Charts(trip, l, imperial, events, scrub) { scrub = it }
                }
                result == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = DashColors.Accent)
                }
                else -> DashCard { Text("This trip's data log is missing or empty, so there's nothing to graph.") }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GhostButton("Export CSV", onShare, Modifier.weight(1f))
                if (!recording) GhostButton("Delete", onDelete, Modifier.weight(1f), color = DashColors.Red)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun Header(trip: Trip, recording: Boolean, onBack: () -> Unit) {
    val df = DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT)
    val tf = DateFormat.getTimeInstance(DateFormat.SHORT)
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to trips", tint = DashColors.Text)
        }
        Column(Modifier.weight(1f)) {
            Text(df.format(Date(trip.id)), style = MaterialTheme.typography.titleMedium)
            Text(
                "${tf.format(Date(trip.id))} – ${if (recording) "now" else tf.format(Date(trip.endMs))} · ${Fmt.duration(trip.durationSeconds)}",
                color = DashColors.Muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        when {
            recording -> Pill("Recording", DashColors.Red)
            trip.demo -> Pill("Demo", DashColors.Muted)
        }
    }
}

@Composable
private fun Summary(trip: Trip, log: TripLog?, profile: Profile, imperial: Boolean, recording: Boolean, liveDistanceKm: Double) {
    val distance = if (recording) liveDistanceKm else trip.distanceKm
    val idleSeconds = (trip.durationSeconds - trip.movingSeconds).coerceAtLeast(0)
    val avgRpm = log?.rpm?.filter { !it.isNaN() && it > 0 }?.takeIf { it.isNotEmpty() }?.average()
    val maxCoolant = log?.coolant?.filter { !it.isNaN() }?.maxOrNull()
    val fuelStart = log?.fuelLevel?.firstOrNull { !it.isNaN() }
    val fuelEnd = log?.fuelLevel?.lastOrNull { !it.isNaN() }
    val cost = trip.cost(profile.pricePerLiter)

    DashCard(accent = if (recording) DashColors.Red else null) {
        Row {
            Stat("Distance", Fmt.distance(distance, imperial), Modifier.weight(1f))
            Stat("Moving", Fmt.duration(trip.movingSeconds), Modifier.weight(1f))
            Stat("Idle", Fmt.duration(idleSeconds), Modifier.weight(1f))
        }
        Row {
            Stat("Avg speed", Fmt.speed(trip.avgSpeedKmh, imperial), Modifier.weight(1f))
            Stat("Max speed", Fmt.speed(trip.maxSpeedKmh.toDouble(), imperial), Modifier.weight(1f))
            Stat("Max RPM", "%.0f".format(trip.maxRpm), Modifier.weight(1f))
        }
        Row {
            Stat("Fuel used*", Fmt.fuel(trip.fuelLiters, imperial), Modifier.weight(1f))
            Stat("Economy*", Fmt.economy(trip.litersPer100Km, imperial), Modifier.weight(1f))
            Stat("Fuel cost*", Fmt.money(cost, profile.currencySymbol), Modifier.weight(1f))
        }
        Row {
            Stat("Avg RPM", avgRpm?.let { "%.0f".format(it) } ?: "--", Modifier.weight(1f))
            Stat(
                "Max coolant",
                maxCoolant?.let { if (imperial) "%.0f °F".format(it * 9 / 5 + 32) else "%.0f °C".format(it) } ?: "--",
                Modifier.weight(1f),
            )
            Stat(
                "Fuel level",
                if (fuelStart != null && fuelEnd != null) "%.0f → %.0f%%".format(fuelStart, fuelEnd) else "--",
                Modifier.weight(1f),
            )
        }
        Text(
            "*estimated from air flow, assuming ${trip.fuelLabel.lowercase()}" + when {
                trip.fuelLiters == null -> ""
                trip.pricePerLiter != null -> ", at the fuel price set when it was recorded"
                profile.pricePerLiter != null -> ", at your current fuel price"
                else -> ". Set a fuel price in Profile to see the cost"
            },
            color = DashColors.Muted,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** Stacked bar showing how the trip's time split across speed bands. */
@Composable
private fun SpeedBreakdown(log: TripLog, imperial: Boolean) {
    val bands = speedBandLimits(imperial)
    val counts = IntArray(4)
    for (v in log.speed) if (!v.isNaN()) counts[speedBand(v, imperial)]++
    val total = counts.sum()
    if (total == 0) return
    val u = if (imperial) "mph" else "km/h"
    val labels = listOf("Stopped", "Under ${bands[0].toInt()}", "${bands[0].toInt()}–${bands[1].toInt()}", "${bands[1].toInt()}+ $u")
    val colors = SPEED_BAND_COLORS

    DashCard {
        Text("TIME BY SPEED", color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(DashColors.Track)) {
            counts.forEachIndexed { i, c ->
                if (c > 0) Box(Modifier.weight(c.toFloat()).height(14.dp).background(colors[i]))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            counts.forEachIndexed { i, c ->
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(colors[i]))
                        Spacer(Modifier.width(5.dp))
                        Text(labels[i], color = DashColors.Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    Text(
                        "${(c * 100f / total).roundToInt()}%",
                        fontFamily = DashFonts.Display,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun Charts(trip: Trip, log: TripLog, imperial: Boolean, events: List<DrivingEvent>, scrub: Int?, onScrub: (Int?) -> Unit) {
    val series = remember(log, imperial, events) { buildSeries(trip, log, imperial, events) }
    val duration = log.elapsed.last().coerceAtLeast(1f)

    SectionLabel("Graphs", trailing = {
        if (scrub != null) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).clickable { onScrub(null) }.padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "at ${clock(log.elapsed[scrub])}",
                    color = DashColors.Accent,
                    style = MaterialTheme.typography.labelSmall,
                )
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Default.Close, contentDescription = "Clear marker", tint = DashColors.Muted, modifier = Modifier.size(14.dp))
            }
        } else {
            Text("Drag a graph to inspect", color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
        }
    })

    series.forEach { s ->
        DashCard {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(s.title.uppercase(), color = DashColors.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                val v = scrub?.let { s.values[it] }
                if (scrub != null) {
                    Text(
                        if (v == null || v.isNaN()) "--" else "%.${s.decimals}f".format(v),
                        color = s.color,
                        fontSize = 18.sp,
                        fontFamily = DashFonts.Display,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(" ${s.unit}", color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
                } else {
                    Text(
                        "avg ${fmt(s.avg, s.decimals)} · max ${fmt(s.max, s.decimals)} ${s.unit}",
                        color = DashColors.Muted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            TripChart(log.elapsed, s, duration, scrub, onScrub, Modifier.fillMaxWidth().height(130.dp))
            Row(Modifier.fillMaxWidth()) {
                Text("0:00", color = DashColors.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                Text(clock(duration / 2), color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
                Text(clock(duration), color = DashColors.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
    }
}

private fun buildSeries(trip: Trip, log: TripLog, imperial: Boolean, events: List<DrivingEvent>): List<Series> {
    fun map(a: FloatArray, f: (Float) -> Float) = FloatArray(a.size) { if (a[it].isNaN()) Float.NaN else f(a[it]) }
    val temp: (Float) -> Float = if (imperial) { c -> c * 9f / 5f + 32f } else { c -> c }
    val tu = if (imperial) "°F" else "°C"
    val fuel = FuelType.entries.firstOrNull { it.label == trip.fuelLabel } ?: FuelType.PETROL
    // g/s air → L/h fuel (or gal/h)
    val perHour = 3600.0 / fuel.afr / fuel.densityGPerL * (if (imperial) 0.264172 else 1.0)

    return listOf(
        Series("Speed", if (imperial) "mph" else "km/h", DashColors.Accent, 0, 20f,
            if (imperial) map(log.speed) { it * KM_TO_MI } else log.speed,
            events = events.filter { it.kind != DrivingEvent.Kind.HIGH_RPM }),
        Series("Engine RPM", "rpm", DashColors.Accent2, 0, 1000f, log.rpm,
            events = events.filter { it.kind == DrivingEvent.Kind.HIGH_RPM }),
        Series("Throttle", "%", DashColors.Green, 0, 20f, log.throttle),
        Series("Engine load", "%", DashColors.Amber, 0, 20f, log.load),
        Series("Fuel rate*", if (imperial) "gal/h" else "L/h", DashColors.Red, 1, 2f,
            map(log.maf) { (it * perHour).toFloat() }),
        Series("Coolant temp", tu, DashColors.Red, 0, 10f, map(log.coolant, temp), fromZero = false),
        Series("Intake air temp", tu, DashColors.Amber, 0, 10f, map(log.intake, temp), fromZero = false),
        Series("Fuel level", "%", DashColors.Green, 0, 10f, log.fuelLevel, fromZero = false),
        Series("Battery", "V", DashColors.Accent, 2, 1f, log.battery, fromZero = false),
    ).filter { it.hasData }
}

/**
 * Full-trip line graph plotted against elapsed time, with a min/mid/max grid. Dragging or tapping
 * sets a marker shared by every graph on the screen.
 */
@Composable
private fun TripChart(
    elapsed: FloatArray,
    s: Series,
    duration: Float,
    scrub: Int?,
    onScrub: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = DashColors.Muted, fontSize = 10.sp)

    // Bucket-average long trips down to a drawable number of points; keeps NaN gaps.
    val (xs, ys) = remember(elapsed, s.values) { downsample(elapsed, s.values, MAX_DRAW_POINTS) }

    fun indexAt(x: Float, width: Float): Int {
        val t = (x / width).coerceIn(0f, 1f) * duration
        var lo = 0
        var hi = elapsed.size - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (elapsed[mid] < t) lo = mid + 1 else hi = mid
        }
        return if (lo > 0 && t - elapsed[lo - 1] < elapsed[lo] - t) lo - 1 else lo
    }

    Canvas(
        modifier
            .pointerInput(elapsed) {
                detectTapGestures { onScrub(indexAt(it.x, size.width.toFloat())) }
            }
            .pointerInput(elapsed) {
                detectHorizontalDragGestures(
                    onDragStart = { onScrub(indexAt(it.x, size.width.toFloat())) },
                ) { change, _ -> onScrub(indexAt(change.position.x, size.width.toFloat())) }
            }
    ) {
        val strokePx = 2.dp.toPx()
        val top = 6.dp.toPx()
        val bottom = size.height - 2.dp.toPx()
        val w = size.width

        val (lo, step) = niceAxis(s, minOf(0f, s.min).takeIf { s.fromZero })
        val hi = lo + 2 * step

        fun x(t: Float) = t / duration * w
        fun y(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)

        // Grid with value labels
        for (frac in floatArrayOf(0f, 0.5f, 1f)) {
            val v = lo + 2 * step * frac
            val gy = y(v)
            drawLine(
                DashColors.Track, Offset(0f, gy), Offset(w, gy), strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())),
            )
            val text = measurer.measure(fmt(v, decimalsFor(step)), labelStyle)
            // Top label sits under its line so it isn't clipped; the others sit above theirs.
            val ty = if (frac == 1f) gy + 1.dp.toPx() else gy - text.size.height - 1.dp.toPx()
            drawText(text, topLeft = Offset(2.dp.toPx(), ty))
        }

        val line = Path()
        val area = Path()
        var penDown = false
        var lastX = 0f
        for (i in xs.indices) {
            val v = ys[i]
            if (v.isNaN()) {
                if (penDown) { area.lineTo(lastX, bottom); area.close() }
                penDown = false
                continue
            }
            val px = x(xs[i])
            val py = y(v)
            if (!penDown) {
                line.moveTo(px, py); area.moveTo(px, bottom); area.lineTo(px, py); penDown = true
            } else {
                line.lineTo(px, py); area.lineTo(px, py)
            }
            lastX = px
        }
        if (penDown) { area.lineTo(lastX, bottom); area.close() }

        drawPath(area, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.22f), s.color.copy(alpha = 0f)), startY = top, endY = bottom))
        val lineBrush = if (s.color == DashColors.Accent) Brush.horizontalGradient(listOf(DashColors.Accent, DashColors.Accent2)) else SolidColor(s.color)
        drawPath(line, lineBrush, style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Driving-score events: a ringed dot on the line where each one happened.
        for (e in s.events) {
            val i = elapsed.indexOfFirst { it >= e.t }.takeIf { it >= 0 } ?: continue
            val v = s.values[i]
            if (v.isNaN()) continue
            val c = Offset(x(elapsed[i]), y(v))
            drawCircle(DashColors.Bg, radius = 4.5.dp.toPx(), center = c)
            drawCircle(eventColor(e.kind), radius = 3.dp.toPx(), center = c)
        }

        // Shared marker
        if (scrub != null && scrub in elapsed.indices) {
            val mx = x(elapsed[scrub])
            drawLine(DashColors.Text.copy(alpha = 0.5f), Offset(mx, top), Offset(mx, bottom), strokeWidth = 1.dp.toPx())
            val v = s.values[scrub]
            if (!v.isNaN()) {
                val my = y(v)
                drawCircle(DashColors.Bg, radius = 5.dp.toPx(), center = Offset(mx, my))
                drawCircle(s.color, radius = 3.5.dp.toPx(), center = Offset(mx, my))
            }
        }
    }
}

/**
 * Picks an axis floor and a round step (1, 1.5, 2, 2.5, 3, 4, 5, 6 or 8 × 10ⁿ) so floor,
 * floor+step and floor+2·step cover the data. [pin] fixes the bottom (e.g. at zero).
 */
private fun niceAxis(s: Series, pin: Float?): Pair<Float, Float> {
    var lo = pin ?: s.min
    var hi = s.max
    if (hi - lo < s.minSpan) {
        if (pin != null) hi = lo + s.minSpan
        else { val mid = (hi + lo) / 2f; lo = mid - s.minSpan / 2f; hi = mid + s.minSpan / 2f }
    }
    var mag = 10.0.pow(floor(log10((hi - lo) / 2.0))).toFloat()
    while (true) {
        for (m in floatArrayOf(1f, 1.5f, 2f, 2.5f, 3f, 4f, 5f, 6f, 8f)) {
            val step = m * mag
            val base = pin ?: (floor(lo / step) * step)
            if (base + 2 * step >= hi) return base to step
        }
        mag *= 10f
    }
}

private fun decimalsFor(step: Float) = when {
    step >= 1f && step % 1f == 0f -> 0
    step >= 0.1f -> if ((step * 10) % 1f == 0f) 1 else 2
    else -> 2
}

private fun eventColor(kind: DrivingEvent.Kind) = when (kind) {
    DrivingEvent.Kind.HARD_BRAKE -> DashColors.Red
    DrivingEvent.Kind.HARD_ACCEL -> DashColors.Amber
    DrivingEvent.Kind.HIGH_RPM -> DashColors.Amber
}

private fun scoreColor(score: Int) = when {
    score >= 85 -> DashColors.Green
    score >= 70 -> DashColors.Accent
    score >= 50 -> DashColors.Amber
    else -> DashColors.Red
}

@Composable
private fun RouteCard(log: TripLog, imperial: Boolean, scrub: Int?) {
    DashCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ROUTE", color = DashColors.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            if (log.hasRoute) {
                Legend(DashColors.Green, "Start")
                Spacer(Modifier.width(10.dp))
                Legend(DashColors.Red, "End")
            }
        }
        if (log.hasRoute) {
            TripMap(
                log, imperial, scrub,
                Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(14.dp)),
            )
            Text(
                "Coloured by speed, as in Time by speed below. Map © OpenStreetMap contributors",
                color = DashColors.Muted, style = MaterialTheme.typography.labelSmall,
            )
        } else {
            Text(
                "No route was recorded for this trip. Allow location access for OBD Dash and new trips " +
                    "will be drawn on a map.",
                color = DashColors.Muted, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(label, color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
    }
}

/** Score ring plus what it was docked for. */
@Composable
private fun ScoreCard(score: DrivingScore, redlineRpm: Float) {
    val color = scoreColor(score.score)
    DashCard {
        Text("DRIVING SCORE", color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 8.dp.toPx()
                    val inset = stroke / 2
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                    drawArc(DashColors.Track, 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    drawArc(color, 135f, 270f * score.score / 100f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${score.score}", fontSize = 28.sp, fontFamily = DashFonts.Display, fontWeight = FontWeight.Bold)
                    Text(score.rating.uppercase(), color = color, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ScoreRow(DashColors.Red, "Hard braking", "${score.hardBrakes}")
                ScoreRow(DashColors.Amber, "Hard acceleration", "${score.hardAccels}")
                ScoreRow(DashColors.Amber, "Above %,.0f rpm".format(redlineRpm * ScoreCalc.HIGH_RPM_FRACTION), Fmt.duration(score.highRpmSeconds.toLong()))
                ScoreRow(DashColors.Muted, "Idling", "${score.idlePercent}%")
            }
        }
        Text(
            "Starts at 100. Hard braking and acceleration cost the most (marked on the speed graph); " +
                "time at high revs and idling over 20% of the trip cost a little.",
            color = DashColors.Muted, style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun ScoreRow(color: Color, label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(label, color = DashColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(value, fontFamily = DashFonts.Display, fontWeight = FontWeight.SemiBold)
    }
}

private fun downsample(xs: FloatArray, ys: FloatArray, max: Int): Pair<FloatArray, FloatArray> {
    if (xs.size <= max) return xs to ys
    val bucket = (xs.size + max - 1) / max
    val n = (xs.size + bucket - 1) / bucket
    val ox = FloatArray(n)
    val oy = FloatArray(n)
    for (b in 0 until n) {
        val from = b * bucket
        val to = minOf(from + bucket, xs.size)
        var sum = 0.0
        var cnt = 0
        for (i in from until to) if (!ys[i].isNaN()) { sum += ys[i]; cnt++ }
        ox[b] = xs[(from + to - 1) / 2]
        oy[b] = if (cnt == 0) Float.NaN else (sum / cnt).toFloat()
    }
    return ox to oy
}

private fun fmt(v: Float, decimals: Int) = if (v.isNaN()) "--" else "%.${decimals}f".format(v)

/** Elapsed seconds as m:ss or h:mm:ss. */
private fun clock(seconds: Float): String {
    val s = seconds.toLong().coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 2.dp)) {
        Text(label.uppercase(), color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
        Text(value, fontSize = 18.sp, fontFamily = DashFonts.Display, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
