package com.obddash.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obddash.Profile
import com.obddash.trips.Trip
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class Period(val label: String) { WEEK("Week"), MONTH("Month"), YEAR("Year"), ALL("All") }

/** A stretch of time split into chart buckets. Times are epoch ms; [bucketStarts] has one extra end entry. */
private class Range(val title: String, val bucketStarts: List<Long>, val bucketLabels: List<String>, val unitLabel: String) {
    val start get() = bucketStarts.first()
    val end get() = bucketStarts.last()

    /** Full name of each bucket for the tapped-bar caption: "Tue 1 Dec", "December 2026" or "2026". */
    val bucketNames: List<String> by lazy {
        val pattern = when (unitLabel) {
            "day" -> "EEE d MMM"
            "month" -> "MMMM yyyy"
            else -> "yyyy"
        }
        val f = SimpleDateFormat(pattern, Locale.getDefault())
        bucketStarts.dropLast(1).map { f.format(Date(it)) }
    }
}

/**
 * Totals across trips for a week, month, year or all time, with a distance-per-bucket bar chart.
 * Demo trips are left out.
 */
@Composable
fun TripHistory(trips: List<Trip>, profile: Profile, imperial: Boolean) {
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val real = remember(trips) { trips.filter { !it.demo } }
    val range = remember(period, offset, real) { buildRange(period, offset, real) }
    // Only recalculated when the trips, period or price change, not on every live-data update.
    val t = remember(range, real, profile.pricePerLiter) { totals(real, range, profile.pricePerLiter) }
    // Tapped bar; cleared when the period or its trips change.
    var selected by remember(range) { mutableStateOf<Int?>(null) }

    Column(
        Modifier
            .fillMaxWidth()
            .glass(tint = DashColors.Accent)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "OVERVIEW", color = DashColors.Accent, style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Period.entries.forEach { p ->
                    Chip(p.label, selected = p == period) { period = p; offset = 0 }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (period != Period.ALL) {
                NavArrow(left = true, enabled = true) { offset-- }
            }
            Text(
                range.title,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            if (period != Period.ALL) {
                NavArrow(left = false, enabled = offset < 0) { offset++ }
            }
        }

        // Headline: total distance, with trip count and driving time beside it.
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                Fmt.distance(t.distance, imperial),
                fontSize = 34.sp, fontFamily = DashFonts.Display, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                "${t.count} ${if (t.count == 1) "trip" else "trips"} · ${Fmt.duration(t.moving)} driving",
                color = DashColors.Muted, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }

        DistanceBars(
            t.perBucket, t.perBucketCount, range.bucketLabels, range.bucketNames, imperial, selected,
        ) { i -> selected = if (selected == i) null else i }
        Text(
            if (selected == null) "Distance per ${range.unitLabel} · tap a bar for details" else "Tap the bar again to clear",
            color = DashColors.Muted, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryStat("Fuel used*", Fmt.fuel(t.fuel, imperial), Modifier.weight(1f))
            HistoryStat("Fuel cost*", t.cost?.let { Fmt.money(it, profile.currencySymbol) } ?: "--", Modifier.weight(1f))
            HistoryStat("Economy*", Fmt.economy(t.litersPer100, imperial), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryStat("Avg score", t.avgScore?.let { "%.0f".format(it) } ?: "--", Modifier.weight(1f))
            HistoryStat(
                "Avg speed",
                if (t.moving > 0) Fmt.speed(t.distance / (t.moving / 3600.0), imperial) else "--",
                Modifier.weight(1f),
            )
            HistoryStat("Longest", t.longest?.let { Fmt.distance(it, imperial) } ?: "--", Modifier.weight(1f))
        }
        val notes = buildList {
            add("*ECU fuel rate where available, with air-flow estimates for fallback and legacy trips")
            if (profile.pricePerLiter == null && t.cost == null) add("set a fuel price in Profile to see costs")
            if (trips.any { it.demo }) add("demo trips aren't counted")
        }
        Text(notes.joinToString("; "), color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * Distance per bucket. Tapping a bar highlights it with its distance in a bubble above, and the
 * caption shows which day/month it is and how many trips it holds; tapping it again clears that.
 */
@Composable
private fun DistanceBars(
    values: DoubleArray,
    counts: IntArray,
    labels: List<String>,
    names: List<String>,
    imperial: Boolean,
    selected: Int?,
    onSelect: (Int) -> Unit,
) {
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 0.0
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = DashColors.Muted, fontSize = 10.sp)
    val selectedLabelStyle = TextStyle(color = DashColors.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    val bubbleStyle = TextStyle(color = DashColors.Bg, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = DashFonts.Display)
    Column {
        // Caption: max by default; the tapped bucket's name and trip count once a bar is selected.
        Text(
            selected?.let { i -> "${names[i]} · ${counts[i]} ${if (counts[i] == 1) "trip" else "trips"}" }
                ?: if (max > 0) "max ${Fmt.distance(max, imperial)}" else "",
            color = if (selected != null) DashColors.Accent else DashColors.Muted,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth(),
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(124.dp)
                .pointerInput(values.size) {
                    detectTapGestures { pos ->
                        val i = (pos.x / (size.width.toFloat() / values.size)).toInt().coerceIn(0, values.size - 1)
                        onSelect(i)
                    }
                }
        ) {
            val labelBand = 18.dp.toPx()
            val base = size.height - labelBand
            // Room above the tallest bar for the value bubble.
            val maxBar = base - 30.dp.toPx()
            val n = values.size
            val slot = size.width / n
            val barW = (slot * 0.62f).coerceAtMost(28.dp.toPx())
            val r = CornerRadius((barW / 2).coerceAtMost(4.dp.toPx()))
            for (i in 0 until n) {
                val x = i * slot + (slot - barW) / 2
                val isSel = selected == i
                val dim = selected != null && !isSel
                // Empty buckets get a short stub so the time axis stays readable; a tapped empty one lights up.
                drawRoundRect(
                    if (isSel) DashColors.Accent else DashColors.Track,
                    Offset(x, base - 3.dp.toPx()), Size(barW, 3.dp.toPx()), r,
                )
                var top = base - 3.dp.toPx()
                if (max > 0 && values[i] > 0) {
                    val h = (values[i] / max * maxBar).toFloat().coerceAtLeast(3.dp.toPx())
                    top = base - h
                    drawRoundRect(
                        Brush.verticalGradient(listOf(DashColors.Accent, DashColors.Accent2), startY = top, endY = base),
                        Offset(x, top), Size(barW, h), r,
                        alpha = if (dim) 0.35f else 1f,
                    )
                }
                // Month view labels only every 7th day; show the tapped day's number too.
                // Neighbours of the tapped day give way so their numbers don't run into it.
                val crowded = labels.size > 12 && selected != null && !isSel && kotlin.math.abs(i - selected) <= 1
                val label = if (crowded) "" else labels[i].ifEmpty { if (isSel && labels.size > 12) "${i + 1}" else "" }
                if (label.isNotEmpty()) {
                    val tl = measurer.measure(label, if (isSel) selectedLabelStyle else labelStyle)
                    val lx = (i * slot + slot / 2 - tl.size.width / 2).coerceIn(0f, size.width - tl.size.width)
                    drawText(tl, topLeft = Offset(lx, base + 4.dp.toPx()))
                }
                if (isSel) {
                    // Value bubble above the bar, kept inside the chart at the edges.
                    val tb = measurer.measure(Fmt.distance(values[i], imperial), bubbleStyle)
                    val padX = 6.dp.toPx()
                    val padY = 3.dp.toPx()
                    val bw = tb.size.width + padX * 2
                    val bh = tb.size.height + padY * 2
                    val bx = (i * slot + slot / 2 - bw / 2).coerceIn(0f, size.width - bw)
                    val by = (top - bh - 4.dp.toPx()).coerceAtLeast(0f)
                    drawRoundRect(DashColors.Accent, Offset(bx, by), Size(bw, bh), CornerRadius(bh / 2))
                    drawText(tb, topLeft = Offset(bx + padX, by + padY))
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val bg by animateColorAsState(if (selected) DashColors.Accent.copy(alpha = 0.16f) else DashColors.Surface, label = "chipBg")
    Text(
        text,
        color = if (selected) DashColors.Accent else DashColors.Muted,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, if (selected) DashColors.Accent.copy(alpha = 0.45f) else DashColors.Border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun NavArrow(left: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (left) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = if (left) "Previous" else "Next",
            tint = if (enabled) DashColors.Text else DashColors.Track,
        )
    }
}

/** A stat in its own inset tile, so the overview reads differently from the trip cards below it. */
@Composable
private fun HistoryStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(DashColors.Bg.copy(alpha = 0.45f))
            .border(1.dp, DashColors.Border, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Text(label.uppercase(), color = DashColors.Muted, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, maxLines = 1)
        Text(value, fontSize = 16.sp, fontFamily = DashFonts.Display, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private class Totals(
    val count: Int,
    val distance: Double,
    val moving: Long,
    val fuel: Double?,
    val litersPer100: Double?,
    val cost: Double?,
    val avgScore: Double?,
    val longest: Double?,
    val perBucket: DoubleArray,
    val perBucketCount: IntArray,
)

private fun totals(real: List<Trip>, range: Range, pricePerLiter: Double?): Totals {
    val inRange = real.filter { it.id >= range.start && it.id < range.end }
    val withFuel = inRange.filter { it.fuelLiters != null }
    val fuel = withFuel.sumOf { it.fuelLiters ?: 0.0 }.takeIf { withFuel.isNotEmpty() }
    val fuelDistance = withFuel.sumOf { it.economyKm }
    val costs = inRange.mapNotNull { it.cost(pricePerLiter) }
    val scored = inRange.filter { it.score != null }
    // Weight by distance so a 2-minute hop doesn't count as much as a long drive.
    val avgScore = scored.takeIf { it.isNotEmpty() }?.let { list ->
        val w = list.sumOf { it.distanceKm.coerceAtLeast(0.1) }
        list.sumOf { it.score!!.score * it.distanceKm.coerceAtLeast(0.1) } / w
    }
    val perBucket = DoubleArray(range.bucketLabels.size)
    val perBucketCount = IntArray(range.bucketLabels.size)
    for (t in inRange) {
        val i = range.bucketStarts.indexOfLast { it <= t.id }.coerceIn(0, perBucket.size - 1)
        perBucket[i] += t.distanceKm
        perBucketCount[i]++
    }
    return Totals(
        count = inRange.size,
        distance = inRange.sumOf { it.distanceKm },
        moving = inRange.sumOf { it.movingSeconds },
        fuel = fuel,
        litersPer100 = fuel?.takeIf { fuelDistance >= 0.5 }?.let { withFuel.sumOf { trip -> trip.economyLitres } / fuelDistance * 100 },
        cost = costs.takeIf { it.isNotEmpty() }?.sum(),
        avgScore = avgScore,
        longest = inRange.maxOfOrNull { it.distanceKm },
        perBucket = perBucket,
        perBucketCount = perBucketCount,
    )
}

private fun buildRange(period: Period, offset: Int, trips: List<Trip>): Range {
    val loc = Locale.getDefault()
    val cal = Calendar.getInstance()
    cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
    fun fmt(pattern: String, ms: Long) = SimpleDateFormat(pattern, loc).format(Date(ms))

    return when (period) {
        Period.WEEK -> {
            // Weeks run Monday to Sunday, whatever the phone's locale says.
            cal.firstDayOfWeek = Calendar.MONDAY
            while (cal.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) cal.add(Calendar.DAY_OF_MONTH, -1)
            cal.add(Calendar.WEEK_OF_YEAR, offset)
            val starts = (0..7).map { val c = cal.clone() as Calendar; c.add(Calendar.DAY_OF_MONTH, it); c.timeInMillis }
            val title = when (offset) {
                0 -> "This week"
                -1 -> "Last week"
                else -> "${fmt("d MMM", starts[0])} – ${fmt("d MMM yyyy", starts[7] - 1)}"
            }
            Range(title, starts, starts.dropLast(1).map { fmt("EEE", it).take(2) }, "day")
        }
        Period.MONTH -> {
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.add(Calendar.MONTH, offset)
            val days = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
            val starts = (0..days).map { val c = cal.clone() as Calendar; c.add(Calendar.DAY_OF_MONTH, it); c.timeInMillis }
            val labels = (1..days).map { d -> if (d == 1 || d % 7 == 1) "$d" else "" }
            Range(fmt("MMMM yyyy", starts[0]), starts, labels, "day")
        }
        Period.YEAR -> {
            cal.set(Calendar.DAY_OF_YEAR, 1)
            cal.add(Calendar.YEAR, offset)
            val starts = (0..12).map { val c = cal.clone() as Calendar; c.add(Calendar.MONTH, it); c.timeInMillis }
            Range(fmt("yyyy", starts[0]), starts, starts.dropLast(1).map { fmt("MMM", it).take(1) }, "month")
        }
        Period.ALL -> {
            val first = Calendar.getInstance().apply { timeInMillis = trips.minOfOrNull { it.id } ?: cal.timeInMillis }
            val months = (cal.get(Calendar.YEAR) - first.get(Calendar.YEAR)) * 12 + cal.get(Calendar.MONTH) - first.get(Calendar.MONTH) + 1
            if (months <= 24) {
                // Up to two years: one bar per month, at least six so a new install isn't a single fat bar.
                val n = months.coerceAtLeast(6)
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.add(Calendar.MONTH, -(n - 1))
                val starts = (0..n).map { val c = cal.clone() as Calendar; c.add(Calendar.MONTH, it); c.timeInMillis }
                val labels = starts.dropLast(1).mapIndexed { i, ms ->
                    // Label every month when they fit, else every third.
                    if (n <= 12 || i % 3 == 0) fmt("MMM", ms) else ""
                }
                Range("All time", starts, labels, "month")
            } else {
                val years = (first.get(Calendar.YEAR)..cal.get(Calendar.YEAR) + 1).toList()
                val starts = years.map { y -> Calendar.getInstance().apply { clear(); set(y, Calendar.JANUARY, 1) }.timeInMillis }
                Range("All time", starts, years.dropLast(1).map { "$it" }, "year")
            }
        }
    }
}
