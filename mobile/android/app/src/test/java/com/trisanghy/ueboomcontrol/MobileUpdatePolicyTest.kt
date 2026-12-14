package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class MobileUpdatePolicyTest {
    @Test fun versionOrder(){
        assertTrue(MobileUpdatePolicy.newer("0.4.57","0.4.56"))
        assertTrue(MobileUpdatePolicy.newer("0.4.100","0.4.99"))
        assertTrue(MobileUpdatePolicy.newer("0.5.0","0.4.999"))
        assertFalse(MobileUpdatePolicy.newer("0.4.56","0.4.56"))
        assertFalse(MobileUpdatePolicy.newer("0.4.55","0.4.56"))
        assertFalse(MobileUpdatePolicy.newer("0.4.57-lab.1","0.4.56"))
        assertFalse(MobileUpdatePolicy.newer("0.4.57","invalid"))
    }
    @Test fun legacyAndPreviewBridge(){
        assertEquals("0.4.88",MobileUpdatePolicy.versionFromTag("android-v0.4.88"))
        assertEquals("0.4.88",MobileUpdatePolicy.versionFromTag("mobile-preview-android-v0.4.88"))
        assertTrue(MobileUpdatePolicy.newer("0.4.88","0.4.86"))
        assertTrue(MobileUpdatePolicy.hasNewerIncomplete("0.4.89","0.4.88"))
        assertFalse(MobileUpdatePolicy.hasNewerIncomplete("0.4.88","0.4.88"))
        assertFalse(MobileUpdatePolicy.hasNewerIncomplete(null,"0.4.88"))
        assertNull(MobileUpdatePolicy.versionFromTag("lab-android-v0.4.89"))
    }
    @Test fun isolatedChannel(){
        assertNull(MobileUpdatePolicy.versionFromTag("lab-android-v0.4.57-lab.1"))
        assertNull(MobileUpdatePolicy.versionFromTag("ios-v0.4.57"))
        assertNull(MobileUpdatePolicy.versionFromTag("android-v0.4.57-lab.1"))
        assertEquals("0.4.57",MobileUpdatePolicy.versionFromTag("android-v0.4.57"))
        assertNull(MobileUpdatePolicy.assetUrl("android-v0.4.57","BOOM-Control-0.4.56.apk"))
        assertNull(MobileUpdatePolicy.assetUrl("android-v0.4.57","unexpected.zip"))
        assertEquals("https://github.com/trisanghy/ue-boom-control/releases/download/android-v0.4.57/BOOM-Control-0.4.57.apk",MobileUpdatePolicy.assetUrl("android-v0.4.57","BOOM-Control-0.4.57.apk"))
        assertEquals("https://github.com/trisanghy/ue-boom-control/releases/download/android-v0.4.57/SHA256SUMS.txt",MobileUpdatePolicy.assetUrl("android-v0.4.57","SHA256SUMS.txt"))
    }
}
