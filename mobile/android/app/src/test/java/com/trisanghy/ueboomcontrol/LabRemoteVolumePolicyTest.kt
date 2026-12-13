package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class LabRemoteVolumePolicyTest {
    @Test fun hardCapAndSmallSteps(){
        assertTrue(LabRemoteVolumePolicy.targetAllowed(0))
        assertTrue(LabRemoteVolumePolicy.targetAllowed(9))
        assertFalse(LabRemoteVolumePolicy.targetAllowed(10))
        assertFalse(LabRemoteVolumePolicy.targetAllowed(-1))
        assertTrue(LabRemoteVolumePolicy.changeAllowed(7,9))
        assertTrue(LabRemoteVolumePolicy.changeAllowed(9,7))
        assertTrue(LabRemoteVolumePolicy.changeAllowed(10,9))
        assertTrue(LabRemoteVolumePolicy.changeAllowed(12,9))
        assertTrue(LabRemoteVolumePolicy.changeAllowed(31,9))
        assertFalse(LabRemoteVolumePolicy.changeAllowed(32,9))
        assertFalse(LabRemoteVolumePolicy.changeAllowed(12,10))
        assertFalse(LabRemoteVolumePolicy.changeAllowed(7,10))
        assertFalse(LabRemoteVolumePolicy.changeAllowed(0,9))
    }
}
