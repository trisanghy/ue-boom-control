package com.trisanghy.ueboomcontrol

internal object DashboardPolicy {
    fun isMediaTap(dx:Float,dy:Float,slop:Float,inside:Boolean,onControl:Boolean):Boolean =
        inside && !onControl && kotlin.math.abs(dx)<=slop && kotlin.math.abs(dy)<=slop

    fun shouldSwitch(dx:Float,dy:Float,threshold:Float,expanded:Boolean):Boolean =
        kotlin.math.abs(dy)>=threshold && kotlin.math.abs(dy)>kotlin.math.abs(dx)*1.5f && (if(expanded)dy<0 else dy>0)
}
