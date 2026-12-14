package com.obddash.obd

import java.io.File
import java.util.Locale

internal enum class ParkedModule(val label: String, val tx: String, val rx: String) {
    PCM("PCM", "7E0", "7E8"), TCM("TCM", "7E1", "7E9"), ABS("ABS", "760", "768"),
    FOUR_WD("4WD", "761", "769"), GWM("Gateway", "716", "71E"), BCM("BCM", "726", "72E")
}

internal data class ModuleReply(val outcome: String, val details: List<String> = emptyList()) {
    companion object {
        fun parse(raw: String): ModuleReply {
            if (raw.isBlank() || raw.trim().equals("NO DATA", true)) return ModuleReply("No reply")
            val bytes = ObdParser.diagnosticReply(raw, 0x19) ?: return ModuleReply("Inconclusive")
            if (bytes.size == 3 && bytes[0] == 0x7F && bytes[1] == 0x19)
                return ModuleReply(when (bytes[2]) {
                    0x78 -> "Pending without final reply"
                    0x11, 0x12 -> "Unsupported (NRC %02X)".format(Locale.US, bytes[2])
                    else -> "Answered (NRC %02X)".format(Locale.US, bytes[2])
                })
            if (bytes.size < 3 || bytes[0] != 0x59 || bytes[1] != 2 || (bytes.size - 3) % 4 != 0)
                return ModuleReply("Inconclusive")
            val faults = bytes.drop(3).chunked(4).map { record ->
                val code = DtcParser.decode("%02X%02X".format(Locale.US, record[0], record[1]))
                "%s:%02X · status %02X".format(Locale.US, code, record[2], record[3])
            }
            return ModuleReply("Answered · ${faults.size} DTC", faults)
        }
    }
}

internal data class SocketResult(val label: String, val file: File, val modules: Map<String, String>) {
    companion object {
        fun read(file: File): SocketResult? {
            if (!file.name.startsWith("Socket_")) return null
            val lines = file.readLines()
            val label = lines.firstOrNull { it.startsWith("Socket: ") }?.removePrefix("Socket: ") ?: return null
            val modules = lines.filter { it.startsWith("Result\t") }.map { it.split('\t') }
                .filter { it.size == 3 }.associate { it[1] to it[2] }
            return SocketResult(label, file, modules)
        }
    }
}
