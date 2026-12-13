package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabBatteryPresentationTest {
    @Test fun observedChargingSample(){
        val x=LabDiagnostics.charging(LabDiagnostics.unhex("018910225E08005D01C40000")!!)!!
        assertEquals(94,x.chargeRaw)
        assertEquals(393,x.temperatureRaw)
        assertEquals(4130,x.voltageRaw)
        assertEquals(93,x.currentRaw)
        assertEquals(452,x.timeRaw)
        assertEquals("4.13 V (ước tính)",LabBatteryPresentation.candidateVoltage(x.voltageRaw))
        assertNull(LabBatteryPresentation.candidateVoltage(0))
    }
    @Test fun reportedVoltageFromCapturedChargingPacket(){
        val packet=LabDiagnostics.charging(LabDiagnostics.unhex("017F10315F080058000E0000")!!)!!
        assertEquals(95,packet.chargeRaw)
        assertEquals(4145,packet.voltageRaw)
        assertEquals("4.145 V",LabBatteryPresentation.reportedVoltage(packet.voltageRaw))
        assertNull(LabBatteryPresentation.reportedVoltage(0))
        assertNull(LabBatteryPresentation.reportedVoltage(65535))
        val historical=BatterySample(1L,95,1,2)
        assertNull(historical.voltageMv)
        assertNull(historical.currentRaw)
        val paired=historical.copy(voltageMv=packet.voltageRaw,currentRaw=packet.currentRaw)
        assertEquals(4145,paired.voltageMv!!)
        assertEquals(88,paired.currentRaw!!)
    }
    @Test fun healthFlags(){
        val h=LabBatteryPresentation.health(byteArrayOf(15,82,0x2c,1,25,3,0))!!
        assertEquals(82,h.summary)
        assertEquals(300,h.cycles)
        assertEquals("25 °C",h.temperature)
        assertEquals(3,h.deepDischarges)
        assertNull(LabBatteryPresentation.health(byteArrayOf(3,82)))
        assertNull(LabBatteryPresentation.health(byteArrayOf(0x10)))
        assertNull(LabBatteryPresentation.health(byteArrayOf(1,101))!!.summary)
    }
    @Test fun socQueryReadOnly(){
        val input=java.io.ByteArrayInputStream(byteArrayOf(4,1,0x84.toByte(),12,34))
        val out=java.io.ByteArrayOutputStream()
        assertEquals("0C22",LabDiagnostics.read(input,out,"socRaw"))
        assertArrayEquals(byteArrayOf(2,1,0x83.toByte()),out.toByteArray())
    }
}
