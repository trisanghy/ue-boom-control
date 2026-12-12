package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class LabIdentityTest {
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
