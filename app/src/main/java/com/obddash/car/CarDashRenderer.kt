package com.obddash.car

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import com.obddash.ConnState
import android.os.SystemClock
import com.obddash.PlotWindow
import com.obddash.R
import com.obddash.UiState
import com.obddash.ui.TileData
import com.obddash.ui.buildTiles
import kotlin.math.min

/** Draws the dashboard onto the Android Auto surface. Same look as the phone UI. */
class CarDashRenderer(context: Context) {

    private class Palette(
        val bg: Int, val surface: Int, val surfaceHigh: Int, val border: Int, val track: Int,
        val accent: Int, val accent2: Int, val red: Int, val amber: Int, val text: Int, val muted: Int,
        /** Ambient background glow strengths (accent top-left, accent2 bottom-right). */
        val glowAlpha: Int, val glow2Alpha: Int,
    )

    // Night: same palette as ui/Theme.kt
    private val night = Palette(
        bg = 0xFF07090D.toInt(), surface = 0xFF10141B.toInt(), surfaceHigh = 0xFF171C26.toInt(),
        border = 0x12FFFFFF, track = 0xFF1E2530.toInt(),
        accent = 0xFF22D3EE.toInt(), accent2 = 0xFF8B5CF6.toInt(), red = 0xFFFB4D6D.toInt(), amber = 0xFFFBBF24.toInt(),
        text = 0xFFF1F5F9.toInt(), muted = 0xFF8A94A6.toInt(),
        glowAlpha = 0x1A, glow2Alpha = 0x17,
    )

    // Day: light surfaces with deeper accents so they hold contrast in sunlight.
    private val day = Palette(
        bg = 0xFFF2F5F9.toInt(), surface = 0xFFE9EEF4.toInt(), surfaceHigh = 0xFFFFFFFF.toInt(),
        border = 0x1F0F172A, track = 0xFFD6DDE6.toInt(),
        accent = 0xFF0891B2.toInt(), accent2 = 0xFF7C3AED.toInt(), red = 0xFFE11D48.toInt(), amber = 0xFFD97706.toInt(),
        text = 0xFF0F172A.toInt(), muted = 0xFF526070.toInt(),
        glowAlpha = 0x14, glow2Alpha = 0x12,
    )

    private var p = night

    /** Switches between the night (dark) and day (light) palettes. */
    fun setDark(dark: Boolean) {
        p = if (dark) night else day
    }

    // Shorthands for the current palette.
    private val bg get() = p.bg
    private val surface get() = p.surface
    private val surfaceHigh get() = p.surfaceHigh
    private val border get() = p.border
    private val track get() = p.track
    private val accent get() = p.accent
    private val accent2 get() = p.accent2
    private val red get() = p.red
    private val amber get() = p.amber
    private val textColor get() = p.text
    private val muted get() = p.muted

    // Bundled fonts (variable); fall back to system fonts if loading fails.
    private val displayBase: Typeface = runCatching { ResourcesCompat.getFont(context, R.font.space_grotesk) }.getOrNull() ?: Typeface.DEFAULT
    private val bodyBase: Typeface = runCatching { ResourcesCompat.getFont(context, R.font.inter) }.getOrNull() ?: Typeface.DEFAULT
    private val display = weighted(displayBase, 600)
    private val body = weighted(bodyBase, 400)
    private val bodyMedium = weighted(bodyBase, 600)

    private fun weighted(base: Typeface, weight: Int): Typeface =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Typeface.create(base, weight, false)
        else Typeface.create(base, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)

    private val hits = mutableMapOf<String, RectF>()
    private var focus: String? = null
    private var expires = 0L

    fun tap(x: Float, y: Float, now: Long): Boolean {
        val key = hits.entries.firstOrNull { it.value.contains(x, y) }?.key ?: return false
        focus = if (focus == null) key else null
        expires = now + 15000
        return true
    }

    fun expire(now: Long): Boolean {
        if (focus == null || now < expires) return false
        focus = null
        return true
    }

    fun reset() {
        hits.clear()
        focus = null
    }


    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val linePath = Path()
    private val areaPath = Path()

