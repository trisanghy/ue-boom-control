package com.trisanghy.ueboomcontrol

/** Remote tests only: 9/31 = 29.03%, the largest natively supported step below 30%. */
internal object LabRemoteVolumePolicy {
    const val MAX=9
    const val MAX_STEP=2
    fun targetAllowed(target:Int)=target in 0..MAX
    // A starting volume above the ceiling may only be reduced to the ceiling or lower.
    fun changeAllowed(before:Int,target:Int)=before in 0..31 && targetAllowed(target) &&
        (before>MAX || kotlin.math.abs(target-before)<=MAX_STEP)
}
