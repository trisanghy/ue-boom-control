package com.trisanghy.ueboomcontrol

internal object VolumeRecoveryPolicy {
    fun canRetry(volumeOperation:Boolean,attempt:Int,initialReadConfirmed:Boolean,ioFailure:Boolean,sameSession:Boolean)=
        volumeOperation && attempt==0 && !initialReadConfirmed && ioFailure && sameSession
    fun compatibilityMode(preferred:Boolean,failures:Int,attempt:Int)=if((failures+attempt)%2==0)preferred else !preferred
    fun shouldProbe(failures:Int,connected:Boolean)=connected || failures<3
    fun delay(failures:Int):Long=when(failures){0,1->2500L;2->6000L;3->15000L;else->30000L}
}
