package com.noop.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HuamiNeedsPairingMessageTest {

    @Test
    fun xiaomiBandGetsBroadcastAndHealthConnectAdviceNotZepp() {
        // The advertised name a Xiaomi Smart Band 11 uses, verified on hardware.
        val msg = HuamiHrSource.needsPairingMessage(ExperimentalBrand.recognise("Xiaomi Smart Band 11 932A"))
        assertTrue(msg.contains("Heart rate broadcast"))
        assertTrue(msg.contains("Health Connect"))
        assertFalse(msg.contains("Zepp"))
    }

    @Test
    fun amazfitAndUnknownKeepTheZeppAdvice() {
        assertTrue(HuamiHrSource.needsPairingMessage(ExperimentalBrand.AMAZFIT).contains("Zepp app"))
        assertTrue(HuamiHrSource.needsPairingMessage(null).contains("Zepp app"))
    }
}
