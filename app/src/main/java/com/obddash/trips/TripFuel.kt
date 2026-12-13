package com.obddash.trips

import com.obddash.FuelType
import com.obddash.InstantFuel
import com.obddash.obd.Pid

/** Integrate adjacent logged snapshots, including fuel burned at a standstill. */
class TripFuel {
    private var previous: InstantFuel? = null
    private var previousTime = 0.0
    var litres = 0.0
        private set
    var ecuSeconds = 0.0
        private set
    var mafSeconds = 0.0
        private set
    var matchedLitres = 0.0
        private set
    var matchedKm = 0.0
        private set
    var matchedSeconds = 0.0
        private set
    val measuredLitres get() = litres.takeIf { ecuSeconds + mafSeconds > 0 }
    val source get() = when {
        ecuSeconds > 0 && mafSeconds > 0 -> "ECU and MAF fallback"
        ecuSeconds > 0 -> "ECU fuel rate"
        mafSeconds > 0 -> "MAF estimate"
        else -> "No fuel coverage"
    }

    fun add(seconds: Double, current: InstantFuel) {
        val start = previous
        val dt = seconds - previousTime
        previous = current
        previousTime = seconds
        if (start?.lph == null || current.lph == null || dt <= 0 || dt > 6) return
        val volume = (start.lph + current.lph) * dt / 7200
        litres += volume
        for (point in listOf(start, current)) {
            if (point.source == "ecu_015e") ecuSeconds += dt / 2 else mafSeconds += dt / 2
        }
        if (start.speed != null && current.speed != null) {
            matchedLitres += volume
            matchedKm += (start.speed + current.speed) * dt / 7200
            matchedSeconds += dt
        }
    }
}

/** The numeric PID and age columns precede the free-text metadata in every extended log. */
class CsvFuelColumns(header: List<String>, private val fuel: FuelType) {
    private val fields = listOf(Pid.FUEL_RATE, Pid.MAF, Pid.SPEED).map { pid ->
        val hex = "%02x".format(java.util.Locale.US, pid.code)
        val legacy = when (pid) { Pid.MAF -> "maf_gs"; Pid.SPEED -> "speed_kmh"; else -> "" }
        val column = header.indexOf("pid_01_${hex}_${pid.name.lowercase(java.util.Locale.US)}")
        Triple(pid, if (column >= 0) column else header.indexOf(legacy), header.indexOf("age_01_${hex}_ms"))
    }

    fun sample(parts: List<String>): InstantFuel {
        val values = mutableMapOf<Pid, Float>()
        val times = mutableMapOf<Int, Long>()
        for ((pid, column, ageColumn) in fields) {
            val value = parts.getOrNull(column)?.toFloatOrNull() ?: continue
            val age = if (ageColumn < 0) 0L else parts.getOrNull(ageColumn)?.toLongOrNull() ?: continue
            if (age < 0) continue
            values[pid] = value
            times[pid.code] = -age
        }
        return InstantFuel.sample(values, times, 0L, fuel)
    }
}
