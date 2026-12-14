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
    // An explicit OFF may preempt passive wake recovery, not an active BLE write.
    fun interruptWakeForOff(wakeAt:Long,now:Long,commandBusy:Boolean,offPending:Boolean,scanBusy:Boolean,scheduled:Boolean)=
        fresh(wakeAt,now) && !commandBusy && !offPending && !scanBusy && !scheduled
    // One-way fallback: only before the Classic command exchange begins.
    fun bleOffFallback(allowed:Boolean,started:Boolean,failed:Boolean,sameSpeaker:Boolean,verifiedBle:Boolean,idle:Boolean)=
        allowed && !started && failed && sameSpeaker && verifiedBle && idle
    const val WAKE_READ_LIMIT=5
    // Mac 0.4.45 opens Classic first at 1.5s, with 3s between attempts.
    const val MAC_FIRST_LIMIT=3
    fun wakeClassicFirst(attempt:Int)=attempt in 1..MAC_FIRST_LIMIT
    fun wakeRetryDelay(attempts:Int)=when(attempts){0->1500L;1,2->3000L;3->1800L;else->2500L}
    fun wakeComplete(audioConnected:Boolean,controlConfirmed:Boolean)=audioConnected && controlConfirmed
    // Audio routing is evidence of power, not of the control channel.
    fun wakeControlConfirmed(volumeRead:Boolean)=volumeRead
    enum class WakeProbe { STOP, WAIT, READ }
    fun wakeProbe(at:Long,now:Long,confirmed:Boolean,foreground:Boolean,attempts:Int,blocked:Boolean):WakeProbe=when{
        !foreground || confirmed || !fresh(at,now) || attempts !in 0 until WAKE_READ_LIMIT -> WakeProbe.STOP
        blocked -> WakeProbe.WAIT
        else -> WakeProbe.READ
    }
}
