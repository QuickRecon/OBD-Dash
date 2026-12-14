package com.obddash.obd

import java.util.Locale

/** A physical-address read inventory. Each transaction releases the adapter to trip polling. */
internal class FaultScan(
    private val request: suspend (String, String) -> String,
    private val line: (String) -> Unit,
) {
    private class ScanLimit : Exception()
    private val remaining = mutableMapOf<String, Int>()

    private fun hex(n: Int) = "%02X".format(Locale.US, n)
    private fun List<Int>.hex() = joinToString("") { hex(it) }

    private suspend fun read(address: String, command: String, marker: String): List<Int>? {
        val budget = remaining.getOrDefault(address, 128)
        if (budget <= 0) throw ScanLimit()
        remaining[address] = budget - 1
        line("  Request $address $command")
        val raw = try {
            request(address, command)
        } catch (error: Exception) {
            line("  Interrupted at $address $command · ${error.message ?: error.javaClass.simpleName}")
            throw error
        }
        line("$command → " + raw.ifBlank { "Timeout" }.replace('\r', ' ').replace('\n', ' '))
        val service = command.take(2).toInt(16)
        val reply = ObdParser.diagnosticReply(raw, service)
        if (reply != null && reply.size == 3 && reply[0] == 0x7F && reply[1] == service) {
            val reason = when (reply[2]) {
                0x11, 0x12 -> "Unsupported service or subfunction"
                0x78 -> "Pending without final response"
                else -> "Negative response"
            }
            line("  $reason (NRC ${hex(reply[2])}).")
            return null
        }
        if (reply != null && reply.toList().hex().startsWith(marker)) return reply.drop(marker.length / 2)
        line(when {
            raw.isBlank() -> "  Timeout."
            raw.trim().equals("NO DATA", true) -> "  No data from module."
            else -> "  Unavailable (no matching complete response)."
        })
        return null
    }

    suspend fun run() {
        val modules = listOf("PCM" to "7E0", "TCM" to "7E1")
        // Secure both manufacturer fault lists before optional snapshot requests.
        for ((name, address) in modules) {
            line("\n$name · request $address")
            moduleFaults(address)
        }
        for ((name, address) in modules) {
            line("\n$name · additional records")
            try {
                scanModule(address)
            } catch (_: ScanLimit) {
                line("  Partial module report: 128-request limit reached.")
            }
        }
    }

    private suspend fun scanModule(address: String) {
        for ((service, label) in listOf(3 to "Stored", 7 to "Pending", 10 to "Permanent")) {
            line(label)
            val data = read(address, hex(service), hex(service + 64)) ?: continue
            val count = data.firstOrNull()
            if (count == null || data.size < 1 + 2 * count) {
                line("  Incomplete code list.")
                continue
            }
            val codes = data.drop(1).take(2 * count).chunked(2).map { DtcParser.decode(it.hex()) }
            line("  " + codes.joinToString().ifEmpty { "No codes reported." })
        }
        line("Stored module snapshots")
        val index = read(address, "1903", "5903")
        val snapshots = if (index != null && index.size % 4 == 0) {
            if (index.isEmpty()) line("  No indexed snapshots.")
            index.chunked(4).map { it.hex() }
        } else {
            line("  No complete snapshot index. Skipping snapshot reads.")
            emptyList()
        }
        for (record in snapshots.distinct()) {
            val data = read(address, "1904$record", "5904" + record.take(6)) ?: continue
            line(if (data.size > 1) "  Snapshot payload retained above (module-specific identifiers)." else "  No snapshot payload returned.")
        }
        emissionFrames(address)
    }

    private suspend fun moduleFaults(address: String) {
        line("Module fault memory and status since last clear")
        val data = read(address, "1902AF", "5902") ?: return
        if (data.isEmpty() || (data.size - 1) % 4 != 0) {
            line("  Incomplete status records.")
            return
        }
        val mask = data.first()
        val labels = listOf("test failed", "failed this cycle", "pending", "confirmed",
            "test incomplete since clear", "failed since clear", "test incomplete this cycle", "warning requested")
        val records = data.drop(1).chunked(4)
        if (records.isEmpty()) line("  No matching faults reported (supported status mask 0x${hex(mask)}).")
        for (record in records) {
            val status = mask and record.last()
            val flags = labels.filterIndexed { bit, _ -> status and (1 shl bit) != 0 }
            val id = record.take(3).hex()
            line("  ${DtcParser.decode(id.take(4))}:${id.takeLast(2)} · status 0x${hex(record.last())} · ${flags.joinToString()}")
        }
    }

    private suspend fun emissionFrames(address: String) {
        line("Emissions freeze frames (Mode 02)")
        for (frame in 0..255) {
            val f = hex(frame)
            val cause = read(address, "0202$f", "4202$f") ?: return
            if (cause.size < 2) { line("  Incomplete frame identifier."); return }
            val code = cause.take(2).hex()
            if (code == "0000") { line("  No frame reported at index $frame."); return }
            line("  Frame $frame · ${DtcParser.decode(code)}")
            for (base in 0..224 step 32) {
                val key = hex(base) + f
                val mask = read(address, "02$key", "42$key") ?: break
                if (mask.size < 4) { line("  Incomplete supported-PID bitmap."); break }
                fun supported(bit: Int) = mask[bit / 8] and (128 shr (bit % 8)) != 0
                for (bit in 0..30) {
                    val pid = base + bit + 1
                    if (!supported(bit) || pid == 2) continue
                    val suffix = hex(pid) + f
                    val bytes = read(address, "02$suffix", "42$suffix") ?: continue
                    val field = Pid.byCode[pid] ?: continue
                    if (bytes.size >= field.bytes) line("  ${field.label} = ${field.decode(bytes.toIntArray())} ${field.unit}")
                }
                if (!supported(31)) break
            }
        }
    }
}
