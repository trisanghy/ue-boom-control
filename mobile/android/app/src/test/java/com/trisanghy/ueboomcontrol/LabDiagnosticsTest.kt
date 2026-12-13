package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class LabDiagnosticsTest {
    @Test fun chargingPayload(){
        val data=byteArrayOf(0x0b,0xb8.toByte(),0x0f,0xa0.toByte(),95,1,0xff.toByte(),0xfe.toByte(),0,60,0,5)
        val c=LabDiagnostics.charging(data)!!
        assertEquals(3000,c.temperatureRaw)
        assertEquals(272.685,c.vendorTemperatureC,0.00001)
        assertEquals(4000,c.voltageRaw)
        assertEquals(95,c.chargeRaw)
        assertEquals(65534,c.currentRaw)
        assertEquals(60,c.timeRaw)
        assertEquals(2876,c.vendorTimeRaw)
        assertEquals(5,c.counterRaw)
        assertTrue(c.fastChargerAttached)
        assertFalse(c.usbFlagKnown)
        assertNull(LabDiagnostics.charging(data.copyOf(11)))
        assertArrayEquals(data,LabDiagnostics.unhex(LabDiagnostics.hex(data)))
    }
    @Test fun hardwareAndReadOnlyPackets(){
        assertEquals(LabDiagnostics.Hardware(19,8,0,0),LabDiagnostics.hardware(byteArrayOf(8,19,0,0)))
        val out=ByteArrayOutputStream()
        val input=ByteArrayInputStream(byteArrayOf(5,1,0x86.toByte(),1,2,3,6,1,0x71,8,19,0,0))
        assertEquals("1.2.3",LabDiagnostics.read(input,out,"hardwareRevision"))
        assertEquals("08130000",LabDiagnostics.read(input,out,"hardwareIdRaw"))
        assertArrayEquals(byteArrayOf(2,1,0x85.toByte(),2,1,0x70),out.toByteArray())
    }
    @Test fun firmwareEndpointAndSerialEstimate(){
        assertEquals("https://mobileupdate.ultimateears.com/api/speakers/Mendocino/0.0.0/275/1.4.38/ota_update/HowHigh/7.22.0.355/Android/16/en",LabFirmwareCheck.endpoint("BOOM 3","0.0.0",0x113,"1.4.38","16","en"))
        assertTrue(LabDiagnostics.productionEstimate("1838EXAMPLE")!!.contains("ước tính"))
        assertNull(LabDiagnostics.productionEstimate("1899EXAMPLE"))
    }
}
