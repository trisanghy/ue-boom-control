package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class BatteryTimeViewportTest{
    private val hour=3600000L
    private val full=BatteryGraphAxis(0,24*hour)
    @Test fun zoomAnchorsFocusAndPreservesAbsoluteTimeOnRefresh(){
        val v=BatteryTimeViewport()
        v.zoom(full,2.0,0.75)
        assertEquals(BatteryGraphAxis(9*hour,21*hour),v.visible(full))
        assertEquals(v.visible(full),v.visible(BatteryGraphAxis(1000,25*hour)))
    }
    @Test fun panClampsAndResetRestoresFullRange(){
        val v=BatteryTimeViewport()
        v.zoom(full,4.0,0.5)
        v.pan(full,100.0)
        assertEquals(BatteryGraphAxis(18*hour,24*hour),v.visible(full))
        v.pan(full,-100.0)
        assertEquals(BatteryGraphAxis(0,6*hour),v.visible(full))
        v.reset()
        assertEquals(full,v.visible(full))
    }
    @Test fun minimumZoomAndZoomOutAreBounded(){
        val v=BatteryTimeViewport()
        v.zoom(full,10000.0,0.5)
        val shown=v.visible(full)
        assertEquals(300000L,shown.end-shown.start)
        v.zoom(full,0.0001,0.5)
        assertEquals(full,v.visible(full))
    }
    @Test fun narrowRangeAndInvalidInputsRemainSafe(){
        val v=BatteryTimeViewport()
        val narrow=BatteryGraphAxis(1000,61000)
        v.zoom(narrow,20.0,0.5)
        assertEquals(narrow,v.visible(narrow))
        v.zoom(full,Double.NaN,0.5)
        assertEquals(full,v.visible(full))
    }
}
