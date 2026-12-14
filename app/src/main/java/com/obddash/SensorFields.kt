package com.obddash

import com.obddash.obd.Pid
import java.util.Locale

/** Fixed Mode 01 domain keeps saved tile keys and CSV schemas stable across reconnects. */
val SENSOR_CODES = (1..0xFF).filterNot(Pid::isBitmask)
val EXTRA_TILE_LABELS = linkedMapOf(
    "ADAPTER" to "Adapter", "PROTOCOL" to "Protocol", "VIN" to "VIN",
    "RATE" to "Readings per second",
)
    .apply { com.obddash.obd.RangerPid.entries.forEach { put(it.name, it.label) } }
    .apply { com.obddash.obd.Temperatures.probes.forEach { put(it.column, it.label) } }
    .apply { com.obddash.obd.Dpf.entries.forEach { put(it.column, it.label) } }
val EXTRA_TILE_KEYS = EXTRA_TILE_LABELS.keys.toList()
fun rawTileKey(code: Int): String = "RAW_%02X".format(Locale.US, code)
fun rawTileCode(key: String): Int? = key.takeIf { it.matches(Regex("RAW_[0-9A-F]{2}")) }
    ?.removePrefix("RAW_")?.toIntOrNull(16)?.takeIf { it in SENSOR_CODES }
fun tilePidCode(key: String): Int? = Pid.entries.firstOrNull { it.name == key }?.code ?: com.obddash.obd.Temperatures.probes.firstOrNull { it.column == key }?.pid ?: com.obddash.obd.Dpf.entries.firstOrNull { it.column == key }?.pid ?: rawTileCode(key)
