package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabTestProgressTest {
    @Test fun actualTimingAndCounts(){
        val p=LabTestProgress("test","local","a",listOf("one","two"),1000)
        assertEquals(0,p.percent);assertEquals(-1,p.active)
        p.start(0,2000);assertEquals(0,p.active)
        assertEquals(2000L,p.total(3000));assertEquals(1000L,p.steps[0].duration(3000))
        p.finish(0,3500,true);assertEquals(50,p.percent)
        p.start(1,5000);p.finish(1,7000,false)
        assertEquals(100,p.percent);assertEquals(6000L,p.total(9000))
        assertEquals(1500L,p.steps[0].duration(10000))
        assertEquals(LabTestProgress.Status.FAILED,p.steps[1].status)
    }
    @Test fun cancelDoesNotPretendComplete(){
        val p=LabTestProgress("test","local","a",listOf("one","two","three"),1000)
        p.start(0,2000);p.stop(2500)
        assertNull(p.ended);assertTrue(p.stopping)
        assertEquals(LabTestProgress.Status.SKIPPED,p.steps[1].status)
        p.finish(0,3000,false)
        assertEquals(33,p.percent);assertEquals(2000L,p.total(10000))
        assertEquals(LabTestProgress.Status.STOPPED,p.steps[0].status)
    }
    @Test fun stopBeforeStartAndClock(){
        val p=LabTestProgress("test","local","a",listOf("one"),1000)
        p.stop(1250);assertEquals(0,p.percent);assertEquals(250L,p.total(9000))
        assertEquals("01:05",LabTestProgress.clock(65000))
        assertEquals("1:01:01",LabTestProgress.clock(3661000))
        assertEquals(10,LabBatteryProbe.cases.map{LabTestProgress.probeName(it)}.distinct().size)
    }
}
