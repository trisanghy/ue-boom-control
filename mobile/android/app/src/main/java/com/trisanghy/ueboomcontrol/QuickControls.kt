package com.trisanghy.ueboomcontrol

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.*
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

internal object QuickControls{
    const val ON="com.trisanghy.ueboomcontrol.POWER_ON"
    const val OFF="com.trisanghy.ueboomcontrol.POWER_OFF"
    fun selected(context:Context)=context.getSharedPreferences("boom",Context.MODE_PRIVATE).getString("classicAddress",null)
    fun connected(context:Context,address:String?):Boolean{
        if(address==null || Build.VERSION.SDK_INT<28)return false
        return runCatching{context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any{it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(address,true)}}.getOrDefault(false)
    }
    fun command(context:Context,on:Boolean)=Intent(context,ScheduleService::class.java).setAction(if(on)ON else OFF)
    fun refresh(context:Context){
        val manager=AppWidgetManager.getInstance(context)
        for(id in manager.getAppWidgetIds(ComponentName(context,BoomWidget::class.java)))BoomWidget.update(context,manager,id)
        runCatching{TileService.requestListeningState(context,ComponentName(context,BoomTile::class.java))}
    }
}
class BoomWidget:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){for(id in ids)update(context,manager,id)}
    companion object{
        fun update(context:Context,manager:AppWidgetManager,id:Int){
            val address=QuickControls.selected(context)
            val v=RemoteViews(context.packageName,R.layout.boom_widget)
            v.setTextViewText(R.id.widget_status,if(address==null)"Chọn loa trong ứng dụng" else if(QuickControls.connected(context,address))"Loa đã kết nối" else "Chưa kết nối")
            val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open=PendingIntent.getActivity(context,100,Intent(context,MainActivity::class.java),flags)
            v.setOnClickPendingIntent(R.id.widget_title,open)
            v.setOnClickPendingIntent(R.id.widget_status,open)
            v.setOnClickPendingIntent(R.id.widget_on,if(address==null)open else PendingIntent.getForegroundService(context,101,QuickControls.command(context,true),flags))
            v.setOnClickPendingIntent(R.id.widget_off,if(address==null)open else PendingIntent.getForegroundService(context,102,QuickControls.command(context,false),flags))
            manager.updateAppWidget(id,v)
        }
    }
}
class BoomTile:TileService(){
    override fun onStartListening(){super.onStartListening();update()}
    private fun update(){
        val address=QuickControls.selected(this)
        val connected=QuickControls.connected(this,address)
        qsTile?.apply{
            state=if(address==null)Tile.STATE_UNAVAILABLE else if(connected)Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label="BOOM Control"
            if(Build.VERSION.SDK_INT>=29)subtitle=if(address==null)"Chưa chọn loa" else if(connected)"Tắt loa" else "Bật loa"
            updateTile()
        }
    }
    override fun onClick(){
        super.onClick()
        val address=QuickControls.selected(this) ?: return
        if(ScheduleService.running)return
        runCatching{startForegroundService(QuickControls.command(this,!QuickControls.connected(this,address)))}.onFailure{
            val intent=Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if(Build.VERSION.SDK_INT>=34)startActivityAndCollapse(PendingIntent.getActivity(this,103,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            else startActivityAndCollapse(intent)
        }
        update()
    }
}
