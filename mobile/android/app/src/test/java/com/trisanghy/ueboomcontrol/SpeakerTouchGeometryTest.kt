package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class SpeakerTouchGeometryTest {
    @Test fun targetsMatchMacArtworkRatios(){
        val plus=SpeakerTouchGeometry.bounds(200,400,200,400,true)!!
        val minus=SpeakerTouchGeometry.bounds(200,400,200,400,false)!!
        assertEquals(SpeakerTouchGeometry.Bounds(54,56,146,144),plus)
        assertEquals(SpeakerTouchGeometry.Bounds(76,152,124,240),minus)
        assertTrue(plus.bottom<minus.top)
    }
    @Test fun previewAndOriginalProduceSameTargets(){
        for(up in listOf(true,false)){
            assertEquals(SpeakerTouchGeometry.bounds(240,350,400,800,up),
                SpeakerTouchGeometry.bounds(240,350,384,768,up))
        }
    }
    @Test fun letterboxingAndResizeDoNotLoseTargets(){
        for(w in listOf(120,176,220,320))for(h in listOf(160,240,420,800)){
            val plus=SpeakerTouchGeometry.bounds(w,h,512,1024,true)!!
            val minus=SpeakerTouchGeometry.bounds(w,h,512,1024,false)!!
            assertTrue(plus.width>1 && plus.height>1 && minus.width>1 && minus.height>1)
            assertTrue(plus.bottom<=minus.top)
            for(b in listOf(plus,minus)){
                assertTrue(b.left>=0 && b.top>=0 && b.right<=w && b.bottom<=h)
            }
        }
    }
    @Test fun emptyArtworkDoesNotLeaveStaleHitbox(){
        assertNull(SpeakerTouchGeometry.bounds(200,400,0,0,true))
        assertNotNull(SpeakerTouchGeometry.bounds(200,400,200,400,true))
    }
}
