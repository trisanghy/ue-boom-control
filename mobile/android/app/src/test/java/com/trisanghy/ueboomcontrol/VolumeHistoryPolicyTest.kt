package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class VolumeHistoryPolicyTest {
    @Test fun normalizedLevels() {
        assertEquals(0, VolumeHistoryPolicy.percent(0))
        assertEquals(13, VolumeHistoryPolicy.percent(4))
        assertEquals(100, VolumeHistoryPolicy.percent(31))
        assertNull(VolumeHistoryPolicy.percent(-1))
        assertNull(VolumeHistoryPolicy.percent(32))
    }
    @Test fun mergesLegacyHistoryWithoutOverwritingNewEvents() {
        val legacy=listOf(BatterySample(1,90,1,3),BatterySample(3,89,1,5))
        val volume=listOf(VolumeSample(2,7),VolumeSample(4,-1))
        assertEquals(listOf(VolumeSample(1,3),VolumeSample(2,7),VolumeSample(4,-1)),VolumeHistoryPolicy.merge(legacy,volume))
    }
    @Test fun doesNotFillUnknownOrLongGaps() {
        assertTrue(VolumeHistoryPolicy.link(VolumeSample(1,4),VolumeSample(2,-1)))
        assertFalse(VolumeHistoryPolicy.link(VolumeSample(2,-1),VolumeSample(3,5)))
        assertFalse(VolumeHistoryPolicy.link(VolumeSample(1,4),VolumeSample(BatteryAnalytics.MAX_GAP+2,5)))
    }
}
