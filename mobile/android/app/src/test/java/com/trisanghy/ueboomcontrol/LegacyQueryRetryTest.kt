package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.IOException
import org.junit.Test

class LegacyQueryRetryTest {
    private class Clock{var tick=0L;fun now()=tick;fun pause(ms:Long){tick+=ms*1_000_000}}
    private class Bytes:InputStream(){
        val queue=java.util.ArrayDeque<Int>()
        override fun available()=queue.size
        override fun read()=if(queue.isEmpty())-1 else queue.removeFirst()
        fun add(vararg b:Int){b.forEach{queue.add(it)}}
    }
    @Test fun ackGuardSeparatesNextCommand(){
        val out=java.io.ByteArrayOutputStream()
        val c=Clock()
        LegacyQueryRetry.acknowledge(out,0x0189,c::pause)
        check(out.toByteArray().contentEquals(byteArrayOf(5,0,0,1,0x89.toByte(),0)))
        check(c.now()==30_000_000L)
        out.write(byteArrayOf(2,1,0x77))
        check(out.size()==9)
    }
    @Test fun capturedSecondQueryReply(){
        for((command,response) in listOf(0x0003 to 0x0004,0x0163 to 0x0164,0x0188 to 0x0189,0x0177 to 0x0178,0x01be to 0x01bf)){
            val c=Clock();val input=Bytes();val sent=mutableListOf<Long>()
            val reply=LegacyQueryRetry.query(input,{
                sent.add(c.now())
                if(sent.size==2)input.add(3,response shr 8,response and 255,1)
            },{f->if((f[0].toInt() and 255)==(response shr 8) && (f[1].toInt() and 255)==(response and 255))f.copyOfRange(2,f.size) else null},c::now,c::pause)
            check(reply.contentEquals(byteArrayOf(1)));check(sent==listOf(0L,500_000_000L)){"Command "+command}
        }
    }
    @Test fun firstReplyNeverRetransmitted(){
        val c=Clock();val input=Bytes();var sent=0
        val reply=LegacyQueryRetry.query(input,{sent++;input.add(3,1,0x64,0)},{it},c::now,c::pause)
        check(sent==1 && reply.contentEquals(byteArrayOf(1,0x64,0)))
    }
    @Test fun partialFrameNeverRetried(){
        val c=Clock();val input=Bytes();var sent=0
        check(runCatching{LegacyQueryRetry.query(input,{sent++;input.add(3,1)},{it},c::now,c::pause)}.exceptionOrNull() is IOException)
        check(sent==1)
    }
    @Test fun noReplyBounded(){
        val c=Clock();val input=Bytes();var sent=0
        check(runCatching{LegacyQueryRetry.query(input,{sent++},{it},c::now,c::pause)}.exceptionOrNull() is java.net.SocketTimeoutException)
        check(sent==2 && c.now()==2_000_000_000L)
    }
    @Test fun explicitRejectNeverRetried(){
        val c=Clock();val input=Bytes();var sent=0
        check(runCatching{LegacyQueryRetry.query(input,{sent++;input.add(5,0,0,1,0x63,9)},{throw IOException("reject")},c::now,c::pause)}.isFailure)
        check(sent==1)
    }
}
