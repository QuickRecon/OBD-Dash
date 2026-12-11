package com.obddash

import org.junit.Assert.*
import org.junit.Test

class BackgroundConnectionTest {
    @Test fun projectionControlsAutomaticConnections() {
        val idle = BackgroundConnection()
        assertFalse(idle.automaticAllowed)
        assertFalse(idle.copy(phoneVisible = true).automaticAllowed)
        val driving = idle.copy(projected = true)
        assertTrue(driving.automaticAllowed)
        assertTrue(driving.sessionAllowed)
        assertFalse(driving.copy(projected = false).sessionAllowed)
    }

    @Test fun explicitPhoneSessionEndsInBackground() {
        val foreground = BackgroundConnection(manual = true, phoneVisible = true)
        assertTrue(foreground.sessionAllowed)
        assertFalse(foreground.automaticAllowed)
        assertFalse(foreground.copy(phoneVisible = false).sessionAllowed)
    }

    @Test fun disablingRestrictionAllowsStandaloneBackgroundLogging() {
        val standalone = BackgroundConnection(restricted = false)
        assertTrue(standalone.sessionAllowed)
        assertTrue(standalone.automaticAllowed)
        assertFalse(standalone.copy(restricted = true).sessionAllowed)
    }
}