    fun draw(c: Canvas, area: Rect, d: Float, s: UiState, permissionMissing: Boolean) {
        hits.clear()
        c.drawColor(bg)
        // Ambient glows, same as the phone background.
        val w = c.width.toFloat()
        val h = c.height.toFloat()
        fill.shader = RadialGradient(w * 0.1f, h * 0.05f, maxOf(w, h) * 0.6f, withAlpha(accent, p.glowAlpha), withAlpha(accent, 0), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, fill)
        fill.shader = RadialGradient(w * 0.95f, h * 0.9f, maxOf(w, h) * 0.6f, withAlpha(accent2, p.glow2Alpha), withAlpha(accent2, 0), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, fill)
        fill.shader = null

        val r = RectF(area).apply { inset(16 * d, 12 * d) }
        if (r.width() <= 0 || r.height() <= 0) return

        if (s.conn != ConnState.Connected) {
            focus = null
            drawStatus(c, r, d, s, permissionMissing)
            return
        }

        val byKey = buildTiles(s, allFields = true).associateBy { it.historyKey }
        val chosen = s.carTiles.mapNotNull { byKey[it] }
        val expanded = chosen.firstOrNull { it.historyKey == focus }
        if (expanded != null) {
            hits[expanded.historyKey] = r
            val scale = minOf(d * 2, r.height() / 125, r.width() / 170)
            drawTile(c, r, scale, expanded, s, expanded = true)
            return
        }
        focus = null
        if (chosen.isEmpty()) {
            text.color = muted
            text.textSize = 16*d
            text.textAlign = Paint.Align.CENTER
            c.drawText("Choose Android Auto tiles in your phone profile", r.centerX(), r.centerY(), text)
            return
        }
        val gap = 10*d
        val cols = (1..minOf(6, chosen.size)).maxBy { n ->
            val rows = (chosen.size+n-1)/n
            minOf((r.width()-gap*(n-1))/(n*145), (r.height()-gap*(rows-1))/(rows*92))
        }
        drawTiles(c, r, d, s, chosen, cols, (chosen.size+cols-1)/cols)
    }

    // ------------------------------------------------------------------ status

