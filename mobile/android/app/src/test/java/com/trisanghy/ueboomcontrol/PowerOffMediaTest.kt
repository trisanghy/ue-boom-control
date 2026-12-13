package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class PowerOffMediaTest {
    @Test fun onlyPausePlayingMediaOnSelectedSpeaker(){
        assertTrue(PowerOffMedia.shouldPause("AA","aa",true,true))
        assertTrue(PowerOffMedia.shouldPause("AA",null,true,true))
        assertFalse(PowerOffMedia.shouldPause("AA","BB",true,true))
        assertFalse(PowerOffMedia.shouldPause("AA","other-output",true,true))
        assertFalse(PowerOffMedia.shouldPause("AA",null,false,true))
        assertFalse(PowerOffMedia.shouldPause("AA",null,true,false))
        assertFalse(PowerOffMedia.shouldPause(null,null,true,true))
    }
}
