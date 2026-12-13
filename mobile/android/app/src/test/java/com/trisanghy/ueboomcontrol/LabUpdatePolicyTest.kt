package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabUpdatePolicyTest {
    @Test fun versionOrder(){
        assertTrue(LabUpdatePolicy.newer("0.4.35-lab.10","0.4.35-lab.9"))
        assertTrue(LabUpdatePolicy.newer("0.4.36-lab.1","0.4.35-lab.99"))
        assertFalse(LabUpdatePolicy.newer("0.4.35-lab.6","0.4.35-lab.6"))
        assertFalse(LabUpdatePolicy.newer("0.4.36","0.4.35-lab.6"))
        assertFalse(LabUpdatePolicy.newer("0.4.35-lab.5","0.4.35-lab.6"))
    }
    @Test fun isolatedChannel(){
        assertNull(LabUpdatePolicy.versionFromTag("android-v0.4.36"))
        assertEquals("0.4.35-lab.6",LabUpdatePolicy.versionFromTag("lab-android-v0.4.35-lab.6"))
        assertNull(LabUpdatePolicy.versionFromTag("lab-android-v0.4.35"))
        assertNull(LabUpdatePolicy.assetUrl("lab-android-v0.4.35-lab.6","BOOM-Control-0.4.36.apk"))
        assertEquals("https://github.com/trisanghy/ue-boom-control/releases/download/lab-android-v0.4.35-lab.6/BOOM-Control-0.4.35-lab.6.apk",LabUpdatePolicy.assetUrl("lab-android-v0.4.35-lab.6","BOOM-Control-0.4.35-lab.6.apk"))
    }
}
