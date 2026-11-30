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
    val inRange = real.filter { it.id >= range.start && it.id < range.end }

    val distance = inRange.sumOf { it.distanceKm }
    val withFuel = inRange.filter { it.fuelLiters != null }
    val fuel = withFuel.sumOf { it.fuelLiters ?: 0.0 }.takeIf { withFuel.isNotEmpty() }
    val fuelDistance = withFuel.sumOf { it.distanceKm }
    val litersPer100 = fuel?.takeIf { fuelDistance >= 0.5 }?.let { it / fuelDistance * 100 }
    val costs = inRange.mapNotNull { it.cost(profile.pricePerLiter) }
    val scored = inRange.filter { it.score != null }
    // Weight by distance so a 2-minute hop doesn't count as much as a long drive.
    val avgScore = scored.takeIf { it.isNotEmpty() }?.let { list ->
        val w = list.sumOf { it.distanceKm.coerceAtLeast(0.1) }
        list.sumOf { it.score!!.score * it.distanceKm.coerceAtLeast(0.1) } / w
    }
    val moving = inRange.sumOf { it.movingSeconds }
    val longest = inRange.maxByOrNull { it.distanceKm }

    val perBucket = DoubleArray(range.bucketLabels.size)
    for (t in inRange) {
        val i = range.bucketStarts.indexOfLast { it <= t.id }.coerceIn(0, perBucket.size - 1)
        perBucket[i] += t.distanceKm
    }

    DashCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("HISTORY", color = DashColors.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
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

        DistanceBars(perBucket, range.bucketLabels, imperial)
        Text(
            "Distance per ${range.unitLabel}",
            color = DashColors.Muted, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        )

        Row {
            HistoryStat("Trips", "${inRange.size}", Modifier.weight(1f))
            HistoryStat("Distance", Fmt.distance(distance, imperial), Modifier.weight(1f))
            HistoryStat("Driving", Fmt.duration(moving), Modifier.weight(1f))
        }
        Row {
            HistoryStat("Fuel used*", Fmt.fuel(fuel, imperial), Modifier.weight(1f))
            HistoryStat(
                "Fuel cost*",
                if (costs.isEmpty()) "--" else Fmt.money(costs.sum(), profile.currencySymbol),
                Modifier.weight(1f),
            )
            HistoryStat("Economy*", Fmt.economy(litersPer100, imperial), Modifier.weight(1f))
        }
        Row {
            HistoryStat("Avg score", avgScore?.let { "%.0f".format(it) } ?: "--", Modifier.weight(1f))
            HistoryStat(
                "Avg speed",
                if (moving > 0) Fmt.speed(distance / (moving / 3600.0), imperial) else "--",
                Modifier.weight(1f),
            )
            HistoryStat("Longest", longest?.let { Fmt.distance(it.distanceKm, imperial) } ?: "--", Modifier.weight(1f))
        }
        val notes = buildList {
            add("*estimated from air flow")
            if (profile.pricePerLiter == null && costs.isEmpty()) add("set a fuel price in Profile to see costs")
            if (trips.any { it.demo }) add("demo trips aren't counted")
        }
        Text(notes.joinToString("; "), color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun DistanceBars(values: DoubleArray, labels: List<String>, imperial: Boolean) {
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 0.0
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = DashColors.Muted, fontSize = 10.sp)
    Box(Modifier.fillMaxWidth().height(116.dp)) {
        Canvas(Modifier.fillMaxWidth().height(116.dp)) {
            val labelBand = 18.dp.toPx()
            val base = size.height - labelBand
            // Leave room at the top for the "max" caption so the tallest bar never runs into it.
            val maxBar = base - 22.dp.toPx()
            val n = values.size
            val slot = size.width / n
            val barW = (slot * 0.62f).coerceAtMost(28.dp.toPx())
            val r = CornerRadius((barW / 2).coerceAtMost(4.dp.toPx()))
            for (i in 0 until n) {
                val x = i * slot + (slot - barW) / 2
                // Empty buckets get a short stub so the time axis stays readable.
                drawRoundRect(DashColors.Track, Offset(x, base - 3.dp.toPx()), Size(barW, 3.dp.toPx()), r)
                if (max > 0 && values[i] > 0) {
                    val h = (values[i] / max * maxBar).toFloat().coerceAtLeast(3.dp.toPx())
                    drawRoundRect(
                        Brush.verticalGradient(listOf(DashColors.Accent, DashColors.Accent2), startY = base - h, endY = base),
                        Offset(x, base - h), Size(barW, h), r,
                    )
                }
                // Centred under the bar, free to spill past a narrow slot (e.g. "29" in a month view).
                val label = labels[i]
                if (label.isNotEmpty()) {
                    val t = measurer.measure(label, labelStyle)
                    val lx = (i * slot + slot / 2 - t.size.width / 2).coerceIn(0f, size.width - t.size.width)
                    drawText(t, topLeft = Offset(lx, base + 4.dp.toPx()))
                }
            }
        }
        if (max > 0) {
            Text(
                "max ${Fmt.distance(max, imperial)}",
                color = DashColors.Muted, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp,
                modifier = Modifier.align(Alignment.TopEnd),
            )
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

@Composable
private fun HistoryStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 2.dp)) {
        Text(label.uppercase(), color = DashColors.Muted, style = MaterialTheme.typography.labelSmall)
        Text(value, fontSize = 17.sp, fontFamily = DashFonts.Display, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun buildRange(period: Period, offset: Int, trips: List<Trip>): Range {
    val loc = Locale.getDefault()
    val cal = Calendar.getInstance()
    cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
    fun fmt(pattern: String, ms: Long) = SimpleDateFormat(pattern, loc).format(Date(ms))

    return when (period) {
        Period.WEEK -> {
            while (cal.get(Calendar.DAY_OF_WEEK) != cal.firstDayOfWeek) cal.add(Calendar.DAY_OF_MONTH, -1)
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
