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
    @Test fun slotsAndPreview(){
        assertEquals(listOf(-23,0,25,-49,25),LabEqScale.decode("-23,0,25,-49,25"))
        assertNull(LabEqScale.decode("0,0,0,0,128"))
        assertNull(LabEqScale.decode("0,0,0"))
        assertEquals(4,LabEqScale.labels.size)
        assertTrue(LabEqScale.previews.all{it.size==5})
    }
}
