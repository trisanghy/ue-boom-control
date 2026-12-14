package com.trisanghy.ueboomcontrol

import org.junit.Test

class LabPowerRecoveryTest {
    @Test fun connectionEvidenceAndOffRecovery(){
        val p=PowerPolicy
        check(!p.confirmedConnected(false,false))
        check(p.confirmedConnected(false,true))
        check(!p.confirmedConnected(true,true))
        check(!p.confirmedConnected(true,false))
        check(p.reconnectedAfterOff(true,true,true,1000,true))
        check(!p.reconnectedAfterOff(true,false,true,1000,true))
        check(!p.reconnectedAfterOff(true,true,false,1000,true))
        check(!p.reconnectedAfterOff(true,true,true,0,true))
        check(!p.reconnectedAfterOff(true,true,true,1000,false))
        check(!p.reconnectedAfterOff(false,true,true,1000,true))
        check(p.offRouteSettled(true,false,1000,1700))
        check(!p.offRouteSettled(true,false,1000,1699))
        check(!p.offRouteSettled(true,false,1000,900))
        check(!p.offRouteSettled(true,true,1000,2000))
    }
    @Test fun explicitOffCanInterruptPassiveWakeButNotAnActivePowerWrite(){
        fun can(at:Long=1000,now:Long=2000,busy:Boolean=false,off:Boolean=false,scan:Boolean=false,scheduled:Boolean=false)=PowerPolicy.interruptWakeForOff(at,now,busy,off,scan,scheduled)
        check(can())
        check(!can(busy=true))
        check(!can(off=true))
        check(!can(scan=true))
        check(!can(scheduled=true))
        check(!can(at=0))
        check(!can(now=46000))
    }
    @Test fun bleOffFallbackRequiresClassicFailureBeforeWriteAndVerifiedSpeaker(){
        fun fallback(allowed:Boolean=true,started:Boolean=false,failed:Boolean=true,same:Boolean=true,verified:Boolean=true,idle:Boolean=true)=
            PowerPolicy.bleOffFallback(allowed,started,failed,same,verified,idle)
        check(fallback())
        check(!fallback(started=true))
        check(!fallback(failed=false))
        check(!fallback(allowed=false))
        check(!fallback(same=false))
        check(!fallback(verified=false))
        check(!fallback(idle=false))
    }
    @Test fun boundedWakeReads(){
        fun probe(at:Long=1000,now:Long=2000,confirmed:Boolean=false,foreground:Boolean=true,attempts:Int=0,blocked:Boolean=false)=PowerPolicy.wakeProbe(at,now,confirmed,foreground,attempts,blocked)
        check(probe()==PowerPolicy.WakeProbe.READ)
        check(probe(attempts=2)==PowerPolicy.WakeProbe.READ)
        check(probe(blocked=true)==PowerPolicy.WakeProbe.WAIT)
        check(probe(attempts=3)==PowerPolicy.WakeProbe.READ)
        check(probe(attempts=4)==PowerPolicy.WakeProbe.READ)
        check(probe(attempts=5)==PowerPolicy.WakeProbe.STOP)
        check(!PowerPolicy.wakeControlConfirmed(false))
        check(PowerPolicy.wakeControlConfirmed(true))
        check(PowerPolicy.wakeRetryDelay(0)==1500L)
        check(PowerPolicy.wakeRetryDelay(1)==3000L)
        check(PowerPolicy.wakeRetryDelay(2)==3000L)
        check((1..3).all{PowerPolicy.wakeClassicFirst(it)})
        check((4..5).none{PowerPolicy.wakeClassicFirst(it)})
        check(!PowerPolicy.wakeComplete(true,false))
        check(!PowerPolicy.wakeComplete(false,true))
        check(!PowerPolicy.wakeComplete(false,false))
        check(PowerPolicy.wakeComplete(true,true))
        check(probe(attempts=-1)==PowerPolicy.WakeProbe.STOP)
        check(probe(foreground=false)==PowerPolicy.WakeProbe.STOP)
        check(probe(confirmed=true)==PowerPolicy.WakeProbe.STOP)
        check(probe(at=0)==PowerPolicy.WakeProbe.STOP)
        check(probe(now=46000)==PowerPolicy.WakeProbe.STOP)
        check(probe(now=999)==PowerPolicy.WakeProbe.STOP)
        check(probe(now=45999)==PowerPolicy.WakeProbe.READ)
    }
}
