package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class SpectrumViewTest{
    @Test fun twentyStylesAndSilence(){
        assertEquals(30,SpectrumView.styles.distinct().size)
        assertEquals(8,(0..29).count{SpectrumView.isPerimeter(it)})
        assertFalse(SpectrumView.isPerimeter(20))
        val bands=SpectrumView.bands(ByteArray(1024),48000000)
        assertEquals(48,bands.size)
        assertTrue(bands.all{it==0f})
    }
    @Test fun signalAndBounds(){
        val fft=ByteArray(1024)
        fft[40]=100;fft[41]=80
        val bands=SpectrumView.bands(fft,48000000)
        assertTrue(bands.any{it>0f})
        assertTrue(bands.all{it.isFinite() && it in 0f..1f})
    }
    @Test fun smoothingIndependentOfRefreshRate(){
        fun run(hz:Int):Float{var x=0f;repeat(hz/10){x=SpectrumView.smooth(x,1f,1f/hz)};return x}
        assertEquals(run(60),run(120),0.001f)
        assertTrue(SpectrumView.smooth(0f,1f,1f/60f) in 0f..1f)
        assertTrue(SpectrumView.smooth(1f,0f,1f/60f) in 0f..1f)
    }
}
