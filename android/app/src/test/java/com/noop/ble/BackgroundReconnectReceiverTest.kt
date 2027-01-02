package com.noop.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundReconnectReceiverTest {

    @Test
    fun resumesASavedStrapWhenBackgroundConnectionIsOn() {
        assertTrue(shouldResumeConnection(keepConnected = true, hasSavedStrap = true, disconnectedByUser = false))
    }

    @Test
    fun staysDownWhenAnyConditionFails() {
        assertFalse(shouldResumeConnection(keepConnected = false, hasSavedStrap = true, disconnectedByUser = false))
        assertFalse(shouldResumeConnection(keepConnected = true, hasSavedStrap = false, disconnectedByUser = false))
        assertFalse(shouldResumeConnection(keepConnected = true, hasSavedStrap = true, disconnectedByUser = true))
    }
}
