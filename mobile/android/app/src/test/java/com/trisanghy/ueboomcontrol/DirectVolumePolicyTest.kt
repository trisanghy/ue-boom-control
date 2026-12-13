package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class DirectVolumePolicyTest {
    @Test fun directOnlyOnVerifiedFirmware(){
        assertTrue(Protocol.preferDirect32("BOOM 3","1.4.38"))
        assertFalse(Protocol.preferDirect32("MEGABOOM 3","1.4.38"))
        assertFalse(Protocol.preferDirect32("BOOM 3",null))
        assertFalse(Protocol.preferDirect32("BOOM 3","1.4.37"))
    }
    @Test fun directWritesOnePacketAndRetargetsLatest(){
        var actual=2;var desired=4
        val writes=mutableListOf<Int>()
        val result=Protocol.trackPreferredVolume(2,{desired},{actual},{p->
            assertEquals(0x8d,p[2].toInt() and 255);writes.add(p[3].toInt());actual=p[3].toInt()
        },{},true,{if(it==4)desired=7})
        assertEquals(7,result);assertEquals(listOf(4,7),writes)
    }
    @Test fun explicitUnsupportedFallsBackAfterReadback(){
        var actual=2
        val opcodes=mutableListOf<Int>()
        val result=Protocol.trackPreferredVolume(2,{4},{actual},{p->
            val cmd=p[2].toInt() and 255;opcodes.add(cmd)
            if(cmd==0x8d)throw Protocol.VolumeRejected(1)
            actual++
        },{},true)
        assertEquals(4,result);assertEquals(listOf(0x8d,0xbb,0xbb),opcodes)
    }
    @Test fun noBlindFallbackAfterUnchangedReadback(){
        var writes=0
        try{Protocol.trackPreferredVolume(2,{4},{2},{writes++},{},true);fail("Expected mismatch")}
        catch(e:java.io.IOException){assertEquals(1,writes)}
    }
    @Test fun busyAckDoesNotTriggerFallback(){
        var writes=0
        try{Protocol.trackPreferredVolume(2,{4},{2},{writes++;throw Protocol.VolumeRejected(9)},{},true);fail("Expected rejection")}
        catch(e:Protocol.VolumeRejected){assertEquals(9,e.status);assertEquals(1,writes)}
    }
    @Test fun cancellationDoesNotSendWrite(){
        assertEquals(2,Protocol.trackPreferredVolume(2,{-1},{error("read")},{error("write")},{},true))
    }
}
