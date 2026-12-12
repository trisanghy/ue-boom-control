package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class PowerOffConfirmationTest {
    @Test fun waitsForStableDisconnection(){
        assertFalse(PowerPolicy.offRouteSettled(true,true,1000,3000))
        assertFalse(PowerPolicy.offRouteSettled(true,false,1000,1699))
        assertTrue(PowerPolicy.offRouteSettled(true,false,1000,1700))
    }
    @Test fun noFalseConfirmationWithoutObservedRoute(){
        assertFalse(PowerPolicy.offRouteSettled(false,false,1000,3000))
        assertFalse(PowerPolicy.offRouteSettled(true,false,0,3000))
    }
}
