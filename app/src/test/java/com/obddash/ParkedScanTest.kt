package com.obddash

import com.obddash.obd.ModuleReply
import com.obddash.obd.SocketResult
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ParkedScanTest {
    @Test fun distinguishesFaultsEmptyNegativeAndSilence() {
        assertEquals("Answered · 0 DTC", ModuleReply.parse("5902AF").outcome)
        val fault = ModuleReply.parse("007\r0:5902AF074000\r1:28")
        assertEquals("Answered · 1 DTC", fault.outcome)
        assertEquals("P0740:00 · status 28", fault.details.single())
        assertEquals("Unsupported (NRC 12)", ModuleReply.parse("7F1912").outcome)
        assertEquals("No reply", ModuleReply.parse("NO DATA").outcome)
        assertEquals("Inconclusive", ModuleReply.parse("5902AFF1").outcome)
        assertEquals("Inconclusive", ModuleReply.parse("7F2212").outcome)
    }

    @Test fun incompleteReportRetainsSocketAndOnlyFinishedModules() {
        val file = File.createTempFile("Socket_2026-", ".txt")
        try {
            file.writeText("Socket: Rear socket\nResult\tPCM\tNo reply\nResult\tABS\tAnswered · 0 DTC\n")
            val scan = SocketResult.read(file)!!
            assertEquals("Rear socket", scan.label)
            assertEquals("No reply", scan.modules["PCM"])
            assertNull(scan.modules["Gateway"])
        } finally { file.delete() }
    }
}
