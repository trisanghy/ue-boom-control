package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class LabIdentityTest {
    @Test fun legacyDeviceInfo(){
        assertEquals("2.4.130",LabIdentity.parseFirmware(byteArrayOf(2,4,130.toByte())))
        assertNull(LabIdentity.parseFirmware(byteArrayOf(2,4)))
        assertEquals("7",LabIdentity.parseHardware(byteArrayOf(7)))
        val input=ByteArrayInputStream(byteArrayOf(5,0,4,2,4,130.toByte(),6,1,0x7d,65,66,67,0))
        val out=ByteArrayOutputStream()
        assertEquals("2.4.130",LabIdentity.readFirmware(input,out))
        assertEquals("ABC",LabIdentity.readSerial(input,out))
        assertArrayEquals(byteArrayOf(2,0,3,2,1,0x7c),out.toByteArray())
    }
    @Test fun hardwareRevisionUsesSeparateReadOnlyCommand(){
        val input=ByteArrayInputStream(byteArrayOf(5,1,0x86.toByte(),1,2,3))
        val out=ByteArrayOutputStream()
        assertEquals("1.2.3",LabIdentity.readHardwareRevision(input,out))
        assertArrayEquals(byteArrayOf(2,1,0x85.toByte()),out.toByteArray())
        try{LabIdentity.readHardwareRevision(ByteArrayInputStream(byteArrayOf(3,1,0x86.toByte(),0)),ByteArrayOutputStream());fail("Malformed revision must not be displayed")}
        catch(_:java.io.IOException){}
    }
    @Test fun renameChecksUtf8ByteLimitAndInvalidNames(){
        assertEquals(44,LabIdentity.renamePacket("é".repeat(20)).size)
        for(name in listOf("","   ","é".repeat(21),"A\nB")){
            try{LabIdentity.renamePacket(name);fail("Invalid name accepted")}
            catch(_:IllegalArgumentException){}
        }
    }
    @Test fun catalogAndWire(){
        assertEquals(71,LabIdentity.count())
        assertEquals("BOOM 3",LabIdentity.lookup(0x113)?.model)
        assertEquals("MEGABOOM 3",LabIdentity.lookup(0x119)?.model)
        assertEquals("ultraviolet",LabIdentity.lookup(0x113)?.artwork)
        assertNull(LabIdentity.lookup(0x119)?.artwork)
        assertNull(LabIdentity.lookup(0xffff))
        assertArrayEquals(byteArrayOf(4,1,0x6f,65,0),LabIdentity.renamePacket("A"))
        assertEquals(0x113,LabIdentity.parseColor(byteArrayOf(1,0x13)))
        assertEquals("Tím",LabIdentity.parseName("Tím\u0000".toByteArray()))
        assertFalse(LabIdentity.canRename(0x46a))
    }
    @Test fun bleColorUsesHighByteFirst(){
        assertEquals(0x113,LabIdentity.parseBleColor(byteArrayOf(1,0x13)))
        assertNull(LabIdentity.parseBleColor(byteArrayOf(0x13,1)))
        assertEquals("NTS UE BOOM",LabIdentity.parseBleName("NTS UE BOOM".toByteArray()))
        assertEquals("A",LabIdentity.parseBleName(byteArrayOf(65,0,0)))
    }
    @Test fun verifiedBleColorSkipsFailingSppColorQuery(){
        val input=ByteArrayInputStream(byteArrayOf(5,0,0,1,0x6f,0,4,1,0x6e,65,0))
        val out=ByteArrayOutputStream()
        assertEquals("A",LabIdentity.rename(input,out,"A",0x113))
        assertArrayEquals(byteArrayOf(4,1,0x6f,65,0,2,1,0x6d),out.toByteArray())
    }
    @Test fun confirmedRename(){
        val input=ByteArrayInputStream(byteArrayOf(4,1,0xbf.toByte(),1,0x13,5,0,0,1,0x6f,0,4,1,0x6e,65,0))
        val out=ByteArrayOutputStream()
        assertEquals("A",LabIdentity.rename(input,out,"A"))
        assertArrayEquals(byteArrayOf(2,1,0xbe.toByte(),4,1,0x6f,65,0,2,1,0x6d),out.toByteArray())
    }
    @Test fun unsupportedNeverWrites(){
        val input=ByteArrayInputStream(byteArrayOf(4,1,0xbf.toByte(),4,0x6a))
        val out=ByteArrayOutputStream()
        try{LabIdentity.rename(input,out,"A");fail("Must reject unsupported model")}catch(_:java.io.IOException){}
        assertArrayEquals(byteArrayOf(2,1,0xbe.toByte()),out.toByteArray())
    }
    @Test fun missingAckNeverReplays(){
        val input=ByteArrayInputStream(byteArrayOf(4,1,0xbf.toByte(),1,0x13))
        val out=ByteArrayOutputStream()
        try{LabIdentity.rename(input,out,"A");fail("Must fail without ACK")}catch(_:java.io.IOException){}
        assertArrayEquals(byteArrayOf(2,1,0xbe.toByte(),4,1,0x6f,65,0),out.toByteArray())
    }
}
