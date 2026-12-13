package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream

/** Verified BOOM 3 1.4.38 telemetry only. No charging control; raw current unit remains an estimation assumption. */
internal object SpeakerBatteryTelemetry {
    data class Reading(val percent:Int,val voltageMv:Int,val plugged:Boolean?,val currentRaw:Int)
    fun decode(data:ByteArray):Reading?{
        if(data.size!=12)return null
        fun b(i:Int)=data[i].toInt() and 255
        val pct=b(4);val mv=(b(2) shl 8) or b(3)
        if(pct !in 0..100 || mv !in 2500..5000)return null
        val plugged=when(b(5)){0,8->false;7,15->true;else->null}
        return Reading(pct,mv,plugged,(b(6) shl 8) or b(7))
    }
    fun read(input:InputStream,out:OutputStream):Reading?=
        decode(LabIdentity.request(input,out,0x0175,0x0176))
}