    private fun drawStatus(c: Canvas, r: RectF, d: Float, s: UiState, permissionMissing: Boolean) {
        val message = when {
            permissionMissing -> "Open OBD Dash on your phone once to allow Bluetooth access."
            s.conn == ConnState.Connecting -> s.message ?: "Connecting…"
            s.conn == ConnState.Error -> s.message ?: "Couldn't connect to the adapter."
            s.lastAddress == null -> "Open OBD Dash on your phone and connect to your adapter once. " +
                "After that it connects automatically here. Or tap Demo."
            else -> "Not connected. Tap Connect, or Demo to try it out."
        }
        val dot = when (s.conn) {
            ConnState.Connecting -> amber
            ConnState.Error -> red
            else -> muted
        }

        text.textAlign = Paint.Align.CENTER
        text.typeface = weighted(displayBase, 700)
        text.textSize = 30 * d
        text.color = textColor
        text.letterSpacing = 0f
        val titleY = r.centerY() - 24 * d
        // "OBD" in the accent gradient, "Dash" in white
        val full = text.measureText("OBD Dash")
        val obdW = text.measureText("OBD ")
        val left = r.centerX() - full / 2
        text.textAlign = Paint.Align.LEFT
        text.shader = LinearGradient(left, 0f, left + obdW, 0f, accent, accent2, Shader.TileMode.CLAMP)
        c.drawText("OBD ", left, titleY, text)
        text.shader = null
        c.drawText("Dash", left + obdW, titleY, text)
        fill.color = withAlpha(dot, 0x38)
        c.drawCircle(left - 16 * d, titleY - 10 * d, 9 * d, fill)
        fill.color = dot
        c.drawCircle(left - 16 * d, titleY - 10 * d, 4.5f * d, fill)

        text.textAlign = Paint.Align.LEFT
        text.typeface = body
        text.textSize = 16 * d
        text.color = muted
        val width = min(r.width(), 520 * d).toInt()
        val layout = StaticLayout.Builder.obtain(message, 0, message.length, text, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        c.save()
        c.translate(r.centerX() - width / 2f, titleY + 16 * d)
        layout.draw(c)
        c.restore()
    }

    // ------------------------------------------------------------------ tiles

    private fun drawTiles(c: Canvas, area: RectF, d: Float, s: UiState, chosen: List<TileData>, cols: Int, rows: Int) {
        val gap = 10 * d
        val tw = (area.width() - gap * (cols - 1)) / cols
        val th = (area.height() - gap * (rows - 1)) / rows
        chosen.forEachIndexed { i, t ->
            val col = i % cols
            val row = i / cols
            val left = area.left + col * (tw + gap)
            val top = area.top + row * (th + gap)
            val bounds = RectF(left, top, left + tw, top + th)
            hits[t.historyKey] = bounds
            drawTile(c, bounds, minOf(d, tw / 108, th / 78), t, s)
        }
    }

    private fun drawTile(c: Canvas, r: RectF, d: Float, t: TileData, state: UiState, expanded: Boolean = false) {
        // Glass card: lifted gradient + hairline border (amber-tinted when warning)
        val corner = 16 * d
        fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, surfaceHigh, surface, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, corner, corner, fill)
        fill.shader = null
        if (t.warn) {
            fill.color = withAlpha(amber, 0x1A)
            c.drawRoundRect(r, corner, corner, fill)
        }
        line.shader = null
        line.color = if (t.warn) withAlpha(amber, 0x59) else border
        line.strokeWidth = 1 * d
        c.drawRoundRect(r, corner, corner, line)
        val px = 12 * d

        // Label with a small gradient dot
        val labelY = r.top + 18 * d
        val dotX = r.left + px + 3 * d
        if (t.warn) {
            fill.color = amber
        } else {
            fill.shader = LinearGradient(dotX - 3 * d, 0f, dotX + 3 * d, 0f, accent, accent2, Shader.TileMode.CLAMP)
        }
        c.drawCircle(dotX, labelY - 3.5f * d, 3 * d, fill)
        fill.shader = null

        text.textAlign = Paint.Align.LEFT
        text.typeface = bodyMedium
        text.textSize = 10 * d
        text.letterSpacing = 0.12f
        text.color = muted
        val label = when (t.historyKey) {
            "OIL_TEMP" -> "Engine oil"
            "SUMP" -> "Transmission sump"
            "DESIRED_SLIP" -> "Desired slip"
            else -> t.label
        }
        c.drawText(ellipsize(label.uppercase(), r.width() - px * 2 - 10 * d), r.left + px + 10 * d, labelY, text)
        text.letterSpacing = 0f

        val valueSize = min(24 * d, r.height() * 0.3f)
        text.typeface = display
        text.textSize = valueSize
        text.color = if (t.warn) amber else textColor
        val valueY = labelY + valueSize + 2 * d
        // Raw payloads and VINs can be long; scale to fit rather than drawing
        // into adjacent tiles. Keep the original value available in the CSV.
        val available = (r.width() - px * 2 - if (t.unit.isEmpty()) 0f else 45 * d).coerceAtLeast(1f)
        val measured = text.measureText(t.value)
        if (measured > available) text.textSize = (valueSize * available / measured).coerceAtLeast(10 * d)
        val shown = ellipsize(t.value, available)
        c.drawText(shown, r.left + px, valueY, text)
        val vw = text.measureText(shown)

        text.typeface = bodyMedium
        text.textSize = 12 * d
        text.color = muted
        c.drawText(t.unit, r.left + px + vw + 5 * d, valueY, text)

        val spark = RectF(r.left + px, valueY + 8 * d, r.right - px, r.bottom - (if (expanded) 22 else 8) * d)
        if (expanded) spark.left += 40 * d
        if (spark.width() > 0 && spark.height() > 8 * d) {
            drawSparkline(c, spark, state.tileHistory(t.historyKey), state.historyTimes, t, if (t.warn) amber else accent, d, expanded)
        }
    }

    private fun ellipsize(s: String, maxWidth: Float): String {
        if (text.measureText(s) <= maxWidth) return s
        var end = s.length
        while (end > 1 && text.measureText(s, 0, end) + text.measureText("…") > maxWidth) end--
        return s.substring(0, end) + "…"
    }

    // ------------------------------------------------------------------ sparkline

