package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class SpectrumViewTest{
    @Test fun twentyStylesAndSilence(){
        assertEquals(22,SpectrumView.styles.distinct().size)
        assertTrue(SpectrumView.styles.indices.none{SpectrumView.rendererEffect(it) in 12..15 || SpectrumView.rendererEffect(it)>=26})
        assertEquals(0,SpectrumView.migrateEffect(29))
        assertEquals(16,SpectrumView.migrateEffect(20))
        assertEquals(20,SpectrumView.rendererEffect(16))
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
    @Test fun fftSpikeIsRateLimited(){
        assertTrue(SpectrumView.filterTarget(0f,1f,1f/60f)<0.07f)
        assertTrue(SpectrumView.filterTarget(1f,0f,1f/60f)>0.95f)
    }
    @Test fun smoothingIndependentOfRefreshRate(){
        fun run(hz:Int):Float{var x=0f;repeat(hz/10){x=SpectrumView.smooth(x,1f,1f/hz)};return x}
        assertEquals(run(60),run(120),0.001f)
        assertTrue(SpectrumView.smooth(0f,1f,1f/60f) in 0f..1f)
        assertTrue(SpectrumView.smooth(1f,0f,1f/60f) in 0f..1f)
    }
}
