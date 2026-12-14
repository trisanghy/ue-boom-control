package com.trisanghy.ueboomcontrol

internal object VolumeRecoveryPolicy {
    fun connectionMode(preferred:Boolean,attempt:Int)=if(attempt==0)preferred else !preferred
    // All interactive SPP commands share the last verified transport. Passive
    // battery/identity sampling keeps its original mode and bounded one attempt.
    fun manualConnection(passive:Boolean,recoverConnect:Boolean)=!passive || recoverConnect
    fun serviceHint(advertised:Boolean?)=when(advertised){
        false->"SDP không công bố SPP; có thể app khác đang giữ kết nối."
        true->"SDP có SPP."
        null->"Chưa xác minh được SDP."
    }
    fun canRetryConnection(attempt:Int,taskStarted:Boolean,ioFailure:Boolean,sameSession:Boolean)=
        attempt==0 && !taskStarted && ioFailure && sameSession
    fun canRetry(volumeOperation:Boolean,attempt:Int,initialReadConfirmed:Boolean,ioFailure:Boolean,sameSession:Boolean)=
        volumeOperation && attempt==0 && !initialReadConfirmed && ioFailure && sameSession
    fun compatibilityMode(preferred:Boolean,failures:Int,attempt:Int)=if((failures+attempt)%2==0)preferred else !preferred
    fun needsProbe(verified:Boolean,routed:Boolean,fresh:Boolean)=!verified || (routed && !fresh)
    fun shouldProbe(failures:Int,connected:Boolean)=connected || failures<3
    fun delay(failures:Int):Long=when(failures){0,1->2500L;2->6000L;3->15000L;else->30000L}
}
