package com.trisanghy.ueboomcontrol

/** Eight-second bass-triggered experiment. Each accepted onset invokes the
 * exact same official feedback sequence as the manual one-shot button.
 * Never queue another pulse while the current one is in flight. */
internal object LabLedRhythm {
    data class Sample(val energy:Float,val at:Long)
    data class Result(val pulses:Int,val reason:String)
    const val durationMs=8000L
    const val pulseMs=1500L
    const val intervalMs=1500L
    const val sampleFreshMs=400L
    fun run(pulse:(()->Boolean)->Boolean,
            sample:()->Sample?,active:()->Boolean,
            now:()->Long,pause:(Long)->Unit):Result {
        val start=now()
        var lastOn=start-intervalMs
        var lastFresh=start
        var pulses=0
        var armed=true
        var reason="complete"
        fun fresh(at:Long):Sample? {
            val data=sample()
            return data?.takeIf{it.energy.isFinite() && at>=it.at && at-it.at<=sampleFreshMs}
        }
        fun keepGoing():Boolean {
            if(!active()){reason="stopped";return false}
            val at=now()
            if(at-start>=durationMs)return false
            if(fresh(at)!=null)lastFresh=at
            else if(at-lastFresh>=1200L){reason="no-audio";return false}
            return true
        }
        while(keepGoing()){
            val at=now()
            val data=fresh(at)
            if(data!=null){
                if(data.energy<=0.35f)armed=true
                if(armed && data.energy>=0.55f && at-lastOn>=intervalMs && at-start<=durationMs-pulseMs){
                    armed=false
                    lastOn=at
                    // The shared feedback function owns OFF cleanup on cancellation.
                    if(!pulse(::keepGoing))break
                    pulses++
                    // Do not retrigger from an old/high sample after the blocking pulse.
                    continue
                }
            }
            pause(50L)
        }
        return Result(pulses,reason)
    }
}
