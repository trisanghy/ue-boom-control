package com.trisanghy.ueboomcontrol

import org.junit.Test
import java.io.IOException

class LabLedRhythmTest {
    @Test fun flexibleRhythmUsesOnlyVerifiedPatterns(){
        val style=LabLedRhythm.Style.AUTO
        check(LabLedRhythm.choose(style,0.45f)==LabLedRhythm.Pulse.ONCE)
        check(LabLedRhythm.choose(style,0.8f)==LabLedRhythm.Pulse.SLOW)
        check(LabLedRhythm.choose(style,Float.NaN)==LabLedRhythm.Pulse.ONCE)
        check(LabLedRhythm.choose(LabLedRhythm.Style.ONCE,0.95f)==LabLedRhythm.Pulse.ONCE)
        check(LabLedRhythm.choose(LabLedRhythm.Style.SLOW,0.35f)==LabLedRhythm.Pulse.SLOW)
        check(LabLedRhythm.Style.from("unknown")==style)
    }
    @Test fun continuousGateIgnoresMissingStaleAndRepeatedFrames(){
        val gate=LabLedRhythm.PulseGate()
        check(!gate.accept(null,0,true))
        check(!gate.accept(LabLedRhythm.Sample(0.9f,0),500,true))
        check(gate.accept(LabLedRhythm.Sample(0.5f,600),600,true))
        check(!gate.accept(LabLedRhythm.Sample(0.5f,600),700,true))
        check(!gate.accept(LabLedRhythm.Sample(0.5f,2400),2400,true))
        check(!gate.accept(LabLedRhythm.Sample(0.1f,2500),2500,true))
        check(gate.accept(LabLedRhythm.Sample(0.4f,2600),2600,true))
    }
    @Test fun continuousGateDropsBusyBeatsAndLimitsRate(){
        val gate=LabLedRhythm.PulseGate()
        fun sample(e:Float,t:Long,ready:Boolean=true)=gate.accept(LabLedRhythm.Sample(e,t),t,ready)
        check(!sample(0.7f,0,false))
        check(!sample(0.7f,100,true))
        check(!sample(0.1f,200))
        check(sample(0.45f,300))
        check(!sample(0.1f,400))
        check(!sample(0.6f,500))
        check(!sample(0.1f,2000))
        check(sample(0.4f,2100))
    }
    @Test fun serialOneShotAndBoundedRate(){
        var time=0L
        val starts=mutableListOf<Long>()
        val r=LabLedRhythm.run({keep->
            starts.add(time)
            repeat((LabLedRhythm.pulseMs/100L).toInt()){check(keep());time+=100L}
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
        val r=LabLedRhythm.run({calls++;time+=LabLedRhythm.pulseMs;true},
            {LabLedRhythm.Sample(0.8f,time)},{true},{time},{time+=it})
        check(r.pulses==1 && calls==1)
    }
}
