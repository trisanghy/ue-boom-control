package com.trisanghy.ueboomcontrol

import org.junit.Test
import java.io.IOException

class LabLedRhythmTest {
    @Test fun onlyConfirmedModesAndBoundedRate(){
        var time=0L
        val writes=mutableListOf<Pair<Long,LabUniversalProtocol.LedMode>>()
        val result=LabLedRhythm.run({writes.add(time to it)},
            {LabLedRhythm.Sample(if(time%1600L<300L)0.8f else 0.1f,time)},
            {true},{time},{time+=it})
        check(result.pulses in 1..6)
        check(writes.all{it.second in listOf(LabUniversalProtocol.LedMode.SLOW,LabUniversalProtocol.LedMode.OFF)})
        check(writes.last().second==LabUniversalProtocol.LedMode.OFF)
        val on= writes.filter{it.second==LabUniversalProtocol.LedMode.SLOW}
        check(on.zipWithNext().all{it.second.first-it.first.first>=LabLedRhythm.intervalMs})
    }
    @Test fun silenceNeverSends(){
        var time=0L;var sent=0
        val r=LabLedRhythm.run({sent++},{null},{true},{time},{time+=it})
        check(r.reason=="no-audio" && sent==0)
    }
    @Test fun stopTurnsOffOnce(){
        var time=0L
        val writes=mutableListOf<LabUniversalProtocol.LedMode>()
        val r=LabLedRhythm.run({writes.add(it)},{LabLedRhythm.Sample(0.8f,time)},
            {time<200L},{time},{time+=it})
        check(r.reason=="stopped")
        check(writes==listOf(LabUniversalProtocol.LedMode.SLOW,LabUniversalProtocol.LedMode.OFF))
    }
    @Test fun missingAckNeverRepeats(){
        var time=0L;var sent=0
        check(runCatching{LabLedRhythm.run({sent++;throw IOException("no ACK")},
            {LabLedRhythm.Sample(0.8f,time)},{true},{time},{time+=it})}.isFailure)
        check(sent==1)
    }
}
