package com.trisanghy.ueboomcontrol

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*

/** Keep the existing, serialized LAB engine alive while its activity is minimized.
 * No boot receiver, no sticky restart, no new hardware operations in the service.
 */
class LabBackgroundService:Service(){
    companion object{
        private const val CHANNEL="boom-lab-test"
        private const val NOTE=193
        private const val START="com.trisanghy.ueboomcontrol.LAB_TEST_START"
        private const val STOP="com.trisanghy.ueboomcontrol.LAB_TEST_STOP"
        private const val SESSION_MS=3*60*60*1000L
        @Volatile private var requested:String?=null
        @Volatile private var active:String?=null
        fun requestedFor(address:String)=requested==address
        fun activeFor(address:String)=active==address && requested==address
        fun begin(context:Context,address:String):Boolean{
            if(activeFor(address) || requestedFor(address))return true
            requested=address
            return runCatching{
                context.startForegroundService(Intent(context,LabBackgroundService::class.java).setAction(START).putExtra("address",address))
                true
            }.getOrElse{requested=null;false}
        }
        fun end(context:Context,address:String?=null){
            if(address!=null && requested!=address && active!=address)return
            requested=null
            context.stopService(Intent(context,LabBackgroundService::class.java))
        }
    }
    private val main=Handler(Looper.getMainLooper())
    private val prefs by lazy{getSharedPreferences("boom",MODE_PRIVATE)}
    private var address:String?=null
    private var lock:PowerManager.WakeLock?=null
    private val limit=Runnable{
        val a=address
        if(a!=null)prefs.edit().putBoolean("lab.git.remote."+a,false).apply()
        requested=null;active=null;stopSelf()
    }
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action==STOP){
            val a=address ?: requested
            if(a!=null)prefs.edit().putBoolean("lab.git.remote."+a,false).apply()
            requested=null;active=null;stopSelf()
            return START_NOT_STICKY
        }
        val selected=intent?.getStringExtra("address")
        if(intent?.action!=START || selected==null || requested!=selected ||
            prefs.getString("classicAddress",null)!=selected || !prefs.getBoolean("lab.git.remote."+selected,false) ||
            (Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)){
            requested=null;stopSelf();return START_NOT_STICKY
        }
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Kiểm thử BOOM LAB",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,193,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,194,Intent(this,LabBackgroundService::class.java).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val note=Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_boom)
            .setContentTitle("BOOM LAB · Đang kiểm thử").setContentText("Tự nhận bài và gửi log khi ứng dụng thu nhỏ")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null,"Dừng test",stop).build()).build()
        try{
            startForeground(NOTE,note)
            if(address!=selected || lock?.isHeld!=true){
                if(lock?.isHeld==true)lock?.release()
                lock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"BOOM:lab-test")
                lock?.acquire(SESSION_MS)
                main.removeCallbacks(limit);main.postDelayed(limit,SESSION_MS)
            }
            address=selected;active=selected
        }catch(e:Exception){
            android.util.Log.w("BOOM","LAB background unavailable",e)
            requested=null;active=null;stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onDestroy(){
        if(active==address)active=null
        if(requested==address)requested=null
        main.removeCallbacksAndMessages(null)
        if(lock?.isHeld==true)lock?.release()
        lock=null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
