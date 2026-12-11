package com.obddash.obd

/** SAE J1979 component temperatures. Byte zero advertises the available sensor slots. */
data class TempProbe(val pid: Int, val bit: Int, val offset: Int, val column: String, val label: String,
                     val word: Boolean = false) {
    fun decode(bytes: List<Int>): Float? {
        val mask = bytes.firstOrNull() ?: return null
        val wide = pid == 0x6B && (mask and (16 shl bit)) != 0
        if (!wide && (mask and (1 shl bit)) == 0) return null
        val high = bytes.getOrNull(offset) ?: return null
        if (!word) return high * (if (wide) 4f else 1f) - 40
        val low = bytes.getOrNull(offset + 1) ?: return null
        return (high * 256 + low) / 10f - 40
    }
}

object Temperatures {
    val probes = buildList {
        fun bank(pid: Int, bank: Int, count: Int, prefix: String, title: String, firstBit: Int, word: Boolean = false) {
            for (i in 0 until count) {
                val bit = firstBit + i
                add(TempProbe(pid, bit, 1 + bit * (if (word) 2 else 1),
                    "${prefix}_b${bank}s${i+1}_c", "$title B${bank}S${i+1}", word))
            }
        }
        bank(0x67, 1, 2, "coolant", "Coolant", 0)
        for (b in 1..2) {
            bank(0x68, b, 3, "intake", "Intake", (b-1)*3)
            bank(0x6B, b, 2, "egr", "EGR", (b-1)*2)
            bank(0x77, b, 2, "charge_air", "Charge air", (b-1)*2)
            bank(0x77+b, b, 4, "egt", "Exhaust", 0, true)
            for (i in 0..1) {
                val bit = (b-1)*2+i
                val side = if (i == 0) "inlet" else "outlet"
                add(TempProbe(0x7C, bit, 1+2*bit, "dpf_b${b}_${side}_c", "DPF B$b $side", true))
            }
        }
        add(TempProbe(0x6D, 2, 5, "fuel_rail_a_c", "Fuel rail A"))
        add(TempProbe(0x6D, 5, 10, "fuel_rail_b_c", "Fuel rail B"))
    }
    private val byPid = probes.groupBy { it.pid }

    fun decode(raw: Map<Int,String>): Map<TempProbe,Float> = buildMap {
        for ((pid, fields) in byPid) {
            val payload = raw[pid] ?: continue
            for (reply in payload.split(" | ")) {
                val bytes = reply.split(' ').map { it.toInt(16) }
                for (field in fields) field.decode(bytes)?.let { putIfAbsent(field, it) }
            }
        }
    }
}
