package com.headmon.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MonitoringMathTest {

    @Test
    fun rollDeltaWrapsAtNinetyDegrees() {
        assertEquals(2f, calculateRollDelta(89f, -89f), 0.001f)
        assertEquals(1f, calculateRollDelta(-90f, 89f), 0.001f)
        assertEquals(10f, calculateRollDelta(85f, -85f), 0.001f)
    }

    @Test
    fun yawDeltaStillWrapsAtOneEightyDegrees() {
        assertEquals(10f, calculateAngleDelta(175f, -175f), 0.001f)
        assertEquals(20f, calculateAngleDelta(170f, -170f), 0.001f)
    }
}
