package com.trisanghy.ueboomcontrol

// Like the Mac: a submitted command is evidence of intent, not physical power.
internal object PowerPolicy {
    fun fresh(at:Long,now:Long)=at>0 && now>=at && now-at<45_000
    fun waiting(at:Long,now:Long)=at>0 && now>=at && now-at<12_000
    fun offRouteSettled(previouslyConnected:Boolean,connected:Boolean,disconnectedAt:Long,now:Long)=
        previouslyConnected && !connected && disconnectedAt>0 && now-disconnectedAt>=700L
    fun awaitingWake(at:Long,now:Long,confirmed:Boolean)=!confirmed && fresh(at,now)
    fun wantsOff(offRequested:Boolean,connected:Boolean,wakeAt:Long,now:Long)=
        !offRequested && (connected || fresh(wakeAt,now))
}
