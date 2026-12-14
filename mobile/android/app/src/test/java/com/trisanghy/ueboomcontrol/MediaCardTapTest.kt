package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class MediaCardTapTest{
    @Test fun holdThreshold(){
        assertFalse(DashboardPolicy.isMediaHold(999L))
        assertTrue(DashboardPolicy.isMediaHold(1000L))
        assertTrue(DashboardPolicy.isMediaHold(1500L))
    }
    @Test fun cardTapOnly(){
        assertTrue(DashboardPolicy.isMediaTap(1f,2f,8f,true,false))
        assertFalse(DashboardPolicy.isMediaTap(0f,0f,8f,true,true))
        assertFalse(DashboardPolicy.isMediaTap(0f,0f,8f,false,false))
        assertFalse(DashboardPolicy.isMediaTap(9f,0f,8f,true,false))
        assertFalse(DashboardPolicy.isMediaTap(0f,-9f,8f,true,false))
    }
}
