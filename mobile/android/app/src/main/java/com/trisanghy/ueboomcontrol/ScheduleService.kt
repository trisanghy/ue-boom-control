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
        const val REFRESH="com.trisanghy.ueboomcontrol.REFRESH_SCHEDULE"
        private const val ALARM="com.trisanghy.ueboomcontrol.SCHEDULE_ALARM"
        private var queuedUiAddress:String?=null
        private var queuedUiPower:Boolean?=null
        private var queuedUiAt=0L
        fun takeUiCommand(address:String):Boolean?{
            if(queuedUiPower==null)return null
            if(queuedUiAddress!=address || SystemClock.elapsedRealtime()-queuedUiAt>60000L){queuedUiPower=null;queuedUiAddress=null;return null}
            val result=queuedUiPower;queuedUiPower=null;queuedUiAddress=null
            return result
        }
    }
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val timeout=Executors.newSingleThreadScheduledExecutor()
    private val prefs by lazy{getSharedPreferences("boom",MODE_PRIVATE)}
    private val adapter get()=getSystemService(BluetoothManager::class.java).adapter
    private val audio get()=getSystemService(AudioManager::class.java)
    private val alarm get()=getSystemService(AlarmManager::class.java)
    private val pending by lazy{PendingIntent.getForegroundService(this,91,Intent(this,ScheduleService::class.java).setAction(ALARM),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)}
    private var armedAt=0L
    private var armedExact=false
    private var lastBatteryAttempt=0L
    private var ready=false
    private var quickAction:String?=null
    private val history by lazy{BatteryHistory(this)}
    private fun trustedBle(address:String,key:String)=LabAutoSelection.trustedBinding(address,prefs.getString(key+address,null),prefs.getString("lab.ble.proof."+key+address,null))
    private fun monitorAddress():String?{
        if(!prefs.getBoolean("backgroundBattery",true) || !hasPermission())return null
        val address=prefs.getString("classicAddress",null) ?: return null
        return address.takeIf{trustedBle(it,"batteryBLE.")!=null || trustedBle(it,"verifiedBLE.")!=null}
    }
    private val poll=object:Runnable{override fun run(){tick();main.postDelayed(this,15000)}}
    override fun onBind(intent:Intent?)=null
    override fun onCreate(){
        super.onCreate()
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("boom-schedule","Hẹn giờ BOOM",NotificationManager.IMPORTANCE_LOW))
        val launch=PendingIntent.getActivity(this,92,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val note=Notification.Builder(this,"boom-schedule").setSmallIcon(R.drawable.ic_boom).setContentTitle("BOOM Control").setContentText("Hẹn giờ đang hoạt động").setContentIntent(launch).setOngoing(true).build()
        try{startForeground(91,note)}catch(e:Exception){android.util.Log.e("BOOM","Schedule foreground permission",e);stopSelf();return}
        ready=true;main.post(poll)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(!ready){stopSelf();return START_NOT_STICKY}
        if(intent?.action==QuickControls.ON || intent?.action==QuickControls.OFF){
            val address=prefs.getString("classicAddress",null)
            if(uiForeground && address!=null){queuedUiAddress=address;queuedUiPower=intent.action==QuickControls.ON;queuedUiAt=SystemClock.elapsedRealtime()}
            else if(quickAction==null)quickAction=if(intent.action==QuickControls.ON)"on" else "off"
        }
        if(intent?.action==null || intent.action==ALARM)armedAt=0L
        tick()
        return START_STICKY
    }
    private fun tick(){
        val rows=runCatching{JSONArray(prefs.getString("schedulesV1","[]"))}.getOrNull() ?: return
        val items=(0 until rows.length()).mapNotNull{i->runCatching{
            val r=rows.getJSONObject(i)
            BoomSchedule(r.getString("id"),r.getString("address"),r.getString("name"),r.getString("action"),r.optInt("level",50),r.getLong("at"),r.optString("repeat","once"),r.optBoolean("enabled",true))
        }.getOrNull()?.takeIf{SchedulePolicy.valid(it)}}
        if(!ready)return
        val enabled=items.filter{it.enabled}
        val monitor=monitorAddress()
        val now=System.currentTimeMillis()
        val selected=prefs.getString("classicAddress",null)
        if(!uiForeground && selected!=null)takeUiCommand(selected)?.let{quickAction=if(it)"on" else "off"}
        QuickControls.refreshIfChanged(this)
        val quickPending=QuickControls.pending(this)
        val next=enabled.minByOrNull{it.at}
        if(next==null && monitor==null && quickAction==null && quickPending==null && !running){alarm.cancel(pending);armedAt=0;stopSelf();return}
        val nextSchedule=next?.at?.let{if(it>now)it else now+30000L}
        val lastObserved=monitor?.let{prefs.getLong("lastObservedBatteryAt."+it,0L)} ?: 0L
        val lastSample=maxOf(lastBatteryAttempt,lastObserved)
        val batteryAt=if(monitor!=null && !uiForeground)maxOf(now+30000L,lastSample+300000L) else null
        val trigger=listOfNotNull(nextSchedule,batteryAt).minOrNull()
        if(trigger!=null){
            val exact=nextSchedule==trigger && (Build.VERSION.SDK_INT<31 || alarm.canScheduleExactAlarms())
            if(armedAt<=now || (if(exact)trigger!=armedAt else kotlin.math.abs(trigger-armedAt)>30000L) || armedExact!=exact){
                runCatching{
                    if(exact)alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pending)
                    else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pending)
                    armedAt=trigger;armedExact=exact
                }.onFailure{android.util.Log.w("BOOM","Alarm scheduling",it)}
            }
        }else if(armedAt!=0L){alarm.cancel(pending);armedAt=0L}
        if(uiForeground || uiBusy || running || LabLedService.inFlight)return
        val command=quickAction
        if(command!=null){
            quickAction=null
            if(selected!=null && hasPermission() && quickPending?.address==selected && quickPending.on==(command=="on")){
                dispatch(BoomSchedule("quick",selected,"BOOM",command,0,now,"once",true))
                return
            }
            if(selected!=null)QuickControls.fail(this,selected,command=="on")
            prefs.edit().putString("lastScheduleResult","Chọn loa và cấp quyền Bluetooth trước.").apply()
        }
        // A schedule for an unselected speaker must not block a due schedule for the selected one.
        val due=enabled.filter{it.at<=now}.sortedBy{it.at}
        val eligible=due.firstOrNull{now-it.at>SchedulePolicy.GRACE_MS || (it.address==selected && hasPermission())}
        if(eligible!=null){
            val expired=now-eligible.at>SchedulePolicy.GRACE_MS
            for(i in 0 until rows.length()){
                val row=rows.optJSONObject(i) ?: continue
                if(row.optString("id")==eligible.id){
                    if(eligible.repeat=="once")row.put("enabled",false)
                    else row.put("at",SchedulePolicy.nextAfter(eligible.at,eligible.repeat,now))
                    break
                }
            }
            val edit=prefs.edit().putString("schedulesV1",rows.toString())
            if(expired)edit.putString("lastScheduleResult","Lịch đã hết thời gian chờ: "+eligible.action)
            if(!edit.commit())return
            armedAt=0L
            if(!expired){dispatch(eligible);return}
        }
        if(monitor!=null && now-lastSample>=300000L){
            lastBatteryAttempt=now
            runBackground("battery",monitor){sampleBattery(monitor)}
        }
    }
    private fun dispatch(item:BoomSchedule){
        runBackground(item.action,item.address){
            val result=runCatching{execute(item)}
            val edit=prefs.edit().putString("lastScheduleResult",if(result.isSuccess)"Đã gửi: "+item.action else "Lệnh chưa thực hiện: "+(result.exceptionOrNull()?.message ?: "Lỗi kết nối"))
            if(result.isSuccess)edit.putLong("lastServiceActionAt",System.currentTimeMillis()).putString("lastServiceAddress",item.address).putString("lastServiceAction",item.action)
            edit.apply()
            if(item.id=="quick"){
                if(result.isSuccess)QuickControls.markSent(this,item.address,item.action=="on")
                else QuickControls.fail(this,item.address,item.action=="on")
            }
        }
    }
    private fun runBackground(action:String,address:String,task:()->Unit){
        if(running || LabLedService.inFlight)return
        running=true
        worker.execute{
            var lock:PowerManager.WakeLock?=null
            try{
                lock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"BOOM:background-command")
                lock.acquire(60000)
                task()
            }catch(e:Exception){android.util.Log.w("BOOM","Background "+action,e)}
            finally{
                if(lock?.isHeld==true)lock.release()
                main.post{running=false;QuickControls.refresh(this);if(ready)tick()}
            }
        }
    }
    private fun sampleBattery(address:String){
        if(prefs.getString("classicAddress",null)!=address || adapter?.isEnabled!=true)return
        val ble=trustedBle(address,"verifiedBLE.") ?: trustedBle(address,"batteryBLE.") ?: return
        val device=adapter.getRemoteDevice(ble)
        val latch=CountDownLatch(1)
        val result=java.util.concurrent.atomic.AtomicInteger(-1)
        val id=UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
        val callback=object:BluetoothGattCallback(){
            override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int){
                if(status==BluetoothGatt.GATT_SUCCESS && newState==BluetoothProfile.STATE_CONNECTED){if(!g.discoverServices())latch.countDown()}else latch.countDown()
            }
            override fun onServicesDiscovered(g:BluetoothGatt,status:Int){
                val c=SpeakerGatt.battery(g)
                if(status!=BluetoothGatt.GATT_SUCCESS || c==null || !g.readCharacteristic(c))latch.countDown()
            }
            private fun read(c:BluetoothGattCharacteristic,bytes:ByteArray?,status:Int){
                if(c.uuid==id && status==BluetoothGatt.GATT_SUCCESS){val p=bytes?.singleOrNull()?.toInt()?.and(255);if(p!=null && p in 0..100)result.set(p)}
                latch.countDown()
            }
            override fun onCharacteristicRead(g:BluetoothGatt,c:BluetoothGattCharacteristic,status:Int)=read(c,c.value,status)
            override fun onCharacteristicRead(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray,status:Int)=read(c,value,status)
        }
        val g=device.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE) ?: return
        try{
            if(!latch.await(18,TimeUnit.SECONDS))return
            val p=result.get()
            if(p !in 0..100 || prefs.getString("classicAddress",null)!=address)return
            val at=System.currentTimeMillis()
            val route=QuickControls.connected(this,address)
            val mode=if(route && audio.isMusicActive)1 else -1
            history.add(address,BatterySample(at,p,mode,-1))
            prefs.edit().putLong("backgroundBatteryAt."+address,at).putInt("backgroundBatteryValue."+address,p).putLong("lastObservedBatteryAt."+address,at).apply()
        }finally{runCatching{g.disconnect();g.close()}}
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
                val ble=trustedBle(item.address,"verifiedBLE.")
                if(item.action=="off" && (ble!=null || routed))PowerOffMedia.pause(this,item.address)
                val model=LabIdentity.lookup(prefs.getInt("lab.color."+item.address,-1))?.model
                    ?: SpeakerModels.fromModelNumber(prefs.getString("lab.info.model."+item.address,null))
                    ?: SpeakerModels.fromName(device.name)
                val on=item.action=="on"
                when(SpeakerTransport.powerRoute(model,on,ble!=null,routed)){
                    SpeakerTransport.PowerRoute.LINKED_BLE->sendBle(adapter.getRemoteDevice(requireNotNull(ble)),on,item.address)
                    SpeakerTransport.PowerRoute.PAIRED_BLE->{
                        sendBle(device,on,item.address)
                    }
                    SpeakerTransport.PowerRoute.CLASSIC_OFF->classic(device){socket->Protocol.ack(socket.inputStream,socket.outputStream,byteArrayOf(2,1,0xb6.toByte()))}
                    SpeakerTransport.PowerRoute.UNAVAILABLE->error("Chưa xác minh BLE cho loa")
                }
            }
            "volume","mute","unmute"->{
                require(routed){"Loa chưa kết nối âm thanh"}
                val target=when(item.action){"mute"->0;"unmute"->prefs.getInt("volume."+item.address,1).coerceIn(1,31);else->kotlin.math.round(item.level*31/100f).toInt()}
                classic(device){socket->
                    val current=Protocol.timedVolume(socket.inputStream,socket.outputStream)
                    if(current>0 && target==0)prefs.edit().putInt("volume."+item.address,current).apply()
                    val model=LabIdentity.lookup(prefs.getInt("lab.color."+item.address,-1))?.model
                    val preferDirect=Protocol.preferDirect32(model,prefs.getString("lab.info.firmware."+item.address,null))
                    val actual=Protocol.trackPreferredVolume(current,{target},{Protocol.timedVolume(socket.inputStream,socket.outputStream)},{p->Protocol.volumeWrite(socket.inputStream,socket.outputStream,p)},{ms->Thread.sleep(ms)},preferDirect)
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
    private fun sendBle(device:BluetoothDevice,on:Boolean,owner:String){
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
                if(status!=BluetoothGatt.GATT_SUCCESS || prefs.getString("classicAddress",null)!=owner || !(LabAutoSelection.same(owner,device.address) || LabAutoSelection.same(trustedBle(owner,"verifiedBLE."),device.address))){latch.countDown();return}
                val c=SpeakerGatt.power(g)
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
        ready=false;main.removeCallbacks(poll);alarm.cancel(pending);worker.execute{history.close()};worker.shutdown();timeout.shutdown();super.onDestroy()
    }
}
