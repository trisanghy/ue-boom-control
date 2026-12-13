package com.trisanghy.ueboomcontrol
import org.junit.Test
import org.junit.Assert.*
class SpeakerBatteryTelemetryTest {
    @Test fun readsCapturedChargingInfo(){
        val r=SpeakerBatteryTelemetry.decode(byteArrayOf(1,0x7f,0x10,0x31,0x5f,8,0,0x58,0,0x0e,0,0))!!
        assertEquals(95,r.percent);assertEquals(4145,r.voltageMv);assertEquals(false,r.plugged);assertEquals(88,r.currentRaw)
    }
    @Test fun readsChargeFlagsAndRejectsUnknown(){
        val b=byteArrayOf(1,0x7f,0x10,0x97.toByte(),99,7,0,0,0,0,0,0)
        assertEquals(true,SpeakerBatteryTelemetry.decode(b)!!.plugged)
        b[5]=4;assertNull(SpeakerBatteryTelemetry.decode(b)!!.plugged)
        b[4]=101;assertNull(SpeakerBatteryTelemetry.decode(b))
        assertNull(SpeakerBatteryTelemetry.decode(byteArrayOf(1)))
    }
}
