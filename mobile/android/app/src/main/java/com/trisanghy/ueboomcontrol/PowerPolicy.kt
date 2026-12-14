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
    const val WAKE_READ_LIMIT=5
    fun wakeRetryDelay(attempts:Int)=when(attempts){0->1200L;1->1800L;2->2500L;3->3500L;else->4500L}
    // Audio routing is evidence of power, not of the control channel.
    fun wakeControlConfirmed(volumeRead:Boolean)=volumeRead
    enum class WakeProbe { STOP, WAIT, READ }
    fun wakeProbe(at:Long,now:Long,confirmed:Boolean,foreground:Boolean,attempts:Int,blocked:Boolean):WakeProbe=when{
        !foreground || confirmed || !fresh(at,now) || attempts !in 0 until WAKE_READ_LIMIT -> WakeProbe.STOP
        blocked -> WakeProbe.WAIT
        else -> WakeProbe.READ
    }
}
