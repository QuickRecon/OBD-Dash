package com.obddash.obd

import java.util.Locale

/** Read-only Ford TCM data identifiers, sent to 7E1 on 11-bit CAN. */
enum class RangerPid(val did: String, val column: String, val label: String, val unit: String, val periodMs: Long) {
    SUMP("1E1C", "sump_c", "Transmission sump", "°C", 4000),
    SLIP("1E14", "converter_slip_rpm", "Converter slip", "rpm", 800),
    TURBINE("1E13", "turbine_rpm", "Turbine speed", "rpm", 800),
    GEAR("1E12", "commanded_gear", "Commanded gear", "", 1000),
    DESIRED_SLIP("1E35", "desired_converter_slip_rpm", "Desired converter slip", "rpm", 800);

    val rawColumn = "raw_7e1_22_" + did.lowercase(Locale.US)
    val ageColumn = "age_7e1_22_" + did.lowercase(Locale.US) + "_ms"

    fun read(reply: String, now: Long): RangerSample? {
        val bytes = ObdParser.payloads(reply, "62$did").singleOrNull() ?: return null
        if (bytes.size != (if (this == GEAR) 1 else 2)) return null
        val word = if (bytes.size == 2) bytes[0] * 256 + bytes[1] else bytes[0]
        val value = when (this) {
            SUMP -> word.toShort() / 16f
            SLIP, DESIRED_SLIP -> word.toShort() / 4f
            TURBINE -> word / 4f
            GEAR -> word.toFloat()
        }
        return RangerSample(value, bytes.joinToString(" ") { "%02X".format(Locale.US, it) }, now)
    }
}

data class RangerSample(val value: Float, val raw: String, val at: Long, val header: String = "7E1")
