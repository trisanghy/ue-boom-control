package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class VolumeRecoveryPolicyTest {
    @Test fun sharedManualRecovery(){
        assertTrue(VolumeRecoveryPolicy.manualConnection(false,false))
        assertTrue(VolumeRecoveryPolicy.manualConnection(false,true))
        assertFalse(VolumeRecoveryPolicy.manualConnection(true,false))
        assertTrue(VolumeRecoveryPolicy.serviceHint(false).contains("app khác"))
        assertTrue(VolumeRecoveryPolicy.serviceHint(null).contains("Chưa xác minh"))
        assertFalse(VolumeRecoveryPolicy.canRetryConnection(0,true,true,true))
    }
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
    @Test fun recoveryAlternatesOnlyKnownSocketModes(){
        assertFalse(VolumeRecoveryPolicy.compatibilityMode(false,0,0))
        assertTrue(VolumeRecoveryPolicy.compatibilityMode(false,1,0))
        assertFalse(VolumeRecoveryPolicy.compatibilityMode(false,2,0))
        assertTrue(VolumeRecoveryPolicy.compatibilityMode(true,0,0))
        assertFalse(VolumeRecoveryPolicy.compatibilityMode(true,0,1))
    }
}
