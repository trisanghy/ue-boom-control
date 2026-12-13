package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class BatteryCurveTest{
    private fun points(vararg values:Pair<Int,Int>)=values.map{(minute,percent)->BatterySample(1700000000000L+minute*60000L,percent,1,12)}
    @Test fun irregularTimesRemainMonotoneAndPassAllReadings(){
        val data=points(0 to 58,2 to 61,7 to 61,9 to 70,13 to 75,24 to 91,31 to 100)
        val segments=BatteryCurve.smooth(data)
        assertEquals(data.size-1,segments.size)
        for((i,s) in segments.withIndex()){
            assertEquals(data[i].percent.toDouble(),s.value(0.0),1e-9)
            assertEquals(data[i+1].percent.toDouble(),s.value(1.0),1e-9)
            var last=s.p0
            for(j in 1..100){
                val v=s.value(j/100.0)
                assertTrue(v>=last-1e-9 && v<=s.p1+1e-9)
                last=v
            }
        }
        for((a,b) in segments.zipWithNext()){
            val left=3*(a.p1-a.c2)/(a.end-a.start)
            val right=3*(b.c1-b.p0)/(b.end-b.start)
            assertEquals(left,right,1e-12)
        }
    }
    @Test fun chargingDischargingAndPlateausDoNotOvershoot(){
        val segments=BatteryCurve.smooth(points(0 to 99,1 to 100,6 to 100,8 to 80,10 to 79,30 to 82,34 to 81,35 to 0))
        for(s in segments)for(i in 0..100){
            val v=s.value(i/100.0)
            assertTrue(v>=minOf(s.p0,s.p1)-1e-9 && v<=maxOf(s.p0,s.p1)+1e-9)
        }
    }
    @Test fun gapsAcrossHoursStayConnectedAndSmooth(){
        val data=points(0 to 99,5 to 98,180 to 96,360 to 96,365 to 95)
        val segments=BatteryCurve.graph(data)
        assertEquals(data.size-1,segments.size)
        assertEquals(listOf(false,true,true,false),segments.map{it.inferred})
        for((i,item) in segments.withIndex()){
            val s=item.curve
            assertEquals(data[i].percent.toDouble(),s.value(0.0),1e-9)
            assertEquals(data[i+1].percent.toDouble(),s.value(1.0),1e-9)
            for(j in 0..100)assertTrue(s.value(j/100.0) in (minOf(s.p0,s.p1)-1e-9)..(maxOf(s.p0,s.p1)+1e-9))
        }
        for((a,b) in segments.map{it.curve}.zipWithNext()){
            assertEquals(a.end,b.start)
            assertEquals(3*(a.p1-a.c2)/(a.end-a.start),3*(b.c1-b.p0)/(b.end-b.start),1e-12)
        }
    }
    @Test fun voltageGapsUseOnlyValidEndpointsAndNeverOvershoot(){
        val data=points(0 to 90,5 to 90,60 to 89,180 to 88,185 to 88).mapIndexed{i,s->
            s.copy(voltageMv=listOf(4200,4190,null,4122,4110)[i])
        }
        val segments=BatteryCurve.graph(data,voltage=true)
        assertEquals(3,segments.size)
        assertEquals(listOf(false,true,false),segments.map{it.inferred})
        assertEquals(4190.0,segments[1].curve.p0,1e-9)
        assertEquals(4122.0,segments[1].curve.p1,1e-9)
        for(item in segments){
            val s=item.curve
            for(j in 0..100)assertTrue(s.value(j/100.0) in (minOf(s.p0,s.p1)-1e-9)..(maxOf(s.p0,s.p1)+1e-9))
        }
        assertTrue(BatteryCurve.graph(data.take(1),voltage=true).isEmpty())
    }
    @Test fun displaySuppressesSmallZigzagsButPreservesTrendAndEndpoints(){
        val data=points(0 to 99,1 to 98,2 to 99,3 to 98,4 to 99,10 to 90,20 to 97)
        val curves=BatteryCurve.displayGraph(data).map{it.curve}
        assertTrue(curves.size<data.size-1)
        assertEquals(99.0,curves.first().p0,1e-9)
        assertEquals(97.0,curves.last().p1,1e-9)
        assertTrue(curves.any{it.p1==90.0})
        for((a,b) in curves.zipWithNext()){
            assertEquals(a.end,b.start)
            assertEquals(3*(a.p1-a.c2)/(a.end-a.start),3*(b.c1-b.p0)/(b.end-b.start),1e-12)
        }
        for(s in curves)for(i in 0..100)
            assertTrue(s.value(i/100.0) in (minOf(s.p0,s.p1)-1e-9)..(maxOf(s.p0,s.p1)+1e-9))
    }
    @Test fun displayVoltagePreservesEndpointsAndRemovesMinorNoise(){
        val data=points(0 to 97,1 to 97,2 to 97,3 to 97,4 to 97).mapIndexed{i,s->
            s.copy(voltageMv=listOf(4122,4115,4120,4112,4114)[i])
        }
        val s=BatteryCurve.displayGraph(data,voltage=true).single().curve
        assertEquals(4122.0,s.p0,1e-9)
        assertEquals(4114.0,s.p1,1e-9)
        assertTrue(BatteryCurve.displayGraph(data.take(1),voltage=true).isEmpty())
    }
    @Test fun twoReadingsFormStraightLine(){
        val s=BatteryCurve.smooth(points(0 to 60,5 to 70)).single()
        assertEquals(65.0,s.value(0.5),1e-9)
    }
}
