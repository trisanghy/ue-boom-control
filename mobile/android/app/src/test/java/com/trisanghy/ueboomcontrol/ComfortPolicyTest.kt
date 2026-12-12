package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class ComfortPolicyTest {
    @Test fun countdownRoundsUpAndNeverNegative(){
        assertEquals(1L,ComfortPolicy.remainingSeconds(1001,1000))
        assertEquals(2L,ComfortPolicy.remainingSeconds(2001,1000))
        assertEquals(0L,ComfortPolicy.remainingSeconds(1000,2000))
    }
    @Test fun gesturesIgnoreHorizontalAndTinyMovements(){
        assertFalse(ComfortPolicy.verticalGesture(50f,50f,18f))
        assertFalse(ComfortPolicy.verticalGesture(0f,17f,18f))
        assertTrue(ComfortPolicy.verticalGesture(2f,-30f,18f))
    }
    @Test fun swipeStepsAreBoundedAndStable(){
        assertEquals(0,ComfortPolicy.swipeSteps(-21f,22f))
        assertEquals(2,ComfortPolicy.swipeSteps(-45f,22f))
        assertEquals(-2,ComfortPolicy.swipeSteps(45f,22f))
        assertEquals(31,ComfortPolicy.swipeSteps(-9999f,22f))
    }
    @Test fun releaseSelectionRequiresActualAndroidApk(){
        assertEquals("0.4.10",ComfortPolicy.apkVersion("BOOM-Control-0.4.10.apk"))
        assertNull(ComfortPolicy.apkVersion("BOOM-Control-0.4.10.ipa"))
        assertTrue(ComfortPolicy.newer("0.4.10","0.4.2"))
        assertFalse(ComfortPolicy.newer("0.4.2","0.4.2"))
    }
}
