package com.trisanghy.ueboomcontrol

import org.junit.Assert.assertEquals
import org.junit.Test

class CoverCropPolicyTest {
    @Test fun landscape(){assertEquals(CoverCropPolicy.Crop(40,0,100),CoverCropPolicy.square(180,100){_,_->false})}
    @Test fun portrait(){assertEquals(CoverCropPolicy.Crop(0,40,100),CoverCropPolicy.square(100,180){_,_->false})}
    @Test fun squareLetterbox(){assertEquals(CoverCropPolicy.Crop(15,15,70),CoverCropPolicy.square(100,100){_,y->y<15 || y>=85})}
    @Test fun squarePillarbox(){assertEquals(CoverCropPolicy.Crop(12,12,76),CoverCropPolicy.square(100,100){x,_->x<12 || x>=88})}
    @Test fun oneDarkEdgePreserved(){assertEquals(CoverCropPolicy.Crop(0,0,100),CoverCropPolicy.square(100,100){_,y->y<15})}
    @Test fun allDarkPreserved(){assertEquals(CoverCropPolicy.Crop(0,0,100),CoverCropPolicy.square(100,100){_,_->true})}
    @Test fun tinyImage(){assertEquals(CoverCropPolicy.Crop(0,0,1),CoverCropPolicy.square(1,1){_,_->true})}
}
