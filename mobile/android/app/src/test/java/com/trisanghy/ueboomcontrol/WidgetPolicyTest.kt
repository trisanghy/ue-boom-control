package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class WidgetPolicyTest{
    @Test fun tinyWidgetKeepsPowerBatteryAndArtwork(){
        val p=WidgetPolicy.layout(112,54)
        assertTrue(p.speaker && p.battery)
        assertFalse(p.names || p.mediaRow || p.inlinePlay)
    }
    @Test fun controlsAdaptToAvailableSpace(){
        assertTrue(WidgetPolicy.layout(240,64).inlinePlay)
        assertFalse(WidgetPolicy.layout(175,64).mediaRow)
        assertTrue(WidgetPolicy.layout(180,120).skip)
        assertFalse(WidgetPolicy.layout(150,120).skip)
    }
}