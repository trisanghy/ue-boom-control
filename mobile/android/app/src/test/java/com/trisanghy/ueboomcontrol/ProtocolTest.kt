package com.trisanghy.ueboomcontrol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Test
import org.junit.Assert.*

class ProtocolTest {
    @Test fun scopedDashboardSwipeDirectionAndDistance() {
        assertTrue(DashboardPolicy.shouldSwitch(0f,65f,65f,false))
        assertFalse(DashboardPolicy.shouldSwitch(0f,64f,65f,false))
        assertFalse(DashboardPolicy.shouldSwitch(70f,80f,65f,false))
        assertFalse(DashboardPolicy.shouldSwitch(0f,-200f,65f,false))
        assertTrue(DashboardPolicy.shouldSwitch(0f,-130f,130f,true))
        assertFalse(DashboardPolicy.shouldSwitch(0f,-129f,130f,true))
        assertFalse(DashboardPolicy.shouldSwitch(0f,200f,130f,true))
    }
    @Test fun wakeLoadingWaitsForConnectionOrDeadline() {
        assertFalse(PowerPolicy.awaitingWake(0,1000,false))
        assertTrue(PowerPolicy.awaitingWake(1000,13000,false))
        assertTrue(PowerPolicy.awaitingWake(1000,45999,false))
        assertFalse(PowerPolicy.awaitingWake(1000,45999,true))
        assertFalse(PowerPolicy.awaitingWake(1000,46000,false))
    }
    @Test fun powerRequestEvidenceExpires() {
        assertTrue(PowerPolicy.wantsOff(false,false,1000,45999))
        assertFalse(PowerPolicy.wantsOff(false,false,1000,46000))
        assertTrue(PowerPolicy.wantsOff(false,true,0,46000))
        assertFalse(PowerPolicy.wantsOff(true,true,0,46000))
        assertTrue(PowerPolicy.waiting(1000,12999))
        assertFalse(PowerPolicy.waiting(1000,13000))
        assertFalse(PowerPolicy.fresh(0,1000))
    }

    @org.junit.Test fun automaticPowerUsesSeparateZeroHostMode() {
        org.junit.Assert.assertArrayEquals(byteArrayOf(0,0,0,0,0,0,1),Protocol.automaticPower(true))
        org.junit.Assert.assertArrayEquals(byteArrayOf(0,0,0,0,0,0,2),Protocol.automaticPower(false))
    }
    @Test fun learnedWakeHostIsExplicitAndInvalidHostFallsBack(){
        val raw=byteArrayOf(0x28,0x9d.toByte(),0x12,0x34,0x56,0x78)
        val host=Protocol.sourceHost(raw)
        assertEquals("28:9D:12:34:56:78",host)
        assertArrayEquals(raw+byteArrayOf(1),Protocol.wakePayload(host))
        assertNull(Protocol.sourceHost(ByteArray(6)))
        assertNull(Protocol.sourceHost(byteArrayOf(2,0,0,0,0,0)))
        assertNull(Protocol.sourceHost(ByteArray(5)))
        assertArrayEquals(Protocol.automaticPower(true),Protocol.wakePayload(null))
        assertArrayEquals(Protocol.automaticPower(true),Protocol.wakePayload("02:00:00:00:00:00"))
        val tx=ByteArrayOutputStream()
        assertEquals(host,Protocol.readSourceHost(ByteArrayInputStream(byteArrayOf(8,1,0xad.toByte())+raw),tx))
        assertArrayEquals(byteArrayOf(2,1,0xac.toByte()),tx.toByteArray())
    }
    @Test fun offUsesSameLearnedHostAsMacWithoutChangingWake(){
        val host="28:9D:12:34:56:78"
        val on=Protocol.wakePayload(host)
        val off=Protocol.offPayload(host)
        assertArrayEquals(on.copyOfRange(0,6),off.copyOfRange(0,6))
        assertEquals(1,on[6].toInt())
        assertEquals(2,off[6].toInt())
        assertArrayEquals(Protocol.automaticPower(false),Protocol.offPayload(null))
        assertArrayEquals(Protocol.automaticPower(false),Protocol.offPayload("02:00:00:00:00:00"))
    }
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

    @Test fun liveRetargetChangesDirectionAfterVerifiedStep() {
        var level=16
        var target=20
        val directions=mutableListOf<Int>()
        val result=Protocol.trackVolume(16,{target},{level},{p->
            val d=p[4].toInt();directions.add(d);level+=if(d==0)1 else -1
        },{},{v->if(v==17 && directions.size==1)target=15})
        assertEquals(15,result)
        assertEquals(listOf(0,1,1),directions)
    }
    @Test fun cancelledVolumeDoesNotWriteZero() {
        var writes=0
        assertEquals(18,Protocol.trackVolume(18,{-1},{18},{writes++},{}))
        assertEquals(0,writes)
    }
    @Test fun cancellationAfterVerifiedStepStopsAtCurrentLevel() {
        var target=25
        var level=18
        var writes=0
        val result=Protocol.trackVolume(level,{target},{level},{writes++;level++},{},{target=-1})
        assertEquals(19,result)
        assertEquals(1,writes)
    }
    @Test fun cancellationBeforeFallbackDoesNotWriteZero() {
        var target=25
        var writes=0
        val result=Protocol.trackVolume(18,{target},{target=-1;18},{writes++},{})
        assertEquals(18,result)
        assertEquals(1,writes)
    }
    @Test fun cancelledAfterAbsoluteFallbackNeverWritesLegacy() {
        var target=25
        var reads=0
        val writes=mutableListOf<Int>()
        val result=Protocol.trackVolume(18,{target},{reads++;if(reads==4)target=-1;18},{writes.add(it[2].toInt() and 255)},{})
        assertEquals(18,result)
        assertEquals(listOf(0xbb,0x8d),writes)
    }
    @Test(expected=java.io.IOException::class) fun rejectedVolumeAckIsNotSuccess() {
        Protocol.volumeWrite(ByteArrayInputStream(byteArrayOf(5,0,0,1,0x8d.toByte(),1)),ByteArrayOutputStream(),Protocol.writeVolume(16))
    }
    @Test fun macSoundPackets() {
        assertArrayEquals(byteArrayOf(2,1,0x6b),Protocol.announceBattery)
        assertArrayEquals(byteArrayOf(3,1,0x65,1),Protocol.soundSetting(true))
        assertArrayEquals(byteArrayOf(3,1,0x65,0),Protocol.soundSetting(false))
        assertArrayEquals(byteArrayOf(4,1,0x6c,0x60,0xc0.toByte()),Protocol.testSound)
    }
}
