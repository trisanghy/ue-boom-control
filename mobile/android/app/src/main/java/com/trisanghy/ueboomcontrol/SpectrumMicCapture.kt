package com.trisanghy.ueboomcontrol

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import kotlin.math.*

/** Foreground-only microphone FFT. No audio files, network, playback or screen capture. */
internal class SpectrumMicCapture {
    data class Sample(val bands:FloatArray,val at:Long)
    @Volatile var sample:Sample?=null
        private set
    @Volatile var status="Đã dừng"
        private set
    private val lock=Any()
    private class Session {
        @Volatile var running=true
        var record:AudioRecord?=null
    }
    private var session:Session?=null
    val active:Boolean get()=synchronized(lock){session?.running==true}
    @Suppress("MissingPermission")
    fun start(){
        synchronized(lock){
            if(session?.running==true)return
            val current=Session()
            session=current;sample=null;status="Đang mở micro"
            Thread({
                var record:AudioRecord?=null
                try{
                    val rate=44100
                    val minimum=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
                    require(minimum>0)
                    val r=AudioRecord(MediaRecorder.AudioSource.MIC,rate,AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,maxOf(minimum,8192))
                    record=r
                    require(r.state==AudioRecord.STATE_INITIALIZED)
                    synchronized(lock){
                        if(session!==current || !current.running)return@Thread
                        current.record=r
                        r.startRecording()
                        require(r.recordingState==AudioRecord.RECORDSTATE_RECORDING)
                        status="Đang đọc micro · có thể nhận âm thanh môi trường"
                    }
                    val pcm=ShortArray(1024)
                    var last=0L
                    while(current.running){
                        val count=r.read(pcm,0,pcm.size,AudioRecord.READ_BLOCKING)
                        if(count<0)error("AudioRecord: "+count)
                        val now=SystemClock.elapsedRealtime()
                        if(count>=32 && now-last>=35){
                            last=now
                            val levels=bands(pcm,count,rate)
                            synchronized(lock){if(session===current && current.running)sample=Sample(levels,now)}
                        }
                    }
                }catch(e:Exception){
                    synchronized(lock){if(session===current)status="Lỗi micro: "+(e.message ?: e.javaClass.simpleName)}
                }finally{
                    synchronized(lock){current.running=false;current.record=null;if(session===current){session=null;sample=null}}
                    runCatching{record?.stop()};runCatching{record?.release()}
                }
            },"boom-spectrum-mic").start()
        }
    }
    fun stop(){
        synchronized(lock){
            val current=session
            session=null;sample=null;status="Đã dừng"
            current?.running=false
            runCatching{current?.record?.stop()}
        }
    }
    companion object {
        internal fun bands(pcm: ShortArray, n: Int, rate: Int): FloatArray {
            val size = Integer.highestOneBit(minOf(n, 1024))
            if (size < 32) return FloatArray(0)
            val re = DoubleArray(size)
            val im = DoubleArray(size)
            var peak=0
            for(i in 0 until size) peak=maxOf(peak,abs(pcm[i].toInt()))
            // Bounded gain for quiet speakers; do not amplify digital silence.
            val scale=if(peak<32) 1.0 else (4096.0/peak).coerceIn(1.0,12.0)
            for (i in 0 until size) re[i] = pcm[i] * scale / 256.0 * (0.5 - 0.5 * cos(2.0 * PI * i / (size - 1)))
            var j = 0
            for (i in 1 until size) {
                var bit = size shr 1
                while ((j and bit) != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { val tmp = re[i]; re[i] = re[j]; re[j] = tmp }
            }
            var len = 2
            while (len <= size) {
                val angle = -2.0 * PI / len
                val wr = cos(angle); val wi = sin(angle)
                for (base in 0 until size step len) {
                    var ar = 1.0; var ai = 0.0
                    for (k in 0 until len / 2) {
                        val a = base + k; val b = a + len / 2
                        val br = re[b] * ar - im[b] * ai; val bi = re[b] * ai + im[b] * ar
                        re[b] = re[a] - br; im[b] = im[a] - bi
                        re[a] += br; im[a] += bi
                        val next = ar * wr - ai * wi; ai = ar * wi + ai * wr; ar = next
                    }
                }
                len = len shl 1
            }
            val fft = ByteArray(size)
            for (k in 1 until size / 2) {
                fft[2*k] = (re[k] * 4.0 / size).roundToInt().coerceIn(-128,127).toByte()
                fft[2*k+1] = (im[k] * 4.0 / size).roundToInt().coerceIn(-128,127).toByte()
            }
            return SpectrumView.bands(fft, rate * 1000)
        }
    }
}
