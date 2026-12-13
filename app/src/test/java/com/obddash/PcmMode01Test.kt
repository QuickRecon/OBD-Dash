package com.obddash

import com.obddash.obd.*
import com.obddash.trips.PidCsv
import org.junit.Assert.*
import org.junit.Test

class PcmMode01Test {
    private val frames = "7E8100B417807058C04\r7E821E605DC0000AAAA"
    private val expected = "417807058C04E605DC0000"

    @Test fun threeTemperaturesFromOnePcmReplyReachCsv() {
        val message = requireNotNull(PcmMode01.message(frames, 0x78))
        assertEquals(expected, message)
        val raw = mapOf(0x78 to requireNotNull(ObdParser.rawValue(message, 0x78)))
        val temps = Temperatures.decode(raw).mapKeys { it.key.column }
        val row = PidCsv.row(emptyMap(), raw, mapOf(0x78 to 100L), 110L, temps.mapValues { it.value.toString() })
        val fields = PidCsv.columns.zip(row.split(',')).toMap()
        assertEquals(listOf("102.0","85.4","110.0",""), (1..4).map { fields["egt_b1s${it}_c"] })
        assertEquals("10", fields["age_01_78_ms"])
    }

    @Test fun acceptsDlcAndFormatterVariants() {
        assertEquals(expected, PcmMode01.message("7E8 8 10 0B 41 78 07 05 8C 04\r7E8 6 21 E6 05 DC 00 00", 0x78))
        val compact = "0:417807058C04\r1:E605DC0000"
        assertEquals(expected, PcmMode01.message(compact, 0x78))
        assertEquals(expected, PcmMode01.message("00B\r$compact", 0x78))
    }

    @Test fun missingWrongOrMixedFramesCannotBecomeExhaustReadings() {
        assertNull(PcmMode01.message(frames.substringBefore('\r'), 0x78))
        assertNull(PcmMode01.message(frames.replace("7E821","7E921"), 0x78))
        assertNull(PcmMode01.message(frames.replace("7E821","7E822"), 0x78))
        assertNull(PcmMode01.message(frames, 0x79))
        assertNull(PcmMode01.message("0:417807058C04", 0x78))
        assertNull(PcmMode01.message("7E806417807058C04", 0x78))
    }

    @Test fun wideningChartRevealsHistoryAtSamePixelSpeed() {
        val times = LongArray(1201) { it * 250L }
        val small = PlotWindow(times, times.size, 300000, 200f, 0f)
        val wide = PlotWindow(times, times.size, 300000, 800f, 0f)
        assertEquals(250000L, times[small.first])
        assertEquals(100000L, times[wide.first])
        assertEquals(4f, small.x(1200) - small.x(1196), 0.001f)
        assertEquals(4f, wide.x(1200) - wide.x(1196), 0.001f)
    }

    @Test fun fuelHistorySurvivesBothThresholdCrossings() {
        val flow = floatArrayOf(1f,2f,1f)
        val moving = floatArrayOf(5f,Float.NaN,6f)
        val state = UiState(history = mapOf(FUEL_FLOW_HISTORY to flow, FUEL_INSTANT_KEY to moving))
        for (speed in listOf(1f,0f,1f)) {
            val updated = state.copy(instant = InstantFuel(1.0,"ecu_015e",speed))
            assertSame(if (speed < 1) flow else moving, updated.tileHistory(FUEL_INSTANT_KEY))
        }
    }
}
