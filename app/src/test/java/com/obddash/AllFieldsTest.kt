package com.obddash

import com.obddash.obd.ObdParser
import com.obddash.obd.Pid
import com.obddash.trips.PidCsv
import com.obddash.trips.TripLog
import com.obddash.ui.buildTiles
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class AllFieldsTest {
    @Test fun carTilesIncludePreviouslyHiddenSensorsAndRawAndTextFields() {
        val state = UiState(supported = Pid.entries.toSet(),
            values = mapOf(Pid.OIL_TEMP to 95f), rawSupported = listOf(0xFE),
            rawValues = mapOf(0xFE to "12 AB"), carVin = "TESTVIN")
        val all = buildTiles(state, allFields = true).associateBy { it.historyKey }
        Pid.entries.forEach { assertTrue(it.name, it.name in all) }
        assertEquals("12 AB", all["RAW_FE"]?.value)
        assertEquals("TESTVIN", all["VIN"]?.value)
        assertFalse(buildTiles(state).any { it.historyKey == Pid.OIL_TEMP.name })
    }

    @Test fun expandedCsvStillLoadsExistingTripGraphsAndGpsColumns() {
        val file = File.createTempFile("extended-trip", ".csv")
        try {
            val extension = PidCsv.row(emptyMap(), mapOf(0xFE to "AA BB"), emptyMap(), 0)
            file.writeText("time,elapsed_s,speed_kmh,rpm,throttle_pct,load_pct,coolant_c,intake_c,maf_gs,fuel_level_pct,battery_v,lat,lon," + PidCsv.header + "\n" +
                "2026-12-09 12:00:00,0,50,1500,20,40,90,30,10,60,14,-31.95,115.86,$extension\n" +
                "2026-12-09 12:00:01,1,51,1600,21,41,91,31,11,59,14,-31.96,115.87,$extension\n")
            val log = requireNotNull(TripLog.read(file))
            assertEquals(2, log.size)
            assertEquals(1600f, log.rpm[1], 0f)
            assertEquals(91f, log.coolant[1], 0f)
            assertEquals(-31.96, log.lat[1], 0.000001)
            assertTrue(log.hasRoute)
        } finally { file.delete() }
    }

    @Test fun csvIncludesBackgroundSensorsUnknownHighPidsAndAges() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val cells = PidCsv.row(mapOf(Pid.OIL_TEMP to 97.125f, Pid.FUEL_RATE to 2.375f),
                mapOf(0xFE to "01 AB CD", 0x03 to "02 00"), mapOf(0xFE to 1200L), 2500L).split(',')
            assertEquals(PidCsv.columns.size, cells.size)
            val row = PidCsv.columns.zip(cells).toMap()
            assertEquals("97.125", row["pid_01_5c_oil_temp"])
            assertEquals("2.375", row["pid_01_5e_fuel_rate"])
            assertEquals("01 AB CD", row["raw_01_fe"])
            assertEquals("1300", row["age_01_fe_ms"])
            assertEquals("02 00", row["raw_01_03"])
            assertEquals("", row["pid_01_0c_rpm"])
            assertNull(row["raw_01_80"])
        } finally { Locale.setDefault(previous) }
    }

    @Test fun everyDecodedSensorAndRawStatusCanBeSelectedWithoutKeyCollisions() {
        assertEquals(CAR_TILE_KEYS.size, CAR_TILE_KEYS.toSet().size)
        Pid.entries.forEach { assertTrue(it.name in CAR_TILE_KEYS); assertEquals(it.code, tilePidCode(it.name)) }
        assertTrue(rawTileKey(0xFE) in CAR_TILE_KEYS)
        assertEquals(0xFE, tilePidCode("RAW_FE"))
        assertNull(rawTileCode("RAW_100"))
        assertNull(rawTileCode("RAW_20"))
    }

    @Test fun payloadsPreserveMultipleResponderLinesAndNeverLogNoDataAsZero() {
        assertEquals("01 02 | AB CD", ObdParser.rawValue("41030102\r4103ABCD", 3))
        assertNull(ObdParser.rawValue("NO DATA\r>", 3))
        assertEquals(setOf(0xE1, 0xFF), ObdParser.supported("41 E0 80 00 00 02", 0xE0))
    }
}
