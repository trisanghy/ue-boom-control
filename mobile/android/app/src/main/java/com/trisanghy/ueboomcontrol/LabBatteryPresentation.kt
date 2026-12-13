package com.trisanghy.ueboomcontrol
/** BAS 1.1 Health Status; summary is vendor-defined, not capacity SOH. */
internal object LabBatteryPresentation {
    data class Health(val summary:Int?,val cycles:Int?,val temperature:String?,val deepDischarges:Int?)
    fun health(data:ByteArray):Health? {
        if(data.isEmpty())return null
        val flags=data[0].toInt() and 255
        if(flags and 0xf0!=0)return null
        val length=1+(if(flags and 1!=0)1 else 0)+(if(flags and 2!=0)2 else 0)+(if(flags and 4!=0)1 else 0)+(if(flags and 8!=0)2 else 0)
        if(data.size!=length)return null
        var i=1
        fun u8()=data[i++].toInt() and 255
        fun u16():Int {val lo=u8();return lo or (u8() shl 8)}
        val summary=if(flags and 1!=0)u8().takeIf{it<=100} else null
        val cycles=if(flags and 2!=0)u16() else null
        val temp=if(flags and 4!=0)when(val t=data[i++].toInt()){127->"Trên 126 °C";-128->"Dưới -127 °C";else->"$t °C"} else null
        val deep=if(flags and 8!=0)u16() else null
        return Health(summary,cycles,temp,deep)
    }
    data class ObservedState(val plugged:Boolean,val playing:Boolean)
    // Four exact combinations observed on BOOM 3 / firmware 1.4.38.
    // No extrapolation to unknown flags or other hardware.
    fun observedState(flags:Int):ObservedState?=when(flags){
        0->ObservedState(false,false)
        7->ObservedState(true,false)
        8->ObservedState(false,true)
        15->ObservedState(true,true)
        else->null
    }
    // Raw vendor voltage field, not a reconstruction from battery percentage.
    // Millivolt scale is consistent with captured BOOM 3 packets; no external meter calibration.
    fun voltageMv(raw:Int):Int?=raw.takeIf{it in 2500..5000}
    fun reportedVoltage(raw:Int):String?=voltageMv(raw)?.let{
        String.format(java.util.Locale.US,"%.3f V",it/1000.0)
    }
    fun candidateVoltage(raw:Int):String?=raw.takeIf{it in 2000..17000}?.let{
        String.format(java.util.Locale.US,"%.2f V (ước tính)",it/1000.0)
    }
}
