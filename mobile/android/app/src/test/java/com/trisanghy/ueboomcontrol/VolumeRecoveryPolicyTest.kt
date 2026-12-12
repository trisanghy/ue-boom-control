package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class VolumeRecoveryPolicyTest {
    @Test fun freshSocketRetryOnlyBeforeInitialRead(){
        assertTrue(VolumeRecoveryPolicy.canRetry(true,0,false,true,true))
        assertFalse(VolumeRecoveryPolicy.canRetry(true,0,true,true,true))
        assertFalse(VolumeRecoveryPolicy.canRetry(true,1,false,true,true))
        assertFalse(VolumeRecoveryPolicy.canRetry(false,0,false,true,true))
        assertFalse(VolumeRecoveryPolicy.canRetry(true,0,false,true,false))
    }
    @Test fun boundedOfflineRetriesAndConnectedBackoff(){
        assertTrue(VolumeRecoveryPolicy.shouldProbe(2,false))
        assertFalse(VolumeRecoveryPolicy.shouldProbe(3,false))
        assertTrue(VolumeRecoveryPolicy.shouldProbe(10,true))
        assertEquals(30000L,VolumeRecoveryPolicy.delay(10))
    }
}
