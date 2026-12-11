package com.obddash

import com.obddash.obd.*
import com.obddash.ui.buildTiles
import org.junit.Assert.*
import org.junit.Test

class RangerTest {
    @Test fun completeAndTruncatedMultiFrameResponses() {
        val reply = "00B\r0:417807058C04\r1:E605DC0000\r"
        assertEquals("07 05 8C 04 E6 05 DC 00 00", ObdParser.rawValue(reply, 0x78))
        assertNull(ObdParser.rawValue(reply.substringBefore("1:"), 0x78))
        assertNull(ObdParser.rawValue(reply.replace("1:", "2:"), 0x78))
        assertEquals("00 | 01", ObdParser.rawValue("410D00\r410D01", 0x0D))
        assertNull(ObdParser.rawValue("7F224178", 0x78))
    }

    @Test fun fordRequestsValidateIdentifierWidthAndSignedScale() {
        val sump = requireNotNull(RangerPid.SUMP.read("621E1C0500", 123))
        assertEquals(80f, sump.value, 0f)
        assertEquals("05 00", sump.raw)
        assertEquals(-8f, RangerPid.SLIP.read("62 1E 14 FF E0", 100)!!.value, 0f)
        assertNull(RangerPid.SLIP.read("621E130100", 123))
        assertNull(RangerPid.SLIP.read("621E14FF", 123))
        assertEquals(1600f, RangerPid.TURBINE.read("621E131900", 10)!!.value, 0f)
        assertEquals("80.0", buildTiles(UiState(transmission = mapOf(RangerPid.SUMP to sump)))
            .single { it.historyKey == "SUMP" }.value.replace(',', '.'))
    }

    @Test fun metricConsumptionAndStoppedState() {
        val state = UiState(tripDistanceKm = 50.0, tripFuelLiters = 5.0,
            values = mapOf(Pid.MAF to 10f, Pid.SPEED to 0f))
        assertEquals(10.0, state.tripLitersPer100Km!!, 0.0001)
        assertNull(state.instantLitersPer100Km)
        assertEquals(23.5215, state.copy(imperial = true).economyDisplay(10.0)!!, 0.001)
    }
}
