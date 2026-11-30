package com.obddash.trips

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Something the driving score counts against the driver, at [t] seconds into the trip. */
data class DrivingEvent(val t: Float, val kind: Kind) {
    enum class Kind(val label: String) { HARD_ACCEL("Hard acceleration"), HARD_BRAKE("Hard braking"), HIGH_RPM("High revs") }
}

/**
 * A 0–100 smoothness score for one trip, worked out from the 1 Hz log.
 *
 * Penalties:
 * - hard braking (6 points each) and hard acceleration (4 each), scaled down for trips over
 *   10 km so long drives aren't punished for having more chances to brake;
 * - 1 point per 10 s spent above [ScoreCalc.highRpmFraction] of the redline (up to 25);
 * - idling beyond 20 % of the trip, 1 point per 2 % (up to 15).
 */
data class DrivingScore(
    val score: Int,
    val hardAccels: Int,
    val hardBrakes: Int,
    val highRpmSeconds: Int,
    val idleSeconds: Int,
    val totalSeconds: Int,
) {
    val idlePercent: Int get() = if (totalSeconds > 0) (idleSeconds * 100f / totalSeconds).roundToInt() else 0

    val rating: String
        get() = when {
            score >= 85 -> "Smooth"
            score >= 70 -> "Good"
            score >= 50 -> "Fair"
            else -> "Rough"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("score", score).put("accel", hardAccels).put("brake", hardBrakes)
        .put("highRpm", highRpmSeconds).put("idle", idleSeconds).put("total", totalSeconds)

    companion object {
        fun fromJson(o: JSONObject) = DrivingScore(
            score = o.getInt("score"),
            hardAccels = o.optInt("accel"),
            hardBrakes = o.optInt("brake"),
            highRpmSeconds = o.optInt("highRpm"),
            idleSeconds = o.optInt("idle"),
            totalSeconds = o.optInt("total"),
        )

        /** Scores a saved log. */
        fun from(log: TripLog, redlineRpm: Float): Pair<DrivingScore, List<DrivingEvent>>? {
            val calc = ScoreCalc(redlineRpm)
            for (i in 0 until log.size) {
                calc.add(log.elapsed[i], log.speed[i].takeUnless { it.isNaN() }, log.rpm[i].takeUnless { it.isNaN() })
            }
            val km = calc.distanceKm
            return calc.result(km)?.let { it to calc.events }
        }
    }
}

/** Feeds on roughly once-a-second samples (as written to the trip log) and builds a [DrivingScore]. */
class ScoreCalc(redlineRpm: Float) {
    /** Revs above this share of the redline count as high. */
    private val highRpm = redlineRpm * HIGH_RPM_FRACTION

    val events = ArrayList<DrivingEvent>()
    private var accels = 0
    private var brakes = 0
    private var highRpmS = 0f
    private var idleS = 0f
    private var totalS = 0f
    var distanceKm = 0.0
        private set

    private var lastT = Float.NaN
    private var lastSpeed: Float? = null
    private var inAccel = false
    private var inBrake = false
    private var inHighRpm = false
    private var samples = 0

    fun add(t: Float, speed: Float?, rpm: Float?) {
        samples++
        val dt = if (lastT.isNaN()) 0f else t - lastT
        lastT = t
        // Gaps (lost connection) aren't a real 1 s step, so don't read acceleration across them.
        val step = dt in 0.5f..3f
        if (step) {
            totalS += dt
            if (speed != null) distanceKm += speed * dt / 3600.0
            if (speed != null && speed < 1f && rpm != null && rpm > 0f) idleS += dt
            if (rpm != null && rpm >= highRpm) {
                highRpmS += dt
                if (!inHighRpm) events += DrivingEvent(t, DrivingEvent.Kind.HIGH_RPM)
            }
        }
        inHighRpm = rpm != null && rpm >= highRpm

        val prev = lastSpeed
        if (step && speed != null && prev != null) {
            val a = (speed - prev) / 3.6f / dt // m/s²
            // One event per burst: count when it crosses the threshold, not every second it stays over.
            if (a >= HARD_ACCEL_MS2) {
                if (!inAccel) { accels++; events += DrivingEvent(t, DrivingEvent.Kind.HARD_ACCEL) }
                inAccel = true
            } else inAccel = false
            if (a <= -HARD_BRAKE_MS2) {
                if (!inBrake) { brakes++; events += DrivingEvent(t, DrivingEvent.Kind.HARD_BRAKE) }
                inBrake = true
            } else inBrake = false
        } else {
            inAccel = false
            inBrake = false
        }
        lastSpeed = speed
    }

    /** Null until there's enough data to judge (under a minute of driving). */
    fun result(distanceKm: Double): DrivingScore? {
        if (samples < 60 || totalS < 60f) return null
        val eventScale = 10.0 / max(distanceKm, 10.0)
        val eventPenalty = (6.0 * brakes + 4.0 * accels) * eventScale
        val rpmPenalty = min(25.0, highRpmS / 10.0)
        val idlePct = idleS / totalS * 100.0
        val idlePenalty = min(15.0, max(0.0, idlePct - 20.0) / 2.0)
        val score = (100.0 - eventPenalty - rpmPenalty - idlePenalty).coerceIn(0.0, 100.0)
        return DrivingScore(
            score = score.roundToInt(),
            hardAccels = accels,
            hardBrakes = brakes,
            highRpmSeconds = highRpmS.roundToInt(),
            idleSeconds = idleS.roundToInt(),
            totalSeconds = totalS.roundToInt(),
        )
    }

    companion object {
        /** About 0.3 g (0–100 km/h in under 10 s): a hard launch, not normal pulling away. */
        const val HARD_ACCEL_MS2 = 3.0f
        /** About 0.36 g: past normal braking, as in a late stop. */
        const val HARD_BRAKE_MS2 = 3.5f
        const val HIGH_RPM_FRACTION = 0.75f
    }
}
