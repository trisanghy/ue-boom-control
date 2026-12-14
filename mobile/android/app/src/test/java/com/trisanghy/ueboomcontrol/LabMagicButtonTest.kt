package com.trisanghy.ueboomcontrol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class LabMagicButtonTest {
    @Test fun commandAndStatus(){
        val out=ByteArrayOutputStream()
        LabMagicButton.query(out)
        assertArrayEquals(byteArrayOf(2,4,0x44),out.toByteArray())
        assertEquals(true,LabMagicButton.status(byteArrayOf(3,4,0x45,1)))
        assertEquals(false,LabMagicButton.status(byteArrayOf(3,4,0x45,0)))
        assertNull(LabMagicButton.status(byteArrayOf(3,4,0x45,2)))
        assertNull(LabMagicButton.event(byteArrayOf(3,4,0x40)))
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
    @Test fun ignoreUnrelatedAndRetryFrames(){
        val input=ByteArrayInputStream(byteArrayOf(3,4,0x45,1,4,4,0x40,3,0,4,4,0x40,1,1,4,4,0x40,1,0))
        var state:Boolean?=null
        val seen=mutableListOf<LabMagicButton.Event>()
        assertEquals(LabMagicButton.Event(1,0),LabMagicButton.awaitEvent(input,{state=it},{false},{seen.add(it)}))
        assertEquals(true,state)
        assertEquals(listOf(LabMagicButton.Event(3,0),LabMagicButton.Event(1,1),LabMagicButton.Event(1,0)),seen)
    }
}
