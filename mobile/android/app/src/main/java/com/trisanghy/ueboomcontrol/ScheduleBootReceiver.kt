package com.trisanghy.ueboomcontrol

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray

class ScheduleBootReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=Intent.ACTION_BOOT_COMPLETED)return
        if(Build.VERSION.SDK_INT>=31 && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)return
        val prefs=context.getSharedPreferences("boom",Context.MODE_PRIVATE)
        val scheduled=runCatching{
            val rows=JSONArray(prefs.getString("schedulesV1","[]"))
            (0 until rows.length()).any{rows.optJSONObject(it)?.optBoolean("enabled",true)==true}
        }.getOrDefault(false)
        val address=prefs.getString("classicAddress",null)
        val monitor=address!=null && prefs.getBoolean("backgroundBattery",true) &&
            (prefs.getString("batteryBLE."+address,null)!=null || prefs.getString("verifiedBLE."+address,null)!=null)
        if(scheduled || monitor)runCatching{context.startForegroundService(Intent(context,ScheduleService::class.java).setAction(ScheduleService.REFRESH))}
            .onFailure{android.util.Log.w("BOOM","Cannot resume background service at boot",it)}
    }
}
