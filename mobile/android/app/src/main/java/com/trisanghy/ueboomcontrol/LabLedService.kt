package com.trisanghy.ueboomcontrol

import android.Manifest
import android.app.*
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.Visualizer
import android.os.*
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** User-started, task-independent rhythm engine. No UI/window references.
 * Every pulse owns one bounded, freshly verified RFCOMM session.
 * A stop request prevents new pulses, never truncates an acknowledged pulse. */
class LabLedService:Service(){
    companion object{
        private const val START="boom.led.START"
        private const val STOP="boom.led.STOP"
        private const val NOTE=196
        private const val CHANNEL="boom-led"
        private const val KEY="lab.led.enabledAddress"
        @Volatile private var requested:String?=null
        @Volatile var inFlight=false
            private set
        @Volatile var status="Chưa bật"
            private set
        fun enabled(address:String)=requested==address
        fun desired(context:Context,address:String)=context.getSharedPreferences("boom",Context.MODE_PRIVATE).getString(KEY,null)==address
        fun start(context:Context,address:String):Boolean{
            if(requested==address)return true
            if(requested!=null || inFlight)return false
            requested=address
            return runCatching{
                context.startForegroundService(Intent(context,LabLedService::class.java).setAction(START).putExtra("address",address))
                context.getSharedPreferences("boom",Context.MODE_PRIVATE).edit().putString(KEY,address).apply()
                true
            }.getOrElse{requested=null;false}
        }
        fun stop(context:Context,address:String){
            val prefs=context.getSharedPreferences("boom",Context.MODE_PRIVATE)
            if(prefs.getString(KEY,null)==address)prefs.edit().remove(KEY).apply()
            if(requested!=address)return
            requested=null
            status=if(inFlight)"Đang chờ hết nhịp…" else "Đã tắt"
            // Service observes requested on its next tick, including in background.
        }
    }
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val timer=Executors.newSingleThreadScheduledExecutor()
    private val prefs by lazy{getSharedPreferences("boom",MODE_PRIVATE)}
    private val audio by lazy{getSystemService(AudioManager::class.java)}
    private var address:String?=null
    private var visualizer:Visualizer?=null
    private var sample:LabLedRhythm.Sample?=null
    private var gate=LabLedRhythm.PulseGate()
    private var nextCapture=0L
    private var nextPulse=0L
    private var lastSample=0L
    private var destroyed=false
    private var pulses=0
    override fun onBind(intent:Intent?)=null
    private fun notification():Notification{
        val nm=getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL,"Đèn theo nhạc",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,196,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,197,Intent(this,LabLedService::class.java).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_boom).setContentTitle("BOOM · Đèn theo nhạc")
            .setContentText("Tiếp tục nháy khi thu nhỏ ứng dụng").setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null,"Tắt nháy",stop).build()).build()
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action==STOP){
            address?.let{stop(this,it)}
            return START_NOT_STICKY
        }
        val selected=intent?.getStringExtra("address")
        if(intent?.action!=START || selected==null || requested!=selected ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)){
            requested=null;stopSelf();return START_NOT_STICKY
        }
        try{startForeground(NOTE,notification())}catch(e:Exception){
            requested=null;status="Không thể chạy nền";stopSelf();return START_NOT_STICKY
        }
        address=selected;gate=LabLedRhythm.PulseGate();pulses=0;sample=null
        nextPulse=SystemClock.elapsedRealtime()+800L
        status="Đã bật · chờ nhạc"
        main.removeCallbacks(tick);main.post(tick)
        return START_NOT_STICKY
    }
    private fun releaseCapture(){runCatching{visualizer?.release()};visualizer=null;sample=null}
    private fun capture(at:Long){
        if(visualizer!=null && at-lastSample>5000L)releaseCapture()
        if(visualizer!=null || at<nextCapture)return
        nextCapture=at+3000L
        var v:Visualizer?=null
        try{
            val effect=Visualizer(0);v=effect
            val range=Visualizer.getCaptureSizeRange();effect.captureSize=1024.coerceIn(range[0],range[1])
            require(effect.setDataCaptureListener(object:Visualizer.OnDataCaptureListener{
                override fun onWaveFormDataCapture(effect:Visualizer?,wave:ByteArray?,rate:Int){}
                override fun onFftDataCapture(effect:Visualizer?,fft:ByteArray?,rate:Int){
                    val data=fft ?: return
                    if(data.size<8)return
                    val energy=SpectrumView.bands(data,rate).take(6).maxOrNull()?.coerceIn(0f,1f) ?: 0f
                    main.post{
                        if(visualizer!==v || destroyed)return@post
                        lastSample=SystemClock.elapsedRealtime()
                        sample=LabLedRhythm.Sample(energy,lastSample)
                    }
                }
            },minOf(60000,Visualizer.getMaxCaptureRate()),false,true)==Visualizer.SUCCESS)
            visualizer=effect;lastSample=at
            require(effect.setEnabled(true)==Visualizer.SUCCESS)
        }catch(e:Exception){runCatching{v?.release()};visualizer=null;status="Chờ quyền / dữ liệu âm thanh"}
    }
    private fun selectedRoute(target:String):Boolean=runCatching{
        val outputs=if(Build.VERSION.SDK_INT>=33){
            audio.getAudioDevicesForAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        }else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        val bt=outputs.filter{it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP}
        bt.size==1 && bt[0].address.equals(target,true)
    }.getOrDefault(false)
    private val tick=object:Runnable{
        override fun run(){
            if(destroyed)return
            val target=address ?: return
            if(requested!=target){
                releaseCapture()
                if(!inFlight){status="Đã tắt";stopSelf();return}
                status="Đang chờ hết nhịp…";main.postDelayed(this,100);return
            }
            val at=SystemClock.elapsedRealtime()
            capture(at)
            val route=selectedRoute(target)
            val ready=route && prefs.getString("classicAddress",null)==target &&
                !inFlight && !ScheduleService.uiBusy && !ScheduleService.running && at>=nextPulse
            val current=sample
            val style=LabLedRhythm.Style.from(prefs.getString("lab.led.rhythmStyle","AUTO"))
            if(gate.accept(current,at,ready)){
                val pulse=LabLedRhythm.choose(style,current?.energy ?: 0f)
                inFlight=true
                status="Đang nháy · "+style.title
                worker.execute{
                    var complete=false
                    var local:android.bluetooth.BluetoothSocket?=null
                    var deadline:java.util.concurrent.ScheduledFuture<*>?=null
                    try{
                        val adapter=getSystemService(BluetoothManager::class.java).adapter
                        val device=adapter.bondedDevices.firstOrNull{it.address==target}
                            ?: throw java.io.IOException("Loa chưa ghép đôi")
                        val uuid=UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
                        val socket=if(prefs.getBoolean("rfcommCompat."+target,false))device.createInsecureRfcommSocketToServiceRecord(uuid) else device.createRfcommSocketToServiceRecord(uuid)
                        local=socket
                        deadline=timer.schedule({runCatching{socket.close()}},18,TimeUnit.SECONDS)
                        socket.connect()
                        val session=LabUniversalProtocol.Session(socket.inputStream,socket.outputStream)
                        val profile=session.identify("BOOM 3")
                        require(profile.capturedBoom3)
                        val active={requested==target && !destroyed}
                        complete=when(pulse){
                            LabLedRhythm.Pulse.ONCE->session.feedbackMagicLed(profile,active)
                            LabLedRhythm.Pulse.SLOW->session.rhythmSlowLed(profile,active)
                        }
                    }catch(e:Exception){
                        android.util.Log.w("BOOM","LED pulse transport",e)
                    }finally{
                        deadline?.cancel(false);runCatching{local?.close()}
                        main.post{
                            inFlight=false
                            if(complete)pulses++
                            nextPulse=SystemClock.elapsedRealtime()+if(complete)LabLedRhythm.quietAfterOffMs else 1800L
                            if(requested==target)status=if(complete)"Đã nháy "+pulses+" nhịp" else "Chờ kết nối / nhịp mới"
                        }
                    }
                }
            }else if(!inFlight){status=if(!route)"Đã bật · chờ loa Bluetooth" else if(current==null)"Đã bật · chờ FFT" else "Đã bật · "+pulses+" nhịp"}
            main.postDelayed(this,80)
        }
    }
    override fun onDestroy(){
        destroyed=true
        if(requested==address)requested=null
        main.removeCallbacks(tick);releaseCapture()
        // Graceful service teardown: let an already-started pulse complete.
        worker.shutdown();timer.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
