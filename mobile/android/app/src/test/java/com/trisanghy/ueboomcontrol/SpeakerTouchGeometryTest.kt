package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class SpeakerTouchGeometryTest {
    @Test fun targetsMatchMacArtworkRatios(){
        val plus=SpeakerTouchGeometry.bounds(200,400,200,400,true)!!
        val minus=SpeakerTouchGeometry.bounds(200,400,200,400,false)!!
        assertEquals(SpeakerTouchGeometry.Bounds(54,54,146,146),plus)
        assertEquals(SpeakerTouchGeometry.Bounds(72,150,128,242),minus)
        assertTrue(plus.bottom<minus.top)
    }
    @Test fun ultravioletReferenceCoversBothRubberGlyphs(){
        // Verified thumbnail (128x256): + spans x38..90/y37..91;
        // minus is vertical at x64/y100..152. Full artwork scales proportionally.
        val plus=SpeakerTouchGeometry.bounds(128,256,128,256,true)!!
        val minus=SpeakerTouchGeometry.bounds(128,256,128,256,false)!!
        assertTrue(plus.left<=38 && plus.right>=90 && plus.top<=37 && plus.bottom>=91)
        assertTrue(minus.left<=62 && minus.right>=66 && minus.top<=100 && minus.bottom>=152)
        assertTrue(plus.bottom<minus.top)
        // Screen from user: fit 424x848, vertically centered; screenshot y=154 + local y.
        val largePlus=SpeakerTouchGeometry.bounds(691,848,128,256,true)!!
        val largeMinus=SpeakerTouchGeometry.bounds(691,848,128,256,false)!!
        assertTrue(largePlus.left<=257 && largePlus.right>=435 && largePlus.top<=119 && largePlus.bottom>=300)
        assertTrue(largeMinus.left<=339 && largeMinus.right>=353 && largeMinus.top<=330 && largeMinus.bottom>=508)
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
