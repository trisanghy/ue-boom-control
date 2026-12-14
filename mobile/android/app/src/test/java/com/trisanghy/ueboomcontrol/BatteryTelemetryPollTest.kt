package com.trisanghy.ueboomcontrol
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
class BatteryTelemetryPollTest {
    @Test fun independentScheduleAndBackoff(){
        val p=BatteryTelemetryPoll()
        check(p.due(1000,true));p.start(1000);check(!p.due(2000,true,true))
        p.finish(2000,true,null);check(!p.due(5999,true));check(p.due(6000,true))
        check(!p.due(6000,false));p.start(6000);p.finish(7000,false,"Timeout")
        check(p.status=="Timeout");check(!p.due(21999,true));check(p.due(22000,true))
        check(!p.compatibility(true));check(p.due(8000,true,true));p.start(8000);p.finish(9000,true,null);check(p.compatibility(true))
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
        val fail=ByteArrayOutputStream()
        check(runCatching{SpeakerBatteryTelemetry.read(ByteArrayInputStream(bytes(5,0,0,1,0x75,9)),fail)}.isFailure)
        check(fail.toByteArray().contentEquals(bytes(2,1,0x75)))
        check(SpeakerBatteryTelemetry.supports("BOOM 3","1.4.38"));check(!SpeakerBatteryTelemetry.supports("BOOM 3","1.4.39"))
    }
}
