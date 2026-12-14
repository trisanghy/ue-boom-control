package com.trisanghy.ueboomcontrol

internal object HandoffCyclePolicy {
    enum class Step { WAIT, WAKE, ABORT }
    // Without a local audio link, a successful OFF ACK plus a delay is an
    // experimental fallback, not evidence of the remote host disconnecting.
    fun next(now:Long,started:Long,ackAt:Long,hadAudio:Boolean,connected:Boolean,disconnectedAt:Long,idle:Boolean):Step {
        if(now<started || now-started>=40_000L)return Step.ABORT
        if(ackAt<=0L || now<ackAt || now-ackAt<4_000L || !idle || connected)return Step.WAIT
        if(hadAudio && (disconnectedAt<=0L || now-disconnectedAt<1_000L))return Step.WAIT
        return Step.WAKE
    }
}
