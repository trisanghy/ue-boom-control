package com.trisanghy.ueboomcontrol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class LabMagicButtonTest {
    @Test fun connectionModeOrder(){
        assertEquals(listOf(false,true),LabMagicButton.connectionModes(false))
        assertEquals(listOf(true,false),LabMagicButton.connectionModes(true))
    }
    @Test fun capturedStatusAck(){
        val o=java.io.ByteArrayOutputStream()
        LabMagicButton.acknowledgeStatus(o,byteArrayOf(3,4,0x45,0))
        assertArrayEquals(byteArrayOf(5,0,0,4,0x45,0),o.toByteArray())
        LabMagicButton.acknowledgeStatus(o,byteArrayOf(3,4,0x40,1))
        assertEquals(6,o.size())
    }
    @Test fun capturedMagicEventsAck(){
        val o=ByteArrayOutputStream()
        LabMagicButton.acknowledgeEvent(o,byteArrayOf(3,4,0x40,3))
        LabMagicButton.acknowledgeEvent(o,byteArrayOf(3,4,0x40,1))
        LabMagicButton.acknowledgeEvent(o,byteArrayOf(3,4,0x40,7))
        assertArrayEquals(byteArrayOf(5,0,0,4,0x40,0,5,0,0,4,0x40,0),o.toByteArray())
    }
    @Test fun commandAndStatus(){
        val out=ByteArrayOutputStream()
        LabMagicButton.query(out)
        assertArrayEquals(byteArrayOf(2,4,0x44),out.toByteArray())
        assertEquals(true,LabMagicButton.status(byteArrayOf(3,4,0x45,1)))
        assertEquals(false,LabMagicButton.status(byteArrayOf(3,4,0x45,0)))
        assertNull(LabMagicButton.status(byteArrayOf(3,4,0x45,2)))
        assertNull(LabMagicButton.event(byteArrayOf(3,4,0x40)))
    }
    @Test fun diagnosticFramesAndLongFrame(){
        val ack=byteArrayOf(5,0,0,4,0x44,0)
        assertEquals("ACK 0444 · 05 00 00 04 44 00",LabMagicButton.diagnostic(ack))
        assertEquals("LED · 03 04 41 01",LabMagicButton.diagnostic(byteArrayOf(3,4,0x41,1)))
        assertEquals("Playlist · 04 04 46 01 02",LabMagicButton.diagnostic(byteArrayOf(4,4,0x46,1,2)))
        val extended=byteArrayOf(5,4,0x45,1,2,3)
        assertNull(LabMagicButton.status(extended))
        assertNotNull(LabMagicButton.diagnostic(extended))
        val long=ByteArray(90).apply{this[0]=89;this[1]=4;this[2]=0x46}
        val input=ByteArrayInputStream(long+byteArrayOf(3,4,0x40,1))
        val frames=mutableListOf<ByteArray>()
        assertEquals(LabMagicButton.Event(1,0),LabMagicButton.awaitEvent(input,{}, {false},onFrame={frames.add(it)}))
        assertArrayEquals(long,frames.first())
        assertEquals(2,frames.size)
    }
    @Test fun longPressOnlyAndNoRetryReplay(){
        val e=LabMagicButton.Event(1,0)
        assertTrue(LabMagicButton.actionable(e,1000,-1))
        assertFalse(LabMagicButton.actionable(e,3499,1000))
        assertTrue(LabMagicButton.actionable(e,3500,1000))
        assertFalse(LabMagicButton.actionable(LabMagicButton.Event(1,1),5000,1000))
        assertFalse(LabMagicButton.actionable(LabMagicButton.Event(3,0),5000,1000))
        assertFalse(LabMagicButton.actionable(LabMagicButton.Event(4,0),5000,1000))
        assertEquals(LabMagicButton.Action.DEFAULT,LabMagicButton.action("unknown"))
    }
    @Test fun wakeOnlyForExplicitPresetMode(){
        val wake=byteArrayOf(3,4,0x40,3,3,4,0x45,1)
        assertEquals(LabMagicButton.Event(3,0),LabMagicButton.awaitEvent(ByteArrayInputStream(wake),{},{false},allowWake=true))
        assertEquals(LabMagicButton.Event(1,0),LabMagicButton.awaitEvent(ByteArrayInputStream(wake+byteArrayOf(3,4,0x40,1)),{},{false}))
        val rejected=byteArrayOf(3,4,0x40,3,3,4,0x45,0,3,4,0x40,1)
        assertEquals(LabMagicButton.Event(1,0),LabMagicButton.awaitEvent(ByteArrayInputStream(rejected),{},{false},allowWake=true))
    }
    @Test fun ignoreUnrelatedAndRetryFrames(){
        val input=ByteArrayInputStream(byteArrayOf(3,4,0x45,1,4,4,0x40,3,0,4,4,0x40,1,1,4,4,0x40,1,0))
        var state:Boolean?=null
        val seen=mutableListOf<LabMagicButton.Event>()
        assertEquals(LabMagicButton.Event(1,0),LabMagicButton.awaitEvent(input,{state=it},{false},{seen.add(it)}))
        assertEquals(true,state)
        assertEquals(listOf(LabMagicButton.Event(3,0),LabMagicButton.Event(1,1),LabMagicButton.Event(1,0)),seen)
    }
}
