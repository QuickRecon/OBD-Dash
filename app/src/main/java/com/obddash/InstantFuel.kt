package com.obddash

import com.obddash.obd.Pid

data class InstantFuel(val lph: Double?, val source: String?, val speed: Float?) {
    val per100: Double? get() = speed?.takeIf { it >= 1 }?.let { kmh -> lph?.let { 100 * it / kmh } }
    val idle: Boolean get() = speed != null && speed < 1

    companion object {
        fun sample(values: Map<Pid, Float>, times: Map<Int, Long>, now: Long, fuel: FuelType): InstantFuel {
            fun fresh(pid: Pid, maxAge: Long): Float? {
                val at = times[pid.code] ?: return null
                return values[pid]?.takeIf { now - at in 0..maxAge && it.isFinite() && it >= 0 }
            }
            val speed = fresh(Pid.SPEED, 5000)
            fresh(Pid.FUEL_RATE, 5000)?.let { return InstantFuel(it.toDouble(), "ecu_015e", speed) }
            val maf = fresh(Pid.MAF, 15000) ?: return InstantFuel(null, null, speed)
            return InstantFuel(maf * 3600.0 / fuel.afr / fuel.densityGPerL, "maf_estimate", speed)
        }
    }
}
