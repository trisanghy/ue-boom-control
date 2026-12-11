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
    fun power(mac: String, on: Boolean): ByteArray {
        val s = mac.trim().replace(":", "").replace("-", "")
        require(s.matches(Regex("[0-9a-fA-F]{12}")) && s.lowercase() !in listOf("000000000000","020000000000","ffffffffffff")) { "MAC host không hợp lệ" }
        return s.chunked(2).map { it.toInt(16).toByte() }.toByteArray() + byteArrayOf(if(on) 1 else 2)
    }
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
