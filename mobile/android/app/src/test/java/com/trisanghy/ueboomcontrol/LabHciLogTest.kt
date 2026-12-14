package com.trisanghy.ueboomcontrol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class LabHciLogTest {
    private fun b(vararg n:Int)=n.map{it.toByte()}.toByteArray()
    private fun le(n:Int)=b(n and 255,n shr 8)
    private fun acl(handle:Int,cid:Int,payload:ByteArray):ByteArray {
        val l2=le(payload.size)+le(cid)+payload
        return b(2)+le(handle or 0x2000)+le(l2.size)+l2
    }
    private fun snoop(vararg records:Pair<Boolean,ByteArray>):ByteArray{
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).use{out->
            out.write(b(98,116,115,110,111,111,112,0));out.writeInt(1);out.writeInt(1002)
            records.forEachIndexed{i,(incoming,p)->
                out.writeInt(p.size);out.writeInt(p.size);out.writeInt(if(incoming)1 else 0);out.writeInt(0);out.writeLong(i*1000000L);out.write(p)
            }
        }
        return bytes.toByteArray()
    }
    private val address="01:02:03:04:05:06"
    private val connect=b(4,3,11,0,1,0,6,5,4,3,2,1,1,0)
    private val request=acl(1,1,b(2,7,4,0,3,0,64,0))
    private val response=acl(1,1,b(3,7,8,0,65,0,64,0,0,0,0,0))
    private fun uih(cid:Int,payload:ByteArray)=acl(1,cid,b(11,0xef,(payload.size shl 1) or 1)+payload+b(0))
    @Test fun exactSpeakerAndNegotiatedRfcomm(){
        val records=snoop(true to connect,false to request,true to response,
            false to uih(65,b(3,1,0x79,3)),true to uih(64,b(5,0,0,1,0x79,0)),
            false to uih(65,b(7,1,0x8a,0,1,2,3,4)),
            false to uih(65,b(4,1,0x6f,65,0)))
        val result=LabHciLog.parse(ByteArrayInputStream(records),address)
        assertEquals(1,result.matchedConnections);assertEquals(4,result.rfcommFrames)
        assertEquals(3,result.lines.size);assertTrue(result.lines[0].contains("TX 0179"))
        assertTrue(result.lines[1].contains("RX ACK 0179"));assertTrue(result.lines[2].contains("TX 018A"))
        assertFalse(result.report().contains(address));assertFalse(result.report().contains("016F"))
        assertTrue(LabHciLog.parse(ByteArrayInputStream(records),"11:22:33:44:55:66").lines.isEmpty())
    }
    @Test fun legacyFragmentAndNoChannel(){
        val records=snoop(true to connect,false to uih(65,b(3,1,0x79,3)),
            false to request,true to response,false to uih(65,b(3,1)),false to uih(65,b(0x79,3)))
        val result=LabHciLog.parse(ByteArrayInputStream(records),address)
        assertEquals(1,result.lines.size);assertTrue(result.lines[0].contains("TX 0179"))
    }
    @Test fun rejectsWrongFile(){
        assertTrue(runCatching{LabHciLog.parse(ByteArrayInputStream(ByteArray(16)),address)}.isFailure)
    }
}
