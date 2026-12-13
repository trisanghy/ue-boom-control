package com.trisanghy.ueboomcontrol

import kotlin.math.roundToInt

/** Translation between Android's media volume steps and the existing 0..31 UI. */
internal object RoutedVolumePolicy{
    fun normalize(index:Int,maximum:Int):Int{
        require(maximum>0)
        return (index.coerceIn(0,maximum)*31.0/maximum).roundToInt()
    }
    fun index(normalized:Int,maximum:Int):Int{
        require(maximum>0)
        return (normalized.coerceIn(0,31)*maximum/31.0).roundToInt()
    }
}
