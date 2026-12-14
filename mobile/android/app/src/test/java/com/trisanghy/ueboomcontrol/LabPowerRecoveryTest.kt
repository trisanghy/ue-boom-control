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
        check(PowerPolicy.wakeRetryDelay(4)>PowerPolicy.wakeRetryDelay(1))
        check(probe(attempts=-1)==PowerPolicy.WakeProbe.STOP)
        check(probe(foreground=false)==PowerPolicy.WakeProbe.STOP)
        check(probe(confirmed=true)==PowerPolicy.WakeProbe.STOP)
        check(probe(at=0)==PowerPolicy.WakeProbe.STOP)
        check(probe(now=46000)==PowerPolicy.WakeProbe.STOP)
        check(probe(now=999)==PowerPolicy.WakeProbe.STOP)
        check(probe(now=45999)==PowerPolicy.WakeProbe.READ)
    }
}
