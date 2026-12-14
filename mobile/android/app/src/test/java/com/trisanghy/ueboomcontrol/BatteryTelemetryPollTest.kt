package com.trisanghy.ueboomcontrol
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
class BatteryTelemetryPollTest {
    @Test fun independentScheduleAndBackoff(){
        val p=BatteryTelemetryPoll()
        check(p.due(1000,true));p.start(1000);check(!p.due(2000,true,true))
        p.finish(2000,true,null);check(!p.due(6999,true));check(p.due(7000,true))
        check(!p.due(7000,false));p.start(7000);p.finish(8000,false,"Timeout")
        check(p.status=="Timeout");check(!p.due(22999,true));check(p.due(23000,true))
        check(!p.compatibility(true));check(p.due(9000,true,true));p.start(9000);p.finish(10000,true,null,false);check(!p.compatibility(true))
        check(!p.due(14999,true));check(p.due(15000,true))
    }
    @Test fun newCurrentDoesNotNeedFiveMinutes(){
        val first=BatterySample(1000,89,-1,-1,4084,84,false)
        val ble=BatterySample(2000,89,-1,-1)
        check(BatteryTelemetryPoll.latestCurrent(listOf(first,ble),3000)==first)
        check(BatteryAnalytics.trialDischarge(listOf(first,ble),3200,89,3000)==null)
        check(BatteryTelemetryPoll.latestCurrent(listOf(first,ble),92000)==null)
        check(BatteryTelemetryPoll.latestCurrent(listOf(first,first.copy(at=4000,currentRaw=0)),4000)?.currentRaw==0)
    }
    @Test fun oldForecastUsesNewPercentage(){
        val old=BatteryAnalytics.TrialSnapshot(80.0,40.0,3200.0,1000,100,3200)
        val fresh=BatteryTelemetryPoll.rescale(old,89)!!
        check(fresh.remainingMah==2848.0 && fresh.hours==35.6 && fresh.at==1000L)
    }
    @Test fun telemetryAckAndReadback(){
        fun bytes(vararg v:Int)=v.map{it.toByte()}.toByteArray()
        val out=ByteArrayOutputStream()
        val frame=bytes(14,1,0x76,1,0x7f,0x0f,0xf4,89,8,0,84,0,14,0,0)
        val ack=bytes(5,0,0,1,0x75,0)
        val r=SpeakerBatteryTelemetry.read(ByteArrayInputStream(ack+frame),out)!!
        check(r.percent==89 && r.voltageMv==4084 && r.currentRaw==84)
        check(out.toByteArray().contentEquals(bytes(2,1,0x75)))
        check(r.rawHex=="017F0FF459080054000E0000")
        val delayed=bytes(3,1,0x64,0)+ack+frame
        check(SpeakerBatteryTelemetry.read(ByteArrayInputStream(delayed),ByteArrayOutputStream())==r)
        val fail=ByteArrayOutputStream()
        check(runCatching{SpeakerBatteryTelemetry.read(ByteArrayInputStream(bytes(5,0,0,1,0x75,9)),fail)}.isFailure)
        check(fail.toByteArray().contentEquals(bytes(2,1,0x75)))
        check(SpeakerBatteryTelemetry.supports("BOOM 3","1.4.38"));check(!SpeakerBatteryTelemetry.supports("BOOM 3","1.4.39"))
    }
}
