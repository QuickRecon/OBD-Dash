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
        assertEquals(listOf("7E0" to "1902AF", "7E1" to "1902AF"), commands.take(2))
        val text = report.joinToString("\n")
        assertTrue(text.contains("P0740:00 · status 0x28 · confirmed, failed since clear"))
        assertTrue(text.contains("  P0740\n"))
        assertTrue(text.contains("RPM = 2000.0 rpm"))
        assertTrue(text.contains("Snapshot payload retained"))
        assertFalse(text.substringAfter("TCM · additional records").contains("No codes reported"))
        assertTrue(commands.none { it.second.startsWith("04") || it.second.startsWith("14") })
    }

    @Test fun skipsUnindexedSnapshots() = runBlocking {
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
        assertFalse(requests.any { it.second.startsWith("1904") })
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

    @Test fun rangerPendingAndNumberedResponses() = runBlocking {
        val report = mutableListOf<String>()
        val pcm = "7F1978\r5902FF18710028"
        val tcm = "00F\r0:5902FF070600\r1:20070700201921\r2:006C"
        FaultScan({ address, cmd ->
            when (cmd) {
                "1902AF" -> if (address == "7E0") pcm else tcm
                "1903" -> "7F1912"
                else -> "NO DATA"
            }
        }, report::add).run()
        for (code in listOf("P1871", "P0706", "P0707", "P1921"))
            assertTrue(report.any { code in it })
        assertEquals("Answered · 1 DTC", com.obddash.obd.ModuleReply.parse(pcm).outcome)
        assertEquals("Answered · 1 DTC", com.obddash.obd.ModuleReply.parse("7F1978 5902FF18710028").outcome)
        assertNull(com.obddash.obd.ObdParser.diagnosticReply("5902FF\r5902FF", 0x19))
        assertNull(com.obddash.obd.ObdParser.diagnosticReply("7F2278\r5902FF", 0x19))
    }
}
