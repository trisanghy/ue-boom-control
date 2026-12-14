package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

/** Legacy sound setting: matched ACK for write, independent readback for state. */
internal object SpeakerSoundState {
    private fun u(b:Byte)=b.toInt() and 255
    private fun exchange(input:InputStream,out:OutputStream,opcode:Int,payload:ByteArray=byteArrayOf(),expected:Int?=null):ByteArray {
        fun send(){out.write(byteArrayOf((payload.size+2).toByte(),(opcode shr 8).toByte(),opcode.toByte())+payload);out.flush()}
        fun accept(f:ByteArray):ByteArray?{
            val cmd=(u(f[0]) shl 8) or u(f[1])
            if(cmd==0 && f.size==5 && ((u(f[2]) shl 8) or u(f[3]))==opcode){
                if(u(f[4])!=0)throw IOException("Loa từ chối âm báo: "+u(f[4]))
                if(expected==null)return byteArrayOf()
            }else if(expected!=null && cmd==expected){
                // Captured official client ACKs 0164 before the next command.
                val data=f.copyOfRange(2,f.size)
                if(cmd==0x0164 && data.size==1 && u(data[0]) in 0..1){
                    out.write(byteArrayOf(5,0,0,1,0x64,0));out.flush()
                }
                return data
            }
            return null
        }
        if(expected!=null)return LegacyQueryRetry.query(input,::send,::accept)
        send()
        repeat(32){
            val n=input.read();if(n !in 2..255)throw IOException("Phản hồi âm báo không hợp lệ")
            val f=ByteArray(n){input.read().also{if(it<0)throw IOException("Mất kết nối loa")}.toByte()}
            accept(f)?.let{return it}
        }
        throw IOException("Không nhận được phản hồi âm báo")
    }
    fun read(input:InputStream,out:OutputStream):Boolean {
        val b=exchange(input,out,0x0163,expected=0x0164)
        if(b.size!=1 || u(b[0]) !in 0..1)throw IOException("Trạng thái âm báo không hợp lệ")
        return u(b[0])==1
    }
    fun set(input:InputStream,out:OutputStream,enabled:Boolean):Boolean {
        exchange(input,out,0x0165,byteArrayOf(if(enabled)1 else 0))
        val actual=read(input,out)
        if(actual!=enabled)throw IOException("Âm báo đọc lại không khớp")
        return actual
    }
}
