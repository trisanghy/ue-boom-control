package com.trisanghy.ueboomcontrol

import android.Manifest
import android.app.*
import android.bluetooth.*
import android.content.*
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioDeviceInfo
import android.os.*
import android.view.KeyEvent
import org.json.JSONArray
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ScheduleService:Service(){
    companion object{
        @Volatile var uiForeground=false
        @Volatile var uiBusy=false
        @Volatile var running=false
    }
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val timeout=Executors.newSingleThreadScheduledExecutor()
    private val prefs by lazy{getSharedPreferences("boom",MODE_PRIVATE)}
    private val adapter get()=getSystemService(BluetoothManager::class.java).adapter
    private val audio get()=getSystemService(AudioManager::class.java)
    private val alarm get()=getSystemService(AlarmManager::class.java)
    private val pending by lazy{PendingIntent.getService(this,91,Intent(this,ScheduleService::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)}
    private val poll=object:Runnable{override fun run(){tick();main.postDelayed(this,15000)}}
    override fun onBind(intent:Intent?)=null
    override fun onCreate(){
        super.onCreate()
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("boom-schedule","Hẹn giờ BOOM",NotificationManager.IMPORTANCE_LOW))
        val launch=PendingIntent.getActivity(this,92,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val note=Notification.Builder(this,"boom-schedule").setSmallIcon(R.drawable.ic_boom).setContentTitle("BOOM Control").setContentText("Hẹn giờ đang hoạt động").setContentIntent(launch).setOngoing(true).build()
        try{startForeground(91,note)}catch(e:Exception){android.util.Log.e("BOOM","Schedule foreground permission",e);stopSelf();return}
        main.post(poll)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        tick()
        return START_STICKY
    }
    private fun tick(){
        val rows=runCatching{JSONArray(prefs.getString("schedulesV1","[]"))}.getOrNull() ?: return
        val items=(0 until rows.length()).mapNotNull{i->runCatching{
            val r=rows.getJSONObject(i)
            BoomSchedule(r.getString("id"),r.getString("address"),r.getString("name"),r.getString("action"),r.optInt("level",50),r.getLong("at"),r.optString("repeat","once"),r.optBoolean("enabled",true))
        }.getOrNull()?.takeIf{SchedulePolicy.valid(it)}}
        val enabled=items.filter{it.enabled}
        if(enabled.isEmpty()){alarm.cancel(pending);stopSelf();return}
        val now=System.currentTimeMillis()
        val next=enabled.minByOrNull{it.at} ?: return
        val trigger=maxOf(now+15000,next.at)
        runCatching{
            if(Build.VERSION.SDK_INT<31 || alarm.canScheduleExactAlarms())alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pending)
            else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pending)
        }
        if(uiForeground || uiBusy || running || next.at>now)return
        val selected=prefs.getString("classicAddress",null)
        val expired=now-next.at>SchedulePolicy.GRACE_MS
        if(!expired && (next.address!=selected || !hasPermission()))return
        // Consume before dispatch to avoid replaying an uncertain Bluetooth write.
        for(i in 0 until rows.length()){
            val row=rows.optJSONObject(i) ?: continue
            if(row.optString("id")==next.id){
                if(next.repeat=="once")row.put("enabled",false)
                else row.put("at",SchedulePolicy.nextAfter(next.at,next.repeat,now))
                break
            }
        }
        if(!prefs.edit().putString("schedulesV1",rows.toString()).commit())return
        if(expired)return
        running=true
        worker.execute{
            val lock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"BOOM:scheduled-command")
            lock.acquire(45000)
            try{
                val outcome=runCatching{execute(next)}
                prefs.edit().putString("lastScheduleResult",if(outcome.isSuccess)"Đã gửi: "+next.action else "Lịch chưa thực hiện: "+(outcome.exceptionOrNull()?.message ?: "Lỗi kết nối")).apply()
            }finally{
                if(lock.isHeld)lock.release()
                main.post{running=false;tick()}
            }
        }
    }
    private fun hasPermission()=if(Build.VERSION.SDK_INT>=31)checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED else true
    private fun execute(item:BoomSchedule){
        require(prefs.getString("classicAddress",null)==item.address){"Loa đã thay đổi"}
        require(adapter?.isEnabled==true){"Bluetooth đã tắt"}
        val device=adapter.bondedDevices.firstOrNull{it.address==item.address} ?: error("Loa chưa ghép đôi")
        val routed=Build.VERSION.SDK_INT>=28 && audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any{it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(item.address,true)}
        when(item.action){
            "on","off"->{
                if(item.action=="on" && routed)return
                val ble=prefs.getString("verifiedBLE."+item.address,null)
                if(ble!=null){sendBle(adapter.getRemoteDevice(ble),item.action=="on");return}
                require(item.action=="off" && routed){"Chưa xác minh BLE cho loa"}
                classic(device){socket->Protocol.ack(socket.inputStream,socket.outputStream,byteArrayOf(2,1,0xb6.toByte()))}
            }
            "volume","mute","unmute"->{
                require(routed){"Loa chưa kết nối âm thanh"}
                val target=when(item.action){"mute"->0;"unmute"->prefs.getInt("volume."+item.address,1).coerceIn(1,31);else->kotlin.math.round(item.level*31/100f).toInt()}
                classic(device){socket->
                    val current=Protocol.timedVolume(socket.inputStream,socket.outputStream)
                    if(current>0 && target==0)prefs.edit().putInt("volume."+item.address,current).apply()
                    val actual=Protocol.moveVolume(current,target,{Protocol.timedVolume(socket.inputStream,socket.outputStream)},{p->Protocol.volumeWrite(socket.inputStream,socket.outputStream,p)},{ms->Thread.sleep(ms)})
                    if(actual>0)prefs.edit().putInt("volume."+item.address,actual).apply()
                }
            }
            else->{
                require(routed){"Loa chưa kết nối âm thanh"}
                val key=when(item.action){"play"->KeyEvent.KEYCODE_MEDIA_PLAY;"pause"->KeyEvent.KEYCODE_MEDIA_PAUSE;"next"->KeyEvent.KEYCODE_MEDIA_NEXT;"previous"->KeyEvent.KEYCODE_MEDIA_PREVIOUS;else->KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE}
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,key));audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP,key))
            }
        }
    }
    private fun classic(device:BluetoothDevice,action:(BluetoothSocket)->Unit){
        val socket=device.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805F9B34FB"))
        val end=timeout.schedule({runCatching{socket.close()}},30,TimeUnit.SECONDS)
        try{socket.connect();action(socket)}finally{end.cancel(false);runCatching{socket.close()}}
    }
    private fun sendBle(device:BluetoothDevice,on:Boolean){
        val latch=CountDownLatch(1)
        val id=UUID.fromString("C6D6DC0D-07F5-47EF-9B59-630622B01FD3")
        val submitted=java.util.concurrent.atomic.AtomicBoolean(false)
        val accepted=java.util.concurrent.atomic.AtomicBoolean(false)
        val callback=object:BluetoothGattCallback(){
            override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int){
                if(status==BluetoothGatt.GATT_SUCCESS && newState==BluetoothProfile.STATE_CONNECTED){
                    if(!g.discoverServices())latch.countDown()
                }else if(!submitted.get())latch.countDown()
            }
            override fun onServicesDiscovered(g:BluetoothGatt,status:Int){
                if(status!=BluetoothGatt.GATT_SUCCESS){latch.countDown();return}
                val c=g.services.flatMap{it.characteristics}.firstOrNull{it.uuid==id && it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0}
                if(c==null){latch.countDown();return}
                val type=if(c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE!=0)BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                val bytes=Protocol.automaticPower(on)
                val ok=runCatching{
                    c.writeType=type
                    if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(c,bytes,type)==BluetoothStatusCodes.SUCCESS else{c.value=bytes;g.writeCharacteristic(c)}
                }.getOrDefault(false)
                submitted.set(ok)
                if(!ok || type==BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE){accepted.set(ok);latch.countDown()}
            }
            override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,status:Int){
                if(c.uuid==id){accepted.set(status==BluetoothGatt.GATT_SUCCESS);latch.countDown()}
            }
        }
        val g=device.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE) ?: error("Không mở được BLE")
        try{
            require(latch.await(18,TimeUnit.SECONDS) && accepted.get()){"Chưa xác nhận gửi nguồn BLE"}
            if(submitted.get())Thread.sleep(350)
        }finally{runCatching{g.disconnect();g.close()}}
    }
    override fun onDestroy(){
        main.removeCallbacks(poll);alarm.cancel(pending);worker.shutdown();timeout.shutdown();super.onDestroy()
    }
}
