package com.obddash

import com.obddash.trips.CsvFuelColumns
import com.obddash.trips.TripFuel
import org.junit.Assert.*
import org.junit.Test

class TripFuelTest {
    @Test fun staleEcuFallsBackButZeroIsValid() {
        val c = CsvFuelColumns(listOf("pid_01_5e_fuel_rate", "age_01_5e_ms",
            "maf_gs", "age_01_10_ms", "speed_kmh"), FuelType.DIESEL)
        fun sample(age: String, mafAge: String) = c.sample(listOf("0", age, "12", mafAge, "0"))
        assertEquals(0.0, sample("5000", "0").lph!!, 0.0)
        assertEquals(12 * 3600 / 14.5 / 832, sample("5001", "15000").lph!!, 1e-8)
        assertNull(sample("", "15001").lph)
        assertNull(sample("", "").lph)
    }

    @Test fun legacyCsvWithoutAgesUsesRecordedMaf() {
        val c = CsvFuelColumns(listOf("speed_kmh", "maf_gs"), FuelType.PETROL)
        assertEquals("maf_estimate", c.sample(listOf("45", "15")).source)
    }

    @Test fun countsIdleAndDoesNotBridgeGapsOrMixMissingSpeedIntoEconomy() {
        val t = TripFuel()
        fun add(sec: Int, speed: Float?, rate: Double?) =
            t.add(sec.toDouble(), InstantFuel(rate, "ecu_015e", speed))
        add(0, 0f, 3.6)
        add(2, 0f, 3.6)
        add(4, 36f, 7.2)
        add(5, null, 7.2)
        add(6, 36f, null)
        add(7, 36f, 7.2)
        add(20, 36f, 7.2)
        assertEquals(0.007, t.measuredLitres!!, 1e-9)
        assertEquals(0.005, t.matchedLitres, 1e-9)
        assertEquals(0.01, t.matchedKm, 1e-9)
        assertEquals(5.0, t.ecuSeconds, 0.0)
    }
}
