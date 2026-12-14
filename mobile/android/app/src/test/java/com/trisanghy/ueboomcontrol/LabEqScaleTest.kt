package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabEqScaleTest {
    @Test fun endpointsAndRawRoundTrip(){
        assertEquals(-15f,LabEqScale.db(-128),0f)
        assertEquals(15f,LabEqScale.db(127),0f)
        assertEquals(0f,LabEqScale.db(0),0f)
        for(raw in -128..127)assertEquals(raw,LabEqScale.raw(LabEqScale.db(raw)))
        assertEquals(-128,LabEqScale.raw(-99f))
        assertEquals(127,LabEqScale.raw(99f))
    }
    @Test fun gesturesAndPages(){
        assertEquals(listOf(0,3,2,1),LabEqScale.pagePresets)
        assertEquals(7,LabEqScale.nextPage(0,-1))
        assertEquals(0,LabEqScale.nextPage(7,1))
        assertEquals(1,LabEqScale.presetPage(3))
        assertEquals(7,LabEqScale.customPage(1,4))
        assertEquals(5,LabEqScale.customPage(5,1))
        assertEquals(LabEqScale.Gesture.WAIT,LabEqScale.gesture(2f,3f,8f))
        assertEquals(LabEqScale.Gesture.SWIPE,LabEqScale.gesture(-80f,9f,8f))
        assertEquals(LabEqScale.Gesture.DRAG,LabEqScale.gesture(4f,-80f,8f))
        assertNull(LabEqScale.decode("bad,0,0,0,0,0"))
    }
    @Test fun slotsAndPreview(){
        assertEquals(listOf(-23,0,25,-49,25),LabEqScale.decode("-23,0,25,-49,25"))
        assertNull(LabEqScale.decode("0,0,0,0,128"))
        assertNull(LabEqScale.decode("0,0,0"))
        assertEquals(4,LabEqScale.labels.size)
        assertTrue(LabEqScale.previews.all{it.size==5})
    }
}
