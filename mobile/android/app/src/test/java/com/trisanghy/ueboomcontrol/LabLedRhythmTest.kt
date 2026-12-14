package com.trisanghy.ueboomcontrol

import org.junit.Test
import java.io.IOException

class LabLedRhythmTest {
    @Test fun serialOneShotAndBoundedRate(){
        var time=0L
        val starts=mutableListOf<Long>()
        val r=LabLedRhythm.run({keep->
            starts.add(time)
            repeat(15){check(keep());time+=100L}
            true
        },{LabLedRhythm.Sample(if(time%2000L<300L)0.8f else 0.1f,time)},
            {true},{time},{time+=it})
        check(r.pulses==4 && starts.size==4)
        check(starts.zipWithNext().all{it.second-it.first>=LabLedRhythm.intervalMs})
        check(starts.last()+LabLedRhythm.pulseMs<=LabLedRhythm.durationMs)
    }
    @Test fun silenceNeverSends(){
        var time=0L;var sent=0
        val r=LabLedRhythm.run({sent++;true},{null},{true},{time},{time+=it})
        check(r.reason=="no-audio" && sent==0)
    }
    @Test fun stopPropagatesIntoSharedFeedback(){
        var time=0L;var calls=0
        val r=LabLedRhythm.run({keep->
            calls++;time=200L;check(!keep());false
        },{LabLedRhythm.Sample(0.8f,time)},{time<200L},{time},{time+=it})
        check(r.reason=="stopped" && r.pulses==0 && calls==1)
    }
    @Test fun missingAckNeverRepeats(){
        var time=0L;var sent=0
        check(runCatching{LabLedRhythm.run({sent++;throw IOException("no ACK")},
            {LabLedRhythm.Sample(0.8f,time)},{true},{time},{time+=it})}.isFailure)
        check(sent==1)
    }
    @Test fun staleAudioStopsDuringPulse(){
        var time=0L;var calls=0
        val r=LabLedRhythm.run({keep->
            calls++
            while(keep())time+=100L
            false
        },{LabLedRhythm.Sample(0.8f,0L)},{true},{time},{time+=it})
        check(r.reason=="no-audio" && calls==1 && r.pulses==0)
    }
    @Test fun sustainedEnergyDoesNotRetrigger(){
        var time=0L;var calls=0
        val r=LabLedRhythm.run({calls++;time+=1500L;true},
            {LabLedRhythm.Sample(0.8f,time)},{true},{time},{time+=it})
        check(r.pulses==1 && calls==1)
    }
}
