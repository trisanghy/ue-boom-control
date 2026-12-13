package com.trisanghy.ueboomcontrol

// A submitted command is evidence of intent, not physical power.
internal object PowerPolicy {
    fun fresh(at:Long,now:Long)=at>0 && now>=at && now-at<45_000
    fun waiting(at:Long,now:Long)=at>0 && now>=at && now-at<12_000
    fun offRouteSettled(previouslyConnected:Boolean,connected:Boolean,disconnectedAt:Long,now:Long)=
        previouslyConnected && !connected && disconnectedAt>0 && now>=disconnectedAt && now-disconnectedAt>=700L
    fun awaitingWake(at:Long,now:Long,confirmed:Boolean)=!confirmed && fresh(at,now)
    fun wantsOff(offRequested:Boolean,connected:Boolean,wakeAt:Long,now:Long)=
        !offRequested && (connected || fresh(wakeAt,now))
    fun confirmedConnected(offRequested:Boolean,connected:Boolean)=!offRequested && connected
    fun reconnectedAfterOff(offRequested:Boolean,settled:Boolean,routeSeen:Boolean,disconnectedAt:Long,connected:Boolean)=
        offRequested && settled && routeSeen && disconnectedAt>0 && connected
    enum class WakeProbe { STOP, WAIT, READ }
    fun wakeProbe(at:Long,now:Long,confirmed:Boolean,foreground:Boolean,attempts:Int,blocked:Boolean):WakeProbe=when{
        !foreground || confirmed || !fresh(at,now) || attempts !in 0..2 -> WakeProbe.STOP
        blocked -> WakeProbe.WAIT
        else -> WakeProbe.READ
    }
}
