package com.trisanghy.ueboomcontrol

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger

/** Foreground-only microphone monitor. No recording, files, or network. */
internal class MicMonitor(context:Context){
    private val audio=context.getSystemService(AudioManager::class.java)
    private val main=Handler(Looper.getMainLooper())
    private val generation=AtomicInteger()
    private val serial=Any()
    @Volatile private var running=false
    fun stop(){running=false;generation.incrementAndGet()}
    @SuppressLint("MissingPermission")
    fun start(address:String,callback:(Int,String)->Unit){
        stop()
        val token=generation.incrementAndGet();running=true
        fun active()=running && generation.get()==token
        fun report(state:Int,message:String){main.post{if(generation.get()==token)callback(state,message)}}
        Thread({ synchronized(serial){
            if(!active())return@synchronized
            var record:AudioRecord?=null
            var track:AudioTrack?=null
            var error=""
            var echo:android.media.audiofx.AcousticEchoCanceler?=null
            var noise:android.media.audiofx.NoiseSuppressor?=null
            var gain:android.media.audiofx.AutomaticGainControl?=null
            try{
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val output=audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull{
                    it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && Build.VERSION.SDK_INT>=28 && it.address.equals(address,true)
                } ?: error("Chưa kết nối đúng loa")
                val input=audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull{it.type==AudioDeviceInfo.TYPE_BUILTIN_MIC} ?: error("Không tìm thấy mic điện thoại")
                val rate=48000
                val inMin=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
                val outMin=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
                check(inMin>0 && outMin>0){"Không hỗ trợ định dạng mic"}
                val formatIn=AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
                val formatOut=AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                val rec=AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION).setAudioFormat(formatIn).setBufferSizeInBytes(maxOf(inMin,3840)).build()
                record=rec
                echo=runCatching{if(android.media.audiofx.AcousticEchoCanceler.isAvailable())android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId)?.apply{enabled=true} else null}.getOrNull()
                noise=runCatching{if(android.media.audiofx.NoiseSuppressor.isAvailable())android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.apply{enabled=true} else null}.getOrNull()
                gain=runCatching{if(android.media.audiofx.AutomaticGainControl.isAvailable())android.media.audiofx.AutomaticGainControl.create(rec.audioSessionId)?.apply{enabled=false} else null}.getOrNull()
                val player=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setAudioFormat(formatOut).setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(outMin,7680)).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE).build()
                track=player
                check(rec.state==AudioRecord.STATE_INITIALIZED && player.state==AudioTrack.STATE_INITIALIZED){"Không mở được luồng âm thanh"}
                check(rec.setPreferredDevice(input) && player.setPreferredDevice(output)){"Không chọn được đường âm thanh Bluetooth"}
                if(!active())return@synchronized
                // Send silence first, confirm actual route before recording.
                val samples=ShortArray(960)
                player.play()
                val until=SystemClock.elapsedRealtime()+900
                while(active() && player.routedDevice?.id!=output.id && SystemClock.elapsedRealtime()<until){
                    player.write(samples,0,samples.size,AudioTrack.WRITE_NON_BLOCKING);Thread.sleep(10)
                }
                check(player.routedDevice?.id==output.id){"Android chưa định tuyến âm thanh đến loa"}
                if(!active())return@synchronized
                rec.startRecording()
                check(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING){"Không bật được mic"}
                val inputDeadline=SystemClock.elapsedRealtime()+600
                while(active() && rec.routedDevice==null && SystemClock.elapsedRealtime()<inputDeadline)Thread.sleep(10)
                if(!active())return@synchronized
                check(rec.routedDevice?.id==input.id){"Không xác nhận được mic điện thoại"}
                report(2,"")
                var prevIn=0f;var prevOut=0f
                val attenuation=if(echo?.enabled==true)0.55f else 0.32f
                while(active()){
                    if(player.routedDevice?.id!=output.id)error("Đã mất kết nối loa; mic đã tắt")
                    if(rec.routedDevice?.id!=input.id)error("Đường mic đã đổi; mic đã tắt")
                    val n=rec.read(samples,0,samples.size,AudioRecord.READ_BLOCKING)
                    if(n<0)error("Luồng mic bị gián đoạn")
                    if(n==0){Thread.sleep(2);continue}
                    if(!active())break
                    if(player.routedDevice?.id!=output.id)error("Đã mất kết nối loa; mic đã tắt")
                    // High-pass DC/rumble and attenuate before Bluetooth encoding. No AGC boost.
                    for(i in 0 until n){
                        val inputSample=samples[i].toFloat()
                        val filtered=inputSample-prevIn+0.9896f*prevOut
                        prevIn=inputSample;prevOut=filtered
                        samples[i]=(filtered*attenuation).toInt().coerceIn(-18000,18000).toShort()
                    }
                    var offset=0
                    val deadline=SystemClock.elapsedRealtime()+40
                    while(offset<n && active() && SystemClock.elapsedRealtime()<deadline){
                        val written=player.write(samples,offset,n-offset,AudioTrack.WRITE_NON_BLOCKING)
                        if(written<0)error("Luồng phát bị gián đoạn")
                        if(written==0)Thread.sleep(2) else offset+=written
                    }
                    // Bounded queue: never replay old samples after congestion.
                }
            }catch(e:Exception){error=e.message ?: "Không thể truyền micro"}
            finally{
                runCatching{record?.stop()};runCatching{echo?.release()};runCatching{noise?.release()};runCatching{gain?.release()};runCatching{record?.release()}
                runCatching{track?.pause()};runCatching{track?.flush()};runCatching{track?.release()}
                if(generation.get()==token){running=false;report(0,error)}
            }
        }},"BoomMicMonitor").start()
    }
}
