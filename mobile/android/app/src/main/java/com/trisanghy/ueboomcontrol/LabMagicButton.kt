package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

/** Legacy SPP diagnostic decoder. Opcode names independently match the
 * Linux-Ultimate-Ears Legacy catalog. Event payload interpretation remains
 * experimental; unknown variants are logged, not mapped to control actions. */
internal object LabMagicButton {
    const val NOTIFICATION=0x0440
    const val STATUS_QUERY=0x0444
    const val STATUS_RESULT=0x0445
    const val LED_STATE=0x0441
    const val POWER_DOWN=0x0443
    const val ADD_PLAYLIST=0x0446
    const val TAP_NOTIFICATION=0x0437
    // Try the mode that already worked for this speaker's volume path first.
    // Alternate only when opening failed, never replay an event or action.
    fun connectionModes(preferred:Boolean)=listOf(preferred,!preferred)
    fun modeLabel(insecure:Boolean)=if(insecure)"tương thích" else "bảo mật"
    fun hex(frame:ByteArray)=frame.joinToString(" "){String.format(java.util.Locale.US,"%02X",it.toInt() and 255)}
    fun diagnostic(frame:ByteArray):String?{
        val code=command(frame) ?: return null
        val name=when(code){
            NOTIFICATION->"Magic"
            LED_STATE->"LED"
            POWER_DOWN->"Power down"
            STATUS_RESULT->"Trạng thái"
            ADD_PLAYLIST->"Playlist"
            TAP_NOTIFICATION->"Tap"
            0->if(frame.size==6 && (frame[3].toInt() and 255)==4 && (frame[4].toInt() and 255)==0x44)"ACK 0444" else return null
            else->return null
        }
        return name+" · "+hex(frame)
    }
    // Legacy length is an unsigned byte. The general control reader limits
    // frames to 64; a diagnostic stream must consume longer frames intact.
    fun readFrame(input:InputStream):ByteArray{
        val length=input.read()
        if(length<2)throw IOException("Khung Magic không hợp lệ hoặc mất kết nối")
        val frame=ByteArray(length+1)
        frame[0]=length.toByte()
        var offset=1
        while(offset<frame.size){
            val n=input.read(frame,offset,frame.size-offset)
            if(n<=0)throw IOException("Khung Magic bị cắt")
            offset+=n
        }
        return frame
    }
    enum class Action(val label:String) {
        DEFAULT("Mặc định của loa"), OBSERVE("Chỉ kiểm tra nút"), BATTERY("Loa đọc pin"),
        PLAY_PAUSE("Phát / tạm dừng"), NEXT("Chuyển bài"), MUTE("Bật / tắt tiếng"), POWER_OFF("Tắt loa"),
        SPOTIFY_PRESET("Mở preset Spotify · LAB")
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
    fun acknowledgeStatus(out:OutputStream,frame:ByteArray){
        if(status(frame)!=null){
            out.write(LabIdentity.frame(0,byteArrayOf(4,0x45,0)));out.flush()
        }
    }
    fun acknowledgeEvent(out:OutputStream,frame:ByteArray){
        // 11:01 capture: ACK 0440 for both 01 and 03 before any action.
        if(frame.size==4 && event(frame)?.type in listOf(1,3)){
            out.write(LabIdentity.frame(0,byteArrayOf(4,0x40,0)));out.flush()
        }
    }
    fun query(out:OutputStream){
        out.write(LabIdentity.frame(STATUS_QUERY));out.flush()
    }
    fun awaitEvent(input:InputStream,onStatus:(Boolean)->Unit,stopped:()->Boolean,onEvent:(Event)->Unit={},onFrame:(ByteArray)->Unit={},allowWake:Boolean=false):Event?{
        var pendingWake:Event?=null
        while(!stopped()){
            val frame=readFrame(input)
            onFrame(frame)
            status(frame)?.let{value->
                onStatus(value)
                val candidate=pendingWake
                if(allowWake && candidate!=null && LabQuickAccess.isWake(candidate.type,candidate.retry,value))return candidate
                pendingWake=null
            }
            val e=event(frame)
            if(e!=null){
                onEvent(e)
                if(e.type==1 && e.retry==0)return e
                if(allowWake && e.type==3 && e.retry==0)pendingWake=e
            }
        }
        return null
    }
}
