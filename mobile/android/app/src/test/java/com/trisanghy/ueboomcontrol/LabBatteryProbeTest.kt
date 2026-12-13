package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class LabBatteryProbeTest {
    private val c=LabDiagnostics.unhex("01811096600F005700630000")!!
    private val s=LabDiagnostics.unhex("60811096600F00570063")!!
    @Test fun realFixtureBothOrders(){
        for(reverse in listOf(false,true)){
            val first=if(reverse)LabBatteryProbe.Query.SOC else LabBatteryProbe.Query.CHARGING
            val second=if(reverse)LabBatteryProbe.Query.CHARGING else LabBatteryProbe.Query.SOC
            val cf=LabIdentity.frame(0x0176,c);val sf=LabIdentity.frame(0x0184,s)
            val stream=if(reverse)sf+cf else cf+sf
            val output=ByteArrayOutputStream();var now=100L
            val result=LabBatteryProbe.run(LabBatteryProbe.Case(first,second,500),
                ByteArrayInputStream(stream),output,{now},{now+=it},{false})
            assertEquals("ok",result.status)
            assertEquals(true,result.overlap9);assertEquals(true,result.sameSoc)
            assertEquals(500L,result.actualGap)
            assertArrayEquals(c,result.charging);assertArrayEquals(s,result.soc)
            assertArrayEquals(LabIdentity.frame(first.command)+LabIdentity.frame(second.command),output.toByteArray())
            assertEquals(LabDiagnostics.hex(if(reverse)sf else cf),result.first.rx)
        }
    }
    @Test fun independentSocAndUnexpectedFrame(){
        val separate=LabDiagnostics.unhex("6000000A000100782E00")!!
        val input=ByteArrayInputStream(LabIdentity.frame(0x0440,byteArrayOf(1,0))+LabIdentity.frame(0x0184,separate))
        val result=LabBatteryProbe.run(LabBatteryProbe.Case(LabBatteryProbe.Query.SOC),input,ByteArrayOutputStream(),{0L},{},{false})
        assertEquals("ok",result.status);assertNull(result.overlap9)
        assertEquals(listOf("440:5"),result.first.ignored)
        assertArrayEquals(separate,result.soc)
        val bad=LabBatteryProbe.run(LabBatteryProbe.Case(LabBatteryProbe.Query.SOC),ByteArrayInputStream(LabIdentity.frame(0x0184,byteArrayOf(1))),ByteArrayOutputStream(),{0L},{},{false})
        assertTrue(bad.status.contains("unexpected_length"));assertNull(bad.soc)
        assertNotNull(bad.first.rx)
    }
    @Test fun cancellationAndPlan(){
        val out=ByteArrayOutputStream()
        val r=LabBatteryProbe.run(LabBatteryProbe.cases[0],ByteArrayInputStream(byteArrayOf()),out,{0L},{},{true})
        assertEquals("cancelled",r.status);assertEquals(0,out.size())
        assertEquals(10,LabBatteryProbe.cases.size)
        assertEquals(30,LabBatteryProbe.HEADER.split('\t').size)
    }
    @Test fun observedFlagsOnly(){
        assertEquals(false,LabBatteryPresentation.observedState(0)?.plugged)
        assertEquals(false,LabBatteryPresentation.observedState(0)?.playing)
        assertEquals(true,LabBatteryPresentation.observedState(7)?.plugged)
        assertEquals(false,LabBatteryPresentation.observedState(7)?.playing)
        assertEquals(false,LabBatteryPresentation.observedState(8)?.plugged)
        assertEquals(true,LabBatteryPresentation.observedState(8)?.playing)
        assertEquals(true,LabBatteryPresentation.observedState(15)?.plugged)
        assertEquals(true,LabBatteryPresentation.observedState(15)?.playing)
        assertNull(LabBatteryPresentation.observedState(3))
        assertNull(LabBatteryPresentation.observedState(0x87))
    }
}
