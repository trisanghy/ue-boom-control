package com.trisanghy.ueboomcontrol

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.*
import android.graphics.*
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast

internal object QuickControls{
    const val ON="com.trisanghy.ueboomcontrol.POWER_ON"
    const val OFF="com.trisanghy.ueboomcontrol.POWER_OFF"
    const val TOGGLE="com.trisanghy.ueboomcontrol.WIDGET_TOGGLE"
    const val MEDIA="com.trisanghy.ueboomcontrol.WIDGET_MEDIA"
    private const val LIMIT=60000L
    private fun prefs(context:Context)=context.getSharedPreferences("boom",Context.MODE_PRIVATE)
    fun selected(context:Context)=prefs(context).getString("classicAddress",null)
    fun connected(context:Context,address:String?):Boolean{
        if(address==null || Build.VERSION.SDK_INT<28)return false
        return runCatching{context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any{it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(address,true)}}.getOrDefault(false)
    }
    data class Pending(val address:String,val on:Boolean,val at:Long,val sent:Boolean)
    fun pending(context:Context):Pending?{
        val p=prefs(context);val address=p.getString("quickPowerAddress",null) ?: return null
        val at=p.getLong("quickPowerAt",0L)
        if(address!=selected(context) || System.currentTimeMillis()-at !in 0..LIMIT){
            p.edit().remove("quickPowerAddress").remove("quickPowerAt").remove("quickPowerSent").apply()
            return null
        }
        return Pending(address,p.getBoolean("quickPowerOn",false),at,p.getBoolean("quickPowerSent",false))
    }
    fun markSent(context:Context,address:String,on:Boolean){
        val request=pending(context) ?: return
        if(request.address==address && request.on==on)prefs(context).edit().putBoolean("quickPowerSent",true).apply()
    }
    fun fail(context:Context,address:String,on:Boolean){
        val request=pending(context) ?: return
        if(request.address==address && request.on==on){
            clear(context);refresh(context)
        }
    }
    private fun clear(context:Context){prefs(context).edit().remove("quickPowerAddress").remove("quickPowerAt").remove("quickPowerSent").apply()}
    fun resolve(context:Context,actual:Boolean){
        val request=pending(context) ?: return
        if(request.sent && request.on==actual)clear(context)
    }
    fun state(context:Context):Pair<Boolean,Boolean>{
        val actual=connected(context,selected(context))
        resolve(context,actual)
        val request=pending(context)
        return (request?.on ?: actual) to (request!=null)
    }
    fun request(context:Context):Boolean{
        val address=selected(context) ?: return false
        // Single flight: do not issue a contradictory BLE command during confirmation.
        if(pending(context)!=null)return true
        val on=!connected(context,address)
        prefs(context).edit().putString("quickPowerAddress",address).putBoolean("quickPowerOn",on)
            .putLong("quickPowerAt",System.currentTimeMillis()).putBoolean("quickPowerSent",false).apply()
        refresh(context)
        return runCatching{context.startForegroundService(command(context,on));true}.getOrElse{
            clear(context);refresh(context);false
        }
    }
    fun command(context:Context,on:Boolean)=Intent(context,ScheduleService::class.java).setAction(if(on)ON else OFF)
    fun name(context:Context,address:String?):String{
        if(address==null)return "BOOM Control"
        return prefs(context).getString("alias."+address,null)?.takeIf{it.isNotBlank()}
            ?: prefs(context).getString("widgetName."+address,null)?.takeIf{it.isNotBlank()}
            ?: runCatching{context.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter?.getRemoteDevice(address)?.name}.getOrNull()
            ?: "BOOM Control"
    }
    fun battery(context:Context,address:String?):Int?{
        if(address==null)return null
        val p=prefs(context)
        val foregroundAt=p.getLong("widgetBatteryAt."+address,0L)
        val backgroundAt=p.getLong("backgroundBatteryAt."+address,0L)
        val value=if(foregroundAt>=backgroundAt)p.getInt("widgetBatteryValue."+address,-1) else p.getInt("backgroundBatteryValue."+address,-1)
        return value.takeIf{it in 0..100}
    }
    fun playing(context:Context)=runCatching{context.getSystemService(AudioManager::class.java).isMusicActive}.getOrDefault(false)
    fun media(context:Context,key:Int){
        val audio=context.getSystemService(AudioManager::class.java)
        runCatching{audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,key));audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP,key))}
    }
    private var lastSignature=""
    fun refreshIfChanged(context:Context){
        val address=selected(context);val state=state(context)
        val signature=listOf(address,state,name(context,address),battery(context,address),prefs(context).getString("speakerFinishID","tropical"),playing(context)).joinToString("|")
        if(signature!=lastSignature){lastSignature=signature;refresh(context)}
    }
    fun refresh(context:Context){
        val manager=AppWidgetManager.getInstance(context)
        for(id in manager.getAppWidgetIds(ComponentName(context,BoomWidget::class.java)))BoomWidget.update(context,manager,id)
        runCatching{TileService.requestListeningState(context,ComponentName(context,BoomTile::class.java))}
    }
}

