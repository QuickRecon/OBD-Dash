package com.obddash.obd

/** These Ranger engine PIDs require more than one classic CAN frame. */
internal object PcmMode01 {
    val longPids = setOf(0x68, 0x69, 0x6D, 0x70, 0x71, 0x78, 0x7A, 0x7F, 0x83, 0x8B)

    /** ELM ATH1, with or without spaces/optional one-digit DLC. Only join
     * complete consecutive frames from the physically addressed engine ECU. */
    fun message(reply: String, pid: Int): String? {
        val marker = "41%02X".format(java.util.Locale.US, pid)
        fun valid(body: String): Boolean {
            if (!body.startsWith(marker) || body.length <= marker.length) return false
            if (pid != 0x78) return true
            val mask = body.substring(4, 6).toInt(16) and 15
            val slots = Integer.SIZE - Integer.numberOfLeadingZeros(mask)
            return body.length >= 6 + 4 * slots
        }
        // Some clones acknowledge ATH1 but still send ELM-formatted lines.
        val lines = reply.trim().uppercase().lines().map { it.filterNot(Char::isWhitespace) }
        if (lines.none { it.startsWith("7E8") || it.startsWith("7E9") }) {
            // For bank 1 EGT the standard full body is 11 bytes including 41 78.
            // Supply the missing count only when that complete layout can be checked.
            val numbered = pid == 0x78 && lines.firstOrNull()?.startsWith("0:") == true
            val formatted = if (numbered) "00B\r$reply" else reply
            val payload = ObdParser.dataBytes(formatted, pid).singleOrNull() ?: return null
            val body = marker + payload.joinToString("") { "%02X".format(java.util.Locale.US, it) }
            return body.takeIf(::valid)
        }
        var length = 0
        var sequence = 1
        val data = StringBuilder()
        for (line in reply.uppercase().lineSequence()) {
            val compact = line.filterNot(Char::isWhitespace)
            if (!compact.startsWith("7E8")) continue
            var frame = compact.drop(3)
            if (frame.length % 2 == 1) {
                if (frame.first().digitToIntOrNull(16) != frame.length / 2) return null
                frame = frame.drop(1)
            }
            if (frame.length !in 2..16 || frame.any { it.digitToIntOrNull(16) == null }) return null
            val pci = frame.take(2).toInt(16)
            when (pci shr 4) {
                0 -> {
                    length = 0
                    val size = pci and 15
                    if (size in 1..7 && frame.length >= 2 + size*2) {
                        val body = frame.substring(2, 2 + size*2)
                        if (valid(body)) return body
                    }
                }
                1 -> {
                    if (frame.length != 16) return null
                    length = frame.take(4).toInt(16) and 0xFFF
                    if (length <= 7) return null
                    data.clear()
                    data.append(frame.drop(4))
                    sequence = 1
                }
                2 -> {
                    if (length == 0 || pci and 15 != sequence) return null
                    val needed = minOf(14, length*2 - data.length)
                    if (frame.length < 2 + needed) return null
                    data.append(frame, 2, 2 + needed)
                    if (data.length == length*2) return data.toString().takeIf(::valid)
                    sequence = (sequence + 1) and 15
                }
            }
        }
        return null
    }
}
