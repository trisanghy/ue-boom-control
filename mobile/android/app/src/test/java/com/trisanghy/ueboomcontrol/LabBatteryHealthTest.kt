package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabBatteryHealthTest {
    @Test fun capacity(){
        assertEquals(3200,LabBatteryHealth.design("BOOM 3")!!.mah)
        assertEquals(3130,LabBatteryHealth.design("MEGABOOM 3")!!.mah)
        assertNull(LabBatteryHealth.design("unknown"))
        assertEquals(25.0,LabBatteryHealth.wear(3200,2400)!!,0.00001)
        assertNull(LabBatteryHealth.wear(3200,0))
    }
    @Test fun comparablePlayback(){
        val p=(0..16).map{BatterySample(it*600000L,90-it,1,12)}
        assertEquals(6.0,LabBatteryHealth.rate(p,12,0,10000000)!!,0.00001)
        assertNull(LabBatteryHealth.rate(p,20,0,10000000))
        assertNull(LabBatteryHealth.rate(p.take(4),12,0,10000000))
        assertEquals(25.0,LabBatteryHealth.runtimeChange(6.0,8.0)!!,0.00001)
    }
}
