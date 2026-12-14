package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

internal object Protocol {
    val readVolume get() = byteArrayOf(2,1,0x8e.toByte())
    fun writeVolume(value: Int): ByteArray {
        require(value in 0..31)
        return byteArrayOf(3,1,0x8d.toByte(),value.toByte())
    }

    fun relativeVolume(up: Boolean) = byteArrayOf(4,1,0xbb.toByte(),0,if(up) 0 else 1)
    fun legacyVolume(target: Int): ByteArray {
        require(target in 0..31)
        return byteArrayOf(3,1,0x90.toByte(),((target*15+15)/31).toByte())
    }
    // The current macOS implementation uses 0xBB first. Each write is
    // followed by readback; a stale read is never a reason to repeat a step.
    val announceBattery get() = byteArrayOf(2,1,0x6b)
    val testSound get() = byteArrayOf(4,1,0x6c,0x60,0xc0.toByte())
    fun soundSetting(enabled:Boolean) = byteArrayOf(3,1,0x65,if(enabled) 1 else 0)
    fun moveVolume(initial: Int, target: Int, read: () -> Int,
                   write: (ByteArray) -> Unit, pause: (Long) -> Unit): Int =
        trackVolume(initial,{target},read,write,pause)

    // Retarget a live session after each verified step. Never replay an
    // unconfirmed write just because a new slider position arrived.
    fun trackVolume(initial:Int, desired:()->Int, read:()->Int,
                    write:(ByteArray)->Unit,pause:(Long)->Unit,
                    confirmed:(Int)->Unit = {}):Int {
        require(initial in 0..31)
        var current=initial
        var relativeSteps=0
        while(true) {
            val requested=desired()
            if(requested<0)return current
            val target=requested.coerceIn(0,31)
            if(current==target)return current
            if(relativeSteps>=62)throw IOException("Vượt giới hạn điều chỉnh âm lượng")
            val expected=current+if(target>current)1 else -1
            write(relativeVolume(target>current));relativeSteps++
            pause(15)
            var actual=read()
            if(actual==current){pause(150);actual=read()}
            if(actual==current){pause(350);actual=read()}
            if(actual==expected || actual==target){current=actual;confirmed(current);continue}
            if(actual!=current)throw IOException("Âm lượng thay đổi ngoài bước dự kiến: $actual")
            if(relativeSteps!=1)throw IOException("Loa không đổi âm lượng; không gửi lặp")
            val requestedFallback=desired()
            if(requestedFallback<0)return current
            val fallback=requestedFallback.coerceIn(0,31)
            if(fallback==current)return current
            write(writeVolume(fallback));pause(200);actual=read()
            if(actual==current){
                val latest=desired()
                if(latest<0 || latest==current)return current
                if(latest!=fallback){continue}
                write(legacyVolume(fallback));pause(200);actual=read()
            }
            if(actual!=fallback)throw IOException("Chưa xác nhận mức âm lượng: $actual/$fallback")
            current=actual;confirmed(current)
        }
    }
    // LAB.41 measured 32/32 successful direct writes on BOOM 3 firmware 1.4.38.
    // Unknown models/firmware retain the previous production strategy.
    fun preferDirect32(model:String?,firmware:String?)=model=="BOOM 3" && firmware=="1.4.38"
    class VolumeRejected(val status:Int):IOException("Loa từ chối lệnh âm lượng: "+status)
    fun trackPreferredVolume(initial:Int,desired:()->Int,read:()->Int,write:(ByteArray)->Unit,
        pause:(Long)->Unit,preferDirect:Boolean,confirmed:(Int)->Unit={}):Int{
        if(!preferDirect)return trackVolume(initial,desired,read,write,pause,confirmed)
        require(initial in 0..31)
        var current=initial
        var writes=0
        while(true){
            val request=desired()
            if(request<0)return current
            val target=request.coerceIn(0,31)
            if(target==current)return current
            if(++writes>62)throw IOException("Vượt giới hạn điều chỉnh âm lượng")
            try{write(writeVolume(target))}
            catch(e:VolumeRejected){
                // Only an explicit unsupported-command ACK permits relative fallback.
                // Verify the actual level before any relative write.
                if(e.status!=1)throw e
                val actual=read()
                require(actual in 0..31)
                if(actual!=current)confirmed(actual)
                return trackVolume(actual,desired,read,write,pause,confirmed)
            }
            pause(15)
            var actual=read()
            if(actual==current && desired()>=0){pause(150);actual=read()}
            if(actual==current && desired()>=0){pause(350);actual=read()}
            // Never mix a potentially delayed absolute write with a relative write.
            // A timeout or unexpected readback aborts instead of replaying the command.
            if(actual!=target){
                if(desired()<0 && actual==current)return current
                throw IOException("Chưa xác nhận âm lượng trực tiếp: "+actual+"/"+target)
            }
            current=actual
            confirmed(current)
            // Re-evaluate the latest slider target, not a queue of obsolete values.
        }
    }
    // Socket streams are polled with a bounded per-response deadline so
    // a missing ACK can be followed by a read, rather than a duplicate write.
    private fun timedFrame(input: InputStream, deadline: Long): ByteArray {
        fun next(): Int {
            while(input.available()==0) {
                if(System.nanoTime()>=deadline) throw java.net.SocketTimeoutException("Hết thời gian phản hồi")
                Thread.sleep(5)
            }
            return input.read().also { if(it<0) throw IOException("Mất kết nối RFCOMM") }
        }
        val n=next()
        if(n !in 1..64) throw IOException("Frame RFCOMM không hợp lệ")
        return ByteArray(n+1).also { f -> f[0]=n.toByte(); for(i in 1..n) f[i]=next().toByte() }
    }
    fun timedVolume(input: InputStream,out: OutputStream,responseTimeoutMs:Long=650L): Int {
        repeat(2) { attempt ->
            send(out,readVolume)
            val deadline=System.nanoTime()+responseTimeoutMs.coerceIn(100L,3000L)*1_000_000L
            try {
                while(System.nanoTime()<deadline) {
                    val f=timedFrame(input,deadline)
                    if(f.size==4 && f[1]==1.toByte() && f[2]==0x8f.toByte()) {
                        val v=f[3].toInt() and 255
                        if(v !in 0..31) throw IOException("Nấc âm lượng ngoài phạm vi")
                        return v
                    }
                }
            } catch(e:java.net.SocketTimeoutException) { if(attempt==1) throw e }
        }
        throw IOException("Không có phản hồi âm lượng")
    }
    fun volumeWrite(input:InputStream,out:OutputStream,packet:ByteArray) {
        send(out,packet)
        val deadline=System.nanoTime()+650_000_000L
        try {
            while(System.nanoTime()<deadline) {
                val f=timedFrame(input,deadline)
                if(f.size==6 && f[1]==0.toByte() && f[2]==0.toByte() && f[3]==packet[1] && f[4]==packet[2]){if(f[5]!=0.toByte())throw VolumeRejected(f[5].toInt() and 255);return}
            }
        } catch(_:java.net.SocketTimeoutException) {
            // No blind write retry: the caller checks the physical level first.
        }
    }
    // BOOM 3 auto-host wire format independently documented by BoomSwitch:
    // https://github.com/Shingyx/BoomSwitch/blob/af303e0644b016f6e88db17694eb2c181176e090/app/src/main/java/com/github/shingyx/boomswitch/data/BoomClient.kt
    // This is a distinct protocol mode, not a valid literal host MAC.
    fun automaticPower(on: Boolean): ByteArray = ByteArray(7).apply { this[6] = if(on) 1 else 2 }
    fun power(mac: String, on: Boolean): ByteArray {
        val s = mac.trim().replace(":", "").replace("-", "")
        require(s.matches(Regex("[0-9a-fA-F]{12}")) && s.lowercase() !in listOf("000000000000","020000000000","ffffffffffff")) { "MAC host không hợp lệ" }
        return s.chunked(2).map { it.toInt(16).toByte() }.toByteArray() + byteArrayOf(if(on) 1 else 2)
    }
    // Official UE LegacySPPDevice.getPhoneBluetoothAddress uses a six-byte MAC.
    fun sourceHost(payload:ByteArray):String?{
        if(payload.size!=6)return null
        val mac=payload.joinToString(":"){String.format(java.util.Locale.US,"%02X",it.toInt() and 255)}
        return mac.takeIf{runCatching{power(it,true)}.isSuccess}
    }
    fun readSourceHost(input:InputStream,out:OutputStream):String?{
        send(out,byteArrayOf(2,1,0xac.toByte()))
        val deadline=System.nanoTime()+1_000_000_000L
        while(System.nanoTime()<deadline){
            val f=timedFrame(input,deadline)
            if(f.size>=3 && f[1]==1.toByte() && f[2]==0xad.toByte())return sourceHost(f.copyOfRange(3,f.size))
        }
        return null
    }
    fun wakePayload(host:String?):ByteArray=host?.let{runCatching{power(it,true)}.getOrNull()} ?: automaticPower(true)
    // Mac 0.4.45 / 0.4.64 both send the same six host bytes with action 02.
    fun offPayload(host:String?):ByteArray=host?.let{runCatching{power(it,false)}.getOrNull()} ?: automaticPower(false)
    fun frame(input: InputStream): ByteArray {
        val n = input.read()
        if (n < 1 || n > 64) throw IOException("Frame RFCOMM không hợp lệ")
        val bytes = ByteArray(n+1); bytes[0] = n.toByte()
        var offset = 1
        while (offset < bytes.size) {
            val got = input.read(bytes, offset, bytes.size-offset)
            if (got <= 0) throw IOException("Mất kết nối RFCOMM")
            offset += got
        }
        return bytes
    }
    private fun send(out: OutputStream, data: ByteArray) { out.write(data); out.flush() }
    fun volume(input: InputStream, out: OutputStream): Int {
        send(out,readVolume)
        repeat(16) {
            val f = frame(input)
            if(f.size==4 && f[1]==1.toByte() && f[2]==0x8f.toByte()) {
                val v=f[3].toInt() and 255
                if(v !in 0..31) throw IOException("Nấc âm lượng ngoài phạm vi")
                return v
            }
        }
        throw IOException("Không có phản hồi âm lượng")
    }
    fun ack(input: InputStream, out: OutputStream, data: ByteArray) {
        send(out,data)
        repeat(16) {
            val f=frame(input)
            if(f.size==6 && f[1]==0.toByte() && f[2]==0.toByte() && f[3]==data[1] && f[4]==data[2]) {
                if(f[5]!=0.toByte()) throw IOException("Loa từ chối lệnh")
                return
            }
        }
        throw IOException("Không có ACK")
    }
}
