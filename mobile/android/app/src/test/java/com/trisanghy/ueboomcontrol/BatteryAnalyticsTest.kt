package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class BatteryAnalyticsTest{
    private val start=1797000000000L
    private fun points(values:List<Int>,mode:Int=1,volume:Int=12,step:Int=5)=values.mapIndexed{i,p->BatterySample(start+i*step*60000L,p,mode,volume)}
    @Test fun trialDischargeUsesFiveMinuteWeightedAverage(){
        val now=start+300000L
        val data=(0..60).map{i->BatterySample(start+i*5000L,93,1,12,currentRaw=if(i<=30)100 else 200,plugged=false)}
        val trial=BatteryAnalytics.trialDischarge(data,3200,93,now)!!
        assertEquals(149.1666666667,trial.rawAverage,1e-6)
        assertEquals(300000L,trial.coverageMs)
        assertEquals(2976.0,trial.remainingMah,1e-8)
        assertEquals(2976.0/trial.rawAverage,trial.hours!!,1e-8)
    }
    @Test fun zeroReadingKeepsLastGoodTrial(){
        val now=start+300000L
        val data=(0..60).map{i->BatterySample(start+i*5000L,93,1,12,currentRaw=181,plugged=false)}
        val good=BatteryAnalytics.trialSnapshot(BatteryAnalytics.trialDischarge(data,3200,93,now),now,93,3200)!!
        assertEquals(2976.0/181.0,good.hours,1e-8)
        val zero=data+BatterySample(now+5000L,93,1,12,currentRaw=0,plugged=false)
        assertNull(BatteryAnalytics.trialDischarge(zero,3200,93,now+5000L))
        assertEquals(good,BatteryAnalytics.validTrialSnapshot(good,now+5000L,3200))
        assertNull(BatteryAnalytics.validTrialSnapshot(good,now+5000L,3000))
        assertNull(BatteryAnalytics.validTrialSnapshot(good,now-1L,3200))
    }
    @Test fun trialRejectsSparseChargingOrZeroSamples(){
        val now=start+300000L
        val data=(0..60).map{i->BatterySample(start+i*5000L,93,1,12,currentRaw=181,plugged=false)}
        assertNull(BatteryAnalytics.trialDischarge(data.takeLast(10),3200,93,now))
        assertNull(BatteryAnalytics.trialDischarge(data.map{it.copy(plugged=true)},3200,93,now))
        assertNull(BatteryAnalytics.trialDischarge(data.map{it.copy(currentRaw=0)},3200,93,now))
    }
    @Test fun bleOnlySamplesDoNotBreakRawCurrentAverage(){
        val now=start+300000L
        val raw=(0..60).map{i->BatterySample(start+i*5000L,99,1,4,currentRaw=181,plugged=false)}
        val ble=(0..59).map{i->BatterySample(start+i*5000L+2000L,99,1,4)}
        val all=(raw+ble+BatterySample(now+1000L,99,1,4)).sortedBy{it.at}
        val result=BatteryAnalytics.trialDischarge(all,3200,99,now+1000L)!!
        assertEquals(181.0,result.rawAverage,1e-8)
        assertEquals(299000L,result.coverageMs)
    }
    @Test fun chargeUsesHistoricalDischargeNotChargingCurrent(){
        val samples=listOf(BatterySample(start,95,1,4,currentRaw=181,plugged=false),
            BatterySample(start+300000L,99,1,4,currentRaw=800,plugged=true))
        val result=BatteryAnalytics.recentDischarge(samples,3200,99,start+300000L)!!
        assertEquals(181.0,result.average,1e-8)
        assertEquals(3168.0/181.0,result.hours,1e-8)
        assertNull(BatteryAnalytics.recentDischarge(samples.takeLast(1),3200,99,start+300000L))
        assertNull(BatteryAnalytics.trialDischarge(samples,3200,99,start+300000L))
    }
    @Test fun zeroDoesNotReplaceRecentNonzeroDischarge(){
        val samples=listOf(BatterySample(start,95,1,4,currentRaw=181,plugged=false),
            BatterySample(start+5000L,95,1,4,currentRaw=0,plugged=false))
        assertEquals(181.0,BatteryAnalytics.recentDischarge(samples,3200,95,start+5000L)!!.average,1e-8)
        assertNull(BatteryAnalytics.recentDischarge(samples.takeLast(1),3200,95,start+5000L))
    }
    @Test fun voltageAxisShowsReferenceAndNeverClipsOvervoltage(){
        assertEquals(2500 to 4250,BatteryAnalytics.voltageAxis(listOf(4145,4247)))
        assertEquals(2500 to 4300,BatteryAnalytics.voltageAxis(listOf(4251)))
        assertEquals(2500 to 4500,BatteryAnalytics.voltageAxis(listOf(4500)))
    }
    @Test fun chartPollingIsAdaptive(){
        assertEquals(5000L,BatteryAnalytics.pollInterval(true))
        assertEquals(60000L,BatteryAnalytics.pollInterval(false))
    }
    @Test fun pluggedAtFlatSocUsesPreviousChargeAndDischarge(){
        val charge=points(listOf(70,75,80,85,90,95,100),step=10).map{it.copy(plugged=true)}
        val drain=listOf(100,99,98,97,96,95).mapIndexed{i,p->
            BatterySample(start+2*3600000L+i*10*60000L,p,1,12,plugged=false)
        }
        val now=start+4*3600000L
        val current=listOf(BatterySample(now-5000L,95,1,12,plugged=true),BatterySample(now,95,1,12,plugged=true))
        val forecast=BatteryAnalytics.forecast(charge+drain+current,1,12,now)
        assertTrue(forecast.charging)
        assertEquals(true,forecast.plugged)
        assertNotNull(forecast.chargeHours)
        assertNotNull(forecast.remainingHours)
        assertEquals(1.0/6.0,forecast.chargeHours!!,1e-8)
    }
    @Test fun unpluggedFlagOverridesPreviousChargeTrend(){
        val samples=points(listOf(90,92,94)).map{it.copy(plugged=true)}
        val now=samples.last().at+5000L
        val forecast=BatteryAnalytics.forecast(samples+BatterySample(now,94,1,12,plugged=false),1,12,now)
        assertFalse(forecast.charging)
        assertEquals(false,forecast.plugged)
        assertNull(BatteryAnalytics.freshPlugState(samples,now+120000L))
    }
    @Test fun noFabricatedForecastOnFirstPluggedSample(){
        val sample=BatterySample(start,80,1,12,plugged=true)
        val forecast=BatteryAnalytics.forecast(listOf(sample),1,12,start)
        assertTrue(forecast.charging)
        assertNull(forecast.chargeHours)
        assertNull(forecast.remainingHours)
    }
    @Test fun estimatesOnlyObservedComparableUse(){
        val samples=points(listOf(80,80,79,79,78,78,77,77,76))
        val now=samples.last().at
        assertNotNull(BatteryAnalytics.estimate(samples,1,12,now).remainingHours)
        assertNull(BatteryAnalytics.estimate(samples,1,31,now).remainingHours)
        assertNull(BatteryAnalytics.estimate(samples,1,12,now+BatteryAnalytics.MAX_GAP+1).remainingHours)
    }
    @Test fun chargingAndTimeToFull(){
        val samples=points(listOf(30,33,37,40))
        val now=samples.last().at
        val result=BatteryAnalytics.estimate(samples,1,12,now)
        assertTrue(result.charging);assertNull(result.remainingHours);assertNotNull(result.chargeHours)
        assertEquals(1,BatteryAnalytics.charges(samples,now).size)
    }
    @Test fun disconnectedJumpIsNotCharging(){
        val samples=points(listOf(20,80),step=60)
        assertTrue(BatteryAnalytics.charges(samples,samples.last().at).isEmpty())
    }
    @Test fun graphLinksOnlyPlausibleNearbyReadings(){
        val a=BatterySample(start,60,1,12)
        fun next(minutes:Int,percent:Int)=a.copy(at=start+minutes*60000L,percent=percent)
        assertEquals(1,BatteryAnalytics.graphLink(a,next(5,59)))
        assertEquals(2,BatteryAnalytics.graphLink(a,next(45,72)))
        assertEquals(0,BatteryAnalytics.graphLink(a,next(90,62)))
        assertEquals(0,BatteryAnalytics.graphLink(a,next(1,20)))
        assertEquals(0,BatteryAnalytics.graphLink(a,next(1,99)))
        assertEquals(0,BatteryAnalytics.graphLink(a,next(0,60)))
    }
    @Test fun provisionalForecastFromShortObservedTrends(){
        val charging=points(listOf(60,63))
        val forecast=BatteryAnalytics.forecast(charging,1,12,charging.last().at)
        assertNotNull(forecast.chargeHours);assertTrue(forecast.provisional)
        val draining=points(listOf(60,59,58))
        assertNotNull(BatteryAnalytics.forecast(draining,1,12,draining.last().at).remainingHours)
        assertNull(BatteryAnalytics.forecast(draining,1,31,draining.last().at).remainingHours)
        assertNull(BatteryAnalytics.forecast(draining,1,12,draining.last().at+BatteryAnalytics.MAX_GAP+1).remainingHours)
    }
    @Test fun sparseChargingTrendCanProjectWithoutInventingSession(){
        val samples=points(listOf(58,72,81),step=25)
        val now=samples.last().at
        val forecast=BatteryAnalytics.forecast(samples,1,12,now)
        assertNotNull(forecast.chargeHours)
        assertTrue(forecast.provisional)
        assertTrue(BatteryAnalytics.charges(samples,now).isEmpty())
        assertNull(forecast.remainingHours)
    }
    @Test fun historyAndForecastShareOneTimeScale(){
        val now=start+24*3600000L
        val axis=BatteryAnalytics.graphAxis(start,now,now-2*3600000L,1.0)
        assertEquals(now+3600000L,axis.end)
        assertTrue(axis.start<=now-2*3600000L)
        assertEquals(axis.fraction(now)-axis.fraction(now-3600000L),axis.fraction(now+3600000L)-axis.fraction(now),1e-9)
    }
    @Test fun graphAxisDoesNotDropMeasuredHistory(){
        val now=start+24*3600000L
        assertEquals(start,BatteryAnalytics.graphAxis(start,now,start,0.0).start)
        assertEquals(now,BatteryAnalytics.graphAxis(start,now,null,0.0).end)
        assertEquals(start,BatteryAnalytics.graphAxis(start,now,null,0.0).start)
    }
    @Test fun noInventedEstimateFromOneReading(){
        val samples=points(listOf(55))
        assertNull(BatteryAnalytics.estimate(samples,1,12,samples.last().at).remainingHours)
    }
    @Test fun activeChargeUsesCurrentSlopeNotOlderSlowSession(){
        val old=points(listOf(40,45,50),step=15)
        val current=listOf(58,66,74,82,91).mapIndexed{i,p->BatterySample(start+2*3600000L+i*5*60000L,p,1,12)}
        val forecast=BatteryAnalytics.forecast(old+current,1,12,current.last().at)
        assertTrue(forecast.charging)
        assertEquals(9.0*20.0/33.0/60.0,forecast.chargeHours!!,1e-8)
        assertNull(forecast.remainingHours)
    }
    @Test fun chargeForecastDoesNotClaimCurrentChargingWhileDraining(){
        val old=points(listOf(20,25,30),step=5)
        val current=listOf(90,89,88).mapIndexed{i,p->BatterySample(start+2*3600000L+i*5*60000L,p,1,12)}
        assertFalse(BatteryAnalytics.forecast(old+current,1,12,current.last().at).charging)
    }
    @Test fun chargePowerUsesObservedSocNotZeroRaw(){
        val data=(0..6).map{i->BatterySample(start+i*300000L,70+i*2,1,12,4000,0,true)}
        val result=BatteryAnalytics.chargePower(data,3200,data.last().at,2.0)!!
        assertEquals(768.0,result.milliamps,1e-8)
        assertEquals(3.072,result.watts!!,1e-8)
        assertFalse(result.fromForecast)
    }
    @Test fun chargePowerFallbackMatchesDemo(){
        val data=listOf(BatterySample(start,77,1,12,4016,0,true))
        val result=BatteryAnalytics.chargePower(data,3200,start,110.0/60)!!
        assertEquals(401.0,kotlin.math.round(result.milliamps),1e-8)
        assertEquals(1.61,kotlin.math.round(result.watts!!*100)/100,1e-8)
        assertTrue(result.fromForecast)
        assertNull(BatteryAnalytics.chargePower(data,3200,start,null))
    }
    @Test fun chargePowerRejectsUnpluggedStaleFullAndInvalidVoltage(){
        val data=listOf(BatterySample(start,77,1,12,4016,0,true))
        assertNull(BatteryAnalytics.chargePower(data,3200,start+120001L,2.0))
        assertNull(BatteryAnalytics.chargePower(data+data.last().copy(at=start+5000L,plugged=false),3200,start+5000L,2.0))
        assertNull(BatteryAnalytics.chargePower(listOf(data.last().copy(percent=100)),3200,start,2.0))
        assertNull(BatteryAnalytics.chargePower(listOf(data.last().copy(voltageMv=4300)),3200,start,2.0)!!.watts)
        assertNull(BatteryAnalytics.chargePower(data,3200,start,0.0))
    }
    @Test fun chargePowerDoesNotBridgePreviousSession(){
        val data=listOf(BatterySample(start,60,1,12,3900,0,true),
            BatterySample(start+300000L,70,1,12,4000,0,true),
            BatterySample(start+305000L,70,1,12,4000,10,false),
            BatterySample(start+310000L,70,1,12,4000,0,true))
        val result=BatteryAnalytics.chargePower(data,3200,data.last().at,2.0)!!
        assertTrue(result.fromForecast)
        assertEquals(480.0,result.milliamps,1e-8)
    }
}
