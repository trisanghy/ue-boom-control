package com.trisanghy.ueboomcontrol

/** Bounded experiment with the two LED modes confirmed on physical BOOM3.
 * No guessed on/fast values, no write retries, no writes from FFT callbacks.
 * Mode SLOW uses the speaker's own animation, not a calibrated beat pulse. */
internal object LabLedRhythm {
    data class Sample(val energy:Float,val at:Long)
    data class Result(val pulses:Int,val reason:String)
    const val durationMs=8000L
    const val onMs=650L
    const val intervalMs=1500L
    const val sampleFreshMs=400L
    fun run(write:(LabUniversalProtocol.LedMode)->Unit,
            sample:()->Sample?,active:()->Boolean,
            now:()->Long,pause:(Long)->Unit):Result {
        val start=now()
        var lastOn=start-intervalMs
        var lastFresh=start
        var on=false
        var pulses=0
        var armed=true
        var reason="complete"
        while(now()-start<durationMs){
            if(!active()){reason="stopped";break}
            val at=now()
            if(on && at-lastOn>=onMs){
                write(LabUniversalProtocol.LedMode.OFF);on=false
            }
            val data=sample()
            if(data!=null && data.energy.isFinite() && at>=data.at && at-data.at<=sampleFreshMs){
                lastFresh=at
                if(data.energy<=0.35f)armed=true
                if(!on && armed && data.energy>=0.55f && at-lastOn>=intervalMs){
                    write(LabUniversalProtocol.LedMode.SLOW)
                    on=true;lastOn=now();armed=false;pulses++
                }
            }else if(at-lastFresh>=1200L){
                reason="no-audio";break
            }
            pause(50L)
        }
        // A successful SLOW is followed by one explicit OFF on normal stop.
        // If any write throws, exit without replaying an uncertain command.
        if(on)write(LabUniversalProtocol.LedMode.OFF)
        return Result(pulses,reason)
    }
}
