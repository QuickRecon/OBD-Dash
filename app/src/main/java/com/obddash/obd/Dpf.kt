package com.obddash.obd

/** SAE J1979 Mode 01, bank 1. Respect each field's support bit. */
enum class Dpf(val pid: Int, val column: String, val label: String, val unit: String) {
    REGEN(0x8B, "dpf_regen", "DPF regeneration", ""),
    TRIGGER(0x8B, "dpf_trigger_pct", "DPF regen trigger", "%"),
    MINUTES(0x8B, "dpf_avg_interval_min", "Mean regen interval", "min"),
    DISTANCE(0x8B, "dpf_avg_interval_km", "Mean regen distance", "km"),
    INLET(0x7A, "dpf_inlet_kpa", "DPF inlet", "kPa"),
    DELTA(0x7A, "dpf_delta_kpa", "DPF differential", "kPa"),
    OUTLET(0x7A, "dpf_outlet_kpa", "DPF outlet", "kPa");

    fun display(value: Float): String = when (this) {
        REGEN -> when (value.toInt()) {
            0 -> "Off"
            1 -> "Passive"
            2 -> "Active"
            else -> "Running"
        }
        INLET, DELTA, OUTLET -> "%.2f".format(value)
        TRIGGER -> "%.1f".format(value)
        else -> value.toInt().toString()
    }

    companion object {
        fun decode(raw: Map<Int, String>): Map<Dpf, Float> = buildMap {
            for (pid in listOf(0x7A, 0x8B)) {
                val parts = raw[pid]?.split(' ') ?: continue
                if (parts.size != 7 || parts.any { it.length != 2 || it.toIntOrNull(16) !in 0..255 }) continue
                val bytes = parts.map { it.toInt(16) }
                fun supported(bit: Int) = bytes[0] and (1 shl bit) != 0
                fun word(i: Int) = bytes[i] * 256 + bytes[i + 1]
                if (pid == 0x7A) {
                    if (supported(0)) put(DELTA, word(1).toShort() / 100f)
                    if (supported(1)) put(INLET, word(3) / 100f)
                    if (supported(2)) put(OUTLET, word(5) / 100f)
                } else {
                    if (supported(0)) put(REGEN, when {
                        bytes[1] and 1 == 0 -> 0f
                        !supported(1) -> 3f
                        bytes[1] and 2 != 0 -> 2f
                        else -> 1f
                    })
                    if (supported(4)) put(TRIGGER, bytes[2] * 100f / 255)
                    if (supported(5)) put(MINUTES, word(3).toFloat())
                    if (supported(6)) put(DISTANCE, word(5).toFloat())
                }
            }
        }
    }
}

/** Reuse one background slot for aftertreatment. Always rotate other sensors too. */
internal class BackgroundRotation {
    private var priorityIndex = 0
    private var ordinaryIndex = 0

    fun next(background: List<Int>, ranger: Boolean): List<Int> {
        val priority = if (ranger) listOf(0x78, 0x8B, 0x7A).filter { it in background } else emptyList()
        val other = background - priority.toSet()
        val slots = minOf(3, background.size)
        val reserved = if (priority.isEmpty()) 0 else maxOf(1, slots - other.size)
        return buildList {
            repeat(reserved) { add(priority[priorityIndex++ % priority.size]) }
            repeat(slots - reserved) { add(other[ordinaryIndex++ % other.size]) }
        }
    }
}
