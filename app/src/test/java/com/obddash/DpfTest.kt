package com.obddash

import com.obddash.obd.BackgroundRotation
import com.obddash.obd.Dpf
import org.junit.Assert.*
import org.junit.Test

class DpfTest {
    @Test fun rangerReportsInletAndRollingAverages() {
        val values = Dpf.decode(mapOf(0x7A to "02 00 00 07 D0 00 00", 0x8B to "7F 00 00 00 FB 00 72"))
        assertEquals(20f, values[Dpf.INLET])
        assertNull(values[Dpf.DELTA])
        assertEquals(251f, values[Dpf.MINUTES])
        assertEquals(114f, values[Dpf.DISTANCE])
        assertEquals(0f, values[Dpf.REGEN])
        assertEquals(2f, Dpf.decode(mapOf(0x8B to "03 03 00 00 00 00 00"))[Dpf.REGEN])
        assertTrue(Dpf.decode(mapOf(0x8B to "7F 00 00")).isEmpty())
    }

    @Test fun rotationPreservesSlotsAndCoverage() {
        val rotation = BackgroundRotation()
        val fields = (1..40).toList() + listOf(0x78, 0x7A, 0x8B)
        val batch = List(60) { rotation.next(fields, true) }
        assertTrue(batch.all { it.distinct().size == 3 })
        assertEquals(fields.toSet(), batch.flatten().toSet())
        assertEquals(20, batch.count { 0x78 in it })
        for (size in 0..3) assertEquals(size, rotation.next(fields.takeLast(size), true).size)
    }
}
