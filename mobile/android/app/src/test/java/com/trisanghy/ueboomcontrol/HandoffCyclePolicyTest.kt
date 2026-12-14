package com.trisanghy.ueboomcontrol
import org.junit.Assert.assertEquals
import org.junit.Test

class HandoffCyclePolicyTest {
    @Test fun neverWakeWithoutOffAck(){
        assertEquals(HandoffCyclePolicy.Step.WAIT,HandoffCyclePolicy.next(6000,1000,0,false,false,1000,true))
        assertEquals(HandoffCyclePolicy.Step.ABORT,HandoffCyclePolicy.next(41000,1000,0,false,false,1000,true))
    }
    @Test fun remoteRequiresDelayAndIdle(){
        assertEquals(HandoffCyclePolicy.Step.WAIT,HandoffCyclePolicy.next(5999,1000,2000,false,false,1000,true))
        assertEquals(HandoffCyclePolicy.Step.WAIT,HandoffCyclePolicy.next(6000,1000,2000,false,false,1000,false))
        assertEquals(HandoffCyclePolicy.Step.WAKE,HandoffCyclePolicy.next(6000,1000,2000,false,false,1000,true))
    }
    @Test fun localRequiresStableDisconnect(){
        assertEquals(HandoffCyclePolicy.Step.WAIT,HandoffCyclePolicy.next(6000,1000,2000,true,true,0,true))
        assertEquals(HandoffCyclePolicy.Step.WAIT,HandoffCyclePolicy.next(6000,1000,2000,true,false,5500,true))
        assertEquals(HandoffCyclePolicy.Step.WAKE,HandoffCyclePolicy.next(6500,1000,2000,true,false,5500,true))
    }
}
