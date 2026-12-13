package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class SeekPolicyTest{
    @Test fun firstTapMapsDirectlyToPosition(){
        assertEquals(0.5f,SeekPolicy.fraction(100f,200,10,10,false),0.0001f)
        assertEquals(0f,SeekPolicy.fraction(0f,200,10,10,false),0.0001f)
        assertEquals(1f,SeekPolicy.fraction(220f,200,10,10,false),0.0001f)
        assertEquals(1f,SeekPolicy.fraction(10f,200,10,10,true),0.0001f)
    }
    @Test fun staleStateCannotAcknowledgeSeek(){
        assertFalse(SeekPolicy.acknowledged(999L,1000L,90000L,90000L))
        assertFalse(SeekPolicy.acknowledged(1100L,1000L,10000L,90000L))
        assertTrue(SeekPolicy.acknowledged(1100L,1000L,90500L,90000L))
    }
    @Test fun stableMediaIdToleratesMetadataUpdates(){
        assertEquals(SeekPolicy.identity("video1","Old title","A"),SeekPolicy.identity("video1","New title","B"))
        assertNotEquals(SeekPolicy.identity("video1","Title","A"),SeekPolicy.identity("video2","Title","A"))
    }
}
