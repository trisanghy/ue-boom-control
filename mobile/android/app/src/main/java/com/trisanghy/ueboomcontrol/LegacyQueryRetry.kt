package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.io.IOException
import java.net.SocketTimeoutException

/** Physical BOOM3 capture: repeat a read-only query once after 500 ms of
 * no matching reply. Never resend a write or a partially received frame.
 * Caller owns the socket and its overall deadline. */
internal object LegacyQueryRetry {
    // 11:05 HCI: 26/26 queries sharing one RFCOMM payload with a preceding
    // response ACK needed retransmission; 38/38 separate queries did not.
    // flush alone does not guarantee packet separation. Guard is experimental.
    const val ACK_GUARD_MS=30L
    fun acknowledge(out:OutputStream,code:Int,pause:(Long)->Unit={Thread.sleep(it)}){
        out.write(byteArrayOf(5,0,0,(code shr 8).toByte(),code.toByte(),0))
        out.flush()
        pause(ACK_GUARD_MS)
    }
    fun query(input:InputStream,send:()->Unit,accept:(ByteArray)->ByteArray?,
              now:()->Long=System::nanoTime,pause:(Long)->Unit={Thread.sleep(it)}):ByteArray {
        repeat(2){attempt->
            send()
            val deadline=now()+if(attempt==0)500_000_000L else 1_500_000_000L
            var frames=0
            while(now()<deadline){
                if(input.available()<=0){pause(5);continue}
                val n=input.read()
                if(n !in 2..255)throw IOException("Khung Legacy không hợp lệ hoặc socket đã đóng")
                // Once length is consumed, never retry even if the frame stalls.
                val frame=ByteArray(n)
                val frameDeadline=now()+1_000_000_000L
                for(i in frame.indices){
                    while(input.available()<=0){
                        if(now()>=frameDeadline)throw IOException("Khung Legacy chưa nhận đủ; không gửi lại")
                        pause(5)
                    }
                    frame[i]=input.read().also{if(it<0)throw IOException("Socket đã đóng giữa khung")}.toByte()
                }
                accept(frame)?.let{return it}
                if(++frames>=32)throw IOException("Quá nhiều phản hồi không khớp")
            }
        }
        throw SocketTimeoutException("Không có phản hồi sau hai lần đọc; không lặp lệnh ghi")
    }
}
