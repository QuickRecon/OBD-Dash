package com.obddash.obd

/** Parses raw ELM327 text responses. */
object ObdParser {

    private fun Char.isHex() = this in '0'..'9' || this in 'A'..'F'

    /**
     * Returns the data bytes following "41 <pid>" for every ECU line that answered.
     * Works with spaces on or off, echo on or off, and multi-ECU replies.
     */
    fun dataBytes(raw: String, pid: Int): List<IntArray> =
        payloads(raw, "41%02X".format(java.util.Locale.US, pid))

    /** ATH0/CAF1 returns short messages directly, and longer ones as a byte
     * count followed by numbered lines. Publish only complete messages. */
    fun payloads(raw: String, marker: String): List<IntArray> {
        val result = mutableListOf<IntArray>()
        fun emit(message: String) {
            if (!message.startsWith(marker) || message.length <= marker.length ||
                message.length % 2 != 0 || !message.all { it.isHex() }) return
            result += message.drop(marker.length).chunked(2).map { it.toInt(16) }.toIntArray()
        }
        var expected = 0
        var frame = 0
        val buffer = StringBuilder()
        for (original in raw.uppercase().lineSequence()) {
            val line = original.trim().replace(" ", "")
            if (line.isEmpty()) continue
            if (line.length == 3 && line.all { it.isHex() }) {
                expected = 2 * line.toInt(16)
                frame = 0
                buffer.clear()
            } else if (line.getOrNull(1) == ':') {
                val data = line.drop(2)
                if (expected == 0 || line[0].digitToIntOrNull(16) != frame ||
                    data.isEmpty() || data.length % 2 != 0 || !data.all { it.isHex() }) {
                    expected = 0
                    continue
                }
                buffer.append(data)
                frame = (frame + 1) % 16
                if (buffer.length >= expected) {
                    emit(buffer.substring(0, expected))
                    expected = 0
                }
            } else {
                expected = 0
                emit(line)
            }
        }
        return result
    }

    /** Ignore only leading response-pending frames for this service. Reject ambiguous finals. */
    fun diagnosticReply(raw: String, service: Int): IntArray? {
        val pending = intArrayOf(0x7F, service, 0x78)
        // Reports flatten line breaks to spaces. Split only a full matching pending prefix.
        val prefix = "7F%02X78".format(java.util.Locale.US, service)
        val normalized = raw.trim().replace(Regex("(?i)^($prefix) +"), "$1\r")
        val messages = payloads(normalized, "")
        if (messages.isEmpty()) return null
        val final = messages.dropWhile { it.contentEquals(pending) }
        return if (final.isEmpty()) pending else final.singleOrNull()
    }

    /** Preserve all payload lines that answered; no invented numeric decoder. */
    fun rawValue(raw: String, pid: Int): String? = dataBytes(raw, pid)
        .takeIf { it.isNotEmpty() }?.joinToString(" | ") { bytes ->
            bytes.joinToString(" ") { "%02X".format(java.util.Locale.US, it) }
        }

    fun value(pid: Pid, raw: String): Float? {
        val bytes = dataBytes(raw, pid.code).firstOrNull { it.size >= pid.bytes } ?: return null
        return pid.decode(bytes)
    }

    /** Decodes a "supported PIDs" bitmask reply (0100, 0120, 0140…). */
    fun supported(raw: String, base: Int): Set<Int> {
        val result = mutableSetOf<Int>()
        for (bytes in dataBytes(raw, base)) {
            if (bytes.size < 4) continue
            for (bit in 0 until 32) {
                if ((bytes[bit / 8] shr (7 - bit % 8)) and 1 == 1) result += base + bit + 1
            }
        }
        return result
    }

    /**
     * Parses a mode 09 PID 02 (VIN) reply. Handles:
     *  - CAN multi-frame: "014" / "0: 49 02 01 31 47 31" / "1: 4A 43 …" / "2: …"
     *  - older protocols: five lines "49 02 0N AA BB CC DD"
     * Returns the 17-character VIN, or null if the reply doesn't contain one.
     */
    fun vin(raw: String): String? {
        val hex = StringBuilder()
        for (line in raw.uppercase().split('\r', '\n')) {
            var l = line.replace(" ", "").trim()
            if (l.isEmpty()) continue
            l = l.replace(Regex("^[0-9A-F]:"), "")          // CAN frame index
            if (!l.all { it.isHex() }) continue                // NO DATA, SEARCHING, etc.
            if (l.startsWith("4902")) l = l.drop(6)            // "49 02" + count/sequence byte
            else if (l.length <= 3) continue                   // CAN byte-count header
            hex.append(l)
        }
        val text = hex.chunked(2).filter { it.length == 2 }
            .map { it.toInt(16).toChar() }
            .filter { it in 'A'..'Z' || it in '0'..'9' }
            .joinToString("")
        return text.takeLast(17).takeIf { it.length == 17 }
    }

    /** Parses ATRV output such as "12.6V". */
    fun voltage(raw: String): Float? =
        Regex("""(\d{1,2}(?:\.\d+)?)\s*V""").find(raw)?.groupValues?.get(1)?.toFloatOrNull()
}
