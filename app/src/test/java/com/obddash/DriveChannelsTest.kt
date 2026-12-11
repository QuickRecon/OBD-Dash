package com.obddash

import com.obddash.obd.*
import com.obddash.trips.PidCsv
import com.obddash.ui.buildTiles
import org.junit.Assert.*
import org.junit.Test

class DriveChannelsTest {
    @Test fun fuelSourceAndSpeedBoundary() {
        val values = mapOf(Pid.MAF to 10f, Pid.FUEL_RATE to 2f, Pid.SPEED to 0f)
        val times = values.keys.associate { it.code to 1000L }
        fun sample(speed: Float, rate: Float = 2f, clock: Map<Int, Long> = times) =
            InstantFuel.sample(values + mapOf(Pid.SPEED to speed, Pid.FUEL_RATE to rate), clock, 3000, FuelType.DIESEL)
        val idle = sample(0.99f)
        assertNull(idle.per100)
        assertEquals(2.0, idle.lph!!, 0.0)
        assertEquals("L/h", buildTiles(UiState(instant = idle, supported = setOf(Pid.FUEL_RATE)))
            .single { it.historyKey == FUEL_INSTANT_KEY }.unit)
        assertEquals(200.0, sample(1f).per100!!, 0.0)
        assertEquals(4.0, sample(50f).per100!!, 0.0)
        assertEquals(0.0, sample(50f, 0f).per100!!, 0.0)
        assertEquals("maf_estimate", sample(50f, clock = times - Pid.FUEL_RATE.code).source)
        assertNull(sample(50f, clock = times - Pid.SPEED.code).per100)
        assertNull(InstantFuel.sample(values, times, 20000, FuelType.DIESEL).lph)
    }

    @Test fun temperatureMasksLengthsAndDesiredSlip() {
        val actual = Temperatures.decode(mapOf(0x78 to "07 05 8C 04 B0 06 40", 0x6B to "02 00 49 00 00",
            0x6D to "07 00 01 00 02 50", 0x77 to "01 40 00 00 00")).mapKeys { it.key.column }
        assertEquals(6, actual.size)
        assertEquals(102f, actual["egt_b1s1_c"]!!, 0f)
        assertEquals(120f, actual["egt_b1s3_c"]!!, 0f)
        assertEquals(33f, actual["egr_b1s2_c"]!!, 0f)
        assertEquals(40f, actual["fuel_rail_a_c"]!!, 0f)
        assertEquals(24f, actual["charge_air_b1s1_c"]!!, 0f)
        assertEquals(-12f, RangerPid.DESIRED_SLIP.read("621E35FFD0", 42)!!.value, 0f)
        assertNull(RangerPid.DESIRED_SLIP.read("621E140000", 42))
        assertEquals(PidCsv.columns.size, PidCsv.columns.distinct().size)
    }
}