    private fun drawSparkline(c: Canvas, r: RectF, points: FloatArray?, times: LongArray, tile: TileData, color: Int, d: Float, expanded: Boolean) {
        line.shader = null
        line.color = track
        line.strokeWidth = 1 * d
        line.pathEffect = DashPathEffect(floatArrayOf(2 * d, 4 * d), 0f)
        c.drawLine(r.left, r.bottom, r.right, r.bottom, line)
        line.pathEffect = null
        val right = r.right
        val now = SystemClock.elapsedRealtime()
        val pixelsPerSecond = PlotWindow.PIXELS_PER_SECOND
        if (expanded) {
            text.color = muted
            text.textSize = 9 * d
            text.textAlign = Paint.Align.RIGHT
            val stepSeconds = listOf(5, 10, 15, 30, 60, 120, 300).firstOrNull { it * pixelsPerSecond >= 40 * d } ?: 300
            var seconds = 0
            while (seconds * pixelsPerSecond <= r.width()) {
                val x = right - seconds * pixelsPerSecond
                c.drawLine(x, r.top, x, r.bottom, line)
                c.drawText(if (seconds == 0) "Now" else "−${seconds}s", x, r.bottom + 14 * d, text)
                seconds += stepSeconds
            }
        }
        if (points == null || points.size < 2 || times.size < points.size) return
        val window = PlotWindow(times, points.size, now, right, r.left)
        val first = window.first
        fun displayed(v: Float): Float = when (tile.unit) {
            "°F" -> v * 1.8f + 32
            "mph", "mi" -> v * 0.621371f
            else -> v
        }
        var lo = Float.POSITIVE_INFINITY
        var hi = Float.NEGATIVE_INFINITY
        for (i in first until points.size) {
            val v = displayed(points[i])
            if (v.isFinite()) { lo = minOf(lo, v); hi = maxOf(hi, v) }
        }
        if (!lo.isFinite()) return
        if (hi - lo < tile.minSpan) {
            val mid = (hi + lo) / 2f
            lo = mid - tile.minSpan / 2f
            hi = mid + tile.minSpan / 2f
        }
        val pad = ((hi - lo) * 0.08f).coerceAtLeast(0.001f)
        lo -= pad
        hi += pad
        val top = r.top
        val bottom = r.bottom
        fun y(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)
        if (expanded) {
            for (tick in listOf(lo, (lo + hi) / 2, hi)) {
                val tickY = y(tick)
                c.drawLine(r.left, tickY, right, tickY, line)
                val label = if (hi - lo < 10) "%.2f".format(tick) else "%.0f".format(tick)
                c.drawText(label, r.left - 3*d, tickY + 3*d, text)
            }
        }

        linePath.reset()
        areaPath.reset()
        var penDown = false
        var lastX = 0f
        var lastY = 0f
        for (i in first until points.size) {
            if (window.gapBefore(i)) {
                if (penDown) { areaPath.lineTo(lastX, bottom); areaPath.close() }
                penDown = false
            }
            val v = displayed(points[i])
            if (v.isNaN()) {
                if (penDown) { areaPath.lineTo(lastX, bottom); areaPath.close() }
                penDown = false
                continue
            }
            val px = window.x(i)
            val py = y(v)
            if (!penDown) {
                linePath.moveTo(px, py)
                areaPath.moveTo(px, bottom)
                areaPath.lineTo(px, py)
                penDown = true
            } else {
                linePath.lineTo(px, py)
                areaPath.lineTo(px, py)
            }
            lastX = px
            lastY = py
        }
        if (penDown) { areaPath.lineTo(lastX, bottom); areaPath.close() }

        fill.shader = LinearGradient(0f, top, 0f, bottom, withAlpha(color, 0x38), withAlpha(color, 0), Shader.TileMode.CLAMP)
        c.drawPath(areaPath, fill)
        fill.shader = null

        // Accent graphs get the cyan→violet gradient; warnings stay solid.
        line.color = color
        line.shader = if (color == accent) {
            LinearGradient(r.left, 0f, r.right, 0f, accent, accent2, Shader.TileMode.CLAMP)
        } else {
            null
        }
        line.strokeWidth = 2 * d
        c.drawPath(linePath, line)
        line.shader = null
    }

    private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)
}
