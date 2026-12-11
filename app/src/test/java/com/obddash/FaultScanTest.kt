package com.obddash

import com.obddash.obd.FaultScan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FaultScanTest {
    @Test fun distinguishesHistoryPermanentAndBothSnapshotTypes() = runBlocking {
        val report = mutableListOf<String>()
        val commands = mutableListOf<Pair<String,String>>()
        FaultScan({ address, cmd ->
            commands += address to cmd
            if (address == "7E1") "NO DATA" else when (cmd) {
                "03", "07" -> if (cmd == "03") "4300" else "4700"
                "0A" -> "4A010740"
                "1902AF" -> "5902FF07400028"
                "1903" -> "590307400001"
                "190407400001" -> "00A\r0:590407400028\r1:01011234"
                "020200" -> "4202000740"
                "020000" -> "42000000100000"
                "020C00" -> "420C001F40"
                "020201" -> "4202010000"
                else -> error(cmd)
            }
        }, report::add).run()
        val text = report.joinToString("\n")
        assertTrue(text.contains("P0740:00 · status 0x28 · confirmed, failed since clear"))
        assertTrue(text.contains("  P0740\n"))
        assertTrue(text.contains("RPM = 2000.0 rpm"))
        assertTrue(text.contains("Snapshot payload retained"))
        assertFalse(text.substringAfter("TCM ·").contains("No codes reported"))
        assertTrue(commands.none { it.second.startsWith("04") || it.second.startsWith("14") })
    }

    @Test fun requestsAllSnapshotsIfIndexIsUnavailable() = runBlocking {
        val requests = mutableListOf<Pair<String, String>>()
        val report = mutableListOf<String>()
        FaultScan({ module, cmd ->
            requests += module to cmd
            when {
                module == "7E1" && cmd == "1902AF" -> "5902AF07300020"
                cmd == "1903" -> "7F1912"
                cmd == "0A" -> "4A00"
                else -> "NO DATA"
            }
        }, report::add).run()
        assertTrue(("7E1" to "1904073000FF") in requests)
        assertFalse(("7E0" to "1904073000FF") in requests)
        assertEquals(2, report.count { it.trim() == "No codes reported." })
    }

    @Test fun rejectsTruncationAndPreservesNegativeResponse() = runBlocking {
        val report = mutableListOf<String>()
        FaultScan({ _, cmd -> when (cmd) {
            "0A" -> "4A020740"
            "1902AF" -> "5902FF0740"
            "1903" -> "7F1912"
            else -> "NO DATA"
        } }, report::add).run()
        assertTrue(report.any { "Incomplete code list" in it })
        assertTrue(report.any { "Incomplete status records" in it })
        assertTrue(report.any { "7F1912" in it })
        assertFalse(report.any { "No codes reported" in it })
    }
}
