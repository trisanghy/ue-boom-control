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
}