class BoomWidget:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){for(id in ids)update(context,manager,id)}
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,options:Bundle){super.onAppWidgetOptionsChanged(context,manager,id,options);update(context,manager,id)}
    override fun onReceive(context:Context,intent:Intent){
        when(intent.action){
            QuickControls.TOGGLE->{if(!QuickControls.request(context))Toast.makeText(context,"Mở BOOM Control để chọn loa hoặc cấp quyền.",Toast.LENGTH_SHORT).show()}
            QuickControls.MEDIA->{QuickControls.media(context,intent.getIntExtra("key",KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));QuickControls.refresh(context);val pending=goAsync();Handler(Looper.getMainLooper()).postDelayed({try{QuickControls.refresh(context)}finally{pending.finish()}},500)}
            else->super.onReceive(context,intent)
        }
    }
    companion object{
        private var artworkId=""
        private var thumb:Bitmap?=null
        private var fabric=0xff315b55.toInt()
        private var cap=0xff25343b.toInt()
        private val backgrounds=android.util.LruCache<String,Bitmap>(8)
        private fun mix(a:Int,b:Int,f:Float)=Color.rgb(
            (Color.red(a)*(1-f)+Color.red(b)*f).toInt(),
            (Color.green(a)*(1-f)+Color.green(b)*f).toInt(),
            (Color.blue(a)*(1-f)+Color.blue(b)*f).toInt())
        private fun art(context:Context){
            val id=context.getSharedPreferences("boom",Context.MODE_PRIVATE).getString("speakerFinishID","tropical") ?: "tropical"
            if(id==artworkId)return
            artworkId=id;backgrounds.evictAll()
            fabric=0xff315b55.toInt();cap=0xff25343b.toInt()
            thumb=runCatching{context.assets.open("speakers/"+id+"-thumb.png").use { stream -> BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize=2 }) }}.getOrNull()
            runCatching{
                val catalog=org.json.JSONArray(context.assets.open("speakers/catalog.json").bufferedReader().use{it.readText()})
                for(j in 0 until catalog.length()){
                    val row=catalog.getJSONObject(j)
                    if(row.getString("id")==id){fabric=Color.parseColor("#"+row.getString("fabric"));cap=Color.parseColor("#"+row.getString("cap"));break}
                }
            }
        }
        private fun background(width:Int,height:Int):Bitmap{
            val key="$width/$height"
            backgrounds.get(key)?.let{return it}
            val scale= kotlin.math.min(1.5f,480f/kotlin.math.max(width,height).coerceAtLeast(1))
            val bw=(width*scale).toInt().coerceAtLeast(1);val bh=(height*scale).toInt().coerceAtLeast(1)
            val bmp=Bitmap.createBitmap(bw,bh,Bitmap.Config.ARGB_8888)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
                shader=LinearGradient(0f,0f,bw.toFloat(),bh.toFloat(),intArrayOf(mix(fabric,0xff182327.toInt(),0.58f),mix(cap,0xff111a20.toInt(),0.76f)),null,Shader.TileMode.CLAMP)
            }
            val canvas=Canvas(bmp);val corner=18f*scale
            canvas.drawRoundRect(0f,0f,bw.toFloat(),bh.toFloat(),corner,corner,paint)
            backgrounds.put(key,bmp);return bmp
        }
        fun update(context:Context,manager:AppWidgetManager,id:Int){
            val address=QuickControls.selected(context)
            val (on,pending)=QuickControls.state(context)
            val options=manager.getAppWidgetOptions(id)
            val width=options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,180).coerceAtLeast(1)
            val height=options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,100).coerceAtLeast(1)
            val layout=WidgetPolicy.layout(width,height)
            art(context)
            val v=RemoteViews(context.packageName,R.layout.boom_widget)
            v.setImageViewBitmap(R.id.widget_background,background(width,height))
            if(thumb!=null)v.setImageViewBitmap(R.id.widget_speaker,thumb) else v.setImageViewResource(R.id.widget_speaker,R.drawable.ic_boom)
            v.setTextViewText(R.id.widget_title,QuickControls.name(context,address))
            v.setTextViewText(R.id.widget_status,when{address==null->"Chọn loa";pending->if(on)"Đang bật…" else "Đang tắt…";on->"Đã kết nối";else->"Chưa kết nối"})
            v.setTextViewText(R.id.widget_battery,QuickControls.battery(context,address)?.let{"$it%"} ?: "—%")
            val tint=mix(fabric,Color.WHITE,0.70f)
            v.setTextColor(R.id.widget_battery,tint)
            v.setInt(R.id.widget_power,"setColorFilter",if(on)tint else Color.WHITE)
            v.setInt(R.id.widget_power,"setBackgroundResource",if(on)R.drawable.widget_power_active else R.drawable.widget_button_bg)
            v.setContentDescription(R.id.widget_power,if(pending)"Đang xác nhận nguồn" else if(on)"Tắt loa" else "Bật loa")
            val playing=QuickControls.playing(context)
            val play=if(playing)R.drawable.widget_pause else R.drawable.widget_play
            v.setImageViewResource(R.id.widget_play,play)
            v.setImageViewResource(R.id.widget_inline_play,play)
            v.setContentDescription(R.id.widget_play,if(playing)"Tạm dừng" else "Phát nhạc")
            v.setContentDescription(R.id.widget_inline_play,if(playing)"Tạm dừng" else "Phát nhạc")
            fun visibility(view:Int,show:Boolean)=v.setViewVisibility(view,if(show)View.VISIBLE else View.GONE)
            visibility(R.id.widget_names,layout.names)
            visibility(R.id.widget_status,layout.status)
            visibility(R.id.widget_speaker,layout.speaker)
            visibility(R.id.widget_battery,layout.battery)
            visibility(R.id.widget_media,layout.mediaRow)
            visibility(R.id.widget_previous,layout.skip)
            visibility(R.id.widget_next,layout.skip)
            visibility(R.id.widget_inline_play,layout.inlinePlay)
            val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open=PendingIntent.getActivity(context,100,Intent(context,MainActivity::class.java),flags)
            v.setOnClickPendingIntent(R.id.widget_speaker,open);v.setOnClickPendingIntent(R.id.widget_names,open)
            v.setOnClickPendingIntent(R.id.widget_battery,open)
            val power=PendingIntent.getBroadcast(context,101,Intent(context,BoomWidget::class.java).setAction(QuickControls.TOGGLE),flags)
            v.setOnClickPendingIntent(R.id.widget_power,if(address==null)open else power)
            fun bind(view:Int,key:Int){
                val intent=Intent(context,BoomWidget::class.java).setAction(QuickControls.MEDIA).putExtra("key",key)
                v.setOnClickPendingIntent(view,PendingIntent.getBroadcast(context,200+key,intent,flags))
            }
            bind(R.id.widget_previous,KeyEvent.KEYCODE_MEDIA_PREVIOUS);bind(R.id.widget_next,KeyEvent.KEYCODE_MEDIA_NEXT)
            bind(R.id.widget_play,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);bind(R.id.widget_inline_play,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            manager.updateAppWidget(id,v)
        }
    }
}
class BoomTile:TileService(){
    private val handler=Handler(Looper.getMainLooper())
    private val poll=object:Runnable{override fun run(){update();handler.postDelayed(this,1000)}}
    override fun onStartListening(){super.onStartListening();handler.removeCallbacks(poll);handler.post(poll)}
    override fun onStopListening(){handler.removeCallbacks(poll);super.onStopListening()}
    override fun onDestroy(){handler.removeCallbacks(poll);super.onDestroy()}
    private fun update(){
        val address=QuickControls.selected(this)
        val (on,pending)=QuickControls.state(this)
        qsTile?.apply{
            state=if(address==null)Tile.STATE_UNAVAILABLE else if(on)Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label="BOOM Control"
            if(Build.VERSION.SDK_INT>=29)subtitle=if(address==null)"Chưa chọn loa" else if(pending){if(on)"Đang bật…" else "Đang tắt…"} else if(on)"Tắt loa" else "Bật loa"
            updateTile()
        }
    }
    override fun onClick(){
        super.onClick()
        if(!QuickControls.request(this)){
            val intent=Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if(Build.VERSION.SDK_INT>=34)startActivityAndCollapse(PendingIntent.getActivity(this,103,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            else startActivityAndCollapse(intent)
        }
        update()
    }
}
