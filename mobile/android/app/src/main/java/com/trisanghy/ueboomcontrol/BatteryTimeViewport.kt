package com.trisanghy.ueboomcontrol

import kotlin.math.roundToLong

/** Absolute timestamp viewport with independent retained-history and home bounds. */
internal class BatteryTimeViewport {
    private var selection:BatteryGraphAxis?=null
    var touching=false
    fun reset(){selection=null}
    private fun bounded(full:BatteryGraphAxis,start:Long,span:Long):BatteryGraphAxis{
        val total=(full.end-full.start).coerceAtLeast(1L)
        val duration=span.coerceIn(minOf(5*60000L,total),total)
        val left=start.coerceIn(full.start,full.end-duration)
        return BatteryGraphAxis(left,left+duration)
    }
    fun visible(full:BatteryGraphAxis,home:BatteryGraphAxis=full):BatteryGraphAxis{
        val current=selection ?: home
        return bounded(full,current.start,current.end-current.start)
    }
    fun zoom(full:BatteryGraphAxis,factor:Double,focus:Double,home:BatteryGraphAxis=full){
        if(!factor.isFinite() || factor<=0 || !focus.isFinite() || full.end<=full.start)return
        val current=visible(full,home)
        val span=current.end-current.start
        val total=full.end-full.start
        val duration=(span/factor).coerceIn(minOf(5*60000L,total).toDouble(),total.toDouble()).roundToLong()
        if(duration>=total){if(home==full)reset() else selection=full;return}
        val f=focus.coerceIn(0.0,1.0)
        val start=current.start+((span-duration)*f).roundToLong()
        selection=bounded(full,start,duration)
    }
    fun pan(full:BatteryGraphAxis,fraction:Double,home:BatteryGraphAxis=full){
        if(!fraction.isFinite() || full.end<=full.start)return
        val current=visible(full,home)
        val span=current.end-current.start
        val next=bounded(full,current.start+(span*fraction.coerceIn(-1000.0,1000.0)).roundToLong(),span)
        if(next!=current)selection=next
    }
    companion object {
        fun historyBounds(home:BatteryGraphAxis,oldest:Long?):BatteryGraphAxis =
            BatteryGraphAxis(minOf(home.start,oldest ?: home.start),home.end)
    }
}
