package com.obddash.trips

import com.obddash.SENSOR_CODES
import com.obddash.obd.Pid
import java.util.Locale

/**
 * Append-only extension to the original trip CSV. A fixed superset of Mode 01
 * columns means a changed ECU support bitmap on reconnect cannot lose fields.
 * Numeric values retain metric units and Float precision. Raw payloads keep
 * undecoded/status fields too. Age is time since the last successful response,
 * not since the last repeated snapshot. No response is an empty cell, never 0.
 */
object PidCsv {
    private val metadataColumns = listOf("vin_09_02", "adapter", "protocol", "readings_per_s") +
        com.obddash.obd.RangerPid.entries.filterNot { it == com.obddash.obd.RangerPid.DESIRED_SLIP }.flatMap { listOf(it.column, it.rawColumn, it.ageColumn) } +
        listOf("converter_slip_est_rpm", "turbine_minus_engine_sample_ms") +
        com.obddash.obd.RangerPid.DESIRED_SLIP.let { listOf(it.column, it.rawColumn, it.ageColumn) } +
        listOf("raw_7e0_22_1e35", "age_7e0_22_1e35_ms",
            "instant_fuel_lph", "instant_fuel_l_per_100km", "instant_fuel_source") +
        com.obddash.obd.Temperatures.probes.map { it.column } + "elm_01_78_reply" +
        com.obddash.obd.Dpf.entries.map { it.column }
    val columns: List<String> = Pid.entries.map {
        "pid_01_%02x_%s".format(Locale.US, it.code, it.name.lowercase(Locale.US))
    } + SENSOR_CODES.flatMap { code ->
        listOf("raw_01_%02x".format(Locale.US, code), "age_01_%02x_ms".format(Locale.US, code))
    } + metadataColumns
    val header: String = columns.joinToString(",")

    fun row(values: Map<Pid, Float>, raw: Map<Int, String>, sampledAt: Map<Int, Long>, now: Long,
            metadata: Map<String, String> = emptyMap()): String {
        val numeric = Pid.entries.map { values[it]?.takeIf(Float::isFinite)?.toString().orEmpty() }
        val payloads = SENSOR_CODES.flatMap { code ->
            listOf(raw[code].orEmpty(), sampledAt[code]?.let { (now - it).coerceAtLeast(0).toString() }.orEmpty())
        }
        return (numeric + payloads + metadataColumns.map { metadata[it].orEmpty() })
            .joinToString(",", transform = ::escape)
    }

    private fun escape(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
            "\"${s.replace("\"", "\"\"")}\"" else s
}
