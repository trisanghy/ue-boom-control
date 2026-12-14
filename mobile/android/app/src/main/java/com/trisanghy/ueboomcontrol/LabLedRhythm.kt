package com.trisanghy.ueboomcontrol

/** Eight-second bass-triggered experiment. Each accepted onset invokes the
 * exact same official feedback sequence as the manual one-shot button.
 * Never queue another pulse while the current one is in flight. */
internal object LabLedRhythm {
    data class Sample(val energy:Float,val at:Long)
    data class Result(val pulses:Int,val reason:String)
    const val durationMs=8000L
    // Video IMG_9278: at the old 1000 ms OFF edge residual light is visible.
    // Trial calibration: add 200 ms to the acknowledged native fade window.
    const val onsetLeadMs=500L
    const val onceHoldMs=1200L
    const val pulseMs=onsetLeadMs+onceHoldMs
    const val intervalMs=pulseMs
    const val quietAfterOffMs=200L
    const val sampleFreshMs=400L
    enum class Style(val title:String){
        AUTO("Linh động"), SLOW("Nháy chậm"), ONCE("Nháy 1 lần");
        companion object{fun from(name:String?)=entries.firstOrNull{it.name==name} ?: AUTO}
    }
    enum class Pulse(val duration:Long){ONCE(pulseMs),SLOW(3000L)}
    fun choose(style:Style,energy:Float)=when(style){
        Style.SLOW->Pulse.SLOW
        Style.ONCE->Pulse.ONCE
        Style.AUTO->if(energy.isFinite() && energy>=0.65f)Pulse.SLOW else Pulse.ONCE
    }
    /** Main-thread onset detector for timed or continuous foreground mode.
     * Drop beats while transport is occupied; do not queue stale samples. */
    class PulseGate {
        private var lastSampleAt=Long.MIN_VALUE
        private var lastPulseAt=Long.MIN_VALUE
        private var previous=0f
        private var armed=true
        fun accept(sample:Sample?,at:Long,ready:Boolean):Boolean{
            if(sample==null || !sample.energy.isFinite() || sample.at>at ||
                at-sample.at>sampleFreshMs || sample.at<=lastSampleAt)return false
            lastSampleAt=sample.at
            val energy=sample.energy.coerceIn(0f,1f)
            if(energy<=0.20f || energy<=previous-0.12f)armed=true
            val onset=energy>=0.25f && (armed && energy>=0.35f || energy-previous>=0.10f)
            previous=energy
            if(!onset)return false
            armed=false
            if(!ready || (lastPulseAt!=Long.MIN_VALUE && at-lastPulseAt<intervalMs))return false
            lastPulseAt=at
            return true
        }
    }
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
