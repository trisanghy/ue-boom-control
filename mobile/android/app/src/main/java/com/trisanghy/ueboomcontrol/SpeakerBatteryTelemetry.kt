package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream

/** Verified BOOM 3 1.4.38 telemetry only. No charging control; raw current unit remains an estimation assumption. */
internal object SpeakerBatteryTelemetry {
    fun supports(model:String?,firmware:String?)=model=="BOOM 3" && firmware=="1.4.38"
    data class Reading(val percent:Int,val voltageMv:Int,val plugged:Boolean?,val currentRaw:Int)
    fun decode(data:ByteArray):Reading?{
        if(data.size!=12)return null
        fun b(i:Int)=data[i].toInt() and 255
        val pct=b(4);val mv=(b(2) shl 8) or b(3)
        if(pct !in 0..100 || mv !in 2500..5000)return null
        val plugged=when(b(5)){0,8->false;7,15->true;else->null}
        return Reading(pct,mv,plugged,(b(6) shl 8) or b(7))
    }
    fun read(input:InputStream,out:OutputStream):Reading?{
        out.write(byteArrayOf(2,1,0x75));out.flush()
        repeat(32){
            val frame=Protocol.frame(input)
            if(frame.size==6 && frame[1]==0.toByte() && frame[2]==0.toByte() && frame[3]==1.toByte() && frame[4]==0x75.toByte()){
                val status=frame[5].toInt() and 255
                if(status!=0)throw java.io.IOException("SPP pin: ACK "+status)
            }
            if(frame.size>=3 && frame[1]==1.toByte() && frame[2]==0x76.toByte())return decode(frame.copyOfRange(3,frame.size))
        }
        throw java.io.IOException("SPP pin không có phản hồi 0176")
    }
}
