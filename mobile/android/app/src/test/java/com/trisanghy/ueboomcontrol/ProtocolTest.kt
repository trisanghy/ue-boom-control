package com.trisanghy.ueboomcontrol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Test
import org.junit.Assert.*

class ProtocolTest {
    @Test fun readsVolumeWithUnrelatedFrame() {
        val rx=ByteArrayInputStream(byteArrayOf(2,1,0x75,3,1,0x8f.toByte(),17))
        val tx=ByteArrayOutputStream()
        assertEquals(17,Protocol.volume(rx,tx))
        assertArrayEquals(Protocol.readVolume,tx.toByteArray())
    }
    @Test fun exactVolumeAndAck() {
        val tx=ByteArrayOutputStream()
        val packet=Protocol.writeVolume(16)
        assertArrayEquals(byteArrayOf(3,1,0x8d.toByte(),16),packet)
        Protocol.ack(ByteArrayInputStream(byteArrayOf(5,0,0,1,0x8d.toByte(),0)),tx,packet)
        assertArrayEquals(packet,tx.toByteArray())
    }
    @Test fun powerPayload() {
        assertArrayEquals(byteArrayOf(0xaa.toByte(),0xbb.toByte(),0xcc.toByte(),0xdd.toByte(),0xee.toByte(),0xff.toByte(),1),Protocol.power("AA:BB:CC:DD:EE:FF",true))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsPlaceholder() { Protocol.power("02:00:00:00:00:00",true) }
    @Test(expected=java.io.IOException::class) fun rejectsTruncated() { Protocol.frame(ByteArrayInputStream(byteArrayOf(3,1))) }
    @Test(expected=IllegalArgumentException::class) fun rejectsOverVolume() { Protocol.writeVolume(32) }

    @org.junit.Test fun relativeMacPacketsAndReadback() {
        org.junit.Assert.assertArrayEquals(byteArrayOf(4,1,0xbb.toByte(),0,0),Protocol.relativeVolume(true))
        org.junit.Assert.assertArrayEquals(byteArrayOf(4,1,0xbb.toByte(),0,1),Protocol.relativeVolume(false))
        var level=16
        val writes=mutableListOf<ByteArray>()
        val result=Protocol.moveVolume(level,19,{level},{p->writes.add(p);level+=if(p[4]==0.toByte())1 else -1},{})
        org.junit.Assert.assertEquals(19,result)
        org.junit.Assert.assertEquals(3,writes.size)
    }
    @org.junit.Test fun staleReadDoesNotRepeatRelativeWrite() {
        val readings=java.util.ArrayDeque(listOf(16,17))
        var writes=0
        val result=Protocol.moveVolume(16,17,{readings.removeFirst()},{writes++},{})
        org.junit.Assert.assertEquals(17,result)
        org.junit.Assert.assertEquals(1,writes)
    }
    @org.junit.Test fun absoluteFallbackOnlyAfterUnchangedReadbacks() {
        val readings=java.util.ArrayDeque(listOf(16,16,16,19))
        val opcodes=mutableListOf<Int>()
        val result=Protocol.moveVolume(16,19,{readings.removeFirst()},{opcodes.add(it[2].toInt() and 255)},{})
        org.junit.Assert.assertEquals(19,result)
        org.junit.Assert.assertEquals(listOf(0xbb,0x8d),opcodes)
    }
}
