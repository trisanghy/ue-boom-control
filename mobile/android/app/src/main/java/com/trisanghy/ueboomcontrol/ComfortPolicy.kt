package com.trisanghy.ueboomcontrol

internal object ComfortPolicy {
    fun remainingSeconds(deadline:Long,now:Long):Long =
        if(deadline<=now)0 else (deadline-now+999)/1000
    fun verticalGesture(dx:Float,dy:Float,threshold:Float):Boolean =
        kotlin.math.abs(dy)>=threshold && kotlin.math.abs(dy)>kotlin.math.abs(dx)*1.5f
    fun swipeSteps(dy:Float,step:Float):Int =
        if(step<=0)0 else (-dy/step).toInt().coerceIn(-31,31)
}
