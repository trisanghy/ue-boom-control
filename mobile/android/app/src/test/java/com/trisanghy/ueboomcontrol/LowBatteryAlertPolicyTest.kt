package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LowBatteryAlertPolicyTest {
    @Test fun allThresholdsAndRepeat(){
        var mask=0
        for(p in listOf(20,15,10,5,2,1)){
            val d=LowBatteryAlertPolicy.evaluate(p,mask,false,true,true)
            assertTrue(d.announce);mask=d.mask
            assertFalse(LowBatteryAlertPolicy.evaluate(p,mask,false,true,true).announce)
        }
    }
    @Test fun skipChargingAndDisabled(){
        val d=LowBatteryAlertPolicy.evaluate(4,0,false,true,true)
        assertTrue(d.announce)
        assertFalse(LowBatteryAlertPolicy.evaluate(5,d.mask,false,true,true).announce)
        assertEquals(0,LowBatteryAlertPolicy.evaluate(80,d.mask,true,false,true).mask)
        assertFalse(LowBatteryAlertPolicy.evaluate(15,0,null,false,true).announce)
        assertFalse(LowBatteryAlertPolicy.evaluate(15,0,false,true,false).announce)
    }
}
