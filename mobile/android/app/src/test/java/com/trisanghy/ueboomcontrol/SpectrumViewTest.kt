package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class SpectrumViewTest{
    @Test fun flatStylesAndSilence(){
        assertEquals(12,SpectrumView.styles.distinct().size)
        assertEquals(listOf(0,2,3,4,5,8,11,16,17,19,20,22),SpectrumView.styles.indices.map{SpectrumView.rendererEffect(it)})
        assertEquals(0,SpectrumView.migrateEffect(29))
        assertEquals(10,SpectrumView.migrateEffect(20))
        assertEquals(10,SpectrumView.migrateEffect(16,2))
        assertEquals(20,SpectrumView.rendererEffect(10))
        for(removed in listOf(1,6,7,9,10,14,17,19,20,21))assertEquals(0,SpectrumView.migrateEffect(removed,2))
        assertEquals(3,SpectrumView.migrateEffect(4,2))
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
