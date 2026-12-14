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
    @Test fun panAtDefaultZoomAcrossRetainedHistory(){
        val home=BatteryGraphAxis(72*hour,96*hour)
        val retained=BatteryTimeViewport.historyBounds(home,0)
        val v=BatteryTimeViewport()
        assertEquals(home,v.visible(retained,home))
        v.pan(retained,-0.5,home)
        assertEquals(BatteryGraphAxis(60*hour,84*hour),v.visible(retained,home))
        val refreshed=BatteryGraphAxis(0,97*hour)
        val refreshedHome=BatteryGraphAxis(73*hour,97*hour)
        assertEquals(BatteryGraphAxis(60*hour,84*hour),v.visible(refreshed,refreshedHome))
        v.pan(retained,-100.0,home)
        assertEquals(BatteryGraphAxis(0,24*hour),v.visible(retained,home))
        assertEquals(BatteryGraphAxis(12*hour,36*hour),v.visible(BatteryGraphAxis(12*hour,96*hour),home))
        v.pan(retained,100.0,home)
        assertEquals(home,v.visible(retained,home))
        v.reset()
        assertEquals(refreshedHome,v.visible(refreshed,refreshedHome))
    }
    @Test fun noOpPanKeepsLiveWindowAndZoomUsesHome(){
        val home=BatteryGraphAxis(72*hour,96*hour)
        val full=BatteryTimeViewport.historyBounds(home,0)
        val v=BatteryTimeViewport()
        v.pan(full,0.1,home)
        val newer=BatteryGraphAxis(73*hour,97*hour)
        assertEquals(newer,v.visible(BatteryGraphAxis(0,97*hour),newer))
        v.zoom(full,2.0,0.5,home)
        assertEquals(BatteryGraphAxis(78*hour,90*hour),v.visible(full,home))
        v.pan(full,-1.0,home)
        assertEquals(BatteryGraphAxis(66*hour,78*hour),v.visible(full,home))
        v.zoom(full,0.01,0.5,home)
        assertEquals(full,v.visible(full,home))
        assertEquals(home,BatteryTimeViewport.historyBounds(home,null))
    }
}
