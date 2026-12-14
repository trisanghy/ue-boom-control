package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

/** Independent Legacy SPP decoder, UE APK 7.22.0.355 classes4.dex.
 * Only LONG (1) is actionable. LONG_POWER (3) and ADD_PLAYLIST (4) are not. */
internal object LabMagicButton {
    const val NOTIFICATION=0x0440
    const val STATUS_QUERY=0x0444
    const val STATUS_RESULT=0x0445
    enum class Action(val label:String) {
        DEFAULT("Mặc định của loa"), OBSERVE("Chỉ kiểm tra nút"), BATTERY("Loa đọc pin"),
        PLAY_PAUSE("Phát / tạm dừng"), NEXT("Chuyển bài"), MUTE("Bật / tắt tiếng"), POWER_OFF("Tắt loa")
    }
    data class Event(val type:Int,val retry:Int)
    fun action(value:String?)=Action.entries.firstOrNull{it.name==value} ?: Action.DEFAULT
    fun command(frame:ByteArray):Int? {
        if(frame.size<3 || (frame[0].toInt() and 255)!=frame.size-1)return null
        return ((frame[1].toInt() and 255) shl 8) or (frame[2].toInt() and 255)
    }
    fun event(frame:ByteArray):Event? {
        if(command(frame)!=NOTIFICATION || frame.size !in 4..5)return null
        return Event(frame[3].toInt() and 255,frame.getOrNull(4)?.let{it.toInt() and 255} ?: 0)
    }
    fun status(frame:ByteArray):Boolean? {
        if(command(frame)!=STATUS_RESULT || frame.size!=4)return null
        return when(frame[3].toInt() and 255){0->false;1->true;else->null}
    }
    fun actionable(event:Event,now:Long,last:Long):Boolean =
        event.type==1 && event.retry==0 && (last<0L || now>=last && now-last>=2500L)
    fun query(out:OutputStream){
        out.write(LabIdentity.frame(STATUS_QUERY));out.flush()
    }
    fun awaitEvent(input:InputStream,onStatus:(Boolean)->Unit,stopped:()->Boolean,onEvent:(Event)->Unit={}):Event?{
        while(!stopped()){
            val frame=Protocol.frame(input)
            status(frame)?.let(onStatus)
            val e=event(frame)
            if(e!=null){
                onEvent(e)
                if(e.type==1 && e.retry==0)return e
            }
        }
        return null
    }
}
