package com.trisanghy.ueboomcontrol

/** Remote tests only: 9/31 = 29.03%, the largest natively supported step below 30%. */
internal object LabRemoteVolumePolicy {
    const val MAX=9
    const val MAX_STEP=2
    fun targetAllowed(target:Int)=target in 0..MAX
    fun changeAllowed(before:Int,target:Int)=targetAllowed(before) && targetAllowed(target) &&
        kotlin.math.abs(target-before)<=MAX_STEP
}
