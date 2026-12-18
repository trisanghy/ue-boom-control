package com.trisanghy.ueboomcontrol

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@Suppress("DEPRECATION", "MissingPermission")
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val artworkWorker = Executors.newSingleThreadExecutor()
    private val mediaWorker = Executors.newSingleThreadExecutor()
    private val mediaCommands = Executors.newSingleThreadExecutor()
    private val artworkCache = object:android.util.LruCache<String,Bitmap>(12*1024*1024){override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount}
    private var dashboardHost:FrameLayout?=null
    private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val powerId = UUID.fromString("C6D6DC0D-07F5-47EF-9B59-630622B01FD3")
    private val batteryId = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    private val batteryService = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val prefs by lazy { getSharedPreferences("boom",MODE_PRIVATE) }
    private fun languageCode()=UiLanguage.normalize(prefs.getString(UiLanguage.key,null))
    private fun ui(value:String)=UiLanguage.text(value,languageCode())
    private fun languageMenu(){
        showChoices("Ngôn ngữ ứng dụng",choices=UiLanguage.choices.map{(code,name)->
            Choice(name,selected=languageCode()==code){
                if(languageCode()!=code){
                    prefs.edit().putString(UiLanguage.key,code).apply()
                    val offset=settingsScroll?.scrollY ?: 0
                    settingsDialog?.dismiss()
                    render();settings(offset)
                }
            }
        })
    }
    private val adapter get() = getSystemService(BluetoothManager::class.java).adapter
    private val audio get() = getSystemService(AudioManager::class.java)
    private data class Finish(val id:String,val name:String,val fabric:Int,val cap:Int)
    private val finishes by lazy {
        val array=org.json.JSONArray(assets.open("speakers/catalog.json").bufferedReader().use { it.readText() })
        (0 until array.length()).map { i ->
            val item=array.getJSONObject(i)
            Finish(item.getString("id"),item.getString("name"),
                android.graphics.Color.parseColor("#"+item.getString("fabric")),
                android.graphics.Color.parseColor("#"+item.getString("cap")))
        }.also { check(it.size==20) }
    }
    private var finishId="tropical"
    private val finish get()=finishes.firstOrNull{it.id==finishId} ?: finishes.first()
    private fun mix(a:Int,b:Int,f:Float):Int=Color.rgb(
        (Color.red(a)*(1-f)+Color.red(b)*f).roundToInt(),
        (Color.green(a)*(1-f)+Color.green(b)*f).roundToInt(),
        (Color.blue(a)*(1-f)+Color.blue(b)*f).roundToInt())
    private val accent get()=mix(finish.fabric,Color.WHITE,0.56f)
    private fun softened(color:Int):Int {
        if(finish.id !in listOf("love","sunset","berry-pink","ultraviolet"))return color
        val gray=(Color.red(color)*0.2126+Color.green(color)*0.7152+Color.blue(color)*0.0722).roundToInt()
        return mix(color,Color.rgb(gray,gray,gray),0.25f)
    }
    private val themeFabric get()=softened(finish.fabric)
    private val themeCap get()=softened(finish.cap)
    private fun chromeColor(rgb:Int):Int {
        fun channel(v:Int)=(255*0.075+v*0.26).roundToInt()
        return Color.rgb(channel(Color.red(rgb)),channel(Color.green(rgb)),channel(Color.blue(rgb)))
    }
    private fun translucent(rgb:Int,alpha:Float)= (rgb and 0x00ffffff) or ((alpha*255).roundToInt().coerceIn(0,255) shl 24)
    private lateinit var backdropRoot:FrameLayout
    private lateinit var backdropArt:ImageView
    private lateinit var coverArt:ImageView
    private var coverBitmap:Bitmap?=null
    private var coverIdentity:String?=null
    private lateinit var backdropTint:View
    private lateinit var backdropTop:View
    private lateinit var heroPanel:LinearLayout
    private var backdropDimmed:Boolean?=null
    private var backdropKey=""
    private var backdropBitmap:Bitmap?=null
    // Original Mac themedBackground at a676ab1d125a. The blurred image is
    // precomputed by prepare-artwork.py; no per-frame bitmap processing.
    private fun updateBackdrop(dimmed:Boolean){
        if(!::backdropRoot.isInitialized || backdropDimmed==dimmed)return
        backdropDimmed=dimmed
        val fabric=if(dimmed)0xff505050.toInt() else lastTrackTint?.let{mix(themeFabric,it,0.45f)} ?: themeFabric
        val cap=if(dimmed)0xff303030.toInt() else lastTrackTint?.let{mix(themeCap,it,0.24f)} ?: themeCap
        val dark=if(dimmed)0xff111111.toInt() else 0xff111115.toInt()
        val chrome=chromeColor(fabric)
        backdropRoot.setBackgroundColor(dark)
        backdropTint.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(translucent(fabric,0.62f),translucent(cap,0.38f),0x1f000000))
        backdropArt.colorFilter=if(dimmed)artDimFilter else null
        backdropTop.background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(chrome,translucent(chrome,0f)))
        if(immersive && prefs.getBoolean("hideSystemBars",false)){window.statusBarColor=Color.TRANSPARENT;window.navigationBarColor=Color.TRANSPARENT}
        else{window.statusBarColor=chrome;window.navigationBarColor=dark}
        heroPanel.background=if(immersive)null else GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(translucent(fabric,if(dimmed)0.15f else 0.23f),translucent(fabric,0.14f),0x06ffffff)).apply{cornerRadius=dp(12).toFloat();setStroke(dp(1),0x1affffff)}
    }
    private val base get()=mix(themeFabric,0xff151720.toInt(),0.84f)
    private val surface get()=mix(themeFabric,0xff20222b.toInt(),0.88f)
    private val controlColor get()=mix(themeFabric,0xff32343f.toInt(),0.82f)
    private val originalArtwork by lazy{OriginalArtwork(this)}
    private var cachedPreviewId=""
    private var cachedPreview:Bitmap?=null
    private var artworkGeneration=0
    private var artworkPendingId:String?=null
    private val labArtwork by lazy{LabArtwork(this)}
    private var labArtCode=-1
    private var labBitmap:Bitmap?=null
    private var labImporting=false
    private var labArtGeneration=0
    private fun wantedLabArtwork():Int? {
        if(!labAutoColor())return null
        val code=deviceKey("lab.color.")?.let{prefs.getInt(it,-1)} ?: -1
        return code.takeIf{labArtwork.has(it)}
    }
    private fun requestOriginalArtwork(){
        val local=wantedLabArtwork()
        val token=++labArtGeneration
        if(local!=null){
            if(labArtCode==local && labBitmap!=null){if(::speakerArt.isInitialized)speakerArt.setImageBitmap(labBitmap);return}
            artworkWorker.execute{
                val bitmap=runCatching{labArtwork.load(local)}.getOrNull()
                main.post{
                    if(!destroyed && token==labArtGeneration && wantedLabArtwork()==local && bitmap!=null && ::speakerArt.isInitialized){
                        labArtCode=local;labBitmap=bitmap;speakerArt.setImageBitmap(bitmap);sync()
                    }
                }
            }
            return
        }
        labArtCode=-1;labBitmap=null
        val selected=finish.id
        originalArtwork.load(selected){bitmap->
            if(!destroyed && finish.id==selected && wantedLabArtwork()==null && ::speakerArt.isInitialized){
                speakerArt.setImageBitmap(bitmap);artFrame.post{if(!destroyed && finish.id==selected)layoutHotspots(artFrame)}
            }
        }
    }
    private fun loadAsset(id:String,suffix:String):Bitmap? {
        val key=id+suffix
        artworkCache.get(key)?.let{return it}
        val bitmap=runCatching{assets.open("speakers/"+key+".png").use{BitmapFactory.decodeStream(it)}}.getOrNull()
        if(bitmap!=null)artworkCache.put(key,bitmap)
        return bitmap
    }
    private fun speakerBitmap(id:String,thumb:Boolean=false):Bitmap? {
        if(thumb)return artworkCache.get(id+"-thumb")
        if(labArtCode==wantedLabArtwork() && labBitmap!=null)return labBitmap
        originalArtwork.current(id)?.let{return it}
        if(cachedPreviewId==id && cachedPreview!=null)return cachedPreview
        return artworkCache.get(id) ?: artworkCache.get(id+"-thumb")
    }
    private fun loadDashboardArtwork(){
        val id=finish.id
        if(backdropKey!=id)artworkCache.get(id+"-backdrop")?.let{crossfadeImage(backdropArt,it)}
        if(artworkPendingId==id)return
        if(cachedPreviewId==id && backdropKey==id){artworkGeneration++;artworkPendingId=null;crossfadeImage(backdropArt,backdropBitmap);return}
        artworkPendingId=id
        val token=++artworkGeneration
        artworkWorker.execute{
            val preview=loadAsset(id,"");val backdrop=loadAsset(id,"-backdrop")
            preview?.prepareToDraw();backdrop?.prepareToDraw()
            main.post{
                if(destroyed || token!=artworkGeneration)return@post
                artworkPendingId=null;if(id!=finish.id)return@post
                cachedPreviewId=id;cachedPreview=preview;backdropKey=id;backdropBitmap=backdrop
                crossfadeImage(backdropArt,backdrop);refreshDialogTheme()
                if(originalArtwork.current(id)==null && wantedLabArtwork()==null){speakerArt.setImageBitmap(preview);artFrame.post{if(!destroyed && id==finish.id)layoutHotspots(artFrame)}}
            }
        }
    }
    private fun ensureDashboardRoot(){
        if(dashboardHost!=null)return
        backdropRoot=FrameLayout(this);backdropTint=View(this)
        backdropArt=ImageView(this).apply{scaleType=ImageView.ScaleType.CENTER_CROP;alpha=0.35f;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        backdropTop=View(this)
        backdropRoot.addView(backdropTint,FrameLayout.LayoutParams(-1,-1))
        backdropRoot.addView(backdropArt,FrameLayout.LayoutParams(-1,-1))
        coverArt=ImageView(this).apply{scaleType=ImageView.ScaleType.CENTER_CROP;alpha=0.57f;visibility=View.GONE;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        backdropRoot.addView(coverArt,FrameLayout.LayoutParams(-1,-1))
        backdropRoot.addView(View(this).apply{background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0x40000000,0x24000000))},FrameLayout.LayoutParams(-1,-1))
        backdropRoot.addView(backdropTop,FrameLayout.LayoutParams(-1,dp(140),Gravity.TOP))
        dashboardHost=FrameLayout(this).also{backdropRoot.addView(it,FrameLayout.LayoutParams(-1,-1))}
        backdropRoot.setOnApplyWindowInsetsListener{_,insets->
            val hide=immersive && prefs.getBoolean("hideSystemBars",false)
            val cutout=if(hide && Build.VERSION.SDK_INT>=28)insets.displayCutout else null
            // Only inset the interactive content; the artwork and background always fill the window.
            dashboardHost?.setPadding(cutout?.safeInsetLeft ?: 0,cutout?.safeInsetTop ?: 0,cutout?.safeInsetRight ?: 0,cutout?.safeInsetBottom ?: 0)
            insets
        }
        setContentView(backdropRoot)
    }
    private fun attachDashboard(view:View){
        dashboardHost?.let{host->host.removeAllViews();host.addView(view,FrameLayout.LayoutParams(-1,-1))}
    }
    private var classic: BluetoothDevice? = null
    @Volatile private var socket: BluetoothSocket? = null
    private var busy = false
    private var lastDetail = "Chọn loa đã ghép đôi để bắt đầu."
    private var bleDevice: BluetoothDevice? = null
    private var pendingWake = false
    private val desiredVolume=java.util.concurrent.atomic.AtomicInteger(-1)
    private var draggingVolume=false
    private var liveVolume=false
    private var soundRequest:Boolean?=null
    private lateinit var soundStatus:TextView
    private var soundButtons=mutableListOf<Button>()
    private var pendingBattery=false
    private var liveScheduled=false
    private var foreground=false
    private var powerRequestedOff=false
    private var activePower: Boolean?=null
    private val sizeOptions=listOf(100,125,135,150,170)
    private val speakerPercent get()=prefs.getInt("speakerImagePercent",if(prefs.getBoolean("largeSpeaker",true))125 else 100).let{if(it in sizeOptions)it else 125}
    private var powerEpoch=0
    private var offRequestedAt=0L
    private var lastVolumeEvidenceAt=0L
    private var powerCooldownUntil=0L
    private val micMonitor by lazy{MicMonitor(this)}
    private var micButton:Button?=null
    private var micStateLabel:TextView?=null
    private var micPermissionPending=false
    private var micStartOnResume=false
    private var micState=0
    private var micMessage=""
    private fun updateMicState(state:Int,message:String){
        val changed=micState!=state
        micState=state;micMessage=message
        micButton?.let{b->
            icon(b,if(state==0)"mic" else "mic_off",if(state==0)Color.WHITE else accent,24)
            b.background=SmoothCircle(if(state==0)0x20ffffff else translucent(accent,0.28f))
            b.contentDescription=if(state==0)"Bật micro" else "Tắt micro"
            (b as? VectorButton)?.setLoading(state==1,accent)
            if(changed && b.isAttachedToWindow && android.animation.ValueAnimator.areAnimatorsEnabled()){
                b.animate().cancel();b.scaleX=0.94f;b.scaleY=0.94f
                b.animate().scaleX(1f).scaleY(1f).setDuration(180)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
        }
        micStateLabel?.text=ui(when(state){1->"Đang kết nối mic…";2->"● Micro đang bật";else->message})
        if(message.isNotEmpty())feedback(message)
    }
    private fun stopMic(message:String=""){
        micPermissionPending=false;micStartOnResume=false;micMonitor.stop();updateMicState(0,message)
    }
    private fun toggleMic(){
        if(micState!=0){stopMic();return}
        if(micPermissionPending || !foreground || !immersive)return
        val selected=classic
        if(selected==null || !routedToSpeaker()){updateMicState(0,"Kết nối loa Bluetooth trước");return}
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            micPermissionPending=true;requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),43);return
        }
        val address=runCatching{selected.address}.getOrNull() ?: return
        stopMusicMotion();updateMicState(1,"")
        micMonitor.start(address){state,message->if(!destroyed)updateMicState(state,message)}
    }
    private fun applyFullscreen(){
        val hide=immersive && prefs.getBoolean("hideSystemBars",false)
        if(Build.VERSION.SDK_INT>=28){
            val attrs=window.attributes
            val mode=if(!hide)WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                else if(Build.VERSION.SDK_INT>=30)WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if(attrs.layoutInDisplayCutoutMode!=mode){attrs.layoutInDisplayCutoutMode=mode;window.attributes=attrs}
        }
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if(hide)chromeColor(themeFabric) else base))
        if(Build.VERSION.SDK_INT>=29){
            window.isStatusBarContrastEnforced=!hide
            window.isNavigationBarContrastEnforced=!hide
        }
        if(Build.VERSION.SDK_INT>=30){
            window.setDecorFitsSystemWindows(!hide)
            window.insetsController?.let{controller->
                controller.systemBarsBehavior=WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if(hide)controller.hide(WindowInsets.Type.systemBars()) else controller.show(WindowInsets.Type.systemBars())
            }
        }else{
            window.decorView.systemUiVisibility=if(hide)(View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE) else 0
        }
        if(hide){window.statusBarColor=Color.TRANSPARENT;window.navigationBarColor=Color.TRANSPARENT}
        else{window.statusBarColor=chromeColor(themeFabric);window.navigationBarColor=base}
        if(::backdropRoot.isInitialized)backdropRoot.requestApplyInsets()
    }
    override fun onWindowFocusChanged(hasFocus:Boolean){super.onWindowFocusChanged(hasFocus);if(hasFocus)applyFullscreen()}
    private var a2dpProfile:BluetoothA2dp?=null
    private var a2dpRequestedAt=0L
    private val a2dpListener=object:BluetoothProfile.ServiceListener{
        override fun onServiceConnected(profile:Int,proxy:BluetoothProfile){
            if(profile!=BluetoothProfile.A2DP)return
            main.post{
                if(destroyed){runCatching{adapter?.closeProfileProxy(profile,proxy)};return@post}
                a2dpProfile=proxy as? BluetoothA2dp
                a2dpRequestedAt=0L;routeChanged()
            }
        }
        override fun onServiceDisconnected(profile:Int){
            if(profile==BluetoothProfile.A2DP)main.post{a2dpProfile=null;a2dpRequestedAt=0L;routeCheckedAt=0L;if(!destroyed)routeChanged()}
        }
    }
    private fun ensureA2dpProfile(){
        if(destroyed || a2dpProfile!=null)return
        if(Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)return
        val now=SystemClock.elapsedRealtime()
        if(a2dpRequestedAt!=0L && now-a2dpRequestedAt<15000L)return
        a2dpRequestedAt=now
        runCatching{adapter?.takeIf{it.isEnabled}?.getProfileProxy(this,a2dpListener,BluetoothProfile.A2DP)}
    }
    private var a2dpReceiverRegistered=false
    private val a2dpReceiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){
            if(intent?.action!=BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)return
            val device=intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            if(!LabAutoSelection.same(device?.address,classic?.address))return
            bleTrace("A2DP state="+intent.getIntExtra(BluetoothProfile.EXTRA_STATE,-1))
            routeCheckedAt=0L
            routeChanged()
        }
    }
    private var routeCheckedAt=0L
    private var routeAddress:String?=null
    private var routeConnected=false
    private fun routedToSpeaker():Boolean {
        val selected=classic ?: return false
        val address=selected.address
        val now=SystemClock.elapsedRealtime()
        if(routeAddress!=address || routeCheckedAt==0L || now-routeCheckedAt>=1000){
            routeAddress=address;routeCheckedAt=now
            if(foreground)ensureA2dpProfile()
            val profileConnected=runCatching{a2dpProfile?.getConnectionState(selected)==BluetoothProfile.STATE_CONNECTED}.getOrDefault(false)
            val outputConnected=Build.VERSION.SDK_INT>=28 && runCatching{audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any{it.type==android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(address,true)}}.getOrDefault(false)
            routeConnected=profileConnected || outputConnected
        }
        return routeConnected
    }
    private val routeCallback=object:android.media.AudioDeviceCallback(){
        override fun onAudioDevicesAdded(added:Array<out android.media.AudioDeviceInfo>){routeChanged()}
        override fun onAudioDevicesRemoved(removed:Array<out android.media.AudioDeviceInfo>){routeChanged()}
    }
    // The media route and the proprietary RFCOMM volume are different sources.
    // Never mark Android's stream index as a confirmed speaker hardware reading.
    private data class RoutedLevel(val address:String,val index:Int,val maximum:Int){
        val normalized:Int get()=RoutedVolumePolicy.normalize(index,maximum)
    }
    private val mediaAttributes=android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private fun activeMediaAddress():String?{
        if(Build.VERSION.SDK_INT<33)return null
        return runCatching{
            val outputs=audio.getAudioDevicesForAttributes(mediaAttributes)
            val output=outputs.singleOrNull()
            output?.takeIf{it.type==android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP}?.address?.takeIf{it.isNotBlank()}
        }.getOrNull()
    }
    private fun routedLevel():RoutedLevel?{
        val address=classic?.address ?: return null
        if(powerRequestedOff || activePower!=null || queuedPower!=null || !address.equals(activeMediaAddress(),true))return null
        return runCatching{
            if(audio.isVolumeFixed || audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)!=0)return@runCatching null
            val max=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val index=if(audio.isStreamMute(AudioManager.STREAM_MUSIC))0 else audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            if(max>0 && index in 0..max)RoutedLevel(address,index,max) else null
        }.getOrNull()
    }
    private var routedMuteRestore=mutableMapOf<String,Int>()
    private fun knownVolume():Int?=volume.takeIf{volumeVerified} ?: routedLevel()?.normalized
    private fun applyRoutedTarget(target:Int):Boolean{
        if(volumeVerified || !foreground || ScheduleService.running || (busy && !passiveVolumeSocket) || liveVolume)return false
        val route=routedLevel() ?: return false
        val index=RoutedVolumePolicy.index(target,route.maximum)
        if(!route.address.equals(activeMediaAddress(),true))return false
        return runCatching{
            if(passiveVolumeSocket){recoveryEpoch++;runCatching{socket?.close()}}
            if(route.index>0 && index==0)routedMuteRestore[route.address]=route.normalized
            if(index!=route.index)audio.setStreamVolume(AudioManager.STREAM_MUSIC,index,0)
            desiredVolume.set(-1)
            if(!draggingVolume)sync()
            true
        }.getOrDefault(false)
    }
    private var recoveryRoute=false
    private var recoveryAddress:String?=null
    private var recoveryFailures=0
    private var recoveryDueAt=0L
    private var passiveVolumeSocket=false
    private var batteryRetryAfter=0L
    @Volatile private var recoveryEpoch=0
    // Owned exclusively by the serialized RFCOMM worker. Once an initial
    // read succeeds, the transaction may contain writes and must not replay.
    private var initialVolumeConfirmed=false
    private fun resetVolumeRecovery(){
        recoveryFailures=0;recoveryDueAt=SystemClock.elapsedRealtime()+500L
        recoveryAddress=classic?.address;recoveryRoute=routedToSpeaker()
    }
    private fun autoVolumeRecovery(){
        if(observationPriority())return
        if(labHciCapture)return
        if(labEqDialog?.isShowing==true)return
        if(magicSession!=null)return
        if(labQueuedAction!=null)return
        if(destroyed || !foreground || classic==null)return
        val address=classic?.address
        val connected=routedToSpeaker()
        if(recoveryAddress!=address || connected!=recoveryRoute){
            if(connected)volumeVerified=false
            resetVolumeRecovery()
        }
        if(volumeVerified || powerRequestedOff || connectionBusy() || scanCallback!=null || scanDialog!=null ||
            desiredVolume.get()>=0 || pendingRelative!=0 || queuedMute || activePower!=null || wakeRequestedAt!=0L)return
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED))return
        if(Build.VERSION.SDK_INT<31 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return
        if(adapter?.isEnabled!=true)return
        val now=SystemClock.elapsedRealtime()
        if(now<recoveryDueAt || !VolumeRecoveryPolicy.shouldProbe(recoveryFailures,connected))return
        if(!connected && autoBattery())return
        direct("Đọc âm lượng",passive=true){readVolume(it)}
    }
    private fun routeChanged(){
        val wasConnected=routeConnected && routeAddress==classic?.address
        routeCheckedAt=0
        if(!destroyed && foreground && ::powerButton.isInitialized){
            if(classic==null)autoSelectClassic()
            val connected=routedToSpeaker()
            if(wasConnected && !connected){invalidateSoundState();volumeVerified=false;lastVolumeEvidenceAt=0;resetVolumeRecovery()}
            if(connected && !recoveryRoute){if(wakeRequestedAt==0L)volumeVerified=false;resetVolumeRecovery();lastBatteryAttempt=0;batteryRetryAfter=0;if(wakeRequestedAt!=0L){if(!busy && !gattBusy)scheduleWakeRead(powerEpoch,700L)}else main.postDelayed({autoVolumeRecovery();if(!busy && !gattBusy)autoBattery()},200L)}
            if(micState!=0 && !connected)stopMic("Đã mất kết nối loa.")
            sync();QuickControls.refresh(this)
        }
    }

    private fun freshVolumeEvidence()=volumeVerified && PowerPolicy.fresh(lastVolumeEvidenceAt,SystemClock.elapsedRealtime())
    private fun wantsOff()=PowerPolicy.confirmedConnected(powerRequestedOff,routedToSpeaker() || freshVolumeEvidence())
    private fun waitingForWake()=PowerPolicy.awaitingWake(wakeRequestedAt,SystemClock.elapsedRealtime(),PowerPolicy.wakeComplete(routedToSpeaker(),freshVolumeEvidence()))
    private var offRouteSeen=false
    private var offDisconnectedAt=0L
    private var offSettled=false
    private fun waitingForOff()=powerRequestedOff && !offSettled && PowerPolicy.fresh(offRequestedAt,SystemClock.elapsedRealtime())
    private fun powerLoading()=activePower!=null || queuedPower!=null || waitingForWake() || waitingForOff()
    private val wakeUiPoll=object:Runnable{
        override fun run(){if(!destroyed && foreground && ::powerButton.isInitialized)sync()}
    }
    private fun scheduleWakeUi(){
        main.removeCallbacks(wakeUiPoll)
        if(foreground && powerLoading())main.postDelayed(wakeUiPoll,350)
    }
    private fun powerReady()=!ScheduleService.running && activePower==null && queuedPower==null && scanDialog==null && scanCallback==null && !waitingForWake() && !waitingForOff() && SystemClock.elapsedRealtime()>=powerCooldownUntil
    private fun canInterruptWakeForOff()=PowerPolicy.interruptWakeForOff(wakeRequestedAt,SystemClock.elapsedRealtime(),
        activePower!=null || queuedPower!=null,waitingForOff(),scanDialog!=null || scanCallback!=null,ScheduleService.running)
    private fun userPowerReady()=powerReady() || canInterruptWakeForOff()
    private fun expirePowerEvidence(){
        val now=SystemClock.elapsedRealtime()
        if(wakeRequestedAt!=0L){
            if(PowerPolicy.wakeComplete(routedToSpeaker(),freshVolumeEvidence())){wakeRequestedAt=0;wakeReconnectNeeded=false;cancelWakeProbe();feedback("Đã kết nối âm thanh và điều khiển loa.")}
            else if(!PowerPolicy.fresh(wakeRequestedAt,now) || wakeProbeAttempts>=PowerPolicy.WAKE_READ_LIMIT && !busy && !gattBusy){
                wakeRequestedAt=0;cancelWakeProbe();wakeReconnectNeeded=true
                bleTrace("Wake recovery exhausted; audio="+routedToSpeaker())
                feedback(if(routedToSpeaker())"Đã kết nối âm thanh · chưa kết nối điều khiển." else if(freshVolumeEvidence())"Đã nối điều khiển · chưa nối âm thanh Bluetooth." else "Đã gửi bật · chạm trạng thái để kết nối lại Bluetooth.",8000L)
            }
        }
        if(PowerPolicy.reconnectedAfterOff(powerRequestedOff,offSettled,offRouteSeen,offDisconnectedAt,routedToSpeaker())){
            powerRequestedOff=false;offRequestedAt=0;offRouteSeen=false;offDisconnectedAt=0;offSettled=false
            lastBatteryAttempt=0;batteryRetryAfter=0;resetVolumeRecovery()
            feedback("Loa đã kết nối lại.")
        }
        if(powerRequestedOff && !offSettled){
            val connected=routedToSpeaker()
            if(connected){offRouteSeen=true;offDisconnectedAt=0}
            else if(offRouteSeen && offDisconnectedAt==0L)offDisconnectedAt=now
            if(PowerPolicy.offRouteSettled(offRouteSeen,connected,offDisconnectedAt,now)){
                offSettled=true
                feedback("Loa đã ngắt kết nối Bluetooth.")
            }else if(!PowerPolicy.fresh(offRequestedAt,now)){
                offSettled=true;feedback("Chưa xác nhận loa đã tắt.")
            }
        }
        if(powerRequestedOff && !PowerPolicy.fresh(offRequestedAt,now)){powerRequestedOff=false;offRequestedAt=0;offRouteSeen=false;offDisconnectedAt=0;offSettled=false}
    }
    private fun recordPowerSent(on:Boolean){
        val now=SystemClock.elapsedRealtime()
        val token=++powerEpoch
        invalidateSoundState()
        cancelWakeProbe();wakeProbeAttempts=0;wakeReconnectNeeded=false
        volumeVerified=false;lastVolumeEvidenceAt=0
        powerRequestedOff=!on;offRequestedAt=if(on)0 else now
        offSettled=false;offDisconnectedAt=0;offRouteSeen=!on && (offRouteSeen || routedToSpeaker())
        wakeRequestedAt=if(on)now else 0
        powerCooldownUntil=now+1500
        if(!on)volume=null
        if(on){lastBatteryAttempt=0;batteryRetryAfter=0;resetVolumeRecovery()}
        main.postDelayed({if(!destroyed && powerEpoch==token)sync()},1600)
        main.postDelayed({if(!destroyed && powerEpoch==token)sync()},12100)
        main.postDelayed({if(!destroyed && powerEpoch==token){expirePowerEvidence();sync()}},45100)
        if(on){
            scheduleWakeRead(token,PowerPolicy.wakeRetryDelay(0));armManualWakeFallback(15000L)
            main.postDelayed({if(!destroyed && foreground && powerEpoch==token && !routedToSpeaker() && !powerRequestedOff)observeConnection(false)},2000L)
        }else manualWakeGeneration++
    }
    private var wakeProbeAttempts=0
    private var wakeReconnectNeeded=false
    private var wakeProbeTask:Runnable?=null
    private fun cancelWakeProbe(){
        wakeProbeTask?.let{main.removeCallbacks(it)}
        wakeProbeTask=null
    }
    private fun scheduleWakeRead(token:Int,delay:Long=PowerPolicy.wakeRetryDelay(0)){
        cancelWakeProbe()
        if(destroyed || !foreground || token!=powerEpoch || wakeProbeAttempts>=PowerPolicy.WAKE_READ_LIMIT || !PowerPolicy.fresh(wakeRequestedAt,SystemClock.elapsedRealtime()))return
        val selected=classic ?: return
        val work=Runnable{
            wakeProbeTask=null
            if(destroyed || classic!=selected || token!=powerEpoch)return@Runnable
            val blocked=observationPriority() || busy || gattBusy || activePower!=null || queuedPower!=null || scanDialog!=null || scanCallback!=null || ScheduleService.running || LabLedService.inFlight || labHciCapture
            when(PowerPolicy.wakeProbe(wakeRequestedAt,SystemClock.elapsedRealtime(),PowerPolicy.wakeComplete(routedToSpeaker(),freshVolumeEvidence()),foreground,wakeProbeAttempts,blocked)){
                PowerPolicy.WakeProbe.STOP->return@Runnable
                PowerPolicy.WakeProbe.WAIT->{scheduleWakeRead(token,700L);return@Runnable}
                PowerPolicy.WakeProbe.READ->Unit
            }
            val permitted=if(Build.VERSION.SDK_INT>=31)checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED else checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
            if(!permitted || adapter?.isEnabled!=true)return@Runnable
            wakeProbeAttempts++
            // Android 16 cannot request all Classic profiles like macOS openConnection().
            // Mac-first approximation: explicitly open the bonded SPP socket and keep
            // the Classic link briefly alive for OS audio auto-reconnection.
            // Only then use the existing LAB.104 bounded readback fallback.
            val macFirst=PowerPolicy.wakeClassicFirst(wakeProbeAttempts)
            val profile=a2dpProfile
            val epoch=recoveryEpoch
            bleTrace("Wake "+(if(macFirst)"Classic-first" else "readback fallback")+" "+wakeProbeAttempts+"/"+PowerPolicy.WAKE_READ_LIMIT+" audio="+routedToSpeaker())
            direct("Đọc âm lượng",passive=true,testTimeoutSeconds=if(macFirst)8 else 5,onTransportFailure={reason->bleTrace("Wake control: "+reason)},completion={
                if(!destroyed && classic==selected && token==powerEpoch && wakeRequestedAt!=0L){
                    routeCheckedAt=0L
                    if(!PowerPolicy.wakeComplete(routedToSpeaker(),freshVolumeEvidence()))scheduleWakeRead(token,PowerPolicy.wakeRetryDelay(wakeProbeAttempts))
                }
            }){socket->
                val result=readVolume(socket)
                if(macFirst){
                    val until=SystemClock.elapsedRealtime()+2200L
                    while(epoch==recoveryEpoch && SystemClock.elapsedRealtime()<until &&
                        runCatching{profile?.getConnectionState(selected)!=BluetoothProfile.STATE_CONNECTED}.getOrDefault(false)){
                        Thread.sleep(150L)
                    }
                }
                result
            }
        }
        wakeProbeTask=work;main.postDelayed(work,delay)
    }
    private val holdStops=mutableListOf<()->Unit>()
    private fun stopHolds(){holdStops.toList().forEach{it()}}
    private val artDimFilter=ColorMatrixColorFilter(ColorMatrix().apply{setSaturation(0f)})
    private var wakeRequestedAt=0L
    private fun recoverWakeConnection(){
        if(observationPriority())return
        val selected=classic ?: return
        if(destroyed || !foreground || selected.bondState!=BluetoothDevice.BOND_BONDED)return
        if(busy || gattBusy || activePower!=null || queuedPower!=null || ScheduleService.running || LabLedService.inFlight){
            feedback("Bluetooth đang bận. Thử lại sau.");return
        }
        stopMagic();cancelWakeProbe()
        recoveryEpoch++;val token=++powerEpoch
        powerRequestedOff=false;offRequestedAt=0;offSettled=false
        wakeRequestedAt=SystemClock.elapsedRealtime();wakeProbeAttempts=0;wakeReconnectNeeded=false
        resetVolumeRecovery()
        scheduleWakeRead(token)
        main.postDelayed({if(!destroyed && powerEpoch==token)sync()},45100L)
        sync()
    }
    private data class ConnectionSample(val owner:String,val at:Long,val proof:LabPassiveBeacon.Observation?,val flags:Int?)
    private var connectionSample:ConnectionSample?=null
    private var observationProfileOwner:String?=null
    // Keep a bounded, local report history. Raw payloads only for the selected
    // or verified speaker; never collect nearby unrelated device identifiers.
    private val connectionReports=ArrayDeque<String>()
    private fun addConnectionReport(report:String){
        if(connectionReports.size>=8)connectionReports.removeFirst()
        connectionReports.addLast(report)
    }
    private fun copyConnectionReport(){
        val report=(listOf("BOOM Control LAB 0.4.35-lab.122 | Connection observation",observationComparison())+connectionReports.toList()).joinToString("\n\n")
        val clipboard=getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("BOOM LAB connection log",report))
        Toast.makeText(this,ui("Đã sao chép log đầy đủ."),Toast.LENGTH_SHORT).show()
    }
    private fun observationError(message:String,manual:Boolean){
        if(!manual)return
        addConnectionReport("Time: "+System.currentTimeMillis()+"\n"+message)
        showChoices("Kiểm tra kết nối loa",message,listOf(
            Choice("Sao chép log đầy đủ"){copyConnectionReport()},
            Choice("Thử kiểm tra lại"){withPermission{queueConnectionObservation()}},
            Choice("Mở Bluetooth hệ thống"){openSystemBluetooth()}
        ))
    }
    private var observationLocal:LabConnectionObservation.Profile?=null
    private var observationRemote:LabConnectionObservation.Profile?=null
    private var observationIdle:LabConnectionObservation.Profile?=null
    private fun observationComparison():String{
        val local=observationLocal
        val remote=observationRemote
        val idle=observationIdle
        fun count(p:LabConnectionObservation.Profile?)=p?.count?.toString() ?: "—"
        fun positions(p:List<Int>)=p.joinToString(", "){"b"+it}.ifBlank{"không có"}
        return "Mẫu Android / máy khác / không kết nối: "+count(local)+" / "+count(remote)+" / "+count(idle)+
            (if(local!=null && remote!=null)"\nByte khác Android–máy khác: "+positions(local.differences(remote)) else "")+
            (if(remote!=null && idle!=null)"\nByte khác máy khác–rảnh: "+positions(remote.differences(idle)) else "")+
            (if(local!=null && remote!=null && idle!=null)"\nỨng viên cờ kết nối (chưa xác minh): "+positions(local.candidates(remote,idle)) else "")
    }
    private var connectionScan:ScanCallback?=null
    private var connectionScanner:BluetoothLeScanner?=null
    private data class PendingConnectionObservation(val owner:String,val started:Long)
    private var pendingConnectionObservation:PendingConnectionObservation?=null
    private fun observationPriority()=pendingConnectionObservation!=null || connectionScan!=null
    private fun observationBlocked()=busy || gattBusy || activePower!=null || queuedPower!=null || liveVolume || ScheduleService.running || LabLedService.inFlight || scanCallback!=null || scanDialog!=null || labHciCapture || magicSession!=null || labQueuedAction!=null || labControlStress!=null
    private fun queueConnectionObservation(){
        if(destroyed || !foreground || connectionScan!=null || pendingConnectionObservation!=null)return
        val target=classic?.address ?: return
        val pending=PendingConnectionObservation(target,SystemClock.elapsedRealtime())
        pendingConnectionObservation=pending
        // Manual observation preempts all queued app commands. Do not pretend
        // a submitted physical write can be recalled, or clear busy before its worker exits.
        cancelWakeProbe();manualWakeGeneration++;wakeRequestedAt=0;wakeReconnectNeeded=false
        powerEpoch++
        queuedPower=null;desiredVolume.set(-1);pendingRelative=0;queuedMute=false
        volumeRevision++;main.removeCallbacks(liveStart);liveScheduled=false;stopHolds()
        labQueuedAction=null;labQueuedAddress=null
        labVoiceWaitToken++;labVoiceWaiting=false;labVoiceStop?.invoke()
        labLedManualTest?.set(false);labStopLedRhythm()
        magicTapFinish("Ưu tiên kiểm tra kết nối");stopMagic()
        labStopProgress();labProbeStop();labControlStressStop()
        // An active stress rename can require restoration. Let its bounded
        // cleanup finish rather than leave the speaker name changed.
        if(labControlStress==null){
            recoveryEpoch++
            runCatching{socket?.close()}
            if(gatt!=null || gattBusy){
                if(bleSubmitted)bleTrace("Observation: prior power write may have been delivered")
                closeGatt();activePower=null;pendingWake=false;pendingBattery=false;bleSubmitted=false
                labIdentityTarget=null;labBatteryProbe=false
            }
        }
        val oldScan=scanDialog
        stopScan();scanDialog=null;oldScan?.dismiss()
        feedback("Đã hủy hàng đợi · ưu tiên kiểm tra kết nối.",20000L)
        sync()
        pollConnectionObservation(pending)
    }
    private fun pollConnectionObservation(pending:PendingConnectionObservation){
        if(pendingConnectionObservation!==pending)return
        if(destroyed || !foreground || classic?.address!=pending.owner){stopConnectionObservation();return}
        if(!observationBlocked()){
            pendingConnectionObservation=null
            observeConnection(true)
            return
        }
        if(SystemClock.elapsedRealtime()-pending.started>=20000L){
            pendingConnectionObservation=null
            observationError("Chưa thể kiểm tra: thao tác Bluetooth chưa kết thúc. Không gửi lệnh nguồn. busy=$busy gattBusy=$gattBusy activePower=$activePower queuedPower=$queuedPower liveVolume=$liveVolume schedule="+ScheduleService.running+" led="+LabLedService.inFlight+" magic="+(magicSession!=null)+" scan="+(scanCallback!=null)+" stress="+(labControlStress!=null),true)
            return
        }
        main.postDelayed({pollConnectionObservation(pending)},250L)
    }
    private fun stopConnectionObservation(){
        pendingConnectionObservation=null
        val cb=connectionScan;connectionScan=null
        if(cb!=null)runCatching{connectionScanner?.stopScan(cb)}
        connectionScanner=null
    }
    private fun observedConnection():LabConnectionObservation.State{
        val selected=classic ?: return LabConnectionObservation.State.UNKNOWN
        val sample=connectionSample?.takeIf{it.owner==selected.address && LabPassiveBeacon.fresh(it.at,SystemClock.elapsedRealtime())}
        val disconnected=runCatching{a2dpProfile?.getConnectionState(selected)==BluetoothProfile.STATE_DISCONNECTED}.getOrDefault(false)
        return LabConnectionObservation.state(routedToSpeaker(),disconnected,sample?.proof)
    }
    private fun observeConnection(manual:Boolean,attempt:Int=0){
        if(destroyed || !foreground)return
        val selected=classic ?: return
        if(connectionScan!=null || pendingConnectionObservation!=null)return
        if(observationBlocked()){
            if(!manual && attempt<4)main.postDelayed({if(classic==selected && wakeRequestedAt>0 && !powerRequestedOff)observeConnection(false,attempt+1)},1000L)
            else if(manual)queueConnectionObservation()
            return
        }
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED))return
        if(Build.VERSION.SDK_INT<31 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return
        val sc=runCatching{adapter.bluetoothLeScanner}.getOrNull() ?: run{observationError("Không có Bluetooth LE scanner.",manual);return}
        val model=labCachedCode(selected.address)?.let{LabIdentity.lookup(it)?.model}
        val bound=linkedBle()?.address
        val batteryBound=batteryLinkedBle()?.address
        val scanMs=if(manual)15000L else 5000L
        val extended=manual && runCatching{adapter.isLeExtendedAdvertisingSupported}.getOrDefault(false)
        val fe61Id=android.os.ParcelUuid.fromString("0000fe61-0000-1000-8000-00805f9b34fb")
        val flagsSeen=linkedSetOf<Int>()
        val rawLayouts=linkedSetOf<String>()
        val profile=LabConnectionObservation.Profile()
        val started=SystemClock.elapsedRealtime()
        val wallTime=System.currentTimeMillis()
        val packets=mutableListOf<String>()
        val unknownLayouts=linkedMapOf<String,Int>()
        var totalPackets=0
        var unmatchedFe61=0
        var manufacturer0003Count=0
        var serviceDataFe61Count=0
        var withoutRecord=0
        var exactRadioCount=0
        var firstMatchedAt:Long?=null
        var omittedPackets=0
        val a2dpStart=runCatching{a2dpProfile?.getConnectionState(selected)}.getOrNull()
        val localAtStart=routedToSpeaker()
        var routeChangedDuringScan=false
        connectionSample=null
        if(observationProfileOwner!=selected.address){
            observationProfileOwner=selected.address;observationLocal=null;observationRemote=null;observationIdle=null;connectionReports.clear()
        }
        var seen=0
        var verifiedCount=0
        val wakeToken=manualWakeGeneration
        if(manual)feedback("Đang quét BLE trong 15 giây…",15500L)
        val cb=object:ScanCallback(){
            override fun onScanResult(type:Int,result:ScanResult){main.post{
                if(connectionScan!==this || destroyed || !foreground || classic!=selected)return@post
                totalPackets++
                val rec=result.scanRecord ?: run{withoutRecord++;return@post}
                val advertisedFe61=rec.serviceUuids.orEmpty().contains(fe61Id)
                val serviceDataFe61=rec.getServiceData(fe61Id)
                val fe61=advertisedFe61 || serviceDataFe61!=null
                val data=rec.getManufacturerSpecificData(0x0003)
                if(data!=null)manufacturer0003Count++
                if(serviceDataFe61!=null)serviceDataFe61Count++
                val proof=LabPassiveBeacon.decode(data,fe61,selected.address,model)
                val flags=LabConnectionObservation.boom3Flags(data,fe61,selected.address,model)
                val exact=LabAutoSelection.same(result.device.address,selected.address) || LabAutoSelection.same(result.device.address,bound) || LabAutoSelection.same(result.device.address,batteryBound)
                if(exact)exactRadioCount++
                if(!exact && proof==null && flags==null){
                    if(fe61)unmatchedFe61++
                    if(fe61 || data!=null){
                        val layout="FE61="+fe61+", FE61_data_len="+(serviceDataFe61?.size ?: 0)+", manufacturer0003_len="+(data?.size ?: 0)
                        if(unknownLayouts.containsKey(layout) || unknownLayouts.size<16)unknownLayouts[layout]=(unknownLayouts[layout] ?: 0)+1
                    }
                    return@post
                }
                seen++
                if(firstMatchedAt==null)firstMatchedAt=SystemClock.elapsedRealtime()-started
                if(manual){
                    if(packets.size<160){
                        val hex=data?.joinToString(" "){String.format(java.util.Locale.US,"%02X",it.toInt() and 255)} ?: "—"
                        packets.add("t="+(SystemClock.elapsedRealtime()-started)+"ms RSSI="+result.rssi+" connectable="+result.isConnectable+" FE61="+fe61+" exact="+exact+" len="+(data?.size ?: 0)+" legacy="+result.isLegacy+" sid="+result.advertisingSid+" manufacturer0003="+hex+" FE61_data="+(serviceDataFe61?.joinToString(" "){String.format(java.util.Locale.US,"%02X",it.toInt() and 255)} ?: "—"))
                    }else omittedPackets++
                }
                if(routedToSpeaker()!=localAtStart)routeChangedDuringScan=true
                if(manual && exact && model=="BOOM 3" && fe61 && data?.size==32)profile.add(data)
                // Diagnostic only: matching known radio, no raw identifiers or full payloads.
                if(exact && data!=null && rawLayouts.size<12){
                    val byte4=data.getOrNull(4)?.let{String.format(java.util.Locale.US,"%02X",it.toInt() and 255)} ?: "?"
                    rawLayouts.add("len="+data.size+", b4="+byte4+", FE61="+fe61)
                }
                if(flags!=null)flagsSeen.add(flags)
                if(proof!=null){verifiedCount++;connectionSample=ConnectionSample(selected.address,SystemClock.elapsedRealtime(),proof,null)}
                else if(flags!=null)connectionSample=ConnectionSample(selected.address,SystemClock.elapsedRealtime(),null,flags)
            }}
            override fun onScanFailed(code:Int){main.post{
                if(connectionScan!==this)return@post
                stopConnectionObservation()
                bleTrace("Connection observation scan failed: "+code)
                observationError("Scan failed: "+code+"; total="+totalPackets+" matched="+seen+" unmatched_FE61="+unmatchedFe61,manual)
            }}
        }
        connectionScan=cb;connectionScanner=sc
        try{
            val settings=ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES).setReportDelay(0).setLegacy(!extended).build()
            sc.startScan(null,settings,cb)
        }
        catch(e:Exception){stopConnectionObservation();observationError("Không quét được BLE: "+e.javaClass.simpleName,manual);return}
        main.postDelayed({
            if(connectionScan!==cb)return@postDelayed
            stopConnectionObservation()
            if(destroyed || !foreground || classic!=selected)return@postDelayed
            val raw=flagsSeen.joinToString(","){String.format(java.util.Locale.US,"0x%02X",it)}
            val state=observedConnection()
            val a2dpEnd=runCatching{a2dpProfile?.getConnectionState(selected)}.getOrNull()
            val diagnostics="Model: "+(model ?: "chưa xác định")+" · "+seen+"/"+totalPackets+" gói BLE khớp · FE61 chưa khớp: "+unmatchedFe61+" · cờ: "+raw.ifBlank{"chưa có"}+" · 0x0003: "+rawLayouts.joinToString(" / ").ifBlank{"chưa thấy"}
            bleTrace("Connection observation: model="+(model ?: "unknown")+" packets="+seen+" verified="+verifiedCount+" flags="+raw+" local="+routedToSpeaker()+" state="+state)
            if(manual){
                val message=when(state){
                    LabConnectionObservation.State.LOCAL->"Loa đã kết nối âm thanh với máy này."
                    LabConnectionObservation.State.OTHER_LIKELY->"Quảng bá báo có kết nối âm thanh; máy này chưa kết nối. Có thể loa đang nối máy khác."
                    LabConnectionObservation.State.AUDIO_UNCONFIRMED->"Loa báo có kết nối âm thanh; chưa xác định được máy."
                    LabConnectionObservation.State.AWAKE_NO_AUDIO->"Quảng bá báo loa đang bật, chưa nối âm thanh."
                    LabConnectionObservation.State.STANDBY_REPORTED->"Quảng bá báo trạng thái standby."
                    LabConnectionObservation.State.UNKNOWN->if(raw.isNotEmpty())"BOOM 3: byte trạng thái "+raw+" · chưa xác minh ý nghĩa." else "Chưa xác định được trạng thái loa."
                }
                feedback(message,8000L)
                val usable=profile.count>=3 && !routeChangedDuringScan && localAtStart==routedToSpeaker()
                if(usable && localAtStart)observationLocal=profile
                addConnectionReport("Time="+wallTime+" duration_ms="+(SystemClock.elapsedRealtime()-started)+" firmware="+(labCachedInfo(selected.address,"firmware") ?: "unknown")+
                    "\n"+diagnostics+"\nstate="+state+" local_start="+localAtStart+" local_end="+routedToSpeaker()+" A2DP_start="+a2dpStart+" A2DP_end="+a2dpEnd+" changed="+routeChangedDuringScan+
                    "\nscan_legacy_only="+(!extended)+" neverForLocation=true exact_radio="+exactRadioCount+" manufacturer0003_all="+manufacturer0003Count+" FE61_service_data_all="+serviceDataFe61Count+" no_record="+withoutRecord+" first_match_ms="+firstMatchedAt+" bound_known="+(bound!=null)+" battery_bound_known="+(batteryBound!=null)+
                    "\nmatched_32="+profile.count+" verified="+verifiedCount+" unknown_layout_counts="+unknownLayouts+" omitted="+omittedPackets+
                    "\n"+packets.joinToString("\n"))
                fun results(){
                    if(destroyed || !foreground || classic!=selected)return
                    val choices=mutableListOf(
                        Choice("Sao chép log đầy đủ"){copyConnectionReport();results()},
                        Choice("Thử kiểm tra lại"){withPermission{queueConnectionObservation()}},
                        Choice("Mở Bluetooth hệ thống"){openSystemBluetooth()}
                    )
                    if(usable && !localAtStart && !routedToSpeaker()){
                        choices.add(Choice("Lưu mẫu: loa đang nối máy khác"){observationRemote=profile;addConnectionReport("User label: OTHER, scan="+wallTime);results()})
                        choices.add(Choice("Lưu mẫu: loa bật, không nối máy nào"){observationIdle=profile;addConnectionReport("User label: IDLE, scan="+wallTime);results()})
                    }
                    choices.add(Choice("Xóa mẫu đối chiếu"){observationLocal=null;observationRemote=null;observationIdle=null;connectionReports.clear();feedback("Đã xóa mẫu đối chiếu.")})
                    showChoices("Kiểm tra kết nối loa",message+"\n"+diagnostics+"\n"+observationComparison()+
                        (if(routeChangedDuringScan)"\nKết nối đổi giữa lúc đo; không lưu mẫu." else ""),choices)
                }
                results()
            }
            sync()
            if(!manual && verifiedCount>=2 && state==LabConnectionObservation.State.OTHER_LIKELY && wakeToken==manualWakeGeneration && !powerRequestedOff && activePower==null && queuedPower==null && !busy && !gattBusy){
                feedback("Loa có thể đang kết nối máy khác. Chọn loa trong Bluetooth.")
                openSystemBluetooth()
            }
        },scanMs)
    }
    private var bluetoothSettingsReturn=false
    private var firstBluetoothSetup=false
    private var manualWakeGeneration=0L
    private fun openSystemBluetooth(){
        if(destroyed || !foreground)return
        manualWakeGeneration++
        bluetoothSettingsReturn=true
        runCatching{startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))}.onFailure{
            bluetoothSettingsReturn=false
            feedback("Không mở được cài đặt Bluetooth.")
        }
    }
    private fun handleBluetoothResume(){
        if(bluetoothSettingsReturn){
            bluetoothSettingsReturn=false
            main.post{
                if(!destroyed && foreground)withPermission{
                    autoSelectClassic();routeChanged()
                }
            }
        }else if(firstBluetoothSetup){
            firstBluetoothSetup=false
            prefs.edit().putBoolean("systemBluetoothSetupShown",true).apply()
            main.post{
                if(!destroyed && foreground && !routedToSpeaker())openSystemBluetooth()
            }
        }
    }
    private fun armManualWakeFallback(delay:Long){
        if(!foreground)return
        val target=classic?.address ?: return
        val token=++manualWakeGeneration
        main.postDelayed({
            if(!destroyed && foreground && token==manualWakeGeneration && classic?.address==target && !routedToSpeaker() && activePower!=false && queuedPower!=false){
                feedback("Chưa kết nối âm thanh. Chọn loa trong Bluetooth.")
                openSystemBluetooth()
            }
        },delay)
    }
    private fun wakeReconnectMenu(){
        if(classic==null)return
        showChoices("Kết nối lại loa","Loa có thể đã bật nhưng chưa kết nối với điện thoại này. Không cần xóa ghép đôi.",listOf(
            Choice("Thử lại điều khiển","Đọc lại từ loa, không gửi lệnh bật lần nữa"){recoverWakeConnection()},
            Choice("Kết nối âm thanh Bluetooth","Chọn đúng loa đã ghép đôi rồi quay lại app"){
                runCatching{startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))}
            }
        ))
    }
    private var pinUpdated=0L
    private var lastBatteryAttempt=0L
    private var queuedPower:Boolean?=null
    private var pendingRelative=0
    private var queuedMute=false
    private lateinit var speakerArt:ImageView
    private lateinit var artPlus:View
    private lateinit var artMinus:View
    private val batteryPoll=object:Runnable { override fun run(){ if(destroyed || !foreground)return;sync();if(!labMaybeIdentify())autoBattery();main.postDelayed(this,15000) } }
    private val liveStart=Runnable { liveScheduled=false;startLiveVolume() }
    private var volume: Int? = null
    private var lastNonzero: Int? = null
    private var volumeVerified = false
    private var gatt: BluetoothGatt? = null
    private var power: BluetoothGattCharacteristic? = null
    private var battery: BluetoothGattCharacteristic? = null
    private var gattBusy = false
    private var batteryValue: Int? = null
    private val batteryWorker=Executors.newSingleThreadExecutor()
    private val batteryHistory by lazy{BatteryHistory(this)}
    private var batteryDialog:AlertDialog?=null
    private var batteryBody:LinearLayout?=null
    private fun batteryVoltageText(latest:BatterySample?,now:Long):String{
        val v=latest?.voltageMv?.let{LabBatteryPresentation.reportedVoltage(it)}
        return if(v==null) "Điện áp pin: — V"
            else "Điện áp pin: "+v+" · loa báo"+if(now-latest!!.at>120000L)" · số đo cũ" else ""
    }
    private fun trialCapacity(address:String):Int?{
        val design=labCachedCode(address)?.let{LabIdentity.lookup(it)?.model}?.let{LabBatteryHealth.design(it)} ?: return null
        val key="lab.batteryMeasured."+address
        val measured=prefs.getInt(key,0)
        return if(prefs.getInt(key+".design",0)==design.mah && measured in 100..50000)measured else design.mah
    }
    private fun batteryCapacityText(capacity:Int?,percent:Int?):String{
        if(capacity==null || percent==null || percent !in 0..100)return "Dung lượng pin còn lại: — mAh"
        return "Dung lượng còn lại: "+(capacity*percent/100.0).roundToInt()+" mAh (ước tính)"
    }
    private fun trialCacheKey(address:String)="lab.trialDischarge."+address
    private fun readTrialCache(address:String,capacity:Int,now:Long):BatteryAnalytics.TrialSnapshot?{
        val key=trialCacheKey(address)
        fun d(field:String)=java.lang.Double.longBitsToDouble(prefs.getLong(key+"."+field,0L))
        val value=BatteryAnalytics.TrialSnapshot(d("average"),d("hours"),d("remaining"),prefs.getLong(key+".at",0L),prefs.getInt(key+".percent",-1),prefs.getInt(key+".capacity",0))
        return BatteryAnalytics.validTrialSnapshot(value,now,capacity)
    }
    private fun saveTrialCache(address:String,value:BatteryAnalytics.TrialSnapshot){
        val key=trialCacheKey(address)
        if(prefs.getLong(key+".at",0L)>value.at)return
        prefs.edit().putLong(key+".average",java.lang.Double.doubleToLongBits(value.average))
            .putLong(key+".hours",java.lang.Double.doubleToLongBits(value.hours))
            .putLong(key+".remaining",java.lang.Double.doubleToLongBits(value.remainingMah))
            .putLong(key+".at",value.at).putInt(key+".percent",value.percent)
            .putInt(key+".capacity",value.capacityMah).apply()
    }
    private fun storePairedBattery(address:String,raw:String,at:Long,mode:Int,level:Int):Boolean{
        if(destroyed || classic?.address!=address)return false
        val packet=LabDiagnostics.unhex(raw)?.let{LabDiagnostics.charging(it)} ?: return false
        val voltage=LabBatteryPresentation.voltageMv(packet.voltageRaw) ?: return false
        if(packet.chargeRaw !in 0..100)return false
        prefs.edit().putString("lab.info.chargingRaw."+address,raw)
            .putLong("lab.infoAt.chargingRaw."+address,at).apply()
        batteryValue=packet.chargeRaw;pinUpdated=SystemClock.elapsedRealtime();batteryRetryAfter=0L
        val plugged=if(labCachedCode(address)?.let{LabIdentity.lookup(it)?.model}=="BOOM 3" && labCachedInfo(address,"firmware")=="1.4.38")LabBatteryPresentation.observedState(packet.flags)?.plugged else null
        recordBatterySample(packet.chargeRaw,voltage,packet.currentRaw,at,mode,level,plugged)
        refreshScheduleService()
        return true
    }
    // A single ChargingInfo response contains both SOC and voltage. Use it for
    // supported connected speakers; BLE remains the fallback and never supplies fake volts.
    private fun readPairedBattery(device:BluetoothDevice):Boolean{
        val address=device.address
        if(!foreground || destroyed || classic!=device || !labTestRouteReady() ||
            labCachedCode(address)?.let{LabIdentity.canRename(it)}!=true ||
            (labRemoteEnabled(address) && (batteryDialog?.isShowing!=true || labRemoteBusy || (labRemoteQueueAddress==address && labRemoteQueueCount>0))) || labControlStress!=null || labProbeRun!=null ||
            labProbeInFlight || labLogRunning || labProgressRemoteActive || labQueuedAction!=null ||
            magicSession!=null || micState!=0 || connectionBusy() || !powerReady() ||
            desiredVolume.get()>=0 || pendingRelative!=0 || queuedMute || draggingVolume || mediaDragging)return false
        val mode=batteryMode();val level=if(volumeVerified)volume ?: -1 else -1
        val epoch=recoveryEpoch
        var raw:String?=null;var at=0L
        lastBatteryAttempt=SystemClock.elapsedRealtime()
        direct("Ghi dữ liệu pin",passive=true,completion={
            if(!destroyed && classic==device && epoch==recoveryEpoch && foreground){
                val ok=raw?.let{storePairedBattery(address,it,at,mode,level)}==true
                if(!ok && !connectionBusy() && labQueuedAction==null && desiredVolume.get()<0 && !powerRequestedOff){
                    val ble=batteryLinkedBle() ?: device
                    connectBle(ble,BleTask.BATTERY)
                }
            }
        }){socket->
            raw=LabDiagnostics.read(socket.inputStream,socket.outputStream,"chargingRaw")
            at=System.currentTimeMillis()
            null
        }
        return true
    }
    private var batteryViewToken=0L
    private var batteryRangeHours=24
    private var batteryViewport=BatteryTimeViewport()
    private var batteryViewportAddress:String?=null
    private fun batteryMode():Int{
        if(!routedToSpeaker())return -1
        if(micState==2)return 2
        val state=mediaSnapshot.state?.state
        return if(state==PlaybackState.STATE_PLAYING || audio.isMusicActive)1
            else if(mediaSnapshot.granted && state in listOf(PlaybackState.STATE_PAUSED,PlaybackState.STATE_STOPPED))0 else -1
    }
    private fun recordBatterySample(percent:Int,voltageMv:Int?=null,currentRaw:Int?=null,at:Long=System.currentTimeMillis(),mode:Int=batteryMode(),level:Int=if(volumeVerified)volume ?: -1 else -1,plugged:Boolean?=null){
        val address=classic?.address ?: return
        if(plugged!=null)lowBatteryPlugged=plugged
        val sample=BatterySample(at,percent,mode,level,voltageMv,currentRaw,plugged)
        val capacity=trialCapacity(address)
        prefs.edit().putLong("lastObservedBatteryAt."+address,sample.at).apply()
        batteryWorker.execute{
            runCatching{
                batteryHistory.add(address,sample)
                if(capacity!=null && sample.plugged==false && sample.currentRaw?.let{it>0}==true){
                    val recent=batteryHistory.read(address,at,at-390000L)
                    val trial=BatteryAnalytics.trialDischarge(recent,capacity,percent,at)
                    BatteryAnalytics.trialSnapshot(trial,at,percent,capacity)?.let{saveTrialCache(address,it)}
                }
            }.onFailure{android.util.Log.e("BOOM","Battery history write",it)}
            main.post{if(!destroyed && batteryDialog?.isShowing==true && classic?.address==address)refreshBatteryDashboard()}
        }
    }
    private fun batteryDashboard(){
        if(batteryDialog?.isShowing==true)return
        if(classic==null){showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Quản lý pin")).setMessage(ui("Chọn loa để bắt đầu ghi lịch sử pin.")).setPositiveButton(ui("Chọn loa")){_,_->choose()}.setNegativeButton(ui("Đóng"),null).create());return}
        val body=column().apply{setPadding(dp(16),dp(8),dp(16),dp(12))}
        val scroll=ScrollView(this).apply{addView(body);isVerticalScrollBarEnabled=false}
        val dialog=AlertDialog.Builder(this).setTitle(ui("Quản lý pin")).setView(scroll).setNegativeButton(ui("Đóng"),null).setPositiveButton(ui("Đọc pin"),null).create()
        batteryViewport=BatteryTimeViewport();batteryViewportAddress=classic?.address
        batteryBody=body;batteryDialog=dialog
        showThemedDialog(dialog){batteryViewToken++;batteryBody=null;batteryDialog=null}
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            classic?.let{announceDashboardBattery(it,dialog,false)}
        }
        refreshBatteryDashboard()
        if(prefs.getBoolean("voiceOnBatteryDashboard",true)){
            classic?.let{announceDashboardBattery(it,dialog,true)}
        }else autoBattery()
    }
    // One announcement per opening, not on periodic chart redraws.
    private fun announceDashboardBattery(device:BluetoothDevice,dialog:AlertDialog,automatic:Boolean){
        val deadline=SystemClock.elapsedRealtime()+10000L
        val task=object:Runnable{
            override fun run(){
                if(destroyed || !foreground || classic!=device || batteryDialog!==dialog || !dialog.isShowing)return
                if(automatic && !prefs.getBoolean("voiceOnBatteryDashboard",true))return
                if(connectionBusy() || labQueuedAction!=null || waitingForOff() || scanDialog!=null || scanCallback!=null){
                    if(SystemClock.elapsedRealtime()<deadline)main.postDelayed(this,150L)
                    else feedback("Bluetooth đang bận; bấm Đọc pin để thử lại.")
                    return
                }
                speakerCommand("Loa đọc pin",Protocol.announceBattery)
                // Native voice reads the speaker's own SOC; refresh the chart separately.
                if(!labVietnamese(device.address))main.postDelayed({
                    if(!destroyed && foreground && classic==device && batteryDialog===dialog && dialog.isShowing)autoBattery()
                },2500L)
            }
        }
        main.post(task)
    }
    private var labBatch:LabBatchStatus?=null
    private var labBatchAddress:String?=null
    private var labBatchDialog:AlertDialog?=null
    private var labBatchSummary:TextView?=null
    private var labBatchCurrent:TextView?=null
    private var labBatchDetails:TextView?=null
    private var labBatchBar:ProgressBar?=null
    private var labBatchStop:Button?=null
    private var labBatchRows:List<TextView> = emptyList()
    private var labBatchScroll:ScrollView?=null
    private var labBatchFocus=-1
    // Only server-confirmed rows or a successful GitHub upload receipt count as done.
    private fun labMergeAbReceipts(address:String,batch:LabBatchStatus):LabBatchStatus{
        if(!batch.id.startsWith("volumeab-") || batch.steps.isEmpty())return batch
        val steps=batch.steps.map{step->
            if(step.status!="waiting")step else{
                val receipt=prefs.getString("lab.ab.receipt."+address+"."+step.id,null)
                val status=receipt?.substringBefore(':')
                if(status in listOf("ok","failed"))step.copy(status=status!!,durationMs=receipt?.substringAfter(':')?.toLongOrNull()?.takeIf{it>=0}) else step
            }
        }
        val done=steps.count{it.status!="waiting"};val ok=steps.count{it.status=="ok"}
        return batch.copy(done=done,ok=ok,failed=done-ok,steps=steps,
            finished=if(done==batch.total)batch.finished ?: System.currentTimeMillis().coerceAtLeast(batch.started) else null)
    }
    private fun labAcceptBatch(address:String,status:LabBatchStatus){
        val changed=labBatchAddress!=address || labBatch?.id!=status.id
        val layoutChanged=!changed && labBatch?.steps?.map{it.id}!=status.steps.map{it.id}
        val reopen=layoutChanged && labBatchDialog?.isShowing==true
        if(!changed && (labBatch?.done ?: 0)>status.done)return
        if(changed || layoutChanged){
            labBatchDialog?.dismiss()
            labProgressDialog?.dismiss()
        }
        labBatch=status;labBatchAddress=address
        if(reopen && foreground && labRemoteEnabled(address))labShowBatch()
        labUpdateBatch()
    }
    private fun labShowBatch(){
        val batch=labBatch ?: return
        val address=labBatchAddress ?: return
        if(destroyed || !foreground || classic?.address!=address || labBatchDialog?.isShowing==true)return
        val body=column().apply{setPadding(dp(18),dp(10),dp(18),dp(12))}
        body.addBlock(label(if(batch.id.startsWith("volumeab-"))"So sánh A/B âm lượng" else "Kiểm thử chức năng",18f,Color.WHITE,true),0)
        body.addBlock(label("GitHub · "+batch.total+" bước",11f,accent),4)
        val summary=label("",15f,Color.WHITE,true);body.addBlock(summary,10)
        val bar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
            max=100;progressTintList=android.content.res.ColorStateList.valueOf(accent)
        }
        body.addView(bar,LinearLayout.LayoutParams(-1,dp(12)).apply{topMargin=dp(5)})
        val current=label("",13f,Color.WHITE,true);body.addBlock(current,8)
        val details=label("",12f,0xffb6c7ca.toInt());body.addBlock(details,8)
        val list=column()
        labBatchRows=batch.steps.map{step->label(step.name,11f,Color.WHITE).also{list.addBlock(it,6)}}
        val scroll=ScrollView(this).apply{isFillViewport=false;addView(list)}
        labBatchScroll=scroll;labBatchFocus=-1
        if(batch.steps.isNotEmpty())body.addView(scroll,LinearLayout.LayoutParams(-1,dp(210)).apply{topMargin=dp(5)})
        val actions=row()
        val stop=button("Dừng"){labSetTestMode(address,false);labRefreshTestSettings()}
        actions.addView(stop,LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(button("Ẩn"){labBatchDialog?.dismiss()},LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(8)})
        body.addBlock(actions,10)
        val dialog=AlertDialog.Builder(this).setView(body).create()
        dialog.setCanceledOnTouchOutside(false)
        labBatchDialog=dialog;labBatchSummary=summary;labBatchCurrent=current
        labBatchDetails=details;labBatchBar=bar;labBatchStop=stop
        showThemedDialog(dialog,onDismiss={
            if(labBatchDialog===dialog){
                labBatchDialog=null;labBatchSummary=null;labBatchCurrent=null
                labBatchDetails=null;labBatchBar=null;labBatchStop=null
                labBatchRows=emptyList();labBatchScroll=null;labBatchFocus=-1
            }
        })
        labUpdateBatch()
    }
    private fun labUpdateBatch(){
        val batch=labBatch ?: return
        val address=labBatchAddress ?: return
        if(labBatchDialog?.isShowing!=true || classic?.address!=address)return
        val now=System.currentTimeMillis()
        val p=labProgress?.takeIf{it.address==address && it.source.startsWith("GitHub")}
        val active=p?.active ?: -1
        val pending=prefs.getString("lab.git.result."+address,null)!=null
        val elapsed=LabTestProgress.clock(((batch.finished ?: minOf(now,batch.deadline))-batch.started).coerceAtLeast(0L))
        labBatchSummary?.text="${batch.done}/${batch.total} · ${batch.percent}% · Tổng $elapsed"
        labBatchBar?.progress=batch.percent
        labBatchCurrent?.text=when{
            batch.complete->"Hoàn tất đợt kiểm thử"
            !labRemoteEnabled(address)->"Đã dừng chế độ test"
            batch.expired(now)->"Đợt kiểm thử đã hết hạn"
            active>=0 && p!=null->"Đang chạy · "+p.steps[active].name+
                "\nThời gian bước: "+LabTestProgress.clock(p.steps[active].duration(SystemClock.elapsedRealtime()) ?: 0L)
            pending->"Đã đo xong · đang gửi kết quả"
            labRemoteSuiteAddress==address->"Đang kiểm tra giao thức nâng cao"
            else->"Chờ bước tiếp theo / đồng bộ GitHub"
        }
        labBatchDetails?.text=(if(batch.complete)"Hoàn tất" else "Đã xác nhận")+" · "+batch.ok+" đạt, "+batch.failed+" lỗi / dừng"
        val runningId=if(active>=0)p?.source?.removePrefix("GitHub · ") else null
        val pendingId=prefs.getString("lab.git.result."+address+".id",null)
        for((i,step) in batch.steps.withIndex()){
            val v=labBatchRows.getOrNull(i) ?: continue
            val running=step.status=="waiting" && step.id==runningId
            val sending=step.status=="waiting" && step.id==pendingId
            val status=when{running->"Đang chạy";sending->"Đang gửi";step.status=="ok"->"Đạt";step.status=="failed"->"Lỗi";step.status=="stopped"->"Đã dừng";else->"Chờ"}
            val duration=if(running && p!=null) p.total(SystemClock.elapsedRealtime()) else step.durationMs
            val time=duration?.let{" · "+LabTestProgress.clock(it)} ?: if(step.status!="waiting")" · —" else ""
            v.text="${i+1}. ${step.name}\n    $status$time"
            v.setTextColor(when{running || sending->accent;step.status=="ok"->0xffa7d8b2.toInt();step.status=="failed"->0xfff0a6a6.toInt();else->0xffc0c9cd.toInt()})
        }
        val focus=batch.steps.indexOfFirst{it.id==runningId || it.id==pendingId}.takeIf{it>=0} ?: batch.steps.indexOfFirst{it.status=="waiting"}.takeIf{it>=0} ?: batch.steps.lastIndex
        if(focus>=0 && focus>labBatchFocus){
            labBatchFocus=focus
            val scroll=labBatchScroll;val v=labBatchRows.getOrNull(focus)
            if(scroll!=null && v!=null)scroll.post{if(labBatchScroll===scroll)scroll.smoothScrollTo(0,(v.top-dp(50)).coerceAtLeast(0))}
        }
        labBatchStop?.isEnabled=labRemoteEnabled(address) && !batch.complete
    }

    private var labProgress:LabTestProgress?=null
    private var labProgressDialog:AlertDialog?=null
    private var labProgressSummary:TextView?=null
    private var labProgressCurrent:TextView?=null
    private var labProgressBar:ProgressBar?=null
    private var labProgressRows:List<TextView> = emptyList()
    private var labProgressStopButton:Button?=null
    private var labProgressRemoteActive=false
    @Volatile private var labProgressRemoteCancelled=false
    private fun labBeginProgress(address:String,title:String,source:String,names:List<String>):LabTestProgress{
        labProgressDialog?.dismiss()
        val p=LabTestProgress(title,source,address,names,SystemClock.elapsedRealtime())
        labProgress=p
        if(foreground && !destroyed && !source.startsWith("GitHub"))labShowProgress()
        return p
    }
    private fun labStopProgress(){
        val p=labProgress ?: return
        if(p.ended!=null || p.stopping)return
        p.stop(SystemClock.elapsedRealtime())
        if(labControlStress?.address==p.address)labControlStressStop()
        else if(labProbeRun?.address==p.address)labProbeStop()
        else if(labProgressRemoteActive){
            labProgressRemoteCancelled=true
            // Cancel only the active test's passive socket, never a later control command.
            if(passiveVolumeSocket)runCatching{socket?.close()}
        }
        labUpdateProgress()
    }
    private fun labShowProgress(){
        val address=classic?.address
        if(address!=null && labBatchAddress==address && labBatch!=null && (labProgress?.source?.startsWith("GitHub")!=false || labRemoteEnabled(address))){labShowBatch();return}
        val p=labProgress ?: run{feedback("Chưa nhận được bài test. Kiểm tra chế độ test trong Cài đặt.");return}
        if(destroyed || !foreground || classic?.address!=p.address || labProgressDialog?.isShowing==true)return
        val body=column().apply{setPadding(dp(18),dp(10),dp(18),dp(12))}
        body.addBlock(label(p.title,18f,Color.WHITE,true),0)
        body.addBlock(label(p.source,11f,accent),4)
        val summary=label("",15f,Color.WHITE,true)
        body.addBlock(summary,10)
        val bar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
            max=100;progressTintList=android.content.res.ColorStateList.valueOf(accent)
        }
        body.addView(bar,LinearLayout.LayoutParams(-1,dp(12)).apply{topMargin=dp(5)})
        val current=label("",13f,Color.WHITE,true)
        body.addBlock(current,8)
        val list=column()
        val lines=p.steps.map{step->
            label(step.name,11f,Color.WHITE).also{v->list.addBlock(v,6)}
        }
        val scroll=ScrollView(this).apply{isFillViewport=false;addView(list)}
        body.addView(scroll,LinearLayout.LayoutParams(-1,dp(if(p.steps.size>1)210 else 65)).apply{topMargin=dp(5)})
        val actions=row()
        val stop=button("Dừng"){if(p.source.startsWith("GitHub"))labSetTestMode(p.address,false) else labStopProgress();labRefreshTestSettings()}
        actions.addView(stop,LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(button("Ẩn"){labProgressDialog?.dismiss()},LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(8)})
        body.addBlock(actions,10)
        val dialog=AlertDialog.Builder(this).setView(body).create()
        dialog.setCanceledOnTouchOutside(false)
        labProgressDialog=dialog;labProgressSummary=summary;labProgressCurrent=current
        labProgressBar=bar;labProgressRows=lines;labProgressStopButton=stop
        showThemedDialog(dialog,onDismiss={
            if(labProgressDialog===dialog){
                labProgressDialog=null;labProgressSummary=null;labProgressCurrent=null
                labProgressBar=null;labProgressRows=emptyList();labProgressStopButton=null
            }
        })
        labUpdateProgress()
    }
    private fun labUpdateProgress(){
        labUpdateBatch()
        val p=labProgress ?: return
        if(labProgressDialog?.isShowing!=true)return
        val now=SystemClock.elapsedRealtime()
        val elapsed=LabTestProgress.clock(p.total(now))
        val total=p.steps.size
        val ok=p.steps.count{it.status==LabTestProgress.Status.OK}
        val failed=p.steps.count{it.status==LabTestProgress.Status.FAILED}
        labProgressSummary?.text="${p.completed}/$total · ${p.percent}% · Tổng $elapsed"
        labProgressBar?.progress=p.percent
        val active=p.active
        labProgressCurrent?.text=when{
            p.ended!=null->if(p.stopped)"Đã dừng · $ok đạt, $failed lỗi" else "Hoàn tất · $ok đạt, $failed lỗi"
            p.stopping->"Đang dừng bài hiện tại…"
            active>=0->"Bài ${active+1}: "+p.steps[active].name+"\nĐã chạy "+LabTestProgress.clock(p.steps[active].duration(now) ?: 0L)
            else->"Chờ loa sẵn sàng · bài "+(p.completed+1)+"/"+total
        }
        for((i,step) in p.steps.withIndex()){
            val v=labProgressRows.getOrNull(i) ?: continue
            val status=when(step.status){
                LabTestProgress.Status.WAITING->"Chờ"
                LabTestProgress.Status.RUNNING->"Đang chạy"
                LabTestProgress.Status.OK->"Đạt"
                LabTestProgress.Status.FAILED->"Lỗi"
                LabTestProgress.Status.STOPPED->"Đã dừng"
                LabTestProgress.Status.SKIPPED->"Bỏ qua"
            }
            val time=step.duration(now)?.let{" · "+LabTestProgress.clock(it)} ?: ""
            v.text="${i+1}. ${step.name}\n    $status$time"
            v.setTextColor(when(step.status){
                LabTestProgress.Status.RUNNING->accent
                LabTestProgress.Status.OK->0xffa7d8b2.toInt()
                LabTestProgress.Status.FAILED->0xfff0a6a6.toInt()
                else->0xffc0c9cd.toInt()
            })
        }
        labProgressStopButton?.isEnabled=p.ended==null && !p.stopping
    }

    // Local stress suite: never accept a UI value or an unacknowledged write as proof.
    private class LabControlStress(val address:String,val code:Int,val progress:LabTestProgress){
        var index=0
        var phase=0
        var started=0L
        var inFlight=false
        var baseVolume=-1
        var originalName:String?=null
        var taps=0
        var nextTap=0L
        var detail=""
        val details=mutableListOf<String>()
    }
    private var labControlStress:LabControlStress?=null
    private var labControlStressReport=""
    private val labControlStressTick=object:Runnable{
        override fun run(){
            val run=labControlStress ?: return
            labControlStressPoll(run)
            if(labControlStress===run)main.postDelayed(this,180L)
        }
    }
    private fun labControlStressStart(address:String){
        val code=labCachedCode(address)
        if(destroyed || !foreground || classic?.address!=address || code==null || !LabIdentity.canRename(code) ||
            linkedBle()==null || !routedToSpeaker() || !powerReady() || connectionBusy() || labQueuedAction!=null ||
            labRemoteEnabled(address) || labProbeRun!=null || labProbeInFlight || labLogRunning ||
            labProgressRemoteActive || labControlStress!=null || micState!=0){
            feedback("Cần loa BOOM 3/MEGABOOM 3 đã xác minh BLE, đang kết nối âm thanh và không có test khác.");return
        }
        stopMagic()
        val names=mutableListOf("Đọc tên và âm lượng gốc")
        for(i in 1..10){names.add("Vòng $i · tăng 3 lần liên tiếp");names.add("Vòng $i · giảm 3 lần liên tiếp")}
        for(i in 1..10)names.add("Vòng $i · đổi tên và khôi phục tên gốc")
        for(i in 1..10){names.add("Vòng $i · tắt nguồn");names.add("Vòng $i · bật nguồn")}
        val p=labBeginProgress(address,"Stress test nút điều khiển","Kiểm tra trực tiếp",names)
        val run=LabControlStress(address,code,p)
        labControlStress=run
        labControlStressReport=""
        labRefreshScreenPolicy()
        main.removeCallbacks(labControlStressTick);main.post(labControlStressTick)
    }
    private fun labControlStressStop(){
        val run=labControlStress ?: return
        run.progress.stop(SystemClock.elapsedRealtime())
        // No more test writes. A rename already in flight may finish its restoration.
        if(!run.inFlight)labControlStressEnd(run)
        else labUpdateProgress()
    }
    private fun labControlStressEnd(run:LabControlStress){
        if(labControlStress!==run)return
        val now=SystemClock.elapsedRealtime()
        if(run.progress.active>=0)run.progress.finish(run.progress.active,now,false)
        if(run.progress.ended==null)run.progress.stop(now)
        labControlStress=null
        main.removeCallbacks(labControlStressTick)
        labControlStressReport=buildString{
            append("BOOM CONTROL STRESS TEST\n")
            append("Đạt: "+run.progress.steps.count{it.status==LabTestProgress.Status.OK}+"/"+run.progress.steps.size+"\n")
            for((i,step) in run.progress.steps.withIndex()){
                append(step.name+" · "+step.status+" · "+(step.duration(now) ?: 0L)+" ms")
                run.details.getOrNull(i)?.let{append(" · "+it)}
                append('\n')
            }
            append("Nguồn: chỉ xác nhận qua Bluetooth, không phải phép đo nguồn điện vật lý.\n")
            append("Dừng giữa vòng có thể để loa tắt hoặc âm lượng khác ban đầu; nếu khôi phục tên thất bại, kiểm tra tên thật trong Cài đặt.")
        }
        prefs.edit().putString("lab.controlStressReport",labControlStressReport).apply()
        if(!destroyed){labUpdateProgress();labRefreshScreenPolicy();labRefreshTestSettings()}
    }
    private fun labControlStressFinish(run:LabControlStress,ok:Boolean,detail:String){
        if(labControlStress!==run)return
        run.inFlight=false
        run.details.add(detail)
        run.progress.finish(run.index,SystemClock.elapsedRealtime(),ok)
        labUpdateProgress()
        if(!ok || run.progress.stopping || run.progress.ended!=null){
            labControlStressEnd(run);return
        }
        run.index++;run.phase=0;run.taps=0;run.started=0L
    }
    private fun labControlStressPoll(run:LabControlStress){
        if(labControlStress!==run)return
        if(destroyed || !foreground || classic?.address!=run.address || labRemoteEnabled(run.address)){
            labControlStressStop();return
        }
        if(run.progress.stopping){if(!run.inFlight)labControlStressEnd(run);return}
        val now=SystemClock.elapsedRealtime()
        if(run.inFlight)return
        if(run.phase==0){
            if(connectionBusy() || !powerReady() || labQueuedAction!=null || desiredVolume.get()>=0){
                if(run.started==0L)run.started=now
                if(now-run.started>50000L){
                    run.progress.start(run.index,now);labControlStressFinish(run,false,"Loa không sẵn sàng trong 50 giây")
                }
                return
            }
            run.started=now;run.progress.start(run.index,now);labUpdateProgress()
            run.phase=1
            if(run.index==0){
                var original:String?=null
                run.inFlight=true
                direct("Đổi tên thật",passive=true,completion={result->
                    val valid=result!=null && result in 0..6 && original!=null
                    if(valid){run.baseVolume=result!!;run.originalName=original}
                    labControlStressFinish(run,valid,if(valid)"Đã đọc từ loa · mức "+result+"/31" else "Không đọc được tên/âm lượng hoặc âm lượng ban đầu trên 6/31; giảm xuống tối đa 19% rồi thử lại.")
                }){socket->
                    val name=LabIdentity.readName(socket.inputStream,socket.outputStream)
                    LabIdentity.renamePacket(name) // Validate that restoring this name is possible.
                    original=name
                    readVolume(socket)
                }
                return
            }
            if(run.index in 1..20){
                val expected=if(run.index%2==1)run.baseVolume else run.baseVolume+3
                if(!volumeVerified || volume!=expected){labControlStressFinish(run,false,"Âm lượng trước lượt không khớp mức đã xác nhận");return}
                run.nextTap=now
            }else if(run.index in 21..30){
                val original=run.originalName ?: run{labControlStressFinish(run,false,"Chưa đọc tên gốc");return}
                val candidate="BOOM-LAB-"+(run.index-20).toString().padStart(2,'0')+if(original=="BOOM-LAB-"+(run.index-20).toString().padStart(2,'0'))"-T" else ""
                var changed=false
                var restored=false
                run.inFlight=true
                direct("Đổi tên thật",passive=true,completion={
                    if(restored && classic?.address==run.address){
                        prefs.edit().putString("lab.name."+run.address,original).apply()
                        sync();QuickControls.refresh(this)
                    }
                    labControlStressFinish(run,changed && restored,"Đổi tên đọc lại="+changed+"; khôi phục đọc lại="+restored)
                }){socket->
                    val input=socket.inputStream;val output=socket.outputStream
                    if(LabIdentity.readName(input,output)!=original)throw java.io.IOException("Tên hiện tại không khớp tên gốc")
                    try{changed=LabIdentity.rename(input,output,candidate,run.code)==candidate}
                    finally{restored=LabIdentity.rename(input,output,original,run.code)==original}
                    null
                }
                return
            }else{
                val on=run.index%2==0
                if((on && (!powerRequestedOff || routedToSpeaker())) || (!on && !routedToSpeaker())){
                    labControlStressFinish(run,false,"Trạng thái nguồn trước lượt không khớp");return
                }
                requestPower(on)
                return
            }
        }
        if(run.index in 1..20){
            if(now-run.started>35000L){labControlStressFinish(run,false,"Quá thời gian đồng bộ âm lượng");return}
            if(run.taps<3 && now>=run.nextTap){
                adjust(if(run.index%2==1)1 else -1)
                run.taps++;run.nextTap=now+180L
            }
            if(run.taps==3 && now>=run.nextTap && !connectionBusy() && desiredVolume.get()<0 && !liveScheduled){
                val target=if(run.index%2==1)run.baseVolume+3 else run.baseVolume
                run.inFlight=true
                direct("Đọc âm lượng",passive=true,completion={actual->
                    labControlStressFinish(run,actual==target,"Yêu cầu "+target+"/31; đọc lại "+(actual?.toString() ?: "không có")+"/31")
                }){readVolume(it)}
            }
        }else if(run.index>=31){
            expirePowerEvidence()
            val on=run.index%2==0
            val confirmed=if(on)routedToSpeaker() && !powerRequestedOff else
                powerRequestedOff && offSettled && offRouteSeen && offDisconnectedAt>0 && !routedToSpeaker()
            if(confirmed && !connectionBusy() && powerReady()){
                labControlStressFinish(run,true,if(on)"Bluetooth âm thanh kết nối lại" else "Bluetooth âm thanh đã ngắt ổn định")
            }else if(now-run.started>45000L)labControlStressFinish(run,false,"Không xác nhận được trạng thái Bluetooth trong 45 giây")
        }
    }

    private class LabProbeRun(val address:String,val id:Long,val started:Long){
        var progress:LabTestProgress?=null
        var index=0
        var nextAt=started
        var successes=0
        var overlaps=0
        var validPairs=0
        @Volatile var cancelled=false
    }
    private var labProbeRun:LabProbeRun?=null
    private var labProbeInFlight=false
    private var labProbeStatus=""
    private var labProbeStatusAddress:String?=null
    private fun labProbeFile(address:String)=java.io.File(filesDir,labLogFile(address).name.removeSuffix(".tsv")+"-probe.tsv")
    private fun labProbeStop(){
        val run=labProbeRun ?: return
        run.cancelled=true;labProbeRun=null
        run.progress?.stop(SystemClock.elapsedRealtime())
        if(labProbeInFlight && passiveVolumeSocket)runCatching{socket?.close()}
        labUpdateProgress()
        labRefreshScreenPolicy()
        labProbeStatus="Đã dừng · "+run.index+"/10 phép thử hoàn tất"
        if(!destroyed && foreground && batteryDialog?.isShowing==true)refreshBatteryDashboard()
    }
    private fun labProbeStart(address:String,source:String="Kiểm tra trực tiếp"){
        if(labControlStress!=null)return
        if(classic?.address!=address || !labRuntimeAllowed(address) || (!foreground && !source.startsWith("GitHub")) || labProbeRun!=null || labProbeInFlight)return
        if(labCachedCode(address)?.let{LabIdentity.canRename(it)}!=true)return
        if(!routedToSpeaker() && !freshVolumeEvidence()){
            Toast.makeText(this,ui("Hãy kết nối loa trước khi kiểm tra."),Toast.LENGTH_SHORT).show();return
        }
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED)){
            Toast.makeText(this,ui("Cần cấp quyền Bluetooth trước."),Toast.LENGTH_SHORT).show();return
        }
        stopMagic()
        val now=SystemClock.elapsedRealtime()
        val run=LabProbeRun(address,System.currentTimeMillis(),now)
        labProbeRun=run
        run.progress=labBeginProgress(address,"Kiểm tra pin nâng cao",source,LabBatteryProbe.cases.map{LabTestProgress.probeName(it)})
        labRefreshScreenPolicy()
        labProbeStatusAddress=address;labProbeStatus="Chuẩn bị kiểm tra 10 phép thử"
        refreshBatteryDashboard()
        labProbePoll()
    }
    private fun labProbePoll():Boolean{
        val run=labProbeRun ?: return labProbeInFlight
        val device=classic
        val now=SystemClock.elapsedRealtime()
        if(!labRuntimeAllowed(run.address) || device?.address!=run.address || powerRequestedOff || now-run.started>180000L){
            labProbeStop();return labProbeInFlight
        }
        if(labProbeInFlight || now<run.nextAt || connectionBusy() || labLogRunning || magicSession!=null ||
            labQueuedAction!=null || !powerReady() || scanCallback!=null || draggingVolume || mediaDragging || micState!=0 ||
            desiredVolume.get()>=0 || pendingRelative!=0 || queuedMute || !labTestRouteReady())return true
        val case=LabBatteryProbe.cases.getOrNull(run.index) ?: run{labProbeStop();return false}
        val wall=System.currentTimeMillis()
        val startVolume=knownVolume();val mode=batteryMode()
        val active=audio.isMusicActive;val route=routedToSpeaker()
        val annotation=prefs.getString("lab.batteryPlug."+run.address,"unknown")
        val annotationAt=prefs.getLong("lab.batteryPlugAt."+run.address,0L).takeIf{it>0}
        val cached=batteryValue;val age=if(pinUpdated>0)now-pinUpdated else null
        var result:LabBatteryProbe.Result?=null
        labProbeInFlight=true
        val stepIndex=run.index
        run.progress?.start(stepIndex,now)
        labUpdateProgress()
        labProbeStatus="Đang kiểm tra "+(run.index+1)+"/10"
        direct("Kiểm tra giao thức pin",passive=true,completion={
            labProbeInFlight=false
            val r=result
            val first=r?.first;val second=r?.second
            val status=r?.status ?: "not_connected_or_cancelled"
            run.progress?.finish(stepIndex,SystemClock.elapsedRealtime(),status=="ok")
            labUpdateProgress()
            val line=LabBatteryLog.row(listOf(run.id,case.label,case.gapMs,r?.actualGap,wall,startVolume,
                if(classic==device)knownVolume() else null,mode,if(classic==device)batteryMode() else null,
                active,route,annotation,annotationAt,cached,age,first?.tx,first?.txAt,first?.rx,first?.rxAt,first?.latency,first?.ignored?.joinToString(","),
                second?.tx,second?.txAt,second?.rx,second?.rxAt,second?.latency,second?.ignored?.joinToString(","),r?.overlap9,r?.sameSoc,status))
            if(!destroyed){
                if(!run.cancelled && classic?.address==run.address)r?.charging?.let{storePairedBattery(run.address,LabDiagnostics.hex(it),System.currentTimeMillis(),mode,startVolume ?: -1)}
                if(labProbeRun===run){
                    run.index++
                    if(status=="ok")run.successes++
                    r?.overlap9?.let{run.validPairs++;if(it)run.overlaps++}
                    if(run.index==LabBatteryProbe.cases.size){
                        labProbeRun=null
                        labProbeStatus="Hoàn tất: "+run.successes+"/10 thành công · trùng 9 byte "+run.overlaps+"/"+run.validPairs+" cặp"
                    }else{
                        run.nextAt=SystemClock.elapsedRealtime()+1500
                        labProbeStatus="Đã kiểm tra "+run.index+"/10 · chờ lượt tiếp"
                    }
                }
                batteryWorker.execute{
                    val saved=runCatching{LabBatteryLog.append(labProbeFile(run.address),line,labUploadEnabled(run.address) || labUploadPending(run.address).exists())}.isSuccess
                    main.post{
                        if(!destroyed && classic?.address==run.address){
                            if(!saved)labProbeStatus+=" · lỗi lưu nhật ký"
                            if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
                        }
                    }
                }
            }
        }){s->
            if(!run.cancelled)result=LabBatteryProbe.run(case,s.inputStream,s.outputStream,
                {SystemClock.elapsedRealtime()-now},{Thread.sleep(it)},{run.cancelled || Thread.currentThread().isInterrupted})
            null
        }
        return true
    }
    private var labRemoteBusy=false
    private var labRemoteDue=0L
    private var labRemoteQueueCount=0
    private var labRemoteQueueAddress:String?=null
    private val labRemoteInterval=10_000L
    private var labRemoteMessage=""
    private var labRemoteSuiteId:String?=null
    private var labRemoteSuiteAddress:String?=null
    private fun labGitChannel(address:String):String{
        val key="lab.git.channel."+address
        val saved=prefs.getString(key,null)
        if(saved!=null)return saved
        val id=java.util.UUID.randomUUID().toString()
        prefs.edit().putString(key,id).apply()
        return id
    }
    private fun labRemoteEnabled(address:String)=prefs.getBoolean("lab.git.remote."+address,false)
    private fun labBackgroundAllowed(address:String)=!destroyed && labRemoteEnabled(address) &&
        classic?.address==address && LabBackgroundService.activeFor(address)
    private fun labRuntimeAllowed(address:String)=!destroyed && (foreground || labBackgroundAllowed(address))
    private fun labTestRouteReady()=routedToSpeaker() || (foreground && freshVolumeEvidence())
    private fun labStartBackgroundIfEnabled(){
        val address=classic?.address ?: return
        if(foreground && labRemoteEnabled(address) && labUploadConfig()!=null){
            if(!LabBackgroundService.begin(this,address))labRemoteMessage="Không bật được chạy nền · vẫn test khi app mở"
        }
    }
    private fun labCancelActiveBackground(){
        if(labProgressRemoteActive)labStopProgress()
        labProbeStop()
        if(labLogRunning && passiveVolumeSocket)runCatching{socket?.close()}
    }
    private val labBackgroundPoll=object:Runnable{
        override fun run(){
            if(destroyed || foreground)return
            val address=classic?.address ?: return
            if(!labBackgroundAllowed(address)){
                if(labRemoteEnabled(address) && LabBackgroundService.requestedFor(address)){
                    main.postDelayed(this,1000);return
                }
                labCancelActiveBackground()
                LabBackgroundService.end(this@MainActivity,address)
                return
            }
            // Do not run UI recovery, artwork, media commands, scan or power automation here.
            if(!labProbePoll())labLogPoll()
            labRemotePoll()
            labUploadPoll()
            main.postDelayed(this,1000)
        }
    }
    private val labModeListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,key->
        val address=classic?.address
        if(!destroyed && address!=null && key=="lab.git.remote."+address && !labRemoteEnabled(address)){
            labCancelActiveBackground()
            LabBackgroundService.end(this,address)
            labUpdateBatch()
        }
    }

    private fun labRemoteResult(address:String,id:String,status:String,details:String){
        val key="lab.git.result."+address
        val body="BOOM_TEST_RESULT_V1\nid="+id+"\nstatus="+status+"\nepoch_ms="+System.currentTimeMillis()+"\n"+labUploadHeader(address)+"\n"+details
        // commit synchronously: claimed tasks are not replayed after a crash.
        prefs.edit().putString(key,body).putString(key+".id",id).remove("lab.git.claim."+address).commit()
        labRemoteMessage="Bài test "+id+": "+status
        labRemoteDue=0
        if(!destroyed && batteryDialog?.isShowing==true)refreshBatteryDashboard()
    }
    // Only the explicitly selected audio route and an unambiguous existing media session.
    // No launch of an app, no global key broadcast, no track names sent to GitHub.
    private fun labRunMedia(address:String,task:LabGitExchange.Task){
        val command=task.media ?: return labRemoteResult(address,task.id,"failed","missing_media_command")
        val started=SystemClock.elapsedRealtime()
        val p=labBeginProgress(address,"Kiểm tra từ GitHub","GitHub · "+task.id,listOf(when(command){"play"->"Phát nhạc";"pause"->"Dừng nhạc";"previous"->"Bài trước";else->"Chuyển bài"}))
        p.start(0,started)
        labProgressRemoteActive=true;labProgressRemoteCancelled=false
        val epoch=recoveryEpoch
        val revision=volumeRevision
        val mediaRevision=mediaCommandEpoch
        fun allowed()=labRemoteEnabled(address) && labRuntimeAllowed(address) && classic?.address==address &&
            !labProgressRemoteCancelled && epoch==recoveryEpoch && revision==volumeRevision &&
            mediaRevision==mediaCommandEpoch && !powerRequestedOff && !connectionBusy() &&
            System.currentTimeMillis()<task.expires && address.equals(activeMediaAddress(),true)
        fun finish(status:String,detail:String){
            labProgressRemoteActive=false;labProgressRemoteCancelled=false
            p.finish(0,SystemClock.elapsedRealtime(),status=="ok")
            labUpdateProgress()
            if(!destroyed)labRemoteResult(address,task.id,status,"media_command="+command+
                "\nduration_ms="+(SystemClock.elapsedRealtime()-started)+"\n"+detail)
        }
        if(!allowed() || !mediaAccessGranted()){
            finish("failed","media_route_or_permission_unverified");return
        }
        // Require a unique session rather than guessing which app to control.
        val controller=runCatching{
            val sessions=getSystemService(MediaSessionManager::class.java).getActiveSessions(mediaComponent)
            val playing=sessions.filter{it.playbackState?.state==PlaybackState.STATE_PLAYING}
            if(playing.size==1)playing.single() else if(playing.isEmpty())sessions.singleOrNull() else null
        }.getOrNull()
        val state=controller?.playbackState
        if(controller==null || state==null){finish("failed","media_session_ambiguous");return}
        val before=state.state
        val trackBefore=seekIdentity(controller.metadata)
        val required=when(command){"play"->PlaybackState.ACTION_PLAY;"pause"->PlaybackState.ACTION_PAUSE;"previous"->PlaybackState.ACTION_SKIP_TO_PREVIOUS;else->PlaybackState.ACTION_SKIP_TO_NEXT}
        if(command in setOf("next","previous") && trackBefore==null){finish("failed","track_identity_unavailable");return}
        if(!allowed() || state.actions and required==0L){
            finish("failed","media_action_unavailable");return
        }
        val dispatched=runCatching{
            when(command){"play"->controller.transportControls.play();"pause"->controller.transportControls.pause();"previous"->controller.transportControls.skipToPrevious();else->controller.transportControls.skipToNext()}
        }.isSuccess
        if(!dispatched){finish("failed","media_dispatch_failed");return}
        val verify=object:Runnable{
            override fun run(){
                if(destroyed)return
                if(!allowed()){finish("cancelled","media_verification_cancelled");return}
                val after=runCatching{controller.playbackState?.state}.getOrNull()
                val changed=command in setOf("next","previous") && runCatching{seekIdentity(controller.metadata)?.let{it!=trackBefore}==true}.getOrDefault(false)
                val confirmed=when(command){
                    "play"->after==PlaybackState.STATE_PLAYING && audio.isMusicActive
                    "pause"->after in listOf(PlaybackState.STATE_PAUSED,PlaybackState.STATE_STOPPED) && !audio.isMusicActive
                    else->changed
                }
                val elapsed=SystemClock.elapsedRealtime()-started
                val detail="state_before="+before+"\nstate_after="+after+"\ntrack_changed="+changed+"\nphone_music_active="+audio.isMusicActive
                // Wait for a stable interval before the following battery sample.
                if(confirmed && elapsed>=3000L){finish("ok",detail);return}
                if(elapsed>=8000L){finish("failed",detail+"\nreason=media_state_not_confirmed");return}
                main.postDelayed(this,250)
            }
        }
        main.post(verify)
    }
    private fun labRemotePoll(){
        if(observationPriority())return
        if(labControlStress!=null)return
        val device=classic ?: return
        val address=device.address
        if(!labRuntimeAllowed(address) || labRemoteBusy || labUploadBusy || labProgressRemoteActive || !labRemoteEnabled(address))return
        val config=labUploadConfig() ?: return
        val now=SystemClock.elapsedRealtime()
        if(!foreground && !labTestRouteReady() && prefs.getString("lab.git.result."+address,null)==null && labRemoteSuiteId==null)return
        if(now<labRemoteDue)return
        if(labRemoteSuiteAddress==address && labRemoteSuiteId!=null){
            if(labProbeRun!=null || labProbeInFlight)return
            val id=labRemoteSuiteId!!
            labRemoteSuiteId=null;labRemoteSuiteAddress=null
            val stopped=labProgress?.takeIf{it.address==address}?.stopped==true
            labRemoteResult(address,id,if(stopped)"suite_stopped" else "suite_finished",labProbeStatus)
            // The background upload poll drains detailed probe rows, including partial suites.
            labUploadDue=0
            return
        }
        val key="lab.git.result."+address
        val pending=prefs.getString(key,null)
        val pendingId=prefs.getString(key+".id",null)
        val claimed=prefs.getString("lab.git.claim."+address,null)
        if(pending==null && claimed!=null){
            labRemoteResult(address,claimed,"interrupted","App was restarted or task did not finish; no replay.")
            return
        }
        labRemoteBusy=true;labRemoteDue=now+labRemoteInterval
        val completedIds=prefs.getStringSet("lab.git.done."+address,emptySet()).orEmpty().toSet()
        val registrationKey="lab.git.registered."+config.channel
        val register=!prefs.getBoolean(registrationKey,false)
        labUploadWorker.execute{
            val registered=if(register)runCatching{LabGitExchange.put(config,"channels/"+config.channel+".txt","BOOM_LAB_CHANNEL_V1\nchannel="+config.channel+"\n")}.getOrDefault(false) else true

            val sent=if(pending!=null && pendingId!=null)runCatching{LabGitExchange.put(config,"results/"+config.channel+"/"+pendingId+".txt",pending)}.getOrDefault(false) else false
            val raw=if(pending==null){
                // Separate queue keeps older apps and unfinished normal batches compatible.
                val ab=runCatching{LabGitExchange.get(config,"ab-tasks/"+config.channel+".json")}.getOrNull()
                val normal=if(ab==null || LabGitExchange.tasks(ab,System.currentTimeMillis()).none{it.id !in completedIds})
                    runCatching{LabGitExchange.get(config,"tasks/"+config.channel+".json")}.getOrNull() else null
                if(ab!=null && (normal==null || LabGitExchange.tasks(normal,System.currentTimeMillis()).none{it.id !in completedIds}))ab else normal
            }else null
            val batch=raw?.let{LabGitExchange.batch(it)}?.let{b->if(b.id.startsWith("volumeab-"))labMergeAbReceipts(address,b) else b}
            val candidates=raw?.let{LabTaskQueue.pending(LabGitExchange.tasks(it,System.currentTimeMillis()),completedIds){t->t.id}}
            val task=candidates?.firstOrNull()
            main.post{
                labRemoteBusy=false
                if(destroyed)return@post
                if(register && registered)prefs.edit().putBoolean(registrationKey,true).apply()
                if(register && !registered)labRemoteMessage="Chưa đăng ký được kênh GitHub; kiểm tra mã truy cập"
                if(sent && prefs.getString(key,null)==pending){
                    val edit=prefs.edit().remove(key).remove(key+".id")
                    if(pendingId?.startsWith("volumeab-")==true && pending!=null){
                        val status=if(pending.lineSequence().any{it=="status=ok"})"ok" else "failed"
                        val duration=pending.lineSequence().firstOrNull{it.startsWith("duration_ms=")}?.substringAfter('=')?.toLongOrNull()?.coerceAtLeast(0L)
                        edit.putString("lab.ab.receipt."+address+"."+pendingId,status+":"+(duration ?: -1L))
                    }
                    edit.apply()
                    labBatch?.takeIf{labBatchAddress==address && it.id.startsWith("volumeab-")}?.let{labAcceptBatch(address,labMergeAbReceipts(address,it))}
                    labRemoteMessage="Đã gửi kết quả bài test lên GitHub · chờ bài mới"
                    labRemoteDue=0
                    if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
                }
                if(batch!=null && classic==device && labRuntimeAllowed(address) && labRemoteEnabled(address) && labUploadConfig()==config)labAcceptBatch(address,batch)
                if(candidates!=null && classic==device){
                    val changed=labRemoteQueueAddress!=address || labRemoteQueueCount!=candidates.size
                    labRemoteQueueAddress=address;labRemoteQueueCount=candidates.size
                    if(changed && batteryDialog?.isShowing==true)refreshBatteryDashboard()
                }
                if(task==null || !labRuntimeAllowed(address) || classic!=device || !labRemoteEnabled(address) || labUploadConfig()!=config || System.currentTimeMillis()>=task.expires)return@post
                val doneKey="lab.git.done."+address
                val done=prefs.getStringSet(doneKey,emptySet()).orEmpty()
                if(task.id in done || connectionBusy() || labLogRunning || labProbeRun!=null || labProbeInFlight ||
                    labQueuedAction!=null || !powerReady() || powerRequestedOff || draggingVolume || mediaDragging ||
                    desiredVolume.get()>=0 || pendingRelative!=0 || queuedMute || micState!=0 ||
                    !labTestRouteReady())return@post
                if(labCachedCode(address)?.let{LabIdentity.canRename(it)}!=true)return@post
                if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED ||
                    checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED))return@post
                if(done.size>=1000){labRemoteMessage="Đã đạt giới hạn 1000 bài test; không chạy thêm.";return@post}
                if(!prefs.edit().putStringSet(doneKey,done+task.id).putString("lab.git.claim."+address,task.id).commit())return@post
                labRemoteMessage="Đang chạy bài test "+task.id
                labRemoteQueueCount=(labRemoteQueueCount-1).coerceAtLeast(0)
                if(task.action=="media_test"){labRunMedia(address,task);return@post}
                if(task.action=="probe_suite"){
                    labProbeStart(address,"GitHub · "+task.id)
                    if(labProbeRun!=null){labRemoteSuiteId=task.id;labRemoteSuiteAddress=address}
                    else labRemoteResult(address,task.id,"not_started","Speaker not ready")
                    return@post
                }
                val name=when(task.action){"volume_ab"->"So sánh A/B âm lượng";"read_identity"->"Đọc model và màu";"read_firmware"->"Đọc firmware";"read_hardware"->"Đọc phần cứng";"sound_test"->"Thử âm báo";"announce_battery"->"Loa đọc pin";"battery_pair"->"Đọc cặp dữ liệu pin";"read_volume"->"Đọc âm lượng";"volume_battery"->"Đặt âm lượng "+task.target+"/31 và đọc pin";else->"Thử âm lượng "+task.target+"/31"}
                val progress=labBeginProgress(address,"Kiểm tra từ GitHub","GitHub · "+task.id,listOf(name))
                progress.start(0,SystemClock.elapsedRealtime())
                labProgressRemoteActive=true;labProgressRemoteCancelled=false
                labUpdateProgress()
                val testStarted=SystemClock.elapsedRealtime()
                val modeStart=batteryMode();val musicStart=audio.isMusicActive;val routeStart=routedToSpeaker()
                val bleStart=batteryValue;val bleAge=if(pinUpdated>0)testStarted-pinUpdated else null
                val annotation=prefs.getString("lab.batteryPlug."+address,"unknown")
                val vStart=knownVolume()
                var details="No response"
                var remoteCharging:String?=null
                var remoteChargingAt=0L
                var ok=false
                val testRevision=volumeRevision
                val testEpoch=recoveryEpoch
                val allowedToContinue={ labRemoteEnabled(address) && !labProgressRemoteCancelled && volumeRevision==testRevision && recoveryEpoch==testEpoch && !Thread.currentThread().isInterrupted && System.currentTimeMillis()<task.expires }
                direct(name,passive=true,testTimeoutSeconds=if(task.action=="volume_ab")18 else null,completion={result->
                    val cancelled=labProgressRemoteCancelled || volumeRevision!=testRevision || recoveryEpoch!=testEpoch
                    labProgressRemoteActive=false;labProgressRemoteCancelled=false
                    if(!cancelled && classic==device)remoteCharging?.let{storePairedBattery(address,it,remoteChargingAt,modeStart,vStart ?: -1)}
                    progress.finish(0,SystemClock.elapsedRealtime(),ok && !cancelled)
                    labUpdateProgress()
                    if(!destroyed){
                        val context="\nduration_ms="+(SystemClock.elapsedRealtime()-testStarted)+"\nvolume31_cached_start="+vStart+
                            "\nmode_start="+modeStart+"\nmode_end="+(if(classic==device)batteryMode() else -1)+
                            "\nphone_music_active_start="+musicStart+"\nselected_route_start="+routeStart+
                            "\nble_cached="+bleStart+"\nble_age_ms="+bleAge+"\nplug_annotation="+annotation
                        labRemoteResult(address,task.id,if(cancelled)"cancelled" else if(ok)"ok" else "failed",details+context)
                    }
                }){socket->
                    if(task.action=="volume_ab"){
                        val start=readVolume(socket)
                        if(!LabRemoteVolumePolicy.targetAllowed(start) || !allowedToContinue()){
                            details="ab_rejected=baseline_above_cap_or_cancelled\nvolume_before="+start
                            null
                        }else{
                            val report=LabVolumeAB.run(start,task.reverse,{readVolume(socket)},
                                {packet->Protocol.volumeWrite(socket.inputStream,socket.outputStream,packet)},
                                {Thread.sleep(it)},{SystemClock.elapsedRealtime()},allowedToContinue)
                            details=report.log()+"\nab_reverse="+task.reverse+"\nab_baseline="+start+"\nab_transport=shared_secure_socket"
                            ok=report.ok && allowedToContinue()
                            if(ok)start else null
                        }
                    }else if(task.action in setOf("read_identity","read_firmware","read_hardware","sound_test","announce_battery")){
                        if(!allowedToContinue())throw java.io.InterruptedIOException("test_cancelled")
                        details=when(task.action){
                            "read_identity"->{
                                val code=LabIdentity.readColor(socket.inputStream,socket.outputStream)
                                val identity=LabIdentity.lookup(code)
                                "model="+(identity?.model ?: "unknown")+"\ncolor_code="+code.toString(16)
                            }
                            "read_firmware"->"firmware="+LabIdentity.readFirmware(socket.inputStream,socket.outputStream)
                            "read_hardware"->"hardware_revision="+LabDiagnostics.read(socket.inputStream,socket.outputStream,"hardwareRevision")
                            else->{
                                val packet=if(task.action=="sound_test")Protocol.testSound else Protocol.announceBattery
                                Protocol.ack(socket.inputStream,socket.outputStream,packet)
                                "speaker_ack=true\naudible_output=not_verified"
                            }
                        }
                        ok=allowedToContinue();null
                    }else if(task.action=="battery_pair"){
                        val first=if(task.reverse)LabBatteryProbe.Query.SOC else LabBatteryProbe.Query.CHARGING
                        val second=if(task.reverse)LabBatteryProbe.Query.CHARGING else LabBatteryProbe.Query.SOC
                        val start=SystemClock.elapsedRealtime()
                        val r=LabBatteryProbe.run(LabBatteryProbe.Case(first,second,task.gap),socket.inputStream,socket.outputStream,
                            {SystemClock.elapsedRealtime()-start},{Thread.sleep(it)},{!allowedToContinue()})
                        details="first_tx="+r.first.tx+"\nfirst_rx="+r.first.rx+"\nsecond_tx="+r.second?.tx+"\nsecond_rx="+r.second?.rx+
                            "\ngap_ms="+r.actualGap+"\noverlap9="+r.overlap9+"\nstatus="+r.status
                        r.charging?.let{remoteCharging=LabDiagnostics.hex(it);remoteChargingAt=System.currentTimeMillis()}
                        ok=r.status=="ok";null
                    }else{
                        val before=readVolume(socket)
                        val target=task.target
                        if((task.action=="volume_step" || task.action=="volume_battery") && target!=null){
                            if(!LabRemoteVolumePolicy.changeAllowed(before,target) || !allowedToContinue()){
                                details="Rejected: volume before="+before+" target="+target;null
                            }else{
                                // Above cap: permit only downward recovery. Every physical step is read back.
                                val preferDirect=preferDirectVolume(address)
                                val after=Protocol.trackPreferredVolume(before,{if(allowedToContinue())target else -1},
                                    {readVolume(socket)},{packet->
                                        if(!allowedToContinue())throw java.io.InterruptedIOException("test_cancelled")
                                        Protocol.volumeWrite(socket.inputStream,socket.outputStream,packet)
                                    },{ms->Thread.sleep(ms)},preferDirect)
                                details="volume_before="+before+"\nvolume_requested="+target+"\nvolume_after="+after+"\nvolume_strategy="+(if(preferDirect)"direct32_first" else "relative_first")
                                ok=after==target && allowedToContinue()
                                if(ok && task.action=="volume_battery"){
                                    Thread.sleep(500)
                                    val start=SystemClock.elapsedRealtime()
                                    val first=if(task.reverse)LabBatteryProbe.Query.SOC else LabBatteryProbe.Query.CHARGING
                                    val second=if(task.reverse)LabBatteryProbe.Query.CHARGING else LabBatteryProbe.Query.SOC
                                    val r=LabBatteryProbe.run(LabBatteryProbe.Case(first,second,task.gap),socket.inputStream,socket.outputStream,
                                        {SystemClock.elapsedRealtime()-start},{Thread.sleep(it)},{!allowedToContinue()})
                                    details+="\nfirst_tx="+r.first.tx+"\nfirst_rx="+r.first.rx+"\nsecond_tx="+r.second?.tx+"\nsecond_rx="+r.second?.rx+
                                        "\ngap_ms="+r.actualGap+"\noverlap9="+r.overlap9+"\nstatus="+r.status
                                    r.charging?.let{remoteCharging=LabDiagnostics.hex(it);remoteChargingAt=System.currentTimeMillis()}
                                    ok=r.status=="ok" && allowedToContinue()
                                }
                                if(allowedToContinue())after else null
                            }
                        }else{details="volume31="+before;ok=true;before}
                    }
                }
            }
        }
    }
    private val labUploadWorker=Executors.newSingleThreadExecutor()
    private var labUploadBusy=false
    private var labUploadDue=0L
    private var labUploadAddress:String?=null
    private var labUploadMessage=""
    private fun labUploadEnabled(address:String)=labRemoteEnabled(address) && !prefs.getString("lab.git.token","").isNullOrBlank()
    private fun labUploadPending(address:String)=java.io.File(filesDir,labLogFile(address).name.removeSuffix(".tsv")+"-pending")
    private fun labUploadConfig():LabLogUpload.Config?=classic?.address?.let{LabLogUpload.config(labGitChannel(it),prefs.getString("lab.git.token","").orEmpty())}
    private fun labUploadHeader(address:String):String{
        val model=labCachedCode(address)?.let{LabIdentity.lookup(it)?.model} ?: "unknown"
        val firmware=labCachedInfo(address,"firmware") ?: "unknown"
        val hw=labCachedInfo(address,"hardwareRevision") ?: labCachedInfo(address,"hardware") ?: "unknown"
        val code=labCachedCode(address)?.toString(16) ?: "unknown"
        return "model="+model+" firmware="+firmware+" hardware="+hw+" color=0x"+code+
            " app="+packageManager.getPackageInfo(packageName,0).versionName+" bas="+(labCachedInfo(address,"basCapabilities") ?: "unknown")
    }
    private fun labUploadPoll(manual:Boolean=false){
        val address=classic?.address ?: return
        if(!labRuntimeAllowed(address) || labUploadBusy || labRemoteBusy || (manual && !foreground) || (!manual && !labUploadEnabled(address)))return
        val config=labUploadConfig() ?: run{
            if(manual)labUploadSetup(address)
            return
        }
        val now=SystemClock.elapsedRealtime()
        if(labUploadAddress!=address){labUploadAddress=address;labUploadDue=0;labUploadMessage=""}
        if(!manual && now<labUploadDue)return
        labUploadBusy=true;labUploadDue=now+labRemoteInterval
        val header=labUploadHeader(address)
        val flushProbes=labRemoteEnabled(address) && labProbeRun==null && !labProbeInFlight
        val samples=labLogFile(address);val probes=labProbeFile(address);val pending=labUploadPending(address)
        batteryWorker.execute{
            val prepared=runCatching{LabLogUpload.prepare(pending,LabBatteryLog.read(samples),LabBatteryLog.read(probes),header,manual,flushProbes)}
            main.post{
                if(destroyed)return@post
                val batch=prepared.getOrNull()
                if(batch==null || classic?.address!=address || !labRuntimeAllowed(address) || (!manual && !labUploadEnabled(address)) || labUploadConfig()!=config){
                    labUploadBusy=false
                    if(prepared.isFailure)labUploadMessage="Không chuẩn bị được nhật ký; giữ nguyên dữ liệu"
                    else if(manual && batch==null)labUploadMessage="Chưa có mẫu để gửi"
                    if(batteryDialog?.isShowing==true && manual)refreshBatteryDashboard()
                    return@post
                }
                labUploadMessage="Đang gửi "+batch.samples.size+" mẫu pin, "+batch.probes.size+" phép thử…"
                if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
                labUploadWorker.execute{
                    val ack=runCatching{LabLogUpload.send(config,batch)}.getOrDefault(false)
                    main.post{
                        if(destroyed)return@post // durable pending retained; retry is idempotent
                        if(!ack){
                            labUploadBusy=false;labUploadMessage="Chưa nhận xác nhận; giữ log và tự thử lại"
                            if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
                            return@post
                        }
                        // A valid receipt only confirms storage at the relay, not ChatGPT analysis.
                        batteryWorker.execute{
                            val saved=runCatching{LabLogUpload.acknowledge(pending,samples,probes,batch);LabBatteryLog.read(samples).size}
                            main.post{
                                if(destroyed)return@post
                                labUploadBusy=false
                                if(saved.isSuccess){
                                    if(classic?.address==address){labLogCount=saved.getOrThrow();labLogStatus="Còn "+labLogCount+" mẫu chờ"}
                                    labUploadMessage="GitHub đã nhận "+batch.samples.size+" mẫu pin, "+batch.probes.size+" phép thử · đã xóa phần gửi thành công"
                                    prefs.edit().putLong("lab.upload.last."+address,System.currentTimeMillis()).apply()
                                    labUploadDue=0
                                }else labUploadMessage="Máy chủ đã nhận; chưa dọn được log, sẽ thử lại"
                                if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
                            }
                        }
                    }
                }
            }
        }
    }
    private fun labUploadSetup(address:String,enableTest:Boolean=false){
        if(classic?.address!=address || labUploadBusy || labRemoteBusy)return
        val form=column()
        val token=EditText(this).apply{setSingleLine(true);hint=ui("Mã truy cập GitHub");inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;}
        form.addBlock(token,0)
        val dialog=AlertDialog.Builder(this).setTitle(ui("Kết nối GitHub"))
            .setMessage(ui("Repo công khai trisanghy/ue-boom-control. Log kỹ thuật và thời điểm đọc sẽ công khai trên nhánh trao đổi riêng. Không gửi tên, serial, MAC hay bài hát. Nhập token giới hạn repo, quyền Contents đọc/ghi. Không đưa token lên Git."))
            .setView(form).setNegativeButton(ui("Hủy"),null).setPositiveButton(ui("Lưu mã"),null).create()
        showThemedDialog(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val config=LabLogUpload.config(labGitChannel(address),token.text.toString().trim())
            if(config==null){token.error="Mã truy cập không hợp lệ";return@setOnClickListener}
            if(classic?.address==address && !labUploadBusy && !labRemoteBusy){
                prefs.edit().putString("lab.git.token",config.token)
                    .apply()
                dialog.dismiss()
                if(enableTest)labSetTestMode(address,true)
                labRefreshTestSettings()
            }
        }
    }
    private fun labSetTestMode(address:String,on:Boolean){
        if(on && labControlStress!=null){feedback("Dừng stress test trước khi bật chế độ GitHub.");return}
        if(classic?.address!=address || destroyed)return
        if(on && labUploadConfig()==null){labUploadSetup(address,true);return}
        prefs.edit().putBoolean("lab.git.remote."+address,on)
            .putBoolean("lab.upload.enabled."+address,on).putBoolean("lab.batteryLog."+address,on)
            .putBoolean("lab.keepScreenOn."+address,true).apply()
        labRemoteDue=0;labUploadDue=0;labLogDue=0
        if(!on){
            LabBackgroundService.end(this,address)
            if(labProbeRun?.address==address)labProbeStop()
            if(labProgressRemoteActive && labProgress?.address==address)labStopProgress()
            labRemoteMessage="Đã tắt chế độ test · giữ dữ liệu chưa gửi"
        }else{
            labRemoteMessage="Đang chờ bài test mới từ GitHub"
            labStartBackgroundIfEnabled()
        }
        labRefreshScreenPolicy()
        labUpdateBatch()
        if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
        if(on)labRemotePoll()
    }
    private fun labRefreshTestSettings(){
        val old=settingsDialog ?: return
        if(!old.isShowing)return
        val offset=settingsScroll?.scrollY ?: 0
        old.dismiss();settings(offset)
    }
    private fun labDeleteGitToken(){
        // Token is global; disable every saved remote session before removing it.
        val address=classic?.address
        if(address!=null)labSetTestMode(address,false)
        val edit=prefs.edit().remove("lab.git.token")
        prefs.all.keys.filter{it.startsWith("lab.git.remote.") || it.startsWith("lab.upload.enabled.")}.forEach{edit.putBoolean(it,false)}
        if(!edit.commit()){feedback("Không xóa được mã GitHub.");return}
        labRemoteDue=0;labUploadDue=0
        labRemoteMessage="Đã xóa mã GitHub · giữ nhật ký chưa gửi"
        labRefreshTestSettings()
    }
    private fun labUploadControls(tile:LinearLayout,address:String){
        val remote=labRemoteEnabled(address)
        tile.addBlock(label("Chế độ test toàn bộ chức năng",15f,Color.WHITE,true),0)
        tile.addBlock(label(if(remote)"Đang bật · kiểm tra bài mới mỗi 10 giây" else "Đang tắt",12f,if(remote)accent else 0xffb6c7ca.toInt(),true),4)
        tile.addBlock(button(if(remote)"Dừng chế độ test" else "Bật chế độ test",primary=!remote){
            labSetTestMode(address,!remote)
            labRefreshTestSettings()
        },8)
        tile.addBlock(button("Xem tiến trình kiểm tra"){labShowProgress()},6)
        tile.addBlock(label("Tự nhận bài kiểm thử pin, âm lượng 0–30%, so sánh A/B mã âm lượng, nhạc, nhận diện loa, firmware, phần cứng và âm báo. Gửi kết quả cả khi thu nhỏ app; tối đa 3 giờ mỗi phiên. Chỉ gửi log kỹ thuật công khai, không gửi thông tin cá nhân.",11f,0xffb6c7ca.toInt()),5)
        val batch=labBatch?.takeIf{labBatchAddress==address}
        if(batch!=null){
            tile.addBlock(label("Đợt kiểm thử: "+batch.done+"/"+batch.total+" · "+batch.percent+"%",12f,accent,true),4)
            
        }else if(remote && labRemoteQueueAddress==address)tile.addBlock(label("Bài đang chờ: "+labRemoteQueueCount,12f,accent,true),4)
        if(labRemoteMessage.isNotBlank())tile.addBlock(label(labRemoteMessage,11f,accent),4)
        if(labUploadAddress==address && labUploadMessage.isNotBlank())tile.addBlock(label(labUploadMessage,11f,accent),4)
        val at=prefs.getLong("lab.upload.last."+address,0)
        if(at>0)tile.addBlock(label("Gửi log gần nhất: "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(at)),10f,0xffb6c7ca.toInt()),4)
        tile.addBlock(label("Mã kênh: "+labGitChannel(address),10f,0xffb6c7ca.toInt()),6)
        val setup=button(if(labUploadConfig()==null)"Nhập mã GitHub" else "Đổi mã GitHub"){labUploadSetup(address)}
        setup.isEnabled=!remote && !labUploadBusy && !labRemoteBusy
        tile.addBlock(setup,6)
        val remove=button("Xóa mã GitHub"){labDeleteGitToken()}
        remove.isEnabled=!prefs.getString("lab.git.token","").isNullOrBlank()
        tile.addBlock(remove,4)
        val stress=labControlStress?.address==address
        tile.addBlock(label("Stress test: 60 lần +/- · 20 lần đổi tên (gồm khôi phục) · 20 lệnh nguồn. Giới hạn âm lượng 9/31. Nhạc có thể dừng khi tắt loa.",11f,0xffb6c7ca.toInt()),6)
        val stressButton=button(if(stress)"Dừng stress test nút" else "Chạy stress test nút"){
            if(stress)labControlStressStop() else showChoices("Chạy stress test trên loa thật?","Cần âm lượng ban đầu tối đa 19%, loa đã liên kết BLE. Tên thật sẽ được đổi và khôi phục; nguồn được bật/tắt 10 vòng.",listOf(
                Choice("Bắt đầu stress test"){labControlStressStart(address);labRefreshTestSettings()}
            ))
            labRefreshTestSettings()
        }
        stressButton.isEnabled=stress || (!remote && !labProbeInFlight && labProbeRun==null)
        tile.addBlock(stressButton,6)
        val lastReport=prefs.getString("lab.controlStressReport","").orEmpty()
        if(lastReport.isNotBlank())tile.addBlock(button("Sao chép kết quả stress test"){
            val clipboard=getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("BOOM stress test",lastReport))
            feedback("Đã sao chép kết quả.")
        },6)
        val testing=labProbeRun?.address==address
        val local=button(if(testing)"Dừng kiểm tra pin nâng cao" else "Chạy kiểm tra pin nâng cao"){
            if(testing)labProbeStop() else labProbeStart(address)
            labRefreshTestSettings()
        }
        local.isEnabled=labCachedCode(address)?.let{LabIdentity.canRename(it)}==true && !remote && labControlStress==null && (testing || !labProbeInFlight)
        tile.addBlock(local,6)
        tile.addBlock(button("Sao chép mã kênh"){
            val clipboard=getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("BOOM Git channel",labGitChannel(address)))
        },4)
    }

    private fun labKeepScreenOn():Boolean{
        if(destroyed || !foreground)return false
        val address=classic?.address ?: return false
        if(!labRemoteEnabled(address) && !prefs.getBoolean("lab.keepScreenOn."+address,true))return false
        return labControlStress?.address==address || labLogEnabled(address) || labLogRunning ||
            labProbeRun?.address==address || labProbeInFlight ||
            (labRemoteEnabled(address) && labUploadConfig()!=null)
    }
    private fun labApplyScreenPolicy(target:Window,keep:Boolean){
        val flag=WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if((target.attributes.flags and flag!=0)==keep)return
        if(keep)target.addFlags(flag) else target.clearFlags(flag)
    }
    private fun labRefreshScreenPolicy(){
        val keep=labKeepScreenOn()
        labApplyScreenPolicy(window,keep)
        themedDialogs.forEach{it.window?.let{w->labApplyScreenPolicy(w,keep)}}
    }
    private var labLogDue=0L
    private var labLogAddress:String?=null
    private var labLogRunning=false
    private var labLogCount=0
    private var labLogStatus=""
    private fun labLogEnabled(address:String)=labUploadEnabled(address)
    private fun labLogLabel(address:String)=if(labLogAddress==address)labLogStatus else ""
    private fun labLogFile(address:String)=LabBatteryLog.file(filesDir,address)
    private fun labLogPoll(manual:Boolean=false){
        if(observationPriority())return
        if(labHciCapture)return
        if(labControlStress!=null)return
        val device=classic ?: return
        val address=device.address
        val now=SystemClock.elapsedRealtime()
        if(labLogAddress!=address){labLogAddress=address;labLogDue=0;labLogCount=0;labLogStatus=""}
        if(!manual && !labLogEnabled(address))return
        if(!labRuntimeAllowed(address) || (manual && !foreground) || labProgressRemoteActive || labLogRunning || labProbeRun!=null || labProbeInFlight || (!manual && now<labLogDue) ||
            connectionBusy() || labQueuedAction!=null || magicSession!=null || !powerReady() ||
            powerRequestedOff || scanCallback!=null || draggingVolume || mediaDragging || micState!=0 ||
            desiredVolume.get()>=0 || pendingRelative!=0 || queuedMute ||
            !labTestRouteReady()) {
            if(manual)Toast.makeText(this,ui("Loa chưa sẵn sàng, thử lại khi đang kết nối."),Toast.LENGTH_SHORT).show()
            return
        }
        if(labCachedCode(address)?.let{LabIdentity.canRename(it)}!=true)return
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED))return
        labLogRunning=true;labLogDue=now+LabBatteryLog.INTERVAL_MS
        val wall=System.currentTimeMillis()
        val startVolume=knownVolume()
        val verified=volumeVerified
        val mode=batteryMode()
        val route=routedToSpeaker()
        val music=audio.isMusicActive
        val cached=batteryValue
        val age=if(pinUpdated>0)now-pinUpdated else null
        val annotation=prefs.getString("lab.batteryPlug."+address,"unknown")
        var charging:String?=null;var soc:String?=null
        var chargingAt:Long?=null;var socAt:Long?=null
        var failure="not_connected_or_cancelled"
        direct("Ghi dữ liệu pin",passive=true,completion={
            labLogRunning=false
            if(!destroyed && classic==device){
                val sample=charging?.let{LabDiagnostics.unhex(it)}?.let{LabDiagnostics.charging(it)}
                val socBytes=soc?.let{LabDiagnostics.unhex(it)}
                val same=if(sample!=null && socBytes?.size==10) (socBytes[0].toInt() and 255)==sample.chargeRaw else null
                val row=LabBatteryLog.row(listOf(wall,now,SystemClock.elapsedRealtime()-now,startVolume,knownVolume(),verified,mode,batteryMode(),music,route,cached,age,annotation,chargingAt,socAt,charging,soc,sample?.chargeRaw,socBytes?.firstOrNull()?.toInt()?.and(255),sample?.voltageRaw,sample?.temperatureRaw,sample?.currentRaw,sample?.flags?.toString(16),sample?.timeRaw,sample?.vendorTimeRaw,sample?.counterRaw,same,failure))
                val editor=prefs.edit()
                // Only fresh successful reads replace the existing samples.
                charging?.takeIf{sample!=null}?.let{editor.putString("lab.info.chargingRaw."+address,it).putLong("lab.infoAt.chargingRaw."+address,wall+(chargingAt ?: 0L))}
                soc?.takeIf{socBytes?.size==10}?.let{editor.putString("lab.info.socRaw."+address,it).putLong("lab.infoAt.socRaw."+address,wall+(socAt ?: 0L))}
                editor.apply()
                if(sample!=null && chargingAt!=null)charging?.let{storePairedBattery(address,it,wall+chargingAt!!,mode,if(verified)startVolume ?: -1 else -1)}
                batteryWorker.execute{
                    val count=runCatching{LabBatteryLog.append(labLogFile(address),row,labUploadEnabled(address) || labUploadPending(address).exists())}.getOrNull()
                    main.post{
                        if(!destroyed && classic?.address==address){
                            if(count!=null){labLogCount=count;if(labUploadEnabled(address) && count>=10 && !labUploadBusy)labUploadDue=0}
                            labLogStatus=if(count==null)"Không lưu mẫu: hàng đợi đầy hoặc lỗi lưu" else "Đã lưu "+count+" mẫu · "+if(failure=="ok")"lần đọc thành công" else "lần đọc chưa đủ dữ liệu"
                            if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
                        }
                    }
                }
            }
        }){s->
            try{
                failure="charging_read_failed"
                charging=LabDiagnostics.read(s.inputStream,s.outputStream,"chargingRaw")
                chargingAt=SystemClock.elapsedRealtime()-now
                failure="soc_read_failed"
                soc=LabDiagnostics.read(s.inputStream,s.outputStream,"socRaw")
                socAt=SystemClock.elapsedRealtime()-now
                failure=if(charging?.length==24 && soc?.length==20)"ok" else "unexpected_length"
            }catch(e:Exception){failure+=":"+e.javaClass.simpleName;throw e}
            null
        }
    }
    private fun labLogCopy(address:String){
        val model=labCachedCode(address)?.let{LabIdentity.lookup(it)?.model} ?: "unknown"
        val firmware=labCachedInfo(address,"firmware") ?: "unknown"
        val hw=labCachedInfo(address,"hardwareRevision") ?: labCachedInfo(address,"hardware") ?: "unknown"
        val code=labCachedCode(address)?.toString(16) ?: "unknown"
        val version=packageManager.getPackageInfo(packageName,0).versionName
        val capabilities=labCachedInfo(address,"basCapabilities") ?: "unknown"
        batteryWorker.execute{
            val rows=runCatching{LabBatteryLog.read(labLogFile(address))}.getOrElse{emptyList()}
            val probes=runCatching{LabBatteryLog.read(labProbeFile(address))}.getOrElse{emptyList()}.takeLast(40)
            val output=buildString{
                append("BOOM_BATTERY_LOG_V1\nmodel="+model+" firmware="+firmware+" hardware="+hw+" color=0x"+code+" app="+version+" bas="+capabilities+"\n")
                append("mode: 1=playing,0=idle,2=mic,-1=unknown; volume=0..31; raw units unverified; plug_annotation=user observation; '-'=missing\n")
                append("rows="+minOf(rows.size,LabBatteryLog.COPY_ROWS)+"/"+rows.size+"; interval_ms="+LabBatteryLog.INTERVAL_MS+"\n")
                append(LabBatteryLog.HEADER+"\n")
                append(rows.takeLast(LabBatteryLog.COPY_ROWS).joinToString("\n"))
                if(probes.isNotEmpty()){
                    append("\n\nBOOM_BATTERY_PROBE_V1\nread-only; fresh socket per case; timestamps relative to case start; unknown frames ID/length only\n")
                    append(LabBatteryProbe.HEADER+"\n"+probes.joinToString("\n"))
                }
            }
            main.post{
                if(!destroyed && foreground && classic?.address==address){
                    if(rows.isEmpty() && probes.isEmpty()){Toast.makeText(this,ui("Chưa có mẫu nhật ký pin."),Toast.LENGTH_SHORT).show();return@post}
                    val clipboard=getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("BOOM battery log",output))
                    Toast.makeText(this,"Đã sao chép "+minOf(rows.size,LabBatteryLog.COPY_ROWS)+" mẫu và "+probes.size+" phép thử. Dán vào chat.",Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    private fun labLogCard(body:LinearLayout,address:String){
        val tile=card()
        tile.addBlock(label("Nhật ký nghiên cứu pin",15f,Color.WHITE,true),0)
        val supported=labCachedCode(address)?.let{LabIdentity.canRename(it)}==true
        val enabled=labLogEnabled(address)
        tile.addBlock(label(if(enabled)"Tự ghi mỗi phút khi app đang mở và loa rảnh." else "Bật chế độ test để tự ghi và gửi dữ liệu pin.",12f,0xffb6c7ca.toInt()),4)
        labLogLabel(address).takeIf{it.isNotBlank()}?.let{tile.addBlock(label(it,11f,accent),4)}
        val sample=button("Ghi ngay một mẫu"){labLogPoll(true)}
        sample.isEnabled=supported
        tile.addBlock(sample,6)
        tile.addBlock(button("Cài đặt kiểm thử"){if(settingsDialog?.isShowing!=true)settings()},6)
        if(labProbeStatusAddress==address && labProbeStatus.isNotBlank())tile.addBlock(label(labProbeStatus,11f,accent),4)
        tile.addBlock(label("10 phép thử đọc pin. Không đổi âm lượng, nhạc hay nguồn. Có thể thử lại khi cắm/rút sạc.",10f,0xffb6c7ca.toInt()),4)
        tile.addBlock(button("Sao chép nhật ký và kết quả kiểm tra"){labLogCopy(address)},6)
        val annotation=prefs.getString("lab.batteryPlug."+address,"unknown")
        tile.addBlock(button("Đánh dấu sạc: "+when(annotation){"plugged"->"Đã cắm";"unplugged"->"Đã rút";else->"Chưa đánh dấu"}){
            showChoices("Trạng thái dây sạc","Tùy chọn để đối chiếu với dữ liệu tự đọc; không điều khiển sạc.",listOf(
                Choice("Đã cắm sạc"){prefs.edit().putString("lab.batteryPlug."+address,"plugged").putLong("lab.batteryPlugAt."+address,System.currentTimeMillis()).apply();labLogDue=0;refreshBatteryDashboard()},
                Choice("Đã rút sạc"){prefs.edit().putString("lab.batteryPlug."+address,"unplugged").putLong("lab.batteryPlugAt."+address,System.currentTimeMillis()).apply();labLogDue=0;refreshBatteryDashboard()},
                Choice("Không xác định"){prefs.edit().putString("lab.batteryPlug."+address,"unknown").putLong("lab.batteryPlugAt."+address,System.currentTimeMillis()).apply();refreshBatteryDashboard()}
            ))
        },6)
        tile.addBlock(button("Xóa nhật ký"){
            showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Xóa nhật ký nghiên cứu?"))
                .setMessage(ui("Không xóa lịch sử pin thông thường.")).setNegativeButton(ui("Hủy"),null)
                .setPositiveButton(ui("Xóa")){_,_->
                    if(classic?.address==address){
                        labSetTestMode(address,false)
                        if(labProbeRun!=null)labProbeStop()
                        if(labLogRunning || labProbeInFlight || labUploadBusy){Toast.makeText(this,ui("Đang ghi hoặc gửi mẫu; hãy xóa lại sau khi hoàn tất."),Toast.LENGTH_SHORT).show();refreshBatteryDashboard()}
                        else batteryWorker.execute{
                            val ok=runCatching{listOf(labLogFile(address),labProbeFile(address),labUploadPending(address)).map{!it.exists() || it.delete()}.all{it}}.getOrDefault(false)
                            main.post{if(!destroyed && classic?.address==address){if(ok){labLogCount=0;labLogStatus="Đã xóa nhật ký"}else labLogStatus="Không xóa được nhật ký";refreshBatteryDashboard()}}
                        }
                    }
                }.create())
        },6)
        tile.addBlock(label("Lưu riêng theo loa, tối đa 720 mẫu; sao chép 100 mẫu và 40 phép thử mới nhất. Không gửi tên bài hát, serial hoặc MAC. Khi bật test, có thể tiếp tục lấy mẫu trong nền nếu Android cho phép.",10f,0xffb6c7ca.toInt()),5)
        body.addBlock(tile,10)
    }
    private fun labBatteryCards(body:LinearLayout,address:String,data:List<BatterySample>,now:Long,level:Int){
        val design=labCachedCode(address)?.let{LabIdentity.lookup(it)?.model}?.let{LabBatteryHealth.design(it)}
        val tile=card()
        tile.addBlock(label("Sức khỏe pin",15f,Color.WHITE,true),0)
        val key="lab.batteryMeasured."+address
        if(design!=null){
            tile.addBlock(label("Dung lượng thiết kế: "+design.mah+" mAh",15f,accent,true),6)
            tile.addBlock(label(String.format(java.util.Locale.US,"%.1f V · %.2f Wh",design.voltage,design.wh)+" · "+design.source,11f,0xffb6c7ca.toInt()),4)
            val measured=prefs.getInt(key,0)
            val wear=if(prefs.getInt(key+".design",0)==design.mah)LabBatteryHealth.wear(design.mah,measured) else null
            tile.addBlock(label(if(wear==null)"Độ chai: chưa có dung lượng thực đo" else String.format(java.util.Locale.US,"Độ chai: %.1f%% · %d mAh thực đo",wear,measured),16f,Color.WHITE,true),8)
            if(wear!=null){
                val at=prefs.getLong(key+".at",0)
                tile.addBlock(label("Số đo nhập tay · "+java.text.DateFormat.getDateInstance().format(java.util.Date(at)),10f,0xffb6c7ca.toInt()),4)
            }
            tile.addBlock(button("Nhập dung lượng đã đo"){
                if(classic?.address==address){
                    val field=EditText(this).apply{inputType=android.text.InputType.TYPE_CLASS_NUMBER;hint="mAh";if(measured>0)setText(measured.toString())}
                    val dialog=AlertDialog.Builder(this).setTitle(ui("Dung lượng pin thực đo"))
                        .setMessage(ui("Nhập số mAh sạc đầy do thiết bị đo hoặc kỹ thuật viên xác định. Không nhập phần trăm pin hoặc điện lượng USB."))
                        .setView(field).setNegativeButton(ui("Hủy"),null).setNeutralButton(ui("Xóa số đo")){_,_->if(classic?.address==address){prefs.edit().remove(key).remove(key+".at").remove(key+".design").apply();refreshBatteryDashboard()}}
                        .setPositiveButton(ui("Lưu"),null).create()
                    showThemedDialog(dialog)
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                        val v=field.text.toString().toIntOrNull()
                        if(v==null || LabBatteryHealth.wear(design.mah,v)==null){field.error="Số mAh không hợp lệ";return@setOnClickListener}
                        if(classic?.address==address){prefs.edit().putInt(key,v).putInt(key+".design",design.mah).putLong(key+".at",System.currentTimeMillis()).apply();dialog.dismiss();refreshBatteryDashboard()}
                    }
                }
            },8)
        }else tile.addBlock(label("Dung lượng thiết kế và độ chai: chưa có dữ liệu xác minh cho model này",12f,0xffb6c7ca.toInt()),6)
        val base="lab.batteryBaseline."+address
        val at=prefs.getLong(base+".at",0L)
        val vol=prefs.getInt(base+".vol",-1)
        val rate=java.lang.Double.longBitsToDouble(prefs.getLong(base+".rate",0L))
        val week=7L*24*3600000
        val current=LabBatteryHealth.rate(data,vol,maxOf(at+1,now-week),now)
        val change=current?.let{LabBatteryHealth.runtimeChange(rate,it)}
        tile.addBlock(label("Suy giảm thời lượng sử dụng",13f,Color.WHITE,true),12)
        tile.addBlock(label(if(at==0L)"Chưa lưu mốc so sánh" else if(change==null)"Đang thu thập mẫu tương đương sau mốc" else String.format(java.util.Locale.US,"Thời lượng %s %.1f%% so với mốc",if(change>=0)"giảm" else "tăng",kotlin.math.abs(change)),12f,accent),4)
        if(at>0)tile.addBlock(label("Mốc: "+java.text.DateFormat.getDateInstance().format(java.util.Date(at))+" · âm lượng "+(vol*100f/31).roundToInt()+"%",10f,0xffb6c7ca.toInt()),4)
        val candidate=LabBatteryHealth.rate(data,level,now-week,now)
        tile.addBlock(button(if(at==0L)"Lưu mốc thời lượng" else "Đặt lại mốc thời lượng"){
            if(classic?.address==address && candidate!=null){
                prefs.edit().putLong(base+".at",now).putInt(base+".vol",level).putLong(base+".rate",java.lang.Double.doubleToRawLongBits(candidate)).apply();refreshBatteryDashboard()
            }else Toast.makeText(this,ui("Cần ít nhất 2 giờ phát nhạc và giảm 15% pin ở âm lượng tương đương."),Toast.LENGTH_LONG).show()
        },8)
        tile.addBlock(label("Suy giảm thời lượng là chỉ số tham khảo, không phải độ chai đo trực tiếp.",10f,0xffb6c7ca.toInt()),4)
        body.addBlock(tile,10)
        val diag=card()
        diag.addBlock(label("Thông tin pin",15f,Color.WHITE,true),0)
        diag.addBlock(label(labBatteryDetails(address),12f,0xffb6c7ca.toInt()),6)
        val supported=labCachedCode(address)?.let{LabIdentity.canRename(it)}==true
        val read=button("Cập nhật thông tin pin"){
            val device=classic
            if(device!=null && device.address==address){
                if(connectionBusy() || labQueuedAction!=null)Toast.makeText(this,ui("Bluetooth đang bận, thử lại sau."),Toast.LENGTH_SHORT).show()
                else{Toast.makeText(this,ui("Đang đọc thông tin pin…"),Toast.LENGTH_SHORT).show();labReadLegacyExtras(device,listOf("chargingRaw"))}
            }
        }
        read.isEnabled=supported
        diag.addBlock(read,8)
        diag.addBlock(button("Kiểm tra sức khỏe pin"){
            val device=classic
            if(device!=null && device.address==address)labProbeBattery(device)
        },8)
        val soc=button("Đọc thêm dữ liệu quản lý pin"){
            val device=classic
            if(device!=null && device.address==address){
                if(connectionBusy() || labQueuedAction!=null)Toast.makeText(this,ui("Bluetooth đang bận, thử lại sau."),Toast.LENGTH_SHORT).show()
                else labReadLegacyExtras(device,listOf("socRaw"))
            }
        }
        soc.isEnabled=supported;diag.addBlock(soc,8)
        diag.addBlock(button("Xem dữ liệu kỹ thuật"){labBatteryTechnical(address)},8)
        if(!supported)diag.addBlock(label("SPP pin nâng cao chưa xác minh cho model này.",10f,0xffb6c7ca.toInt()),4)
        body.addBlock(diag,10)
        labLogCard(body,address)
    }
    private fun batteryDuration(hours:Double?):String{
        if(hours==null || !hours.isFinite() || hours<0 || hours>240)return "Chưa đủ dữ liệu"
        val minutes=(hours*60/5).roundToInt()*5
        return if(minutes>=60)"${minutes/60} giờ ${minutes%60} phút" else "$minutes phút"
    }
    private fun refreshBatteryDashboard(){
        val body=batteryBody ?: return
        val address=classic?.address ?: return
        val token=++batteryViewToken
        val mode=batteryMode()
        val level=if(volumeVerified)volume ?: -1 else -1
        val now=System.currentTimeMillis()
        val range=batteryRangeHours
        val name=displayName()
        val capacity=trialCapacity(address)
        batteryWorker.execute{
            val data=runCatching{batteryHistory.read(address,now)}.getOrElse{emptyList()}
            val forecast=BatteryAnalytics.forecast(data,mode,level,now)
            val last=data.lastOrNull()
            val lastRaw=data.lastOrNull{it.currentRaw!=null && it.plugged!=null}
            val liveTrial=if(capacity!=null && last!=null && lastRaw!=null)
                BatteryAnalytics.trialSnapshot(BatteryAnalytics.trialDischarge(data,capacity,last.percent,now),lastRaw.at,last.percent,capacity) else null
            if(liveTrial!=null)saveTrialCache(address,liveTrial)
            val cachedTrial=capacity?.let{readTrialCache(address,it,now)}
            val provisionalTrial=if(capacity!=null && last!=null)BatteryAnalytics.recentDischarge(data,capacity,last.percent,now) else null
            val trial=liveTrial ?: cachedTrial ?: provisionalTrial
            val sessions=BatteryAnalytics.charges(data,now)
            val chargePower=capacity?.let{BatteryAnalytics.chargePower(data,it,now,forecast.chargeHours)}
            main.post{
                if(destroyed || token!=batteryViewToken || batteryDialog?.isShowing!=true || classic?.address!=address)return@post
                if(batteryViewportAddress!=address){batteryViewport=BatteryTimeViewport();batteryViewportAddress=address}
                if(batteryViewport.touching)return@post
                body.removeAllViews()
                val latest=data.lastOrNull()
                val percent=batteryValue ?: latest?.percent
                body.addBlock(label("Lịch sử pin",15f,Color.WHITE,true),0)
                body.addBlock(label(if(labRemoteEnabled(address) && (labProgressRemoteActive || (labRemoteQueueAddress==address && labRemoteQueueCount>0)))"Đang kiểm thử · lấy mẫu pin từ bài test hoặc lúc rảnh" else "Cập nhật mỗi 5 giây khi Bluetooth rảnh",11f,accent),4)
                val ranges=row()
                for((hours,title) in listOf(6 to "6 giờ",24 to "24 giờ",168 to "7 ngày")){
                    ranges.addWeight(button(title,hours==range){batteryRangeHours=hours;batteryViewport.reset();refreshBatteryDashboard()},if(hours==6)0 else 6)
                }
                body.addBlock(ranges,6)
                val from=now-range*3600000L
                val graph=BatteryGraph(this,data,from,now,accent,forecast,batteryViewport)
                graph.contentDescription=ui("Biểu đồ phần trăm pin và điện áp theo thời gian. Chụm hai ngón để thu phóng, kéo ngang để xem, chạm đúp để đặt lại.")
                body.addView(graph,LinearLayout.LayoutParams(-1,dp(210)).apply{topMargin=dp(8)})
                body.addBlock(label("Vuốt trái/phải xem lịch sử · Chụm để zoom · Chạm đúp về hiện tại",10f,0xffb6c7ca.toInt()),3)
                body.addBlock(label(batteryVoltageText(data.lastOrNull{it.voltageMv!=null},now),16f,0xffffa04d.toInt(),true),6)
                body.addBlock(label(batteryCapacityText(capacity,percent),13f,Color.WHITE,true),4)
                val trialText=when{
                    trial==null->if(forecast.charging)"Dòng xả: chưa có mẫu khi rút sạc" else "Dòng xả: chưa có mẫu hợp lệ"
                    liveTrial!=null->String.format(java.util.Locale.US,"Dòng xả TB 5 phút: %.0f mA (thử nghiệm)",trial.average)
                    cachedTrial!=null->String.format(java.util.Locale.US,"Dòng xả TB lần trước: %.0f mA (thử nghiệm)",trial.average)
                    else->String.format(java.util.Locale.US,"Dòng xả gần nhất: %.0f mA (ước tính sơ bộ)",trial.average)
                }
                body.addBlock(label(trialText,13f,0xffffa04d.toInt(),true),4)
                settingToggle(body,"Đọc pin khi mở quản lý pin","voiceOnBatteryDashboard",true)
                if(lastRaw!=null && (forecast.charging || trial==null))body.addBlock(label("Dòng trung bình loa báo: "+lastRaw.currentRaw+" (giá trị thô"+if(forecast.charging)", đang cắm sạc)" else ")",10f,0xffb6c7ca.toInt()),3)
                if(liveTrial==null && trial!=null){
                    val stamp=java.text.SimpleDateFormat("HH:mm · dd/MM",java.util.Locale.getDefault()).format(java.util.Date(trial.at))
                    body.addBlock(label(if(cachedTrial!=null)"Kết quả gần nhất · $stamp · pin "+trial.percent+"%" else "Mẫu xả thực tế gần nhất · $stamp · chưa đủ trung bình 5 phút",10f,0xffb6c7ca.toInt()),3)
                }
                body.addBlock(label("Cam: điện áp loa báo. Nét đứt cam: tham chiếu 4,20 V (Li-ion 1 cell). Chưa hiệu chuẩn bằng đồng hồ đo.",10f,0xffb6c7ca.toInt()),4)
                if(data.lastOrNull{it.voltageMv!=null}?.voltageMv?.let{it>4250}==true)
                    body.addBlock(label("Điện áp loa báo vượt 4,25 V · nếu đang sạc, rút sạc và kiểm tra bằng thiết bị đo phù hợp.",12f,0xffffa04d.toInt(),true),4)
                body.addBlock(label("Nét liền: lịch sử đã làm mượt và nội suy. Nét đứt: dự báo. Cùng trục thời gian. "+if(forecast.provisional)"Ước tính sơ bộ từ ít mẫu." else "Không suy ra khi chưa có xu hướng đủ tin cậy.",10f,0xffb6c7ca.toInt()),4)
                val hero=card()
                hero.addBlock(label(name,13f,accent,true),0)
                hero.addBlock(label(percent?.let{"$it%"} ?: "—",38f,Color.WHITE,true),2)
                if(forecast.plugged==true)hero.addBlock(label(if(percent==100)"Đã đầy · đang cắm sạc" else "⚡ Đang sạc",14f,0xffa7d8b2.toInt(),true),4)
                else if(forecast.plugged==false)hero.addBlock(label("Đang dùng pin",12f,accent),4)
                else if(forecast.charging)hero.addBlock(label("Pin đang tăng · chưa xác nhận cắm sạc",11f,accent),4)
                val updated=latest?.let{java.text.SimpleDateFormat("HH:mm:ss · dd/MM/yyyy",java.util.Locale.getDefault()).format(java.util.Date(it.at))}
                hero.addBlock(label(if(updated==null)"Chưa có dữ liệu BLE" else "Lần đọc gần nhất: $updated",11f,0xffb6c7ca.toInt()),4)
                if(latest!=null && now-latest.at>BatteryAnalytics.MAX_GAP)hero.addBlock(label("Dữ liệu đã cũ, nhấn Đọc pin để cập nhật.",11f,accent),4)
                body.addBlock(hero,10)
                val metrics=row().apply{gravity=Gravity.TOP}
                val left=card();left.addBlock(label("Còn lại",12f,accent,true),0);left.addBlock(label(batteryDuration(trial?.hours ?: forecast.remainingHours),16f,Color.WHITE,true),6)
                left.addBlock(label(when{
                    liveTrial!=null->"Thử nghiệm theo dòng xả TB 5 phút"
                    cachedTrial!=null->"Kết quả lần trước · chờ mẫu xả mới"
                    provisionalTrial!=null->if(forecast.charging)"Khi rút sạc · dựa trên mẫu xả trước" else "Ước tính sơ bộ · mẫu xả gần nhất"
                    forecast.remainingHours==null->"Chưa đủ lịch sử xả pin"
                    forecast.charging->"Ước tính khi rút sạc từ lịch sử xả"
                    else->"Ước tính theo lịch sử sử dụng"
                },10f,0xffb6c7ca.toInt()),4)
                if(trial!=null && forecast.remainingHours!=null)left.addBlock(label("Theo lịch sử: "+batteryDuration(forecast.remainingHours),10f,0xffb6c7ca.toInt()),4)
                val right=card();right.addBlock(label("Đến 100%",12f,accent,true),0);right.addBlock(label(if(percent==100)"Đã đầy" else batteryDuration(forecast.chargeHours),16f,Color.WHITE,true),6)
                right.addBlock(label(when{
                    percent==100->"Pin đã đầy"
                    chargePower?.fromForecast==true->"Trung bình đến 100%"
                    forecast.plugged==true->"Theo tốc độ sạc hiện tại"
                    forecast.charging->"Theo xu hướng sạc"
                    else->"Nếu bắt đầu sạc · theo lịch sử"
                },10f,0xffb6c7ca.toInt()),4)
                if(forecast.plugged==true && percent!=100){
                    right.addBlock(label(chargePower?.let{String.format(java.util.Locale.US,"Dòng sạc: ≈ %.0f mA",it.milliamps)} ?: "Dòng sạc: —",11f,Color.WHITE,true),5)
                    right.addBlock(label(chargePower?.watts?.let{String.format(java.util.Locale.US,"Công suất: ≈ %.2f W",it)} ?: "Công suất: —",11f,Color.WHITE,true),3)
                }
                metrics.addView(left,LinearLayout.LayoutParams(0,-1,1f));metrics.addView(right,LinearLayout.LayoutParams(0,-1,1f).apply{leftMargin=dp(8)});body.addBlock(metrics,8)
                labBatteryCards(body,address,data,now,level)
                settingToggle(body,"Ghi pin khi chạy nền","backgroundBattery",true,"Chỉ đọc loa BLE đã xác minh, khoảng 5 phút/lần"){refreshScheduleService()}
                body.addBlock(label("5 lần sạc gần nhất",15f,Color.WHITE,true),14)
                if(sessions.isEmpty())body.addBlock(label("Chưa quan sát được phiên sạc đủ dữ liệu.",12f,0xffb6c7ca.toInt()),6)
                for(session in sessions.take(5)){
                    val tile=card()
                    tile.addBlock(label("${session.startPercent}% → ${session.endPercent}%",16f,Color.WHITE,true),0)
                    val date=java.text.SimpleDateFormat("dd/MM/yyyy · HH:mm",java.util.Locale.getDefault()).format(java.util.Date(session.start))
                    tile.addBlock(label("$date · "+batteryDuration((session.end-session.start)/3600000.0),12f,accent),4)
                    tile.addBlock(label(if(session.endPercent==100)"Đã quan sát pin đạt 100%" else if(session.active)"Đang tăng pin" else "Phiên sạc quan sát được (có thể chưa đầy)",10f,0xffb6c7ca.toInt()),4)
                    body.addBlock(tile,6)
                }
                body.addBlock(label("Ước tính học từ lịch sử của riêng loa. BLE chỉ báo phần trăm; phiên sạc được suy luận từ mức pin tăng. Không phải số đo dòng sạc hay sức khỏe pin.",11f,0xffb6c7ca.toInt()),12)
            }
        }
    }
    private var bleName = ""
    private var scanCallback: ScanCallback? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanDialog: AlertDialog? = null
    private var pendingPermission: (() -> Unit)? = null
    private var pendingPermissionDenied: (() -> Unit)? = null
    private var destroyed = false
    private val immersive=true
    private var mediaControls:View?=null
    private var mediaTimes:View?=null
    private var timerLabel:TextView?=null
    private val schedules by lazy{loadSchedules()}
    private var scheduleListDialog:AlertDialog?=null
    private var scheduleListBody:LinearLayout?=null
    private var settingsDialog:AlertDialog?=null
    private var settingsScroll:ScrollView?=null
    private var settingsScheduleRow:TextView?=null
    private var idleSince=0L
    private var lowBatteryPlugged:Boolean?=null
    private var lowBatteryPrevious:Int?=null
    private var lowBatteryDischarging=false
    private fun resetLowBatteryObservation(){
        lowBatteryPlugged=null;lowBatteryPrevious=null;lowBatteryDischarging=false
    }
    private var lastTrackTint:Int?=null
    private val maintenanceWorker=Executors.newSingleThreadExecutor()
    private var updateChecking=false
    private var updateCancellation:UpdateCancellation?=null
    private var updateStatus="Kiểm tra phiên bản"
    private var pendingInstaller=false
    private fun checkRelease(manual:Boolean=false){
        if(destroyed || !manual || pendingInstaller)return
        if(updateChecking){if(updateCancellation?.cancelled==true)feedback("Đang dừng lượt cập nhật trước.");return}
        updateChecking=true
        val cancellation=UpdateCancellation();updateCancellation=cancellation
        val panel=column().apply{setPadding(dp(18),dp(8),dp(18),dp(18))}
        val loading=row().apply{setPadding(dp(12),dp(12),dp(12),dp(12));background=bg(0x0effffff,16)}
        val spinner=ProgressBar(this).apply{isIndeterminate=true;indeterminateTintList=ColorStateList.valueOf(accent)}
        loading.addView(spinner,LinearLayout.LayoutParams(dp(30),dp(30)))
        val words=column()
        words.addBlock(label("Đang kiểm tra phiên bản",15f,Color.WHITE,true),0)
        val progressMessage=label("Đang tìm bản APK mới nhất…",12f,accent)
        words.addBlock(progressMessage,5);loading.addWeight(words,12);panel.addBlock(loading,0)
        panel.addBlock(label("Phiên bản hiện tại: "+packageManager.getPackageInfo(packageName,0).versionName,11f,0xffb6c7ca.toInt()),10)
        val progress=AlertDialog.Builder(this).setCancelable(false).create()
        val actions=row().apply{gravity=Gravity.END}
        actions.addView(button("Hủy cập nhật",true){
            cancellation.cancel()
            updateStatus="Đã hủy cập nhật"
            progress.dismiss()
        },LinearLayout.LayoutParams(-2,dp(42)))
        panel.addBlock(actions,14)
        showCompactUpdateDialog(progress,panel)
        maintenanceWorker.execute{
            val result=runCatching{ApkUpdater.download(this,cancellation){message->main.post{if(!destroyed && !cancellation.cancelled && progress.isShowing)progressMessage.text=message}}}
            main.post{
                updateChecking=false;updateCancellation=null
                if(cancellation.cancelled || destroyed){
                    ApkUpdater.discard(this)
                    if(!destroyed){updateStatus="Đã hủy cập nhật";feedback(updateStatus);progress.dismiss()}
                    return@post
                }
                progress.dismiss()
                if(result.isSuccess){
                    val file=result.getOrNull()
                    if(file==null){updateStatus="Đang dùng bản mới nhất";showUpdateResult("Cập nhật",updateStatus)}
                    else{updateStatus="Đã tải bản cập nhật";installDownloaded()}
                }else{
                    updateStatus="Không thể cập nhật"
                    showUpdateResult(updateStatus,result.exceptionOrNull()?.message ?: "Lỗi tải APK")
                }
            }
        }
    }
    private fun showCompactUpdateDialog(dialog:AlertDialog,content:View){
        // Replace the platform AlertDialog layout (including its empty message/button panels).
        // The content is the only measured child; the compact background has no bitmap minimum size.
        showThemedDialog(dialog,compact=true)
        if(!dialog.isShowing)return
        dialog.setContentView(content)
        val window=dialog.window ?: return
        window.decorView.minimumHeight=0
        window.setLayout(minOf((resources.displayMetrics.widthPixels*0.84f).toInt(),dp(340)),android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        content.requestLayout()
    }
    private fun showUpdateResult(heading:String,message:String){
        val dialog=AlertDialog.Builder(this).create()
        val panel=column().apply{setPadding(dp(18),dp(16),dp(18),dp(12))}
        panel.addBlock(label(heading,19f,Color.WHITE,true),0)
        panel.addBlock(label(message,14f,Color.WHITE),8)
        val actions=row().apply{gravity=Gravity.END}
        actions.addView(button("Xong",true){dialog.dismiss()},LinearLayout.LayoutParams(dp(84),dp(42)))
        panel.addBlock(actions,14)
        val scroll=ScrollView(this).apply{isFillViewport=false;addView(panel)}
        showCompactUpdateDialog(dialog,scroll)
    }
    private fun installDownloaded(){
        if(Build.VERSION.SDK_INT>=26 && !packageManager.canRequestPackageInstalls()){
            pendingInstaller=true
            runCatching{startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,android.net.Uri.parse("package:"+packageName)))}.onFailure{pendingInstaller=false;feedback("Không mở được quyền cài ứng dụng.")}
            return
        }
        pendingInstaller=false
        runCatching{
            val uri=android.net.Uri.parse("content://"+packageName+".updates/update.apk")
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure{showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Không mở được bộ cài")).setMessage(it.message).setPositiveButton(ui("Xong"),null).create())}
    }

    private fun deviceKey(prefix:String)=classic?.address?.let{prefix+it}
    private fun displayName():String {
        val alias=deviceKey("alias.")?.let{prefs.getString(it,null)}
        val verified=deviceKey("lab.name.")?.let{prefs.getString(it,null)}
        return alias?.takeIf{it.isNotBlank()} ?: verified?.takeIf{it.isNotBlank()} ?: runCatching{classic?.name ?: bleName.ifEmpty{"BOOM 3"}}.getOrDefault("BOOM 3")
    }
    private fun renameSpeaker(){
        val key=deviceKey("alias.") ?: run{feedback("Chọn loa trước.");return}
        val field=EditText(this).apply{setSingleLine(true);setText(displayName());selectAll();filters=arrayOf(android.text.InputFilter.LengthFilter(40))}
        val dialog=AlertDialog.Builder(this).setTitle(ui("Tên hiển thị của loa")).setView(field)
            .setPositiveButton(ui("Lưu")){_,_->prefs.edit().putString(key,field.text.toString().trim()).apply();sync()}
            .setNeutralButton(ui("Tên gốc")){_,_->prefs.edit().remove(key).apply();sync()}.setNegativeButton(ui("Hủy"),null).create()
        showThemedDialog(dialog)
    }
    // Use the existing serialized RFCOMM worker, deadline and permission guard.
    // Identity operations return null so they never update the volume state.
    private var labQueuedAddress:String?=null
    private var labQueuedAction:(()->Unit)?=null
    private var labQueueUntil=0L
    private fun labWhenReady(device:BluetoothDevice,action:()->Unit){
        if(observationPriority())return
        labQueuedAddress=device.address;labQueuedAction=action
        labQueueUntil=SystemClock.elapsedRealtime()+60000L
        if(!labDrainQueue())feedback("Đang chờ Bluetooth rảnh; lệnh LAB đã được xếp hàng.")
    }
    private fun labDrainQueue():Boolean{
        if(observationPriority())return false
        val action=labQueuedAction ?: return false
        if(destroyed || !foreground || classic?.address!=labQueuedAddress || SystemClock.elapsedRealtime()>labQueueUntil){
            labQueuedAction=null;labQueuedAddress=null
            if(!destroyed && foreground)feedback("Lệnh LAB đã hết thời gian chờ hoặc loa đã thay đổi.")
            return false
        }
        if(connectionBusy() || waitingForOff() || scanDialog!=null || scanCallback!=null)return false
        labQueuedAction=null;labQueuedAddress=null
        action()
        return true
    }
    private val labAutoAttempts=mutableSetOf<String>()
    private fun labCachedName(address:String)=prefs.getString("lab.name."+address,null)
    private fun labCachedCode(address:String)=prefs.getInt("lab.color."+address,-1).takeIf{LabIdentity.lookup(it)!=null}
    private fun labIdentityComplete(address:String)=!LabFirstConnectionPolicy.needsIdentity(labCachedName(address),labCachedCode(address)!=null)
    private fun labAutoColor()=deviceKey("lab.appearanceChoice.")?.let{prefs.getString(it,null)=="auto"} ?: false
    private fun labApplyDetectedAppearance(){
        val device=classic ?: return
        val item=labCachedCode(device.address)?.let{LabIdentity.lookup(it)}
        item?.artwork?.takeIf{id->finishes.any{it.id==id}}?.let{finishId=it}
        prefs.edit().putString("speakerFinishID",finishId).putString("lab.finish."+device.address,finishId).apply()
        render();refreshDialogTheme()
    }
    private fun labRestoreAppearance(){
        val device=classic ?: return
        val id=if(labAutoColor())labCachedCode(device.address)?.let{LabIdentity.lookup(it)?.artwork}
            else prefs.getString("lab.finish."+device.address,null)
        id?.takeIf{value->finishes.any{it.id==value}}?.let{finishId=it}
    }
    private fun labRememberPromptTime(address:String){
        if(!labIdentityComplete(address) || prefs.contains("lab.appearanceChoice."+address))return
        val key="lab.identityReadAt."+address
        val now=System.currentTimeMillis()
        val at=prefs.getLong(key,0L)
        if(at<=0L || at>now)prefs.edit().putLong(key,now).apply()
    }
    private fun labMaybePrompt(){
        val device=classic ?: return
        val address=device.address
        if(!foreground || destroyed || !labIdentityComplete(address))return
        val connected=!powerRequestedOff && (routedToSpeaker() || freshVolumeEvidence())
        if(!connected)return
        labRememberPromptTime(address)
        val key="lab.appearanceChoice."+address
        val canShow=!connectionBusy() && labQueuedAction==null && themedDialogs.isEmpty() && !draggingVolume && !mediaDragging && micState==0
        if(!LabFirstConnectionPolicy.promptDue(true,prefs.getString(key,null),prefs.getLong("lab.identityReadAt."+address,0L),System.currentTimeMillis(),canShow))return
        val code=labCachedCode(address) ?: return
        val item=LabIdentity.lookup(code) ?: return
        val available=labArtwork.has(code) || item.artwork?.let{id->finishes.any{it.id==id}}==true
        // Record the decision before presenting: back/cancel means keep the existing image.
        prefs.edit().putString(key,"keep").putString("lab.finish."+address,finishId).apply()
        val dialog=AlertDialog.Builder(this)
            .setTitle(ui("Đổi ảnh loa?"))
            .setMessage("Đã nhận diện "+item.model+" · "+item.color+". Bạn có muốn đổi ảnh loa không? Có thể thay đổi lại trong Cài đặt.")
            .setNegativeButton(ui("Giữ nguyên"),null)
            .setPositiveButton(if(available)"Đổi theo màu loa" else "Chọn ảnh"){_,_->
                if(classic?.address==address){
                    if(available){prefs.edit().putString(key,"auto").apply();labApplyDetectedAppearance();feedback("Đã đổi ảnh loa: "+item.color)}
                    else appearance()
                }
            }.create()
        showThemedDialog(dialog,compact=true)
    }
    private fun labMaybeIdentify():Boolean{
        if(observationPriority())return false
        if(labHciCapture)return false
        val device=classic ?: return false
        if(labIdentityComplete(device.address)){
            if(batteryLinkedBle()!=null && !connectionBusy() && labQueuedAction==null && !powerRequestedOff && (routedToSpeaker() || freshVolumeEvidence()) && !prefs.getBoolean("lab.infoChecked."+device.address,false) && labInfoAttempts.add(device.address)){
                labReadExtras(device);return true
            }
            return false
        }
        if(labQueuedAction!=null || connectionBusy() || powerRequestedOff || waitingForOff() || (!freshVolumeEvidence() && !routedToSpeaker() && batteryLinkedBle()==null) || labAutoAttempts.contains(device.address))return false
        labAutoAttempts.add(device.address)
        labReadIdentity()
        return true
    }
    private val labColor4Id=UUID.fromString("54F7F292-7EBB-4267-83C2-8E6EE7E881FF")
    private val labColor3Id=UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
    private val labNameId=UUID.fromString("00002a00-0000-1000-8000-00805f9b34fb")
    private val labDeviceInfoService=UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
    private val labInfoFields=linkedMapOf(
        UUID.fromString("00002a25-0000-1000-8000-00805f9b34fb") to "serial",
        UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb") to "firmware",
        UUID.fromString("00002a28-0000-1000-8000-00805f9b34fb") to "software",
        UUID.fromString("00002a27-0000-1000-8000-00805f9b34fb") to "hardware",
        UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb") to "manufacturer"
    )
    private val labBleInfo=mutableMapOf<String,String>()
    private val labInfoAttempts=mutableSetOf<String>()
    private var labExtrasOnly=false
    private fun labCachedInfo(address:String,field:String)=prefs.getString("lab.info."+field+"."+address,null)
    private var labManualExtras=false
    private var labBatteryProbe=false
    private val labBasService=UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val labBasFields=linkedMapOf(
        UUID.fromString("00002bea-0000-1000-8000-00805f9b34fb") to "basHealth",
        UUID.fromString("00002beb-0000-1000-8000-00805f9b34fb") to "basHealthInfo",
        UUID.fromString("00002bec-0000-1000-8000-00805f9b34fb") to "basBatteryInfo",
        UUID.fromString("00002bed-0000-1000-8000-00805f9b34fb") to "basLevelStatus",
        UUID.fromString("00002bee-0000-1000-8000-00805f9b34fb") to "basTime",
        UUID.fromString("00002bf0-0000-1000-8000-00805f9b34fb") to "basEnergy"
    )
    private fun labProbeBattery(device:BluetoothDevice){
        if(classic!=device || !foreground || destroyed)return
        val ble=batteryLinkedBle()
        if(ble==null){Toast.makeText(this,ui("Chưa liên kết BLE của loa."),Toast.LENGTH_SHORT).show();return}
        if(connectionBusy() || labQueuedAction!=null){Toast.makeText(this,ui("Bluetooth đang bận, thử lại sau."),Toast.LENGTH_SHORT).show();return}
        labWhenReady(device){
            labBatteryProbe=true;labExtrasOnly=true;labManualExtras=false;labForceIdentity=false
            labIdentityTarget=device.address;labBleCode=null;labBleName=null;labBleInfo.clear()
            connectBle(ble,BleTask.IDENTITY)
        }
    }
    private fun labReadLegacyExtras(device:BluetoothDevice,fields:List<String>){
        if(classic!=device || !foreground || destroyed || fields.isEmpty())return
        // Limit SPP fallback to the model whose SPP identity/rename is verified.
        if(labCachedCode(device.address)?.let{LabIdentity.canRename(it)}!=true){feedback("Chưa xác minh giao thức đọc bổ sung cho model này.");return}
        labWhenReady(device){
            if(classic!=device || !foreground || destroyed)return@labWhenReady
            val field=fields.first()
            var value:String?=null
            direct("Đọc thông tin bổ sung",completion={
                if(classic==device && !destroyed){
                    value?.let{if(field=="chargingRaw")storePairedBattery(device.address,it,System.currentTimeMillis(),batteryMode(),knownVolume() ?: -1) else prefs.edit().putString("lab.info."+field+"."+device.address,it).putLong("lab.infoAt."+field+"."+device.address,System.currentTimeMillis()).apply()}
                    if(batteryDialog?.isShowing==true){refreshBatteryDashboard();if(field in listOf("chargingRaw","socRaw"))Toast.makeText(this,if(value!=null)"Đã nhận dữ liệu pin" else "Loa chưa trả dữ liệu pin nâng cao",Toast.LENGTH_SHORT).show()}
                    if(fields.size>1 && foreground && labQueuedAction==null)labReadLegacyExtras(device,fields.drop(1))
                    else feedback(if(value!=null)"Đã đọc "+when(field){"hardwareRevision"->"revision SPP";"hardwareIdRaw"->"mã phần cứng";"chargingRaw"->"gói pin";"socRaw"->"biến quản lý pin";"serial"->"serial";else->"firmware"}+"; mở lại thông tin loa." else "Loa chưa trả dữ liệu ở bước cuối; các bước thành công đã được lưu.",6000L)
                }
            }){socket->
                value=when(field){
                    "serial"->LabIdentity.readSerial(socket.inputStream,socket.outputStream)
                    "firmware"->LabIdentity.readFirmware(socket.inputStream,socket.outputStream)
                    else->LabDiagnostics.read(socket.inputStream,socket.outputStream,field)
                }
                null
            }
        }
    }
    private fun labReadExtras(device:BluetoothDevice,manual:Boolean=false){
        val ble=batteryLinkedBle() ?: run{
            if(manual)labReadLegacyExtras(device,listOf("firmware","serial"))
            else feedback("Chưa có liên kết BLE để đọc serial và firmware.")
            return
        }
        labWhenReady(device){
            labBatteryProbe=false;labExtrasOnly=true;labManualExtras=manual;labForceIdentity=false;labIdentityTarget=device.address
            labBleCode=null;labBleName=null;labBleInfo.clear()
            connectBle(ble,BleTask.IDENTITY)
        }
    }
    private val labReads=ArrayDeque<BluetoothGattCharacteristic>()
    private var labReading:BluetoothGattCharacteristic?=null
    private var labBleCode:Int?=null
    private var labBleName:String?=null
    private var labIdentityTarget:String?=null
    private var labForceIdentity=false
    private fun labStoreIdentity(device:BluetoothDevice,code:Int?,name:String?):Boolean{
        if(classic!=device)return false
        val item=code?.let{LabIdentity.lookup(it)}
        if(code!=null && item!=null){
            prefs.edit().putInt("lab.color."+device.address,code).apply()
            if(labAutoColor())labApplyDetectedAppearance()
        }
        name?.let{prefs.edit().putString("lab.name."+device.address,it).apply()}
        labRememberPromptTime(device.address)
        if(item!=null)feedback(item.model+" · "+item.color+" · 0x"+code!!.toString(16))
        else if(name!=null)feedback("Tên thật: "+name+" · chưa xác định model")
        sync()
        return labIdentityComplete(device.address)
    }
    private fun labReadIdentity(force:Boolean=false)=withPermission {
        val device=classic ?: run{feedback("Chọn loa trước.");return@withPermission}
        labWhenReady(device){
            labBatteryProbe=false;labExtrasOnly=false;labManualExtras=false;labForceIdentity=force;labBleInfo.clear()
            if(!force && labIdentityComplete(device.address))return@labWhenReady
            val ble=batteryLinkedBle()
            if(ble!=null){
                labIdentityTarget=device.address;labBleCode=null;labBleName=null
                feedback("Đang đọc nhận diện qua BLE…")
                connectBle(ble,BleTask.IDENTITY)
            }else labReadSpp(device)
        }
    }
    private fun labReadSpp(device:BluetoothDevice){
        if(classic!=device || connectionBusy())return
        var code:Int?=null
        var realName:String?=null
        direct("Đọc model và màu loa",completion={
            if(classic==device){
                if(!labStoreIdentity(device,code,realName))feedback("Chưa đọc được mã màu. Dùng liên kết BLE đã xác minh để thử lại.")
            }
        }){s->
            if(labForceIdentity || labCachedCode(device.address)==null)code=LabIdentity.readColor(s.inputStream,s.outputStream)
            if(labForceIdentity || LabFirstConnectionPolicy.needsName(labCachedName(device.address)))realName=LabIdentity.readName(s.inputStream,s.outputStream)
            null
        }
    }
    private fun labNextRead(g:BluetoothGatt){
        if(gatt!==g || bleTask!=BleTask.IDENTITY)return
        while(labReads.isNotEmpty()){
            val c=labReads.removeFirst()
            if(labBleCode!=null && (c.uuid==labColor4Id || c.uuid==labColor3Id))continue
            labReading=c
            if(runCatching{g.readCharacteristic(c)}.getOrDefault(false)){gattBusy=true;gattTimeout(g);return}
        }
        finishBle(if(labBleCode!=null)"Đã đọc nhận diện BLE" else "BLE chưa đọc được mã màu")
    }
    private fun labRename(){
        val device=classic ?: run{feedback("Chọn loa trước.");return}
        val field=EditText(this).apply{setSingleLine(true);setText(labCachedName(device.address) ?: displayName());selectAll()}
        showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Đổi tên loa")).setMessage(ui("Chỉ BOOM 3 / MEGABOOM 3 đã xác minh. Tên sẽ thay đổi trên các thiết bị khác.")).setView(field)
            .setNegativeButton(ui("Hủy"),null).setPositiveButton(ui("Đổi tên")){_,_->
                val name=field.text.toString().trim()
                if(runCatching{LabIdentity.renamePacket(name)}.isFailure){feedback("Tên không hợp lệ hoặc quá 40 byte UTF-8.");return@setPositiveButton}
                if(classic!=device){feedback("Loa đã thay đổi.");return@setPositiveButton}
                labWhenReady(device){
                    val known=prefs.getInt("lab.color."+device.address,-1).takeIf{LabIdentity.canRename(it)}
                    var confirmed:String?=null
                    direct("Đổi tên thật",completion={
                        if(classic==device && confirmed!=null){
                            prefs.edit().putString("lab.name."+device.address,confirmed).remove("alias."+device.address).apply()
                            sync();QuickControls.refresh(this)
                            labRememberPromptTime(device.address)
                            feedback("Đã đổi tên loa: "+confirmed,6000L)
                            if(micState!=0)Toast.makeText(this,"Đã đổi tên loa: "+confirmed,Toast.LENGTH_SHORT).show()
                        }
                    }){s->confirmed=LabIdentity.rename(s.inputStream,s.outputStream,name,known);null}
                }
            }.create())
    }
    private fun labSetAutoAppearance(enabled:Boolean){
        val address=classic?.address ?: return
        prefs.edit().putString("lab.appearanceChoice."+address,if(enabled)"auto" else "keep").putString("lab.finish."+address,finishId).apply()
        if(enabled)labApplyDetectedAppearance() else {render();refreshDialogTheme()}
    }
    // LAB only. Share the existing RFCOMM worker: foreground listening never opens
    // a second Classic socket alongside the app's control commands.
    private class MagicSession(val address:String,val action:LabMagicButton.Action){
        @Volatile var stopped=false
            private set
        private var connection:BluetoothSocket?=null
        @Synchronized fun attach(s:BluetoothSocket):Boolean{
            if(stopped)return false
            connection=s;return true
        }
        fun stop(){
            val s=synchronized(this){if(stopped)return;stopped=true;connection}
            if(s!=null)Thread({runCatching{s.close()}},"BOOM-magic-close").apply{isDaemon=true}.start()
        }
    }
    private var magicSession:MagicSession?=null
    private var magicRetryAt=0L
    private var magicLastEventAt=-1L
    private var magicLastAddress:String?=null
    private var magicLastStatus:Boolean?=null
    private var magicLastMessage="Chưa kiểm tra trên loa"
    private fun magicAction()=classic?.address?.let{LabMagicButton.action(prefs.getString("lab.magic.action."+it,null))} ?: LabMagicButton.Action.DEFAULT
    private fun stopMagic(){magicSession?.stop()}
    private var magicTapProbe:LabMagicTapProbe?=null
    private var magicTapAddress:String?=null
    private var magicTapController:MediaController?=null
    private var magicTapCallback:MediaController.Callback?=null
    private var magicTapView:TextView?=null
    private var magicTapReport=""
    private fun magicEffectiveAction()=if(magicTapProbe!=null)LabMagicButton.Action.OBSERVE else magicAction()
    private fun magicTapFinish(reason:String){
        val probe=magicTapProbe ?: return
        val mediaAvailable=magicTapController!=null
        magicTapCallback?.let{cb->runCatching{magicTapController?.unregisterCallback(cb)}}
        magicTapCallback=null;magicTapController=null;magicTapProbe=null
        val report=reason+" · "+probe.summary(mediaAvailable)
        magicTapReport=(magicTapReport+"\n"+report).trim().takeLast(6000)
        magicTapView?.text=report
        magicTapAddress=null
        stopMagic();magicRetryAt=0
    }
    private fun magicTapStart(device:BluetoothDevice,count:Int){
        if(destroyed || !foreground || classic!=device || magicDialog?.isShowing!=true)return
        if(!routedToSpeaker()){feedback("Kết nối âm thanh với loa đang chọn trước khi test.");return}
        magicTapFinish("Dừng bài test trước")
        stopMagic()
        val controller=mediaSnapshot.controller
        val probe=LabMagicTapProbe(count,controller?.playbackState?.state,seekIdentity(controller?.metadata))
        magicTapProbe=probe;magicTapAddress=device.address;magicTapController=controller
        magicTapView?.text="Test nhấn "+count+" lần · 15 giây. Nhấn nút vật lý sau khi thấy Đang nghe; giữ nút vẫn được ghi nhưng không chạy tác vụ LAB."
        val callback=object:MediaController.Callback(){
            override fun onPlaybackStateChanged(state:PlaybackState?){
                if(magicTapProbe===probe && classic==device && routedToSpeaker() && probe.playback(state?.state)){
                    magicTapView?.text="Đang test "+count+" lần · "+probe.summary(true)
                }
            }
            override fun onMetadataChanged(metadata:MediaMetadata?){
                if(magicTapProbe===probe && classic==device && routedToSpeaker() && probe.metadata(seekIdentity(metadata))){
                    magicTapView?.text="Đang test "+count+" lần · "+probe.summary(true)
                }
            }
            override fun onSessionDestroyed(){
                if(magicTapProbe===probe)magicTapFinish("Phiên nhạc đã đóng")
            }
        }
        if(controller!=null){
            if(runCatching{controller.registerCallback(callback,main)}.isSuccess)magicTapCallback=callback
            else magicTapController=null
        }
        magicRetryAt=0
        magicPoll()
        main.postDelayed({
            if(magicTapProbe===probe){
                magicTapFinish(if(classic==device && foreground && routedToSpeaker())"Hết 15 giây" else "Mất kết nối hoặc đổi loa")
                if(!destroyed && foreground)magicPoll()
            }
        },15000L)
    }
    private var magicDialog:AlertDialog?=null
    private var magicStatusView:TextView?=null
    private var magicTraceView:TextView?=null
    private var magicTraceOwner:String?=null
    private val magicTrace=ArrayDeque<String>()
    private var magicFrameCount=0
    private fun magicTraceText()="RX: "+magicFrameCount+" gói\n"+magicTrace.joinToString("\n")
    private fun magicResetTrace(address:String){
        magicTraceOwner=address;magicTrace.clear();magicFrameCount=0
        magicTraceView?.text=magicTraceText()
    }
    private fun magicFrame(address:String,frame:ByteArray){
        if(magicTraceOwner!=address)magicResetTrace(address)
        magicFrameCount++
        val probe=magicTapProbe
        if(probe!=null && magicTapAddress==address && probe.frame(frame)){
            magicTapView?.text="Đang test "+probe.target+" lần · "+probe.summary(magicTapController!=null)
        }
        LabMagicButton.diagnostic(frame)?.let{
            if(magicTrace.size>=12)magicTrace.removeFirst()
            magicTrace.addLast(it)
        }
        magicTraceView?.text=magicTraceText()
    }
    private fun magicDialogsAllowed()=themedDialogs.all{it===settingsDialog || it===magicDialog}
    private fun magicReport(address:String,message:String){
        magicLastAddress=address;magicLastMessage=message
        if(classic?.address==address)magicStatusView?.text=message
    }
    private fun magicMenu(){
        val device=classic ?: run{feedback("Chọn loa trước.");return}
        val supported=labCachedCode(device.address)?.let{LabIdentity.canRename(it)}==true
        val panel=column().apply{setPadding(dp(16),dp(8),dp(16),dp(12))}
        panel.addBlock(label("Nhấn 1 lần: phát/tạm dừng · 2 lần: chuyển bài. Giữ nút: nghe sự kiện thử nghiệm khi app mở.",12f,0xffb6c7ca.toInt()),0)
        val status=label(if(magicLastAddress==device.address)magicLastMessage else "Chưa kiểm tra trên loa này",12f,Color.WHITE)
        panel.addBlock(status,8)
        if(magicTraceOwner!=device.address)magicResetTrace(device.address)
        val trace=label(magicTraceText(),11f,Color.WHITE).apply{setTextIsSelectable(true)}
        panel.addBlock(trace,6)
        val tapStatus=label("Nhấn nút thật trên loa để kiểm tra. Test không tự gửi lệnh phát nhạc.",12f,0xffb6c7ca.toInt()).apply{setTextIsSelectable(true)}
        panel.addBlock(tapStatus,8)
        val tapButtons=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        for(count in 1..3){
            val b=button("Test "+count+" lần",false){magicTapStart(device,count)}
            tapButtons.addView(b,LinearLayout.LayoutParams(0,-2,1f).apply{if(count>1)leftMargin=dp(4)})
        }
        panel.addBlock(tapButtons,4)
        panel.addBlock(button("Sao chép dữ liệu Magic",false){
            val clipboard=getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Magic Button LAB",magicLastMessage+"\n"+magicTraceText()+"\n"+magicTapReport))
            Toast.makeText(this,ui("Đã sao chép dữ liệu Magic"),Toast.LENGTH_SHORT).show()
        },4)
        panel.addBlock(button("Khôi phục kết nối RFCOMM",false){stopMagic();magicDialog?.dismiss();rfcommRecoveryMenu()},4)
        panel.addBlock(button("Spotify · 4 preset",false){stopMagic();magicDialog?.dismiss();labSpotifyMenu(device)},4)
        panel.addBlock(button("Đèn Magic · LAB",false){stopMagic();magicDialog?.dismiss();labLedMenu(device)},4)
        val options=column();panel.addBlock(options,4)
        val dialog=AlertDialog.Builder(this).setTitle(ui("Magic Button · LAB")).setView(ScrollView(this).apply{addView(panel)}).setNegativeButton(ui("Đóng"),null).create()
        fun refresh(){
            options.removeAllViews()
            for(choice in LabMagicButton.Action.entries){
                options.addBlock(choiceRow(Choice(choice.label,when(choice){
                    LabMagicButton.Action.DEFAULT->"Dùng chức năng mặc định của loa"
                    LabMagicButton.Action.OBSERVE->"Hiện mã sự kiện giữ nút; không gửi lệnh"
                    LabMagicButton.Action.SPOTIFY_PRESET->"Mở preset đã lưu khi nhận Magic; cần kết nối âm thanh"
                    else->"Thử nghiệm khi giữ nút Magic"
                },magicAction()==choice,supported || choice==LabMagicButton.Action.DEFAULT){
                    if(classic==device){
                        magicTapFinish("Đổi chức năng")
                        stopMagic()
                        prefs.edit().putString("lab.magic.action."+device.address,choice.name).apply()
                        magicRetryAt=0;magicLastStatus=null
                        magicResetTrace(device.address)
                        magicReport(device.address,if(choice==LabMagicButton.Action.DEFAULT)"Đã trở về mặc định" else "Đang chờ kết nối nghe nút…")
                        refresh()
                        magicPoll()
                    }
                }),6)
            }
        }
        magicDialog=dialog;magicStatusView=status;magicTraceView=trace;magicTapView=tapStatus
        refresh()
        showThemedDialog(dialog){if(magicDialog===dialog){magicTapFinish("Đóng bảng test");magicDialog=null;magicStatusView=null;magicTraceView=null;magicTapView=null}}
        magicPoll()
    }
    private fun magicPoll(){
        if(observationPriority())return
        if(labHciCapture)return
        if(labControlStress!=null)return
        val device=classic ?: return
        val action=magicEffectiveAction()
        val now=SystemClock.elapsedRealtime()
        if(classic?.address?.let{LabLedService.enabled(it)}==true || action==LabMagicButton.Action.DEFAULT || magicSession!=null || now<magicRetryAt || destroyed || !foreground)return
        val blocked=when{
            powerRequestedOff || waitingForOff()->"Loa chưa sẵn sàng"
            connectionBusy() || labQueuedAction!=null || scanCallback!=null || scanDialog!=null->"Chờ Bluetooth rảnh"
            !magicDialogsAllowed() || draggingVolume || mediaDragging || micState!=0 || desiredVolume.get()>=0 || pendingRelative!=0 || queuedMute->"Chờ thao tác khác kết thúc"
            !routedToSpeaker() && !freshVolumeEvidence()->"Chưa xác nhận kết nối âm thanh"
            labCachedCode(device.address)?.let{LabIdentity.canRename(it)}!=true->"Chưa nhận diện model Magic"
            else->null
        }
        if(blocked!=null){if(magicDialog?.isShowing==true)magicReport(device.address,blocked);return}
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED))return
        if(adapter?.isEnabled!=true)return
        val session=MagicSession(device.address,action)
        magicSession=session
        magicReport(device.address,"Đang mở kết nối nghe Magic…")
        worker.execute{
            var local:BluetoothSocket?=null
            var deadline:java.util.concurrent.ScheduledFuture<*>?=null
            var event:LabMagicButton.Event?=null
            var status:Boolean?=null
            var opened=false
            var error:String?=null
            var connectionMode=""
            var serviceHint=""
            val preferred=prefs.getBoolean("rfcommCompat."+device.address,false)
            val modes=LabMagicButton.connectionModes(preferred)
            for((attempt,insecure) in modes.withIndex()){
                if(session.stopped)break
                try{
                    if(device.bondState!=BluetoothDevice.BOND_BONDED)throw java.io.IOException("Loa chưa ghép đôi")
                    connectionMode=LabMagicButton.modeLabel(insecure)
                    main.post{if(magicSession===session && !session.stopped)magicReport(session.address,"Kết nối Magic · "+connectionMode+" · lần "+(attempt+1))}
                    if(attempt>0){
                        serviceHint=VolumeRecoveryPolicy.serviceHint(refreshRfcommService(device))
                        Thread.sleep(450L)
                    }
                    if(session.stopped)break
                    adapter.cancelDiscovery()
                    val active=if(insecure)device.createInsecureRfcommSocketToServiceRecord(spp)
                        else device.createRfcommSocketToServiceRecord(spp)
                    local=active
                    if(!session.attach(active))break
                    deadline=timer.schedule({runCatching{active.close()}},12,TimeUnit.SECONDS)
                    active.connect()
                    deadline?.cancel(false);deadline=null
                    if(session.stopped)break
                    opened=true
                    Thread.sleep(if(attempt==0)180L else 450L)
                    if(session.stopped)break
                    deadline=timer.schedule({runCatching{active.close()}},30,TimeUnit.SECONDS)
                    LabMagicButton.query(active.outputStream)
                    main.post{if(magicSession===session && !session.stopped)magicReport(session.address,"Đã kết nối "+connectionMode+" · TX 0444 · giữ nút")}
                    event=LabMagicButton.awaitEvent(active.inputStream,{value->
                        status=value
                        main.post{if(magicSession===session && !session.stopped){
                            magicLastStatus=value
                            magicReport(session.address,"Đang nghe · trạng thái loa: "+if(value)"1" else "0")
                        }}
                    },{session.stopped},{seen->
                        main.post{if(magicSession===session && !session.stopped)magicReport(session.address,"Nhận sự kiện: loại "+seen.type+" · retry "+seen.retry)}
                    },{frame->
                        // Captured official client ACKs status AND actual 0440 events.
                        LabMagicButton.acknowledgeStatus(active.outputStream,frame)
                        LabMagicButton.acknowledgeEvent(active.outputStream,frame)
                        main.post{if(magicSession===session && !session.stopped)magicFrame(session.address,frame)}
                    },allowWake=session.action==LabMagicButton.Action.SPOTIFY_PRESET)
                    break
                }catch(e:Exception){
                    if(!session.stopped){
                        error=connectionMode+": "+(e.message ?: e.javaClass.simpleName)+(if(!opened && serviceHint.isNotEmpty())" · "+serviceHint else "")
                        android.util.Log.d("BOOM","LAB Magic listener ended",e)
                    }
                    if(opened || session.stopped || e !is java.io.IOException)break
                }finally{
                    deadline?.cancel(false);deadline=null
                    runCatching{local?.close()};local=null
                }
            }
            main.post{
                if(magicSession===session)magicSession=null
                if(destroyed || session.stopped || !foreground || classic?.address!=session.address || magicEffectiveAction()!=session.action)return@post
                val at=SystemClock.elapsedRealtime()
                magicRetryAt=at+if(opened)1000L else 30000L
                magicLastAddress=session.address
                val received=event
                if(magicTapProbe!=null && session.action==LabMagicButton.Action.OBSERVE && received!=null){
                    magicRetryAt=at+1000L
                    magicReport(session.address,"Đã nhận sự kiện trong bài test · không chạy tác vụ giữ nút")
                    return@post
                }
                if(received==null){
                    if(!opened){
                        rfcommFailureOwner=session.address;rfcommFailureDetail="Mở RFCOMM Magic: "+(error ?: "không rõ")
                        magicReport(session.address,"Chưa mở được RFCOMM Magic: "+(error ?: "không rõ")+" · dùng Khôi phục kết nối")
                    }
                    else magicReport(session.address,"Chưa nhận giữ nút · "+(status?.let{"trạng thái "+if(it)"1" else "0"} ?: "chưa giải mã trạng thái")+" · "+(error ?: "hết phiên nghe"))
                    return@post
                }
                if(connectionBusy() || labQueuedAction!=null || powerRequestedOff || !routedToSpeaker() && !freshVolumeEvidence() || !magicDialogsAllowed()){
                    magicReport(session.address,"Nhận giữ nút nhưng Bluetooth đang bận; không gửi lệnh");return@post
                }
                val last=if(magicLastEventAddress==session.address)magicLastEventAt else -1L
                val wakePreset=session.action==LabMagicButton.Action.SPOTIFY_PRESET &&
                    LabQuickAccess.isWake(received.type,received.retry,status) &&
                    (last<0L || at-last>=2500L)
                if(!wakePreset && !LabMagicButton.actionable(received,at,last))return@post
                magicLastEventAt=at;magicLastEventAddress=session.address
                magicReport(session.address,"Đã nhận giữ Magic · "+session.action.label)
                feedback(magicLastMessage,6000L)
                when(session.action){
                    LabMagicButton.Action.DEFAULT,LabMagicButton.Action.OBSERVE->Unit
                    LabMagicButton.Action.BATTERY->speakerCommand("Loa đọc pin",Protocol.announceBattery)
                    LabMagicButton.Action.PLAY_PAUSE->mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    LabMagicButton.Action.NEXT->mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                    LabMagicButton.Action.MUTE->mute()
                    LabMagicButton.Action.POWER_OFF->requestPower(false)
                    LabMagicButton.Action.SPOTIFY_PRESET->labOpenSpotifyPreset(device,labSpotifySlot(device))
                }
            }
        }
    }
    private var magicLastEventAddress:String?=null

    private var labFirmwareChecking=false
    private fun labCheckFirmware(){
        val device=classic ?: return
        val address=device.address
        val code=labCachedCode(address) ?: run{feedback("Cần đọc model và màu trước.");return}
        val model=LabIdentity.lookup(code)?.model ?: return
        val fw=labCachedInfo(address,"firmware") ?: run{feedback("Cần đọc firmware trước.");return}
        val revision=labCachedInfo(address,"hardwareRevision")?.takeIf{it.matches(Regex("[0-9]+[.][0-9]+[.][0-9]+"))}
        if(revision==null){feedback("Cần đọc phiên bản phần cứng SPP trước.");return}
        if(labFirmwareChecking){feedback("Đang kiểm tra firmware.");return}
        showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Kiểm tra firmware hãng"))
            .setMessage(ui("Gửi model, mã màu, revision, firmware và phiên bản Android tới mobileupdate.ultimateears.com. Không gửi tên, serial hoặc MAC. Không tự cài firmware."))
            .setNegativeButton(ui("Hủy"),null).setPositiveButton(ui("Kiểm tra")){_,_->
                if(classic!=device || destroyed || labFirmwareChecking)return@setPositiveButton
                labFirmwareChecking=true;feedback("Đang kiểm tra firmware từ hãng…",6000L)
                maintenanceWorker.execute{
                    val result=runCatching{LabFirmwareCheck.check(model,revision,code,fw,Build.VERSION.RELEASE,java.util.Locale.getDefault().language.ifBlank{"en"})}
                    main.post{
                        labFirmwareChecking=false
                        if(destroyed || !foreground || classic!=device)return@post
                        showUpdateResult("Firmware loa",result.getOrElse{"Chưa xác minh được firmware mới: "+(it.message ?: "Lỗi kết nối")})
                    }
                }
            }.create())
    }
    private fun labAdvancedDetails(address:String,model:String):String=buildString{
        val rawHw=labCachedInfo(address,"hardwareIdRaw")
        val hw=rawHw?.let{LabDiagnostics.unhex(it)}?.let{LabDiagnostics.hardware(it)}
        val revision=labCachedInfo(address,"hardwareRevision")
        append("Revision BLE: "+(labCachedInfo(address,"hardware") ?: "Chưa đọc"))
        append("\nRevision SPP: "+(revision ?: "Chưa đọc"))
        if(hw!=null){
            append("\nHardware ID chính: "+hw.hardwareId)
            append("\nMã màu phần cứng chính (byte): "+hw.color)
            append("\nHardware ID phụ: "+hw.secondaryId)
            append("\nMã màu phần cứng phụ (byte): "+hw.secondaryColor)
        }
        if(rawHw!=null)append("\nHardware raw: "+rawHw)
        if(model=="BOOM 3"){
            append("\nMã chứng nhận (theo model): S-00170 / JNZS00170")

        }
        LabDiagnostics.productionEstimate(labCachedInfo(address,"serial"))?.let{append("\nSản xuất: "+it)}
        append("\nThông tin pin chi tiết: xem Quản lý pin.")
    }
    private fun labBatteryDetails(address:String):String=buildString{
        val sample=labCachedInfo(address,"chargingRaw")?.let{LabDiagnostics.unhex(it)}?.let{LabDiagnostics.charging(it)}
        val health=labCachedInfo(address,"basHealth")?.let{LabDiagnostics.unhex(it)}?.let{LabBatteryPresentation.health(it)}
        val caps=labCachedInfo(address,"basCapabilities")
        val timestamp=prefs.getLong("lab.infoAt.chargingRaw."+address,0L)
        if(timestamp>0)append("Cập nhật: "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(timestamp))+"\n")
        append("Điện áp pin: "+(sample?.let{LabBatteryPresentation.reportedVoltage(it.voltageRaw)?.plus(" · loa báo")} ?: "Chưa có dữ liệu"))
        append("\nNhiệt độ pin: "+(health?.temperature ?: "Chưa xác minh"))
        append("\nTải âm thanh: "+(sample?.currentRaw?.toString()?.plus(" (chỉ số thử nghiệm)") ?: "Chưa đọc"))
        append("\nSức khỏe do loa báo: "+(health?.summary?.let{"$it%"} ?: "Chưa đọc được"))
        append("\nChu kỳ sạc: "+(health?.cycles?.toString() ?: "Chưa đọc được"))
        val state=if(labCachedCode(address)?.let{LabIdentity.lookup(it)?.model}=="BOOM 3" && labCachedInfo(address,"firmware")=="1.4.38")sample?.let{LabBatteryPresentation.observedState(it.flags)} else null
        append("\nDây sạc (nhận diện thử nghiệm): "+(state?.let{if(it.plugged)"Đã cắm" else "Đã rút"} ?: "Chưa xác định"))
        append("\nPhát nhạc (nhận diện thử nghiệm): "+(state?.let{if(it.playing)"Có" else "Không"} ?: "Chưa xác định"))
        append("\n"+when(caps){"none"->"Loa không công bố thông tin pin BLE nâng cao.";"multiple"->"Có nhiều pin BLE; chưa xác định pin chính.";null->"Chưa kiểm tra sức khỏe pin qua BLE.";else->"Đã kiểm tra các thông tin pin BLE."})
        if(labCachedInfo(address,"socRaw")!=null)append("\nĐã thu được dữ liệu quản lý pin; đang chờ giải mã.")
    }
    private fun labBatteryTechnical(address:String){
        val sample=labCachedInfo(address,"chargingRaw")?.let{LabDiagnostics.unhex(it)}?.let{LabDiagnostics.charging(it)}
        val details=buildString{
            append("Dữ liệu nghiên cứu, không dùng để chẩn đoán độ chai.")
            if(sample!=null){
                append("\nSOC thô: "+sample.chargeRaw)
                append("\nNhiệt độ thô: "+sample.temperatureRaw+" · decoder: "+String.format(java.util.Locale.US,"%.1f",sample.vendorTemperatureC))
                append("\nĐiện áp thô: "+sample.voltageRaw+"\nDòng trung bình thô: "+sample.currentRaw)
                append("\nThời gian thô: "+sample.timeRaw+" / "+sample.vendorTimeRaw)
                append("\nCờ sạc: 0x"+sample.flags.toString(16)+" · bộ đếm: "+sample.counterRaw)
            }
            for(key in listOf("chargingRaw","socRaw","basCapabilities")+labBasFields.values){
                labCachedInfo(address,key)?.let{append("\n"+key+": "+it)}
            }
        }
        showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Dữ liệu kỹ thuật")).setMessage(details)
            .setNegativeButton(ui("Đóng"),null).setPositiveButton(ui("Sao chép")){_,_->
                val clipboard=getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("BOOM Battery",details))
                Toast.makeText(this,ui("Đã sao chép dữ liệu kỹ thuật"),Toast.LENGTH_SHORT).show()
            }.create())
    }
    // LAB.50: use the existing exclusive RFCOMM worker and socket deadline.
    // Fresh full-width finish identity + live firmware gate every new control; hardware revision is not a model ID.
    private val labUniversalProfiles=mutableMapOf<String,LabUniversalProtocol.Profile>()
    private fun labUniversalCandidate(device:BluetoothDevice)=LabUniversalProtocol.candidate(labCachedCode(device.address)?.let{LabIdentity.lookup(it)?.model})
    // Cached identification is for opening menus and local drafts only.
    // Every actual command still calls Session.identify on the live socket.
    private fun labUniversalMenuProfile(device:BluetoothDevice):LabUniversalProtocol.Profile? =
        labUniversalProfiles[device.address] ?: LabUniversalProtocol.menuHint(
            labCachedCode(device.address)?.let{LabIdentity.lookup(it)?.model},
            labCachedInfo(device.address,"firmware"))
    private fun <T:Any> labUniversalRun(device:BluetoothDevice,operation:(LabUniversalProtocol.Session,LabUniversalProtocol.Profile)->T,onFailure:(String)->Unit={},operationTimeoutSeconds:Int?=null,done:(T)->Unit){
        if(destroyed || !foreground || classic!=device || !labUniversalCandidate(device)){val reason="Cần kết nối loa Legacy đã nhận diện.";feedback(reason);onFailure(reason);return}
        if(powerRequestedOff){val reason="Bật loa trước khi điều khiển EQ.";feedback(reason);onFailure(reason);return}
        if(labQueuedAction!=null){val reason="Đang có lệnh LAB chờ xử lý.";feedback(reason);onFailure(reason);return}
        if(connectionBusy() || waitingForOff() || scanDialog!=null || scanCallback!=null){
            labWhenReady(device){labUniversalRun(device,operation,onFailure,operationTimeoutSeconds,done)}
            return
        }
        val expectedModel=labCachedCode(device.address)?.let{LabIdentity.lookup(it)?.model}
        var result:T?=null
        var profile:LabUniversalProtocol.Profile?=null
        var failure:String?=null
        direct("Đọc thông tin bổ sung",recoverConnect=true,operationTimeoutSeconds=operationTimeoutSeconds,onTransportFailure={reason->if(failure==null)failure=reason},completion={
            if(!destroyed && foreground && classic==device){
                val verified=profile
                if(verified!=null){
                    labUniversalProfiles[device.address]=verified
                    verified.firmware?.let{prefs.edit().putString("lab.info.firmware."+device.address,it).putLong("lab.infoAt.firmware."+device.address,System.currentTimeMillis()).apply()}
                }
                // A transient socket failure must not erase the last verified menu profile.
                val value=result
                if(value!=null)done(value) else {val reason=failure ?: "Chưa xác minh được thao tác; không tự gửi lại.";feedback(reason);onFailure(reason)}
            }
        }){socket->
            val session=LabUniversalProtocol.Session(socket.inputStream,socket.outputStream)
            try{
                val fresh=session.identify(expectedModel)
                profile=fresh
                result=operation(session,fresh)
                null
            }catch(e:Exception){
                failure=e.message ?: "Không nhận được phản hồi từ loa"
                throw e
            }
        }
    }
    private fun labUniversalMenu(failure:String?=null){
        val device=classic ?: run{feedback("Chọn loa trước.");return}
        val model=labCachedCode(device.address)?.let{LabIdentity.lookup(it)?.model}
        val candidate=labUniversalCandidate(device)
        val live=labUniversalProfiles[device.address]
        val p=labUniversalMenuProfile(device)
        val eqCandidate=LabUniversalProtocol.eqMenuAvailable(model)
        val summary=if(p==null)(model ?: "Chưa nhận diện loa")+" · Chưa xác minh giao thức trực tiếp"
            else p.model+" · "+p.family+" · Firmware "+(p.firmware ?: "chưa đọc")+(if(live==null)" · thông tin đã lưu" else "")
        showChoices("Giao thức và âm thanh LAB",listOfNotNull(summary,failure,"Tự xác minh lại trước mỗi thao tác.").joinToString("\n"),listOf(
            Choice("Đọc lại model và giao thức","Tự nhận diện mã loa và firmware",false,candidate){labUniversalRun(device,{_,fresh->fresh},onFailure={labUniversalMenu(it)}){labUniversalMenu()}},
            Choice("Kiểm tra âm lượng 16/32 nấc","Tự xác minh rồi đọc",false,candidate){labUniversalRun(device,{s,fresh->s.level(fresh)},onFailure={labUniversalMenu(it)}){v->showUpdateResult("Âm lượng firmware","Nấc "+v.raw+"/"+v.maximum+" · "+((100f*v.raw/v.maximum).roundToInt())+"%")}},
            Choice("EQ trực tiếp trên loa","Preset và 5 dải · tự xác minh khi mở",false,eqCandidate){labUniversalEq(device)},
            Choice("Âm báo loa",soundSettingText(),false,eqCandidate){soundMenu(device)},
            Choice("Ngôn ngữ loa",labLanguageLabel(),false,model=="BOOM 3"){labLanguageMenu(device)},
            Choice("Bluetooth Standby","Đọc trạng thái · BOOM 3 chỉ bật, BOOM 2 có thể bật/tắt",false,p?.standbyWrite==true || p?.capturedBoom3==true){labUniversalStandby(device)},
            Choice("Đọc trạng thái PartyUp","BOOM 3 / MEGABOOM 3 · chỉ đọc",false,eqCandidate){labPartyUp(device)},
            Choice("Đèn Magic · LAB","Test LED thật · nháy một lần theo nhạc"){labLedMenu(device)},
            Choice("Spotify · 4 preset","Lưu shortcut theo loa · gán Magic"){labSpotifyMenu(device)},
            Choice("Danh sách mẫu loa","12 nhóm model trong app hãng · hình minh họa"){labSpeakerCatalog()},
            Choice("Nghe lệnh Bluetooth","Ghi HCI và sao chép log EQ/Magic"){labHciMenu()},
            Choice("Thông tin pin và phần cứng","Dùng các công cụ LAB đã có"){labAdvancedMenu()},
            Choice("Cơ sở dữ liệu giao thức","165 opcode Legacy · CPP đang nghiên cứu"){openProjectLink("https://github.com/trisanghy/ue-boom-control/blob/research/ue-universal-protocol-20261213/research/ue-universal-protocol.json")}
        ))
    }
    private var labEqDialog:AlertDialog?=null
    private fun labEqSlot(device:BluetoothDevice,slot:Int)="lab.eq."+device.address+"."+slot
    private fun labEqNameKey(device:BluetoothDevice,slot:Int)="lab.eq.name."+device.address+"."+slot
    private fun labEqName(device:BluetoothDevice,slot:Int)=prefs.getString(labEqNameKey(device,slot),null)?.takeIf{it.isNotBlank()} ?: "CUSTOM "+slot
    private fun labUniversalEq(device:BluetoothDevice){
        if(destroyed || !foreground || classic!=device)return
        labEqDialog?.dismiss()
        val key="lab.eq.lastSlot."+device.address
        var lastSlot=prefs.getInt(key,1).coerceIn(1,4)
        val pageKey="lab.eq.lastPage."+device.address
        var page=prefs.getInt(pageKey,0).coerceIn(0,7)
        var revision=0
        var confirmedRevision=-1
        var inFlight=false
        var initialRead=true
        var pending:Pair<Int,List<Int>>?=null
        var deadline=SystemClock.elapsedRealtime()+20000L
        var alive=true
        val box=column().apply{setPadding(dp(16),dp(8),dp(16),dp(18))}
        val header=label("",20f,Color.WHITE,true).apply{gravity=Gravity.CENTER}
        val confirmed=label("✓",20f,accent,true).apply{
            gravity=Gravity.CENTER;visibility=View.INVISIBLE
            contentDescription=ui("Loa đã xác nhận EQ")
        }
        val headerRow=LinearLayout(this).apply{
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER
            addView(View(this@MainActivity),LinearLayout.LayoutParams(dp(32),dp(32)))
            addView(header,LinearLayout.LayoutParams(-2,-2))
            addView(confirmed,LinearLayout.LayoutParams(dp(32),dp(32)))
        }
        box.addBlock(headerRow,4)
        val dots=label("",13f,Color.WHITE).apply{gravity=Gravity.CENTER}
        val status=label("Đang đọc EQ…",12f,0xffb6c7ca.toInt()).apply{gravity=Gravity.CENTER}
        fun bandsFor(target:Int,fallback:List<Int>):List<Int> =
            if(target<4)LabEqScale.previews[LabEqScale.pagePresets[target]]
            else LabEqScale.decode(prefs.getString(labEqSlot(device,target-3),null)) ?: fallback
        var shown=bandsFor(page,List(5){0})
        val dialog=AlertDialog.Builder(this).setTitle(ui("EQ của loa")).setView(box).create()
        dialog.setCanceledOnTouchOutside(true)
        lateinit var graph:LabEqGraph
        fun renderPage(animateCurve:Boolean=false,animateConfirmed:Boolean=false){
            val name=if(page<4)LabEqScale.labels[LabEqScale.pagePresets[page]] else labEqName(device,page-3)
            val changedTitle=header.text.toString()!=name
            header.text=name
            dots.text=(0..7).joinToString("  "){if(it==page)"●" else "○"}
            val motion=android.animation.ValueAnimator.areAnimatorsEnabled()
            if(animateCurve && changedTitle && motion){
                header.animate().cancel();header.alpha=0.55f
                header.animate().alpha(1f).setDuration(200L).start()
            }
            val verified=confirmedRevision==revision
            if(!verified){
                confirmed.animate().cancel()
                confirmed.visibility=View.INVISIBLE
                confirmed.alpha=1f;confirmed.scaleX=1f;confirmed.scaleY=1f
            }else if(confirmed.visibility!=View.VISIBLE){
                confirmed.visibility=View.VISIBLE
                if(animateConfirmed && motion){
                    confirmed.alpha=0f;confirmed.scaleX=0.45f;confirmed.scaleY=0.45f
                    confirmed.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.5f))
                        .setDuration(300L).start()
                }
            }
            graph.setBands(shown,animateCurve)
        }
        fun saveSlot(){
            if(page<4)return
            lastSlot=page-3
            prefs.edit().putInt(key,lastSlot).putString(labEqSlot(device,lastSlot),shown.joinToString(",")).apply()
        }
        fun valid()=alive && !destroyed && foreground && classic==device
        lateinit var pump:Runnable
        fun schedule(){main.removeCallbacks(pump);main.post(pump)}
        fun submit(animateCurve:Boolean=false){
            revision++;confirmedRevision=-1
            pending=page to shown.toList()
            deadline=SystemClock.elapsedRealtime()+20000L
            status.text=ui("Đang áp dụng…")
            renderPage(animateCurve=animateCurve);schedule()
        }
        graph=LabEqGraph(this,shown,accent,true,changed={values->
            page=LabEqScale.customPage(page,lastSlot)
            shown=values.toList();saveSlot();submit()
        },swiped={direction->
            page=LabEqScale.nextPage(page,direction)
            shown=bandsFor(page,shown)
            if(page>=4)saveSlot()
            submit(animateCurve=true)
        })
        box.addView(graph,LinearLayout.LayoutParams(-1,dp(290)))
        box.addBlock(dots,4)
        box.addBlock(button("Đổi tên Custom"){
            if(page<4){feedback("Vuốt đến một EQ Custom để đổi tên.");return@button}
            val slot=page-3
            val input=EditText(this).apply{
                setSingleLine(true);setText(labEqName(device,slot));selectAll()
                filters=arrayOf(android.text.InputFilter.LengthFilter(40))
            }
            AlertDialog.Builder(this).setTitle(ui("Đổi tên Custom")).setView(input)
                .setNegativeButton(ui("Hủy"),null).setPositiveButton(ui("Lưu")){_,_->
                    if(alive && classic==device){
                        val name=input.text.toString().trim()
                        if(name.isEmpty())prefs.edit().remove(labEqNameKey(device,slot)).apply()
                        else if(name.none{it.isISOControl()})prefs.edit().putString(labEqNameKey(device,slot),name).apply()
                        renderPage()
                    }
                }.show()
        },4)
        box.addBlock(status,6)
        box.addBlock(label("Vuốt ngang đổi EQ · kéo điểm để tự lưu Custom",11f,0xffb6c7ca.toInt()).apply{gravity=Gravity.CENTER},5)
        box.addBlock(label("±15 dB quy đổi",10f,0xffb6c7ca.toInt()).apply{gravity=Gravity.CENTER},3)
        pump=object:Runnable{
            override fun run(){
                if(!valid() || inFlight)return
                if(pending==null && !initialRead)return
                if(powerRequestedOff){pending=null;initialRead=false;status.text=ui("Loa chưa bật · Custom đã lưu trong app");return}
                if(connectionBusy() || labQueuedAction!=null || waitingForOff() || scanCallback!=null || scanDialog!=null){
                    if(SystemClock.elapsedRealtime()>=deadline){
                        pending=null;initialRead=false;status.text=ui("Bluetooth bận · vuốt hoặc kéo lại để áp dụng")
                    }else main.postDelayed(this,250L)
                    return
                }
                val request=pending
                pending=null;initialRead=false;inFlight=true
                val rev=revision
                fun finish(error:String?){
                    inFlight=false
                    if(!valid())return
                    if(rev==revision){
                        if(error!=null){confirmedRevision=-1;status.text=error}
                        else{confirmedRevision=revision;status.text=ui("Loa đã xác nhận")}
                        renderPage(animateConfirmed=error==null && request!=null)
                    }
                    if(pending!=null)schedule()
                }
                if(request==null){
                    labUniversalRun(device,{s,fresh->
                        val preset=s.preset(fresh)
                        preset to (if(preset==4)s.bands(fresh) else emptyList<Int>())
                    },onFailure={reason->finish(reason)}){actual->
                        if(valid() && rev==revision){
                            page=LabEqScale.presetPage(actual.first) ?: (3+lastSlot)
                            shown=if(actual.first==4)actual.second else bandsFor(page,shown)
                            // Reading current hardware is not an instruction to overwrite a saved slot.
                            prefs.edit().putInt(pageKey,page).apply()
                        }
                        finish(null)
                    }
                }else{
                    val targetPage=request.first
                    val target=request.second
                    labUniversalRun(device,{s,fresh->
                        require(fresh.eqWrite){"Firmware chưa hỗ trợ ghi EQ"}
                        if(targetPage<4){
                            s.setPreset(fresh,LabEqScale.pagePresets[targetPage])
                            target
                        }else s.applyCustom(fresh,target)
                    },onFailure={reason->finish(reason)}){actual->
                        if(valid() && rev==revision){
                            shown=actual
                            prefs.edit().putInt(pageKey,targetPage).apply()
                        }
                        finish(null)
                    }
                }
            }
        }
        labEqDialog=dialog
        renderPage()
        showThemedDialog(dialog){
            alive=false;main.removeCallbacks(pump)
            header.animate().cancel();confirmed.animate().cancel()
            if(labEqDialog===dialog)labEqDialog=null
        }
        schedule()
    }
    private val labVoiceWorker=Executors.newSingleThreadExecutor()
    private val labVoicePack by lazy{LabVoicePack(filesDir)}
    private var labVoiceChanging=false
    private var labVoiceReading=false
    private var labVoiceStop:(()->Unit)?=null
    private fun labVietnamese(address:String?)=address!=null && prefs.getString("lab.voice.vi.owner",null)==address
    private fun labLanguageLabel():String{
        val address=classic?.address ?: return "Chưa chọn loa"
        if(labVietnamese(address))return "Tiếng Việt · giọng nữ qua app"
        val current=prefs.getInt("lab.voice.native."+address,-1)
        return LabUniversalProtocol.languages.getOrNull(current) ?: "Chạm để đọc ngôn ngữ hiện tại"
    }
    private fun labLanguageMenu(device:BluetoothDevice){
        if(labVoiceChanging || labVoiceReading){feedback("Đang xử lý gói giọng nói.");return}
        labUniversalRun(device,{s,p->s.language(p)}){state->
            prefs.edit().putInt("lab.voice.native."+device.address,state.selected).apply()
            val vi=labVietnamese(device.address)
            val native=LabUniversalProtocol.languages.mapIndexed{index,name->
                Choice(name,"Giọng tích hợp trong loa",!vi && index==state.selected,index in state.supported){
                    if(labVoiceChanging || labVoiceReading)return@Choice
                    labVoiceChanging=true
                    labUniversalRun(device,{s,p->s.setLanguageAndAnnounce(p,index)},onFailure={reason->
                        labVoiceChanging=false;feedback("Chưa đổi ngôn ngữ: "+reason)
                    }){result->
                        prefs.edit().remove("lab.voice.vi.owner").putInt("lab.voice.native."+device.address,result.first.selected).apply()
                        labVoiceWorker.execute{
                            val removed=runCatching{labVoicePack.remove()}.getOrDefault(false)
                            main.post{
                                labVoiceChanging=false
                                if(!destroyed)feedback(LabUniversalProtocol.languages[result.first.selected]+
                                    if(!removed)" · Chưa xóa được gói cũ" else if(result.second)" · Đã xóa gói tiếng Việt · đã gửi lệnh đọc pin" else " · Đã xóa gói tiếng Việt; chưa xác nhận đọc pin")
                            }
                        }
                    }
                }
            }
            showChoices("Ngôn ngữ loa","Tiếng Việt phát qua điện thoại và Bluetooth, không ghi vào firmware. Các ngôn ngữ hãng vẫn đọc trực tiếp từ loa.",
                listOf(Choice("Tiếng Việt · giọng nữ","Tự kiểm tra và tải gói mới nhất",vi,true){labSelectVietnamese(device)})+native)
        }
    }
    private var voiceLastCheck=0L
    private fun labSelectVietnamese(device:BluetoothDevice,automatic:Boolean=false){
        if(labVoiceChanging || labVoiceReading || labVoiceWaiting || labVoiceStop!=null)return
        labVoiceChanging=true
        voiceLastCheck=SystemClock.elapsedRealtime()
        val progress=android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=100}
        val status=label("Đang tải gói ngôn ngữ · 0%",14f,Color.WHITE,true)
        val content=column().apply{setPadding(dp(18),dp(12),dp(18),dp(12));addBlock(status,0);addBlock(progress,10)}
        val dialog=if(automatic)null else AlertDialog.Builder(this).setTitle(ui("Tiếng Việt")).setView(content).create()
        dialog?.setCancelable(false);dialog?.let{showThemedDialog(it)}
        labVoiceWorker.execute{
            var last=-1
            val loaded=runCatching{labVoicePack.install{percent->
                if(percent!=last){last=percent;main.post{if(!destroyed && dialog?.isShowing==true){progress.progress=percent;status.text=ui("Đang tải gói ngôn ngữ")+" · "+percent+"%"}}}
            }}
            main.post{
                labVoiceChanging=false
                dialog?.dismiss()
                if(destroyed || classic!=device || !foreground)return@post
                if(loaded.isFailure){
                    voiceNotice("Gói ngôn ngữ: "+loaded.exceptionOrNull()?.message)
                    if(!automatic && !labVoicePack.ready())showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Chưa tải được gói ngôn ngữ")).setMessage(ui("Kiểm tra mạng rồi chọn lại tiếng Việt.")).setPositiveButton(ui("Đóng"),null).create())
                    if(!labVoicePack.ready())return@post
                }
                if(!automatic){
                    prefs.edit().putString("lab.voice.vi.owner",device.address).apply()
                    sync()
                    labReadVietnameseBattery(device)
                }
            }
        }
    }
    private fun checkVoiceUpdate(){
        val device=classic ?: return
        if(labVietnamese(device.address) && (voiceLastCheck==0L || SystemClock.elapsedRealtime()-voiceLastCheck>=3600000L))labSelectVietnamese(device,true)
    }
    private fun voiceNotice(message:String){
        android.util.Log.i("BOOM","Battery voice: "+message)
    }
    private fun labVoiceOutput(device:BluetoothDevice):android.media.AudioDeviceInfo?{
        return runCatching{
            val outputs=audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter{it.type==android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP}
            // Some Android builds omit the active media address. A connected
            // output with the exact selected address is sufficient for preference.
            val exact=outputs.singleOrNull{it.address.equals(device.address,true)}
            val name=device.name?.trim().orEmpty()
            val output=exact ?: outputs.singleOrNull()?.takeIf{
                it.address.isBlank() && name.isNotBlank() && it.productName.toString().trim().equals(name,true)
            } ?: return@runCatching null
            val active=activeMediaAddress()
            if(active!=null && !active.equals(device.address,true))null else output
        }.getOrNull()
    }
    private var labVoiceWaitToken=0L
    private var labVoiceWaiting=false
    private fun labReadVietnameseBattery(device:BluetoothDevice){
        if(labVoiceReading || labVoiceChanging || labVoiceStop!=null || labVoiceWaiting){
            voiceNotice("Đang xử lý đọc pin, chưa gửi thêm lệnh.");return
        }
        if(destroyed || !foreground || classic!=device || !labVietnamese(device.address))return
        if(!labVoicePack.ready()){voiceNotice("Chưa có gói giọng tiếng Việt. Chọn lại ngôn ngữ để tải.");return}
        if(labVoiceOutput(device)==null){voiceNotice("Chưa xác nhận được đường âm thanh Bluetooth của loa.");return}
        labVoiceWaiting=true
        val token=++labVoiceWaitToken
        val deadline=SystemClock.elapsedRealtime()+12000L
        voiceNotice("Đang đọc pin loa…")
        val task=object:Runnable{
            override fun run(){
                if(token!=labVoiceWaitToken)return
                if(destroyed || !foreground || classic!=device || !labVietnamese(device.address)){
                    labVoiceWaiting=false;return
                }
                if(connectionBusy() || scanDialog!=null || scanCallback!=null || labQueuedAction!=null || waitingForOff()){
                    if(SystemClock.elapsedRealtime()<deadline)main.postDelayed(this,150L)
                    else{labVoiceWaiting=false;voiceNotice("Bluetooth đang bận quá lâu. Bấm đọc pin để thử lại.")}
                    return
                }
                labVoiceWaiting=false
                labVoiceReading=true
                // Same charging query already used by the battery dashboard, no
                // extra EQ/firmware identification round trips for a read-only request.
                var raw:String?=null
                var failure:String?=null
                val mode=batteryMode()
                val level=if(volumeVerified)volume ?: -1 else -1
                direct("Đọc pin giọng nói",recoverConnect=true,onTransportFailure={failure=it},completion={
                    if(token==labVoiceWaitToken){
                        labVoiceReading=false
                        if(!destroyed && foreground && classic==device && labVietnamese(device.address)){
                            val packet=raw?.let{LabDiagnostics.unhex(it)}?.let{LabDiagnostics.charging(it)}
                            val percent=packet?.chargeRaw?.takeIf{it in 0..100}
                            if(percent==null)voiceNotice("Không đọc được pin thật: "+(failure ?: "dữ liệu pin không hợp lệ"))
                            else{
                                val stored=raw?.let{storePairedBattery(device.address,it,System.currentTimeMillis(),mode,level)}==true
                                if(!stored){
                                    batteryValue=percent;pinUpdated=SystemClock.elapsedRealtime();recordBatterySample(percent)
                                }
                                sync()
                                if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
                                labPlayVietnamese(device,percent)
                            }
                        }
                    }
                }){socket->
                    raw=LabDiagnostics.read(socket.inputStream,socket.outputStream,"chargingRaw")
                    null
                }
            }
        }
        main.post(task)
    }
    private fun labPlayVietnamese(device:BluetoothDevice,percent:Int){
        val file=labVoicePack.clip(percent) ?: run{voiceNotice("Thiếu giọng đọc "+percent+"%. Chọn lại tiếng Việt.");return}
        val output=labVoiceOutput(device) ?: run{voiceNotice("Mất kết nối âm thanh với loa.");return}
        val controller=runCatching{
            val sessions=if(mediaAccessGranted())getSystemService(MediaSessionManager::class.java).getActiveSessions(mediaComponent) else emptyList()
            val playing=sessions.filter{it.playbackState?.state==PlaybackState.STATE_PLAYING}
            playing.singleOrNull() ?: playing.firstOrNull{it.sessionToken==mediaSnapshot.controller?.sessionToken}
                ?: sessions.firstOrNull{it.sessionToken==mediaSnapshot.controller?.sessionToken}
        }.getOrNull() ?: mediaSnapshot.controller
        val originalTrack=seekIdentity(controller?.metadata)
        val originalEpoch=mediaCommandEpoch
        val wasPlaying=controller?.playbackState?.state==PlaybackState.STATE_PLAYING
        var pauseRequested=false
        var pausedByUs=false
        var focusHeld=false
        var player:android.media.MediaPlayer?=null
        var finished=false
        val attrs=android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()
        var stopForFocus:(()->Unit)?=null
        val request=android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs).setOnAudioFocusChangeListener({change->
                if(change==AudioManager.AUDIOFOCUS_LOSS || change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                    change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)stopForFocus?.invoke()
            },main).build()
        fun finish(message:String,resume:Boolean=true){
            if(finished)return
            finished=true
            runCatching{player?.release()};player=null
            if(focusHeld)runCatching{audio.abandonAudioFocusRequest(request)}
            labVoiceStop=null
            // Release focus first, then resume only the session this request paused.
            // Check again after focus release because some players publish PAUSED late.
            if(resume && wasPlaying && pauseRequested && controller!=null){
                main.postDelayed({
                    if(!destroyed && classic==device && mediaCommandEpoch==originalEpoch &&
                        seekIdentity(controller.metadata)==originalTrack &&
                        controller.playbackState?.state==PlaybackState.STATE_PAUSED &&
                        (pausedByUs || !audio.isMusicActive)){
                        runCatching{controller.transportControls.play()}
                    }
                },200L)
            }
            voiceNotice(message)
        }
        stopForFocus={finish("Đã dừng giọng đọc do thay đổi âm thanh.",false)}
        labVoiceStop={finish("Đã dừng đọc pin.")}
        fun play(){
            if(finished)return
            if(destroyed || !foreground || classic!=device || labVoiceOutput(device)==null){finish("Không còn kết nối âm thanh với loa.");return}
            val success=runCatching{
                if(!focusHeld){
                    focusHeld=audio.requestAudioFocus(request)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                    check(focusHeld){"Android chưa cấp quyền ưu tiên âm thanh"}
                }
                val mp=android.media.MediaPlayer()
                player=mp
                // Use the same system media route as music. On the user's
                // Android build MediaPlayer.setPreferredDevice returned false
                // and activeMediaAddress was unavailable, despite connected A2DP.
                // Neither condition is a playback error. Never force a route.
                mp.setAudioAttributes(mediaAttributes)
                mp.setDataSource(file.absolutePath)
                android.util.Log.i("BOOM","Battery voice: default media route; expected A2DP id="+output.id)
                mp.setOnErrorListener{_,what,extra->finish("Không phát được gói giọng nói ("+what+"/"+extra+").");true}
                mp.setOnCompletionListener{finish("Pin loa: "+percent+"% · tiếng Việt")}
                mp.setOnPreparedListener{prepared->
                    if(finished)return@setOnPreparedListener
                    if(labVoiceOutput(device)==null){finish("Mất đường âm thanh Bluetooth.");return@setOnPreparedListener}
                    runCatching{prepared.start()}.onFailure{finish("Không phát được giọng nói.")}
                    val routeDeadline=SystemClock.elapsedRealtime()+1500L
                    val checkRoute=object:Runnable{
                        override fun run(){
                            if(finished || player!==prepared)return
                            val route=runCatching{prepared.routedDevice}.getOrNull()
                            if(labVoiceOutput(device)==null){
                                finish("Mất đường âm thanh Bluetooth.");return
                            }
                            if(route!=null && (route.id==output.id || route.address.equals(device.address,true))){
                                android.util.Log.i("BOOM","Battery voice: A2DP route confirmed")
                                return
                            }
                            // Android may publish a null or transitional route
                            // while resuming A2DP after pausing the music app.
                            if(SystemClock.elapsedRealtime()<routeDeadline)main.postDelayed(this,150L)
                            else if(route!=null)finish("Giọng đọc bị chuyển sang thiết bị âm thanh khác.")
                            else android.util.Log.i("BOOM","Battery voice: route metadata unavailable; using system media output")
                        }
                    }
                    main.postDelayed(checkRoute,250L)
                }
                mp.prepareAsync()
                main.postDelayed({if(!finished)finish("Đọc pin hết thời gian.")},12000L)
            }
            if(success.isFailure)finish("Không đọc được: "+(success.exceptionOrNull()?.message ?: "lỗi âm thanh"))
        }
        // Pause the known playing session even when it omits ACTION_PAUSE
        // or metadata; use the session's own media key as a fallback.
        if(wasPlaying && controller!=null){
            pauseRequested=runCatching{
                if((controller.playbackState?.actions ?: 0L) and PlaybackState.ACTION_PAUSE!=0L)
                    controller.transportControls.pause()
                else{
                    controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PAUSE))
                    controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_MEDIA_PAUSE))
                }
                true
            }.getOrDefault(false)
        }
        // Transient focus also handles players without a visible media session.
        focusHeld=runCatching{audio.requestAudioFocus(request)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED}.getOrDefault(false)
        if(!focusHeld){finish("Android chưa cấp quyền ưu tiên âm thanh.");return}
        val deadline=SystemClock.elapsedRealtime()+2500L
        val wait=object:Runnable{
            override fun run(){
                if(finished)return
                if(!foreground || classic!=device || mediaCommandEpoch!=originalEpoch){finish("Đã hủy đọc pin do thay đổi phát nhạc.",false);return}
                val state=controller?.playbackState?.state
                if(wasPlaying && pauseRequested && state==PlaybackState.STATE_PAUSED)pausedByUs=true
                if(state==PlaybackState.STATE_PAUSED || state==PlaybackState.STATE_STOPPED || !audio.isMusicActive){play();return}
                if(SystemClock.elapsedRealtime()>=deadline){
                    finish("Trình phát không chịu tạm dừng; chưa phát giọng đọc.")
                }else main.postDelayed(this,100L)
            }
        }
        main.post(wait)
    }
    private fun labPartyUp(device:BluetoothDevice){
        labUniversalRun(device,{s,p->s.group(p) to if(p.capturedBoom3)s.xup(p) else null}){pair->
            val g=pair.first
            showUpdateResult("PartyUp","Trạng thái: "+g.state+" · chế độ âm thanh: 0x"+g.audioOption.toString(16)+(pair.second?.let{"\nXUP: "+if(it)"Bật" else "Tắt"} ?: "")+"\nChỉ đọc · chưa ghép nhóm.")
        }
    }
    private fun labSpotifyKey(device:BluetoothDevice,slot:Int)="lab.spotify."+device.address+"."+slot
    private fun labSpotifySlot(device:BluetoothDevice)=LabQuickAccess.slot(prefs.getInt("lab.spotify.active."+device.address,1))
    private fun labOpenSpotifyPreset(device:BluetoothDevice,slot:Int){
        if(destroyed || !foreground || classic!=device)return
        if(!routedToSpeaker()){feedback("Chưa kết nối âm thanh đúng loa; không mở preset tự động.");return}
        val link=LabQuickAccess.normalize(prefs.getString(labSpotifyKey(device,slot),"") ?: "")
            ?: run{feedback("Preset "+slot+" chưa lưu.");return}
        runCatching{startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(link)).setPackage("com.spotify.music"))}
            .onSuccess{feedback("Đã mở preset "+slot+" trong Spotify; Spotify quyết định phát nhạc.")}
            .onFailure{feedback("Không mở được Spotify. Kiểm tra ứng dụng Spotify đã cài.")}
    }
    private fun labSpotifyMenu(device:BluetoothDevice){
        if(classic!=device)return
        val choices=(1..4).map{slot->
            val key=labSpotifyKey(device,slot)
            val saved=prefs.getString(key,null)
            val name=prefs.getString(key+".name",null)
            Choice("Preset "+slot,if(saved==null)"Chưa lưu" else (name ?: saved),slot==labSpotifySlot(device)){
                val actions=mutableListOf(Choice("Lưu / sửa liên kết Spotify","Dán link bài hát, album hoặc playlist đã chia sẻ"){labSpotifyEdit(device,slot)})
                if(saved!=null){
                    actions.add(Choice("Mở trong Spotify"){labOpenSpotifyPreset(device,slot)})
                    actions.add(Choice("Gán giữ Magic cho preset này","Chỉ khi LAB mở và loa đã kết nối âm thanh"){
                        stopMagic()
                        prefs.edit().putInt("lab.spotify.active."+device.address,slot).putString("lab.magic.action."+device.address,LabMagicButton.Action.SPOTIFY_PRESET.name).apply()
                        magicRetryAt=0;feedback("Đã chọn preset "+slot+" cho Magic · thử nghiệm.")
                    })
                    actions.add(Choice("Xóa preset"){prefs.edit().remove(key).remove(key+".name").apply();labSpotifyMenu(device)})
                }
                showChoices("Spotify · Preset "+slot,"Lưu cục bộ trên điện thoại, không ghi vào firmware loa.",actions)
            }
        }
        showChoices("Spotify · Quick Access","4 preset theo từng loa. Không dùng tài khoản OAuth của app hãng; mở link trực tiếp. Chưa xác minh tự phát từ chế độ ngủ.",choices)
    }
    private fun labSpotifyEdit(device:BluetoothDevice,slot:Int){
        val key=labSpotifyKey(device,slot)
        val panel=column().apply{setPadding(dp(16),dp(8),dp(16),dp(8))}
        val name=android.widget.EditText(this).apply{hint=ui("Tên preset (tùy chọn)");setText(prefs.getString(key+".name",""));setSingleLine(true)}
        val link=android.widget.EditText(this).apply{hint=ui("Dán liên kết Spotify");setText(prefs.getString(key,""));setSingleLine(true);inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI}
        panel.addBlock(name,0);panel.addBlock(link,8)
        val dialog=AlertDialog.Builder(this).setTitle("Lưu preset "+slot).setView(panel).setPositiveButton(ui("Lưu"),null).setNegativeButton(ui("Hủy"),null).create()
        showThemedDialog(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val uri=LabQuickAccess.normalize(link.text.toString())
            if(uri==null){link.error="Chỉ nhận link Spotify bài hát, album hoặc playlist.";return@setOnClickListener}
            if(classic!=device){dialog.dismiss();return@setOnClickListener}
            prefs.edit().putString(key,uri).putString(key+".name",name.text.toString().trim().take(100).ifBlank{"Preset "+slot}).apply()
            dialog.dismiss();labSpotifyMenu(device)
        }
    }
    private var labLedPreview:TextView?=null
    private var labLedLastPulse=0L
    private class LedRhythmSession{
        @Volatile var active=true
        @Volatile var sample:LabLedRhythm.Sample?=null
    }
    private var labLedRhythm:LedRhythmSession?=null
    private var labLedManualTest:java.util.concurrent.atomic.AtomicBoolean?=null
    private fun labStopLedRhythm(){
        labLedRhythm?.active=false
    }
    private var pendingMusicLedAddress:String?=null
    private fun startMusicLed(device:BluetoothDevice):Boolean{
        if(classic!=device || LabLedService.inFlight || micState!=0)return false
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            pendingMusicLedAddress=device.address
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),46)
            return false
        }
        stopMagic()
        return LabLedService.start(this,device.address)
    }
    private fun musicLedSwitch(section:LinearLayout){
        val line=row().apply{setPadding(dp(12),dp(7),dp(10),dp(7));minimumHeight=dp(52);background=bg(0x0dffffff,14)}
        line.addWeight(label("Đèn theo nhạc",14f,Color.WHITE,true))
        var painting=false
        val sw=Switch(this).apply{
            contentDescription=ui("Đèn theo nhạc")
            thumbTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(accent,0xffb8c1c4.toInt()))
            trackTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(translucent(accent,0.55f),0x44ffffff))
        }
        fun paint(){
            val device=classic
            val wanted=device?.address?.let{LabLedService.enabled(it) || LabLedService.desired(this,it)}==true
            painting=true
            sw.isChecked=wanted
            sw.isEnabled=device!=null && (wanted || !LabLedService.inFlight)
            painting=false
        }
        sw.setOnCheckedChangeListener{v,checked->
            if(!painting){
                tapHaptic(v)
                val device=classic
                if(device!=null){
                    if(checked)startMusicLed(device)
                    else{pendingMusicLedAddress=null;LabLedService.stop(this,device.address)}
                }
                paint()
            }
        }
        line.addView(sw)
        line.setOnClickListener{if(sw.isEnabled)sw.isChecked=!sw.isChecked}
        val repaint=object:Runnable{
            override fun run(){if(!destroyed && line.isAttachedToWindow){paint();main.postDelayed(this,250L)}}
        }
        line.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){paint();main.removeCallbacks(repaint);main.post(repaint)}
            override fun onViewDetachedFromWindow(v:View){main.removeCallbacks(repaint)}
        })
        paint();section.addBlock(line,5)
    }
    private fun labLedMenu(device:BluetoothDevice){
        if(labLedRhythm?.active==false && !connectionBusy())labLedRhythm=null
        val panel=column().apply{setPadding(dp(16),dp(8),dp(16),dp(12))}
        val indicator=label("LED · xem trước trên màn hình",18f,Color.WHITE,true).apply{gravity=Gravity.CENTER;minHeight=dp(70)}
        panel.addBlock(indicator,0)
        panel.addBlock(label("BOOM 3: tắt, nháy chậm và nháy một lần đã chạy thật. Nháy theo nhạc tiếp tục khi đóng cài đặt hoặc thu nhỏ app. Chỉ dừng khi bấm Tắt; chờ hết nhịp đang sáng.",12f,0xffb6c7ca.toInt()),6)
        val dialog=AlertDialog.Builder(this).setTitle(ui("Đèn Magic · LAB")).setView(ScrollView(this).apply{addView(panel)}).setNegativeButton(ui("Đóng"),null).create()
        var ledBusy=false
        val ledTestOpen=java.util.concurrent.atomic.AtomicBoolean(true)
        labLedManualTest=ledTestOpen
        val modeButtons=mutableListOf<Button>()
        var rhythmButton:Button?=null
        var timedRhythmButton:Button?=null
        fun controls(enabled:Boolean){modeButtons.forEach{it.isEnabled=enabled};rhythmButton?.isEnabled=enabled;timedRhythmButton?.isEnabled=enabled}
        val ledResult=label("Chưa gửi lệnh trong phiên này",12f,Color.WHITE)
        panel.addBlock(ledResult,6)
        fun setMode(mode:LabUniversalProtocol.LedMode){
            if(mode==LabUniversalProtocol.LedMode.OFF && LabLedService.enabled(device.address)){
                LabLedService.stop(this,device.address);return
            }
            if(ledBusy || LabLedService.enabled(device.address) || LabLedService.inFlight || classic!=device || !dialog.isShowing)return
            ledBusy=true;controls(false)
            val hex=String.format(java.util.Locale.US,"0441 %02X",mode.code)
            ledResult.text="Đang gửi "+hex+"…"
            fun completed(message:String){
                ledBusy=false
                if(dialog.isShowing){ledResult.text=message;controls(true)}
            }
            labUniversalRun(device,{s,p->s.setMagicLed(p,mode);true},onFailure={reason->
                completed("Chưa xác nhận "+hex+": "+reason+" · dùng Tắt đèn nếu cần.")
            }){completed("Loa đã ACK "+hex+" · "+mode.title+". Kiểm tra đèn thật trên loa.")}
        }
        for(mode in listOf(LabUniversalProtocol.LedMode.OFF,LabUniversalProtocol.LedMode.SLOW)){
            val b=button(if(mode==LabUniversalProtocol.LedMode.SLOW)"Nháy chậm (thực tế khá nhanh) trên loa" else mode.title+" trên loa",false){setMode(mode)}
            modeButtons.add(b);panel.addBlock(b,6)
        }
        for(mode in listOf(LabUniversalProtocol.LedMode.SOLID,LabUniversalProtocol.LedMode.FAST)){
            val b=button("Test "+mode.title.lowercase()+" · 4 giây",false){
                if(ledBusy || classic!=device || !dialog.isShowing)return@button
                ledTestOpen.set(true);ledBusy=true;controls(false)
                val hex=String.format(java.util.Locale.US,"0441 %02X",mode.code)
                ledResult.text="Đang test "+hex+" · "+mode.title
                fun finish(message:String){
                    ledBusy=false
                    if(dialog.isShowing){ledResult.text=message;controls(true)}
                }
                labUniversalRun(device,{s,p->s.probeMagicLed(p,mode,{ledTestOpen.get()})},
                    onFailure={reason->finish("Test chưa xác nhận: "+reason+" · dùng Tắt đèn nếu cần.")}){full->
                    finish(if(full)"Loa ACK "+hex+" và tắt · quan sát đèn thật." else "Đã dừng bài test.")
                }
            }
            modeButtons.add(b);panel.addBlock(b,6)
        }
        val pulseButton=button("Nháy một nhịp trên loa",false){
            if(ledBusy || classic!=device || !dialog.isShowing)return@button
            ledTestOpen.set(true)
            ledBusy=true;controls(false)
            ledResult.text=ui("Đang nháy thử theo chuỗi của app hãng…")
            fun finish(message:String){
                ledBusy=false
                if(dialog.isShowing){ledResult.text=message;controls(true)}
            }
            labUniversalRun(device,{s,p->s.feedbackMagicLed(p,{ledTestOpen.get()})},
                onFailure={reason->finish(ui("Chưa xác nhận nháy đèn: ")+reason+" · dùng Tắt đèn nếu cần.")}){full->
                finish(ui(if(full)"Loa đã ACK nháy chậm và tắt. Kiểm tra đèn thật." else "Đã dừng bài test."))
            }
        }
        modeButtons.add(pulseButton);panel.addBlock(pulseButton,6)
        panel.addBlock(label("01 / 03: trước đây có ACK nhưng không thấy sáng. 042D là LED giọng nói, chưa rõ dữ liệu lệnh nên không gửi thử.",12f,0xffb6c7ca.toInt()),4)
        val allButton=button("Test toàn bộ 5 kiểu LED",false){
            if(ledBusy || classic!=device || !dialog.isShowing)return@button
            ledTestOpen.set(true);ledBusy=true;controls(false)
            ledResult.text=ui("Bắt đầu test 5 kiểu · quan sát trực tiếp đèn loa.")
            fun finish(message:String){
                ledBusy=false
                if(dialog.isShowing){ledResult.text=message;controls(true)}
            }
            labUniversalRun(device,{s,p->
                require(p.capturedBoom3){"Chỉ hỗ trợ BOOM 3 firmware 1.4.38"}
                fun progress(step:String){main.post{if(dialog.isShowing && ledTestOpen.get())ledResult.text=step}}
                var count=0
                if(ledTestOpen.get()){
                    progress("1/5 · Tắt đèn · 00")
                    s.clearMagicLed(p);count++
                    repeat(20){if(ledTestOpen.get())Thread.sleep(100L)}
                }
                for((index,mode) in listOf(LabUniversalProtocol.LedMode.SOLID,LabUniversalProtocol.LedMode.SLOW,LabUniversalProtocol.LedMode.FAST).withIndex()){
                    if(!ledTestOpen.get())break
                    progress((index+2).toString()+"/5 · "+mode.title+" · 4 giây")
                    if(!s.probeMagicLed(p,mode,{ledTestOpen.get()}))break
                    count++
                    repeat(10){if(ledTestOpen.get())Thread.sleep(100L)}
                }
                if(ledTestOpen.get() && count==4){
                    progress("5/5 · Nháy một lần theo app hãng")
                    if(s.feedbackMagicLed(p,{ledTestOpen.get()}))count++
                }
                count
            },onFailure={reason->finish("Test chưa xác nhận: "+reason+" · dùng Tắt đèn nếu cần.")},operationTimeoutSeconds=35){count->
                finish("Đã ACK hoàn chỉnh "+count+"/5 kiểu · ACK không đồng nghĩa đèn sáng.")
            }
        }
        modeButtons.add(allButton);panel.addBlock(allButton,6)
        panel.addBlock(label("Kiểu nháy theo nhạc",14f,Color.WHITE,true),10)
        var rhythmStyle=LabLedRhythm.Style.from(prefs.getString("lab.led.rhythmStyle","AUTO"))
        val styleRow=row()
        val styleButtons=mutableListOf<Pair<LabLedRhythm.Style,Button>>()
        fun paintStyle(){
            for((style,b) in styleButtons){
                val selected=style==rhythmStyle
                b.setTextColor(if(selected)0xff092321.toInt() else Color.WHITE)
                b.background=bg(if(selected)accent else controlColor,12)
                b.isSelected=selected
            }
        }
        for(style in LabLedRhythm.Style.entries){
            val b=button(style.title,false){
                rhythmStyle=style
                prefs.edit().putString("lab.led.rhythmStyle",style.name).apply()
                paintStyle()
            }
            styleButtons.add(style to b);styleRow.addWeight(b,if(styleButtons.size==1)0 else 4)
        }
        paintStyle();panel.addBlock(styleRow,5)
        panel.addBlock(label("Linh động: bass mạnh nháy chậm một đoạn; nhịp nhẹ dùng chuỗi nháy một lần. Đổi kiểu ngay khi đang chạy.",11f,0xffb6c7ca.toInt()),4)
        // Explicit foreground experiment: actual FFT is the audio evidence.
        // Each pulse uses a short verified RFCOMM session; no long-held socket.
        fun startRhythm(timed:Boolean){
            if(ledBusy || labLedRhythm!=null || classic!=device || !dialog.isShowing)return
            if(micState!=0){ledResult.text=ui("Tắt chế độ micro trước khi test LED.");return}
            if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),45)
                ledResult.text=ui("Cấp quyền âm thanh rồi bấm bật nháy theo nhạc.");return
            }
            val run=LedRhythmSession()
            val gate=LabLedRhythm.PulseGate()
            labLedRhythm=run;labLedPreview=indicator;labLedLastPulse=0L
            ledBusy=true;controls(false)
            if(!timed){rhythmButton?.isEnabled=true;rhythmButton?.text=ui("Tắt nháy theo nhạc")}
            val started=SystemClock.elapsedRealtime()
            var inFlight=false
            var pulses=0
            var finished=false
            var lastReport=0L
            fun finish(message:String){
                if(finished)return
                finished=true;run.active=false
                if(labLedRhythm===run)labLedRhythm=null
                if(labLedPreview===indicator)labLedPreview=null
                ledBusy=false
                if(dialog.isShowing){
                    rhythmButton?.text=ui("Bật nháy theo nhạc")
                    ledResult.text=message
                    controls(true)
                }
                updateMusicMotion(mediaSnapshot.state?.state==PlaybackState.STATE_PLAYING)
            }
            nextSpectrumAttemptAt=0L;updateMusicMotion(true)
            if(musicVisualizer==null){
                finish("Android không cho đọc phổ âm thanh. Kiểm tra quyền âm thanh rồi thử lại.");return
            }
            indicator.alpha=1f;indicator.text=ui("Đang nghe nhạc · LED thật")
            ledResult.text=ui("Đã bật · chờ dữ liệu âm thanh. Không cần nhận diện ứng dụng phát nhạc.")
            val tick=object:Runnable{
                override fun run(){
                    if(finished || labLedRhythm!==run)return
                    val at=SystemClock.elapsedRealtime()
                    if(!foreground || destroyed || classic!=device || !dialog.isShowing || micState!=0)run.active=false
                    if(timed && at-started>=LabLedRhythm.durationMs)run.active=false
                    if(!run.active){
                        // Allow the shared one-shot to send OFF before releasing the controls.
                        if(inFlight && connectionBusy()){main.postDelayed(this,100);return}
                        finish("Đã dừng · số nhịp hoàn chỉnh có ACK: "+pulses);return
                    }
                    val sample=run.sample
                    val selectedPulse=LabLedRhythm.choose(rhythmStyle,sample?.energy ?: 0f)
                    val ready=!inFlight && !connectionBusy() && !waitingForOff() && labQueuedAction==null && scanDialog==null && scanCallback==null &&
                        (!timed || at-started<=LabLedRhythm.durationMs-selectedPulse.duration)
                    if(gate.accept(sample,at,ready)){
                        inFlight=true
                        labUniversalRun(device,{s,p->
                            require(p.capturedBoom3){"Chỉ hỗ trợ BOOM 3 firmware 1.4.38"}
                            val active={run.active && (!timed || SystemClock.elapsedRealtime()-started<LabLedRhythm.durationMs)}
                            when(selectedPulse){
                                LabLedRhythm.Pulse.ONCE->s.feedbackMagicLed(p,active)
                                LabLedRhythm.Pulse.SLOW->s.rhythmSlowLed(p,active)
                            }
                        },onFailure={reason->
                            inFlight=false
                            finish("Lỗi LED: "+reason+" · dùng Tắt đèn nếu cần.")
                        }){full->
                            inFlight=false
                            if(full)pulses++
                        }
                    }
                    if(!finished && at-lastReport>=500L){
                        lastReport=at
                        val fresh=sample!=null && at>=sample.at && at-sample.at<=LabLedRhythm.sampleFreshMs
                        val level=if(fresh)(sample!!.energy*100f).toInt() else 0
                        ledResult.text=(if(!fresh)"Chờ dữ liệu FFT" else if(level<5)"Đã nhận FFT · chờ nhạc" else "Bass "+level+"%")+
                            " · "+pulses+" nhịp ACK · "+rhythmStyle.title+(if(inFlight)" · đang nháy" else "")
                    }
                    if(!finished)main.postDelayed(this,80)
                }
            }
            main.post(tick)
        }
        rhythmButton=button(if(LabLedService.enabled(device.address))"Tắt nháy theo nhạc" else "Bật nháy theo nhạc",false){
            if(LabLedService.enabled(device.address)){
                LabLedService.stop(this,device.address)
                ledResult.text=ui("Chờ hết nhịp rồi tắt…")
            }else{
                if(LabLedService.inFlight || ledBusy || micState!=0)return@button
                if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),45)
                    ledResult.text=ui("Cấp quyền âm thanh rồi bấm bật nháy theo nhạc.");return@button
                }
                stopMagic()
                if(!LabLedService.start(this,device.address))ledResult.text=ui("Chưa bật được chế độ chạy nền.")
            }
        }
        panel.addBlock(rhythmButton!!,6)
        timedRhythmButton=button("Test nháy theo nhạc · 8 giây",false){if(!LabLedService.enabled(device.address) && !LabLedService.inFlight)startRhythm(true)}
        panel.addBlock(timedRhythmButton!!,6)
        panel.addBlock(button("Dừng test LED",false){ledTestOpen.set(false);labStopLedRhythm()},6)
        panel.addBlock(button("Nháy thử trên màn hình",false){
            if(ledBusy)return@button
            indicator.alpha=1f;indicator.setTextColor(accent)
            indicator.animate().alpha(0.35f).setDuration(220).withEndAction{indicator.animate().alpha(1f).setDuration(220).start()}.start()
        },6)
        panel.addBlock(button("Xem trước nhịp nhạc",false){
            if(ledBusy)return@button
            if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),45);feedback("Cấp quyền âm thanh rồi mở lại mục LED.");return@button
            }
            labLedPreview=indicator;labLedLastPulse=0L;indicator.text=ui("Chờ nhạc · chỉ xem trước trên màn hình")
            nextSpectrumAttemptAt=0L;updateMusicMotion(true)
        },6)
        val repaint=object:Runnable{
            override fun run(){
                if(!dialog.isShowing || destroyed)return
                val enabled=LabLedService.enabled(device.address)
                val draining=!enabled && LabLedService.inFlight
                if(!ledBusy){
                    rhythmButton?.text=ui(if(enabled)"Tắt nháy theo nhạc" else if(draining)"Chờ hết nhịp…" else "Bật nháy theo nhạc")
                    rhythmButton?.isEnabled=!draining
                    modeButtons.forEach{it.isEnabled=!enabled && !draining}
                    timedRhythmButton?.isEnabled=!enabled && !draining
                    if(enabled || draining)ledResult.text=LabLedService.status
                }
                main.postDelayed(this,250L)
            }
        }
        showThemedDialog(dialog){
            main.removeCallbacks(repaint)
            ledTestOpen.set(false)
            if(labLedManualTest===ledTestOpen)labLedManualTest=null
            labStopLedRhythm() // only the explicitly timed local diagnostic
            if(labLedPreview===indicator){labLedPreview=null;indicator.animate().cancel()}
            updateMusicMotion(mediaSnapshot.state?.state==PlaybackState.STATE_PLAYING)
        }
        main.post(repaint)
    }
    private fun labSpeakerCatalog(){
        val box=column().apply{setPadding(dp(16),dp(8),dp(16),dp(12))}
        box.addBlock(label("Ảnh gốc đọc từ APK UE BOOM đã cài; nếu không tìm thấy thì hiện biểu tượng minh họa. Danh sách không đồng nghĩa mọi loa đã điều khiển được.",12f,0xffb6c7ca.toInt()),0)
        val dialog=AlertDialog.Builder(this).setTitle(ui("Kết nối loa · chọn mẫu")).setView(ScrollView(this).apply{addView(box)}).setNegativeButton(ui("Đóng"),null).create()
        for(model in LabSpeakerCatalog.models){
            val row=LinearLayout(this).apply{
                orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER_VERTICAL
                minimumHeight=dp(96);setPadding(dp(8),dp(8),dp(8),dp(8))
                background=GradientDrawable().apply{cornerRadius=dp(14).toFloat();setColor(0x0dffffff)}
            }
            val art=android.widget.ImageView(this).apply{
                val original=LabSpeakerCatalog.original(this@MainActivity,model)
                if(original!=null)setImageDrawable(original) else setImageResource(model.art)
                scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
                contentDescription=model.name
            }
            row.addView(art,LinearLayout.LayoutParams(dp(82),dp(84)))
            val desc=column().apply{setPadding(dp(10),0,0,0);addBlock(label(model.name,16f,Color.WHITE,true),0);addBlock(label(model.note,12f,0xffb6c7ca.toInt()),4)}
            row.addView(desc,LinearLayout.LayoutParams(0,-2,1f))
            row.setOnClickListener{
                dialog.dismiss()
                showChoices(model.name,model.note+"\nKhông gán model thủ công. LAB vẫn nhận diện từ loa thật.",listOf(
                    Choice("Chọn loa đã ghép đôi"){withPermission{chooseClassic()}},
                    Choice("Mở Bluetooth","Ghép đôi loa trong cài đặt điện thoại"){startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))}
                ))
            }
            installPressFeedback(row);box.addBlock(row,8)
        }
        showThemedDialog(dialog)
    }
    private fun labUniversalStandby(device:BluetoothDevice){
        labUniversalRun(device,{s,p->p to s.standby(p)}){pair->
            val p=pair.first;val enabled=pair.second
            showChoices("Bluetooth Standby",if(enabled)"Loa báo đang bật. Tắt có thể khiến loa không bật được từ xa; cần nút nguồn vật lý." else "Loa báo đang tắt. Bật để khôi phục khả năng kích hoạt từ xa.",listOf(
                Choice(if(enabled)"Tắt Standby" else "Bật Standby","Ghi cài đặt lưu trên loa",false,p.standbyWrite || (p.capturedBoom3 && !enabled)){
                    showChoices("Xác nhận thay đổi","Đây là cài đặt lưu trên loa. Không tự động tắt nguồn.",listOf(Choice("Xác nhận"){
                        labUniversalRun(device,{s,fresh->require(fresh==p);s.setStandby(fresh,!enabled)}){v->showUpdateResult("Standby",if(v)"Loa xác nhận: Bật" else "Loa xác nhận: Tắt")}
                    }))
                }
            ))
        }
    }

    private fun labAdvancedMenu(){
        val device=classic ?: return
        val model=labCachedCode(device.address)?.let{LabIdentity.lookup(it)?.model} ?: "Chưa đọc"
        val supported=labCachedCode(device.address)?.let{LabIdentity.canRename(it)}==true
        showChoices("Phần cứng nâng cao",labAdvancedDetails(device.address,model),listOf(
            Choice("Đọc tất cả thông tin nâng cao","SPP chỉ đọc; giữ nguyên tên và cài đặt",false,supported){labReadLegacyExtras(device,listOf("hardwareRevision","hardwareIdRaw","chargingRaw"))},
            Choice("Quản lý pin","Dung lượng, sức khỏe và thông tin pin chi tiết"){batteryDashboard()},
            Choice("Kiểm tra firmware mới","Máy chủ hãng · không cài firmware",false,supported){labCheckFirmware()},
            Choice("Quay lại thông tin loa"){labIdentityMenu()}
        ))
    }
    private fun labIdentityMenu(){
        val code=deviceKey("lab.color.")?.let{prefs.getInt(it,-1)} ?: -1
        val item=LabIdentity.lookup(code)
        val address=classic?.address
        val details=buildString{
            append("Tên thật: "+(address?.let{labCachedName(it)} ?: "Chưa đọc"))
            append("\nModel: "+(item?.model ?: "Chưa đọc"))
            append("\nMàu: "+(item?.let{it.color+" · 0x"+code.toString(16)} ?: "Chưa đọc"))
            append("\nPin: "+(batteryValue?.let{"$it% · lần đọc gần nhất"} ?: "Chưa đọc"))
            append("\nÂm lượng: "+(knownVolume()?.let{"${(it*100f/31).roundToInt()}%"} ?: "Chưa xác nhận"))
            if(item!=null)append("\nThương hiệu: Ultimate Ears · Logitech (theo model)")
            for((key,label) in listOf("serial" to "Serial", "firmware" to "Firmware", "hardware" to "Revision phần cứng BLE", "hardwareRevision" to "Revision phần cứng SPP", "manufacturer" to "Nhà sản xuất (loa trả về)")){
                append("\n"+label+": "+(address?.let{labCachedInfo(it,key)} ?: "Chưa có dữ liệu"))
            }
            append("\nBluetooth: "+(address ?: "Chưa chọn"))
        }
        showChoices("Thông tin loa",details,listOf(
            Choice("Phần cứng nâng cao","Revision SPP và firmware",false,classic!=null){labAdvancedMenu()},
            Choice("Đọc serial, firmware và pin","Không đọc lại tên/model",false,classic!=null){classic?.let{labReadExtras(it,true)}},
            Choice("Đọc lại thông tin loa","Chỉ đọc lại khi bạn yêu cầu",false,classic!=null){labReadIdentity(true)},
            Choice("Đổi tên thật","Ghi một lần, xác nhận bằng đọc lại",false,classic!=null){labRename()},
            Choice("Ảnh theo màu loa","Đổi theo màu đã nhận diện",labAutoColor(),classic!=null && item!=null){labSetAutoAppearance(!labAutoColor());labIdentityMenu()},
            Choice("Nhập 71 ảnh loa từ APK hãng","Tệp UE BOOM 7.22.0.355 · chỉ lưu nội bộ",false,!labImporting){labPickApk()},
            Choice("Tên hiển thị riêng","Chỉ đổi trong ứng dụng"){renameSpeaker()}
        ))
    }
    private fun labPickApk(){
        if(labImporting)return
        val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)}
        runCatching{startActivityForResult(intent,8421)}.onFailure{feedback("Không mở được trình chọn tệp.")}
    }
    private var labHciCapture=false
    private var labHciAddress:String?=null
    private var labHciImporting=false
    private var labHciReport=""
    private fun labHciMenu(){
        val device=classic ?: run{feedback("Chọn loa trước.");return}
        showChoices("Nghe lệnh Bluetooth · LAB",
            "Android ghi HCI của cả app hãng; LAB không thể nghe trực tiếp socket app khác. Chỉ nhập log của loa bạn đang chọn.\n\n"+
            (if(labHciCapture)"Đang ở chế độ thu thập · các tác vụ đọc tự động LAB tạm nghỉ." else "Chưa bật chế độ thu thập.")+
            (if(labHciReport.isNotEmpty())"\n\n"+labHciReport.substringBefore('\n') else ""),
            listOf(
                Choice("Bắt đầu ghi HCI","Mở Tùy chọn nhà phát triển · bật Bluetooth HCI snoop log (Enabled, không Filtered)"){ 
                    stopMagic();labHciCapture=true;labHciAddress=device.address;labHciReport=""
                    runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))}.onFailure{
                        feedback("Mở Cài đặt > Tùy chọn nhà phát triển để bật HCI snoop.")
                    }
                },
                Choice("Nhập log Bluetooth","Chọn btsnoop_hci.log hoặc ZIP báo cáo lỗi Android",false,!labHciImporting){
                    labHciAddress=labHciAddress ?: device.address
                    val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)}
                    runCatching{startActivityForResult(intent,8422)}.onFailure{feedback("Không mở được trình chọn tệp.")}
                },
                Choice("Sao chép log điều khiển loa","Chỉ lệnh đã lọc của loa, không gửi log hệ thống",false,labHciReport.isNotEmpty()){
                    val clipboard=getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("UE EQ Magic HCI",labHciReport))
                    feedback("Đã sao chép log EQ / Magic")
                },
                Choice("Kết thúc ghi","Khôi phục tác vụ LAB; nhớ tắt HCI snoop trong Android"){
                    labHciCapture=false
                    runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))}
                }
            ))
    }
    private fun labImportHci(uri:android.net.Uri){
        val address=labHciAddress ?: classic?.address ?: return
        if(labHciImporting)return
        labHciImporting=true;feedback("Đang lọc log Bluetooth…")
        artworkWorker.execute{
            val result=runCatching{
                val file=java.io.File.createTempFile("lab-hci-", ".tmp",cacheDir)
                try{
                    val input=contentResolver.openInputStream(uri) ?: throw java.io.IOException("Không mở được log")
                    input.use{src->file.outputStream().use{dst->
                        val buffer=ByteArray(65536);var count=0L
                        while(true){val n=src.read(buffer);if(n<0)break;if(n==0)continue
                            count+=n;if(count>128L*1024*1024)throw java.io.IOException("Tệp vượt 128 MB")
                            dst.write(buffer,0,n)
                        }
                    }}
                    val zip=file.inputStream().use{it.read()==80 && it.read()==75}
                    if(zip)java.util.zip.ZipFile(file).use{archive->
                        val entries=archive.entries().asSequence().filter{
                            !it.isDirectory && it.name.substringAfterLast('/').lowercase(java.util.Locale.ROOT) in
                                listOf("btsnoop_hci.log","btsnoop_hci.log.last")
                        }.take(2).toList()
                        if(entries.isEmpty())throw java.io.IOException("ZIP không có btsnoop_hci.log đầy đủ; cần log HCI đã xuất")
                        entries.joinToString("\n\n"){entry->entry.name.substringAfterLast('/')+"\n"+
                            archive.getInputStream(entry).use{LabHciLog.parse(it,address).report()}}
                    }else file.inputStream().use{LabHciLog.parse(it,address).report()}
                }finally{file.delete()}
            }
            main.post{
                if(destroyed)return@post
                labHciImporting=false
                labHciReport=result.getOrElse{"Không đọc được HCI: "+(it.message ?: "lỗi tệp")}
                labHciCapture=false
                if(foreground)labHciMenu()
            }
        }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==8422){if(resultCode==RESULT_OK)data?.data?.let{labImportHci(it)};return}
        if(requestCode!=8421 || resultCode!=RESULT_OK || labImporting)return
        val uri=data?.data ?: return
        labImporting=true;feedback("Đang kiểm tra APK và nhập ảnh…")
        artworkWorker.execute{
            val result=runCatching{labArtwork.importApk(uri)}
            main.post{
                if(destroyed)return@post
                labImporting=false
                result.onSuccess{count->labArtCode=-1;labBitmap=null;render();feedback("Đã nhập "+count+" mục ảnh gốc.")}
                    .onFailure{feedback(it.message ?: "Không nhập được APK")}
            }
        }
    }
    private fun rememberedVolume():Int?=deviceKey("volume.")?.let{prefs.getInt(it,-1).takeIf{v->v in 1..31}}
    private fun rememberVolume(value:Int){
        if(value in 1..31)deviceKey("volume.")?.let{key->if(prefs.getInt(key,-1)!=value)prefs.edit().putInt(key,value).apply()}
    }
    private fun loadSchedules():MutableList<BoomSchedule>{
        val result=mutableListOf<BoomSchedule>()
        runCatching{
            val array=org.json.JSONArray(prefs.getString("schedulesV1","[]"))
            for(i in 0 until minOf(array.length(),100)){
                runCatching{
                    val row=array.getJSONObject(i)
                    val item=BoomSchedule(row.getString("id"),row.getString("address"),row.getString("name"),row.getString("action"),row.optInt("level",50),row.getLong("at"),row.optString("repeat","once"),row.optBoolean("enabled",true))
                    if(SchedulePolicy.valid(item))result.add(item)
                }
            }
        }
        return result
    }
    private fun saveSchedules(){
        val array=org.json.JSONArray()
        schedules.forEach{item->array.put(org.json.JSONObject().put("id",item.id).put("address",item.address).put("name",item.name).put("action",item.action).put("level",item.level).put("at",item.at).put("repeat",item.repeat).put("enabled",item.enabled))}
        prefs.edit().putString("schedulesV1",array.toString()).apply()
        paintSleep();refreshScheduleList();refreshScheduleService()
    }
    private fun scheduleSummary():String{
        val count=schedules.count{it.enabled}
        return if(count==0)"Chưa có lịch bật" else "$count lịch đang bật"
    }
    private fun actionTitle(action:String,level:Int):String=when(action){
        "on"->"Bật loa";"off"->"Tắt loa";"volume"->"Âm lượng $level%"
        "mute"->"Tắt tiếng";"unmute"->"Bật tiếng";"play"->"Phát nhạc";"pause"->"Dừng nhạc"
        "next"->"Bài tiếp";"previous"->"Bài trước";else->"Phát / dừng"
    }
    private fun repeatTitle(repeat:String)=if(repeat.startsWith("days:"))SchedulePolicy.days(repeat).sorted().joinToString(" · "){if(it==7)"CN" else "T"+(it+1)} else when(repeat){"daily"->"Hằng ngày";"weekdays"->"Thứ 2 – thứ 6";"weekly"->"Hằng tuần";"monthly"->"Hằng tháng";else->"Một lần"}
    private fun formatSchedule(at:Long)=java.text.SimpleDateFormat("HH:mm · dd/MM/yyyy",java.util.Locale.getDefault()).format(java.util.Date(at))
    private fun paintSleep(){
        val next=schedules.filter{it.enabled && it.address==classic?.address}.minByOrNull{it.at}
        timerLabel?.let{v->
            v.visibility=if(next==null)View.GONE else View.VISIBLE
            val left=ComfortPolicy.remainingSeconds(next?.at ?: 0L,System.currentTimeMillis())
            setTextIfChanged(v,if(next==null)"" else actionTitle(next.action,next.level)+" · "+if(left<3600)mediaClock(left*1000) else formatSchedule(next.at))
        }
        settingsScheduleRow?.let{setTextIfChanged(it,scheduleSummary())}
    }
    private fun refreshScheduleList(){
        val body=scheduleListBody ?: return
        if(scheduleListDialog?.isShowing!=true)return
        body.removeAllViews()
        body.addBlock(label("Lịch lưu trên thiết bị · chạy nền khi Android cho phép.",11f,0xffb6c7ca.toInt()),0)
        prefs.getString("lastScheduleResult",null)?.let{body.addBlock(label(it,11f,accent),4)}
        if(schedules.isEmpty())body.addBlock(label("Chưa có hẹn giờ. Nhấn Thêm để tạo lịch.",14f,accent),12)
        for(item in schedules.sortedBy{it.at}){
            val tile=column().apply{setPadding(dp(12),dp(10),dp(12),dp(10));background=bg(0x18ffffff,14)}
            val top=row()
            val words=column().apply{
                addBlock(label(actionTitle(item.action,item.level),15f,Color.WHITE,true),0)
                addBlock(label(formatSchedule(item.at),13f,accent),3)
                addBlock(label(item.name+" · "+repeatTitle(item.repeat),11f,0xffb6c7ca.toInt()),3)
            }
            top.addWeight(words)
            val toggle=Switch(this).apply{
                isChecked=item.enabled;contentDescription="Bật lịch "+actionTitle(item.action,item.level)
                thumbTintList=ColorStateList.valueOf(accent)
                setOnCheckedChangeListener{_,enabled->
                    val index=schedules.indexOfFirst{it.id==item.id}
                    if(index>=0){
                        val current=schedules[index]
                        val at=if(enabled && current.at<=System.currentTimeMillis() && current.repeat!="once")SchedulePolicy.nextAfter(current.at,current.repeat,System.currentTimeMillis()) else current.at
                        if(enabled && at<=System.currentTimeMillis()){feedback("Lịch đã qua giờ. Hãy sửa ngày giờ.");main.post{refreshScheduleList()}}
                        else{schedules[index]=current.copy(enabled=enabled,at=at);saveSchedules()}
                    }
                }
            }
            top.addView(toggle);tile.addBlock(top,0)
            val actions=row()
            actions.addWeight(button("Sửa"){editSchedule(item)})
            actions.addWeight(button("Xóa"){
                val dialog=AlertDialog.Builder(this).setTitle(ui("Xóa hẹn giờ?")).setMessage(actionTitle(item.action,item.level)+" · "+formatSchedule(item.at))
                    .setPositiveButton(ui("Xóa")){_,_->schedules.removeAll{it.id==item.id};saveSchedules()}.setNegativeButton(ui("Hủy"),null).create()
                showThemedDialog(dialog)
            },8)
            tile.addBlock(actions,6);body.addBlock(tile,8)
        }
    }
    private fun refreshScheduleService(){
        if(!foreground)return
        val monitor=prefs.getBoolean("backgroundBattery",true) && classic!=null && batteryLinkedBle()!=null
        if(schedules.none{it.enabled} && !monitor){if(!ScheduleService.running)runCatching{stopService(Intent(this,ScheduleService::class.java))};return}
        if(Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)return
        runCatching{startForegroundService(Intent(this,ScheduleService::class.java).setAction(ScheduleService.REFRESH))}.onFailure{feedback("Không khởi động được lịch nền: "+it.message)}
    }
    private fun requestSchedulePermissions(){
        if(schedules.none{it.enabled})return
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("askedScheduleNotifications",false)){
            prefs.edit().putBoolean("askedScheduleNotifications",true).apply();requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),44);return
        }
        val pm=getSystemService(PowerManager::class.java)
        if(!pm.isIgnoringBatteryOptimizations(packageName) && !prefs.getBoolean("askedScheduleBattery",false)){
            prefs.edit().putBoolean("askedScheduleBattery",true).apply()
            runCatching{startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,android.net.Uri.parse("package:"+packageName)))}
                .onFailure{runCatching{startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}
        }
    }
    private fun sleepChoices(){
        if(scheduleListDialog?.isShowing==true)return
        val body=column().apply{setPadding(dp(14),dp(6),dp(14),dp(12))}
        val scroll=ScrollView(this).apply{addView(body);isVerticalScrollBarEnabled=false}
        val dialog=AlertDialog.Builder(this).setTitle(ui("Hẹn giờ")).setView(scroll).setNegativeButton(ui("Đóng"),null).setPositiveButton(ui("＋ Thêm"),null).create()
        scheduleListBody=body;scheduleListDialog=dialog
        showThemedDialog(dialog){scheduleListDialog=null;scheduleListBody=null}
        refreshScheduleList()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{editSchedule(null)}
    }
    private fun showScheduleDate(initial:java.util.Calendar,selected:(Int,Int,Int)->Unit){
        val today=java.util.Calendar.getInstance().apply{set(java.util.Calendar.HOUR_OF_DAY,0);set(java.util.Calendar.MINUTE,0);set(java.util.Calendar.SECOND,0);set(java.util.Calendar.MILLISECOND,0)}
        val chosen=(initial.clone() as java.util.Calendar).apply{set(java.util.Calendar.HOUR_OF_DAY,0);set(java.util.Calendar.MINUTE,0);set(java.util.Calendar.SECOND,0);set(java.util.Calendar.MILLISECOND,0);if(before(today))timeInMillis=today.timeInMillis}
        val month=(chosen.clone() as java.util.Calendar).apply{set(java.util.Calendar.DAY_OF_MONTH,1)}
        val firstMonth=(today.clone() as java.util.Calendar).apply{set(java.util.Calendar.DAY_OF_MONTH,1)}
        val panel=column().apply{setPadding(dp(12),dp(4),dp(12),dp(12))}
        val preview=label("",20f,Color.WHITE,true).apply{gravity=Gravity.CENTER}
        panel.addBlock(preview,0)
        val nav=row()
        val previous=button("‹"){}
        val next=button("›"){}
        val heading=label("",15f,accent,true).apply{gravity=Gravity.CENTER}
        nav.addView(previous,LinearLayout.LayoutParams(dp(42),dp(42)));nav.addWeight(heading);nav.addView(next,LinearLayout.LayoutParams(dp(42),dp(42)));panel.addBlock(nav,10)
        val weekdays=row()
        for(day in listOf("T2","T3","T4","T5","T6","T7","CN"))weekdays.addWeight(label(day,11f,accent,true).apply{gravity=Gravity.CENTER})
        panel.addBlock(weekdays,10)
        val grid=column();panel.addBlock(grid,4)
        fun redraw(){
            preview.text=java.text.SimpleDateFormat("dd/MM/yyyy",java.util.Locale("vi","VN")).format(chosen.time)
            heading.text="Tháng "+(month.get(java.util.Calendar.MONTH)+1)+"/"+month.get(java.util.Calendar.YEAR)
            previous.isEnabled=month.after(firstMonth);previous.alpha=if(previous.isEnabled)1f else 0.35f
            grid.removeAllViews()
            val offset=(month.get(java.util.Calendar.DAY_OF_WEEK)+5)%7
            val days=month.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
            for(week in 0..5){
                val line=row()
                for(col in 0..6){
                    val day=week*7+col-offset+1
                    val cell=label(if(day in 1..days)day.toString() else "",13f).apply{gravity=Gravity.CENTER;minHeight=dp(39)}
                    if(day in 1..days){
                        val date=(month.clone() as java.util.Calendar).apply{set(java.util.Calendar.DAY_OF_MONTH,day)}
                        val valid=!date.before(today);val active=date.timeInMillis==chosen.timeInMillis
                        cell.setTextColor(if(active)base else if(valid)Color.WHITE else 0x60ffffff)
                        cell.background=bg(if(active)accent else Color.TRANSPARENT,18)
                        cell.contentDescription=java.text.SimpleDateFormat("dd/MM/yyyy",java.util.Locale("vi","VN")).format(date.time)
                        cell.isEnabled=valid
                        if(valid)cell.setOnClickListener{tapHaptic(cell);chosen.timeInMillis=date.timeInMillis;redraw()}
                    }
                    line.addView(cell,LinearLayout.LayoutParams(0,dp(39),1f))
                }
                grid.addBlock(line,2)
            }
        }
        previous.setOnClickListener{if(month.after(firstMonth)){month.add(java.util.Calendar.MONTH,-1);redraw()}}
        next.setOnClickListener{month.add(java.util.Calendar.MONTH,1);redraw()}
        redraw()
        val scroll=ScrollView(this).apply{addView(panel);isVerticalScrollBarEnabled=false}
        showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Chọn ngày")).setView(scroll).setNegativeButton(ui("Hủy"),null).setPositiveButton(ui("Xong")){_,_->selected(chosen.get(java.util.Calendar.YEAR),chosen.get(java.util.Calendar.MONTH),chosen.get(java.util.Calendar.DAY_OF_MONTH))}.create())
    }
    private fun showScheduleTime(initial:java.util.Calendar,selected:(Int,Int)->Unit){
        val panel=column().apply{setPadding(dp(18),dp(4),dp(18),dp(16))}
        val preview=label("",36f,Color.WHITE,true).apply{gravity=Gravity.CENTER}
        panel.addBlock(preview,0)
        panel.addBlock(label("Giờ 24h · cuộn để chọn giờ và phút",12f,accent).apply{gravity=Gravity.CENTER},6)
        fun wheel(maximum:Int,start:Int,description:String)=NumberPicker(this).apply{
            minValue=0;maxValue=maximum;value=start;wrapSelectorWheel=true;contentDescription=ui(description)
            setFormatter{String.format(java.util.Locale.ROOT,"%02d",it)}
            if(Build.VERSION.SDK_INT>=29){setTextColor(Color.WHITE);setSelectionDividerHeight(dp(1))}
            descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
            for(i in 0 until childCount)(getChildAt(i) as? EditText)?.setTextColor(Color.WHITE)
        }
        val hour=wheel(23,initial.get(java.util.Calendar.HOUR_OF_DAY),"Giờ")
        val minute=wheel(59,initial.get(java.util.Calendar.MINUTE),"Phút")
        fun refresh(){preview.text=String.format(java.util.Locale.ROOT,"%02d:%02d",hour.value,minute.value)}
        hour.setOnValueChangedListener{_,_,_->refresh()};minute.setOnValueChangedListener{_,_,_->refresh()}
        val clocks=row().apply{gravity=Gravity.CENTER;setPadding(dp(8),dp(8),dp(8),dp(8));background=bg(0x0effffff,18)}
        clocks.addView(hour,LinearLayout.LayoutParams(0,dp(150),1f))
        clocks.addView(label(":",24f,accent,true).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(dp(20),-2))
        clocks.addView(minute,LinearLayout.LayoutParams(0,dp(150),1f));panel.addBlock(clocks,12);refresh()
        showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Chọn giờ")).setView(panel).setNegativeButton(ui("Hủy"),null).setPositiveButton(ui("Xong")){_,_->selected(hour.value,minute.value)}.create())
    }
    private fun editSchedule(existing:BoomSchedule?){
        val selected=classic
        if(existing==null && selected==null){feedback("Chọn loa trước khi tạo lịch.");return}
        if(existing==null && schedules.size>=100){feedback("Tối đa 100 lịch.");return}
        val address=existing?.address ?: selected?.address ?: return
        val name=existing?.name ?: displayName()
        val cal=java.util.Calendar.getInstance().apply{timeInMillis=existing?.at ?: (System.currentTimeMillis()+5*60000L);set(java.util.Calendar.SECOND,0);set(java.util.Calendar.MILLISECOND,0)}
        var action=existing?.action ?: "off"
        var level=existing?.level ?: 50
        var repeat=existing?.repeat ?: "once"
        val body=column().apply{setPadding(dp(16),dp(8),dp(16),dp(12))}
        val scroll=ScrollView(this).apply{addView(body);isVerticalScrollBarEnabled=false}
        body.addBlock(label("Loa: $name",12f,accent,true),0)
        val actionButton=button(actionTitle(action,level)){}
        val levelBox=column()
        val levelLabel=label("Âm lượng $level%",13f,accent,true)
        levelBox.addBlock(levelLabel,0)
        val levelSeek=SeekBar(this).apply{
            max=100;progress=level;contentDescription=ui("Mức âm lượng hẹn giờ")
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(s:SeekBar){}
                override fun onStopTrackingTouch(s:SeekBar){}
                override fun onProgressChanged(s:SeekBar,p:Int,user:Boolean){level=p;levelLabel.text=ui("Âm lượng")+" $p%";actionButton.text=ui(actionTitle(action,p))}
            })
        }
        thickenSeek(levelSeek);levelBox.addBlock(levelSeek,0)
        levelBox.visibility=if(action=="volume")View.VISIBLE else View.GONE
        actionButton.setOnClickListener{
            showChoices("Chọn tác vụ",choices=SchedulePolicy.actions.map{key->Choice(actionTitle(key,level),selected=key==action){
                action=key;actionButton.text=actionTitle(action,level);levelBox.visibility=if(action=="volume")View.VISIBLE else View.GONE
            }})
        }
        body.addBlock(label("Tác vụ",12f,accent,true),12);body.addBlock(actionButton,4);body.addBlock(levelBox,8)
        val dateButton=button(""){}
        val timeButton=button(""){}
        fun refreshDateTime(){
            dateButton.text=java.text.SimpleDateFormat("dd/MM/yyyy",java.util.Locale.getDefault()).format(cal.time)
            timeButton.text=java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(cal.time)
        }
        refreshDateTime()
        dateButton.setOnClickListener{
            showScheduleDate(cal){year,month,day->cal.set(year,month,day);refreshDateTime()}
        }
        timeButton.setOnClickListener{
            showScheduleTime(cal){hour,minute->cal.set(java.util.Calendar.HOUR_OF_DAY,hour);cal.set(java.util.Calendar.MINUTE,minute);refreshDateTime()}
        }
        body.addBlock(label("Ngày và giờ",12f,accent,true),12)
        val dateRow=row();dateRow.addWeight(dateButton);dateRow.addWeight(timeButton,8);body.addBlock(dateRow,4)
        val repeatButton=button(repeatTitle(repeat)){}
        repeatButton.setOnClickListener{
            showChoices("Lặp lại",choices=SchedulePolicy.repeats.map{key->Choice(repeatTitle(key),selected=key==repeat){repeat=key;repeatButton.text=repeatTitle(key)}}+Choice("Chọn ngày trong tuần",selected=repeat.startsWith("days:")){
                val chosen=SchedulePolicy.days(repeat).toMutableSet()
                val panel=column().apply{setPadding(dp(16),dp(6),dp(16),dp(10))}
                for(day in 1..7){
                    val check=CheckBox(this).apply{text=if(day==7)"Chủ nhật" else "Thứ "+(day+1);setTextColor(Color.WHITE);buttonTintList=ColorStateList.valueOf(accent);isChecked=day in chosen;setOnCheckedChangeListener{_,on->if(on)chosen.add(day) else chosen.remove(day)}}
                    panel.addBlock(check,0)
                }
                val dialog=AlertDialog.Builder(this).setTitle(ui("Ngày lặp lại")).setView(panel).setNegativeButton(ui("Hủy"),null).setPositiveButton(ui("Lưu"),null).create()
                showThemedDialog(dialog)
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                    if(chosen.isEmpty())return@setOnClickListener
                    repeat="days:"+chosen.sorted().joinToString(",");repeatButton.text=repeatTitle(repeat);dialog.dismiss()
                }
            })
        }
        body.addBlock(label("Lặp lại",12f,accent,true),12);body.addBlock(repeatButton,4)
        body.addBlock(label("Thực hiện trên loa đã chọn khi tạo lịch, nếu loa vẫn là loa đang được điều khiển. Tác vụ nhạc cần phiên phát đang có.",11f,0xffb6c7ca.toInt()),12)
        val errorLabel=label("",12f,0xfff7b7a8.toInt());body.addBlock(errorLabel,6)
        val dialog=AlertDialog.Builder(this).setTitle(ui(if(existing==null)"Thêm hẹn giờ" else "Sửa hẹn giờ")).setView(scroll).setNegativeButton(ui("Hủy"),null).setPositiveButton(ui("Lưu"),null).create()
        showThemedDialog(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val requested=cal.timeInMillis
            val at=if(repeat.startsWith("days:"))SchedulePolicy.firstMatching(requested,repeat) else requested
            if(at<=System.currentTimeMillis()){errorLabel.text=ui("Chọn thời điểm trong tương lai.");return@setOnClickListener}
            val item=BoomSchedule(existing?.id ?: UUID.randomUUID().toString(),address,name,action,level,at,repeat,true)
            val index=schedules.indexOfFirst{it.id==item.id}
            if(index>=0)schedules[index]=item else schedules.add(item)
            saveSchedules();dialog.dismiss();requestSchedulePermissions()
        }
    }
    private fun dispatchSchedule(item:BoomSchedule):Boolean{
        if(classic?.address!=item.address || !powerReady() || connectionBusy())return false
        val connected=routedToSpeaker() || freshVolumeEvidence()
        when(item.action){
            "on"->{if(!connected){if(linkedBle()==null)return false;requestPower(true)}}
            "off"->{if(connected || linkedBle()!=null)requestPower(false) else return false}
            "volume","mute","unmute"->{
                if(!connected || powerRequestedOff)return false
                val target=when(item.action){"mute"->0;"unmute"->lastNonzero ?: rememberedVolume() ?: 1;else->(item.level*31/100f).roundToInt()}
                displayTarget(target)
            }
            else->{
                if(!connected || mediaSnapshot.controller==null)return false
                val key=when(item.action){
                    "play"->KeyEvent.KEYCODE_MEDIA_PLAY;"pause"->KeyEvent.KEYCODE_MEDIA_PAUSE
                    "next"->KeyEvent.KEYCODE_MEDIA_NEXT;"previous"->KeyEvent.KEYCODE_MEDIA_PREVIOUS;else->KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                }
                mediaKey(key)
            }
        }
        return true
    }
    private fun pollSchedules(){
        if(observationPriority())return
        val now=System.currentTimeMillis()
        val due=schedules.filter{it.enabled && it.at<=now}.sortedBy{it.at}
        var changed=false
        var sent=false
        for(item in due){
            val expired=now-item.at>SchedulePolicy.GRACE_MS
            if(!expired && (sent || !dispatchSchedule(item)))continue
            val index=schedules.indexOfFirst{it.id==item.id}
            if(index<0)continue
            if(item.repeat=="once")schedules[index]=item.copy(enabled=false)
            else schedules[index]=item.copy(at=SchedulePolicy.nextAfter(item.at,item.repeat,now))
            changed=true
            if(!expired){sent=true;feedback("Đã yêu cầu: "+actionTitle(item.action,item.level))}
        }
        if(changed)saveSchedules()
    }
    private var lastBackgroundAction=0L
    private var lastBackgroundSample=0L
    private fun reconcileBackground(){
        val address=classic?.address ?: return
        if(powerReady() && !connectionBusy())ScheduleService.takeUiCommand(address)?.let{requestPower(it)}
        val timestamp=prefs.getLong("backgroundBatteryAt."+address,0L)
        if(timestamp>lastBackgroundSample){
            lastBackgroundSample=timestamp
            val value=prefs.getInt("backgroundBatteryValue."+address,-1)
            if(value in 0..100 && System.currentTimeMillis()-timestamp in 0..BatteryAnalytics.MAX_GAP && (pinUpdated==0L || SystemClock.elapsedRealtime()-pinUpdated>300000L)){
                batteryValue=value;sync()
                if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
            }
        }
        val actionAt=prefs.getLong("lastServiceActionAt",0L)
        if(actionAt>lastBackgroundAction && !ScheduleService.running){
            lastBackgroundAction=actionAt
            if(prefs.getString("lastServiceAddress",null)==address && System.currentTimeMillis()-actionAt in 0..120000L){
                routeCheckedAt=0
                val action=prefs.getString("lastServiceAction","")
                if(action=="off"){recordPowerSent(false);volumeVerified=false}
                else if(action=="on"){powerRequestedOff=false;volumeVerified=false}
                if(routedToSpeaker() && !connectionBusy() && action!="off")direct("Đọc âm lượng"){readVolume(it)}
                sync()
            }
        }
    }
    private val comfortPoll=object:Runnable{
        override fun run(){
            if(destroyed || !foreground)return
            paintSleep()
            val now=SystemClock.elapsedRealtime()
            reconcileBackground()
            val ready=classic!=null && powerReady() && !busy && !gattBusy && !liveVolume && !powerRequestedOff && (routedToSpeaker() || freshVolumeEvidence())
            pollSchedules();labMaybePrompt();if(!volumeVerified && !draggingVolume && desiredVolume.get()<0)sync();if(!labDrainQueue() && labQueuedAction==null){if(routedToSpeaker() && !freshVolumeEvidence() && !powerRequestedOff)autoVolumeRecovery();if(!busy && !gattBusy && !pollSoundSetting() && !autoBattery())autoVolumeRecovery()}
            if(!labProbePoll()){labLogPoll();magicPoll()}
            labRemotePoll()
            labUploadPoll()
            labRefreshScreenPolicy()
            labUpdateProgress()
            val idleMinutes=prefs.getInt("idleMinutes",0)
            val state=mediaSnapshot.state?.state
            val playing=state==PlaybackState.STATE_PLAYING
            val knownIdle=mediaSnapshot.granted && mediaSnapshot.controller!=null && (state==PlaybackState.STATE_PAUSED || state==PlaybackState.STATE_STOPPED) && !audio.isMusicActive && micState==0
            if(!ready || !knownIdle || idleMinutes<=0)idleSince=0
            else if(idleSince==0L)idleSince=now
            else if(now-idleSince>=idleMinutes*60000L){idleSince=0;requestPower(false)}
            val battery=batteryValue
            val alertAddress=classic?.address
            if(battery!=null && alertAddress!=null && battery in 0..100){
                val previous=lowBatteryPrevious
                if(previous!=null && battery!=previous)lowBatteryDischarging=battery<previous
                lowBatteryPrevious=battery
                val key="voiceLowBattery.mask."+alertAddress
                val mask=prefs.getInt(key,0)
                val decision=LowBatteryAlertPolicy.evaluate(battery,mask,lowBatteryPlugged,lowBatteryDischarging,
                    ready && prefs.getBoolean("voiceLowBattery",false))
                if(decision.mask!=mask)prefs.edit().putInt(key,decision.mask).apply()
                if(decision.announce)speakerCommand("Loa đọc pin",Protocol.announceBattery)
            }
            main.postDelayed(this,1000)
        }
    }
    private fun buttonSize(base:Int)=dp((base*prefs.getInt("controlScale",100).coerceIn(90,120)/100f).roundToInt())
    private fun scheduleIcon():Button=button(""){sleepChoices()}.apply{icon(this,"clock",Color.WHITE,20);minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0;setPadding(0,0,0,0);contentDescription=ui("Hẹn giờ");background=bg(0x18ffffff,20)}
    private fun addTimerLabel(container:LinearLayout){
        timerLabel=label("",11f,accent,true).apply{gravity=Gravity.CENTER;visibility=View.GONE;setOnClickListener{sleepChoices()}}
        container.addBlock(timerLabel!!,0);paintSleep()
    }
    private fun bindName(){title.setOnLongClickListener{labIdentityMenu();true}}
    private fun crossfadeImage(view:ImageView,bitmap:Bitmap?){
        val previous=view.tag as? Bitmap
        if(previous===bitmap)return
        view.tag=bitmap
        val old=previous?.takeUnless{it.isRecycled}
        val next=bitmap?.takeUnless{it.isRecycled}
        val a:android.graphics.drawable.Drawable=old?.let{android.graphics.drawable.BitmapDrawable(resources,it)} ?: android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        val b:android.graphics.drawable.Drawable=next?.let{android.graphics.drawable.BitmapDrawable(resources,it)} ?: android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        view.visibility=View.VISIBLE
        if(android.animation.ValueAnimator.areAnimatorsEnabled()){
            val transition=android.graphics.drawable.TransitionDrawable(arrayOf(a,b)).apply{isCrossFadeEnabled=true}
            view.setImageDrawable(transition);transition.startTransition(420)
            view.postDelayed({if(view.drawable===transition){view.setImageBitmap(next);if(next==null)view.visibility=View.GONE}},440)
        }else{view.setImageBitmap(next);view.visibility=if(next==null)View.GONE else View.VISIBLE}
    }
    private fun applyCoverBackdrop(){
        if(!::coverArt.isInitialized)return
        val bitmap=coverBitmap?.takeUnless{it.isRecycled}?.takeIf{prefs.getBoolean("coverBackground",true)}
        crossfadeImage(coverArt,bitmap)
    }
    private fun updateTrackTint(value:Int?){
        val color=if(prefs.getBoolean("coverBackground",true))value else null
        if(color!=lastTrackTint){lastTrackTint=color;backdropDimmed=null;if(::heroPanel.isInitialized)updateBackdrop(!wantsOff() || activePower==false)}
    }
    private var spectrumView:SpectrumView?=null
    private fun spectrumEffect()=prefs.getInt("spectrumEffect",0).coerceIn(0,SpectrumView.styles.lastIndex)
    private fun activeSpectrum()=spectrumView
    private var musicVisualizer:android.media.audiofx.Visualizer?=null
    private var nextSpectrumAttemptAt=0L
    private var spectrumFailures=0
    private var lastSpectrumAt=0L
    private var lastSpectrumSignalAt=0L
    private var lastFftSignalAt=0L
    private var lastWaveAt=0L
    private var spectrumDiagnosticFrames=0L
    private var spectrumDiagnosticNonzero=0L
    private var spectrumDiagnosticSource="Chưa nhận dữ liệu"
    private var spectrumDiagnosticError=""
    private var spectrumDiagnosticHintShown=false
    private var spectrumLastDiagnosticSample=0L
    private fun spectrumDiagnostic(){
        val panel=column().apply{setPadding(dp(20),dp(8),dp(20),dp(14))}
        val report=label("",13f,Color.WHITE)
        panel.addBlock(report,0)
        panel.addBlock(button("Cấp quyền micro"){
            if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),45)
            else feedback("Đã có quyền micro / âm thanh")
        },10)
        panel.addBlock(button("Thử micro môi trường"){chooseSpectrumMic()},8)
        panel.addBlock(button("Thử Visualizer mặc định"){
            stopMusicMotion()
            prefs.edit().putBoolean("audioSpectrum",true).putString("spectrumSource","visualizer").apply()
            if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),45)
            else updateMusicMotion(mediaSnapshot.state?.state==PlaybackState.STATE_PLAYING)
        },8)
        val dialog=AlertDialog.Builder(this).setTitle(ui("Chẩn đoán Spectrum")).setView(ScrollView(this).apply{addView(panel)}).setPositiveButton(ui("Xong"),null).create()
        fun reportText():String{
            val permission=checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
            val playing=mediaSnapshot.state?.state==PlaybackState.STATE_PLAYING || runCatching{audio.isMusicActive}.getOrDefault(false)
            val now=SystemClock.elapsedRealtime()
            val live=spectrumLastDiagnosticSample>0 && now-spectrumLastDiagnosticSample<2000
            return "Thiết bị: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n"+
                "Spectrum: "+(if(prefs.getBoolean("audioSpectrum",false))"Bật" else "Tắt")+"\n"+
                "Quyền micro: "+(if(permission)"Đã cấp" else "Chưa cấp")+"\n"+
                "Quyền đọc bài hát: "+(if(mediaAccessGranted())"Đã cấp" else "Chưa cấp")+"\n"+
                "Nhạc: "+(if(playing)"Đang phát" else "Chưa phát")+"\n"+
                "Nguồn: "+(if(spectrumMic.active)"Micro môi trường" else "Visualizer")+"\n"+
                "Trạng thái: "+(if(!permission)"Thiếu quyền micro" else if(live)spectrumDiagnosticSource else "Chưa có mẫu mới")+"\n"+
                "Mẫu nhận / có tín hiệu: $spectrumDiagnosticFrames / $spectrumDiagnosticNonzero\n"+
                (if(spectrumMic.active)spectrumMic.status else spectrumDiagnosticError)+
                "\n\nMicro chỉ hoạt động khi Spectrum bật, ứng dụng đang mở và nhạc đang phát. Có thể nhận tiếng môi trường; không lưu hoặc truyền âm thanh."
        }
        val tick=object:Runnable{override fun run(){
            if(dialog.isShowing && !destroyed){report.text=reportText();main.postDelayed(this,500L)}
        }}
        showThemedDialog(dialog){main.removeCallbacks(tick)}
        main.post(tick)
    }
    private fun noteSpectrumSample(source:String,levels:FloatArray,at:Long){
        spectrumDiagnosticFrames++
        val signal=levels.any{it>0f}
        if(signal)spectrumDiagnosticNonzero++
        spectrumDiagnosticSource=source+if(signal)" · Có tín hiệu" else " · Mẫu bằng 0"
        spectrumLastDiagnosticSample=at
    }
    private fun attachSpectrum(panel:LinearLayout){
        spectrumView=SpectrumView(this).apply{visibility=View.GONE;effect=spectrumEffect();contentDescription=ui("Phổ tần âm thanh")}
        panel.addView(spectrumView,LinearLayout.LayoutParams(-1,dp(48)).apply{topMargin=dp(5)})
    }
    private fun spectrumVisible()=foreground && !destroyed &&
        getSystemService(PowerManager::class.java).isInteractive &&
        (activeSpectrum()?.let{it.isAttachedToWindow && it.windowVisibility==View.VISIBLE}==true || labLedPreview!=null || labLedRhythm?.active==true)
    private fun spectrumAllowed()=spectrumVisible() && micState==0 &&
        (prefs.getBoolean("audioSpectrum",false) || labLedPreview!=null || labLedRhythm?.active==true) &&
        checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
    private fun releaseSpectrumCapture(){
        val old=musicVisualizer;musicVisualizer=null
        runCatching{old?.setEnabled(false)};runCatching{old?.release()}
        spectrumView?.let{if(it.visibility!=View.GONE){it.visibility=View.GONE;it.clear()}}
    }
    private fun retrySpectrum(at:Long){
        releaseSpectrumCapture()
        spectrumFailures=(spectrumFailures+1).coerceAtMost(8)
        nextSpectrumAttemptAt=at+minOf(15000L,1000L*spectrumFailures)
    }
    // Some vendor audio effects deliver waveform data but no usable native FFT.
    // Transform actual unsigned PCM samples; never synthesize music levels.
    private fun waveformSpectrum(wave:ByteArray,rate:Int):FloatArray{
        val n=Integer.highestOneBit(minOf(wave.size,1024))
        if(n<32)return FloatArray(0)
        val re=DoubleArray(n);val im=DoubleArray(n)
        for(i in 0 until n){
            val window=0.5-0.5*kotlin.math.cos(2.0*Math.PI*i/(n-1))
            re[i]=((wave[i].toInt() and 255)-128)*window
        }
        var j=0
        for(i in 1 until n){
            var bit=n shr 1
            while((j and bit) != 0){j=j xor bit;bit=bit shr 1}
            j=j xor bit
            if(i<j){val tmp=re[i];re[i]=re[j];re[j]=tmp}
        }
        var len=2
        while(len<=n){
            val angle=-2.0*Math.PI/len
            val wr=kotlin.math.cos(angle);val wi=kotlin.math.sin(angle)
            for(base in 0 until n step len){
                var ar=1.0;var ai=0.0
                for(k in 0 until len/2){
                    val a=base+k;val b=a+len/2
                    val br=re[b]*ar-im[b]*ai;val bi=re[b]*ai+im[b]*ar
                    re[b]=re[a]-br;im[b]=im[a]-bi;re[a]+=br;im[a]+=bi
                    val next=ar*wr-ai*wi;ai=ar*wi+ai*wr;ar=next
                }
            }
            len=len shl 1
        }
        val fft=ByteArray(n)
        for(k in 1 until n/2){
            fft[2*k]=(re[k]*4.0/n).roundToInt().coerceIn(-128,127).toByte()
            fft[2*k+1]=(im[k]*4.0/n).roundToInt().coerceIn(-128,127).toByte()
        }
        return SpectrumView.bands(fft,rate)
    }
    private fun acceptSpectrum(v:android.media.audiofx.Visualizer,levels:FloatArray,at:Long){
        if(musicVisualizer!==v || !spectrumAllowed())return
        lastSpectrumAt=at
        noteSpectrumSample("Visualizer FFT / waveform",levels,at)
        if(levels.any{it>0f}){
            lastSpectrumSignalAt=at
            spectrumDiagnosticError=""
            spectrumFailures=0
        }
        if(prefs.getBoolean("audioSpectrum",false) && levels.isNotEmpty())activeSpectrum()?.let{
            if(it.visibility!=View.VISIBLE && levels.any{level->level>0f})it.visibility=View.VISIBLE
            if(it.visibility==View.VISIBLE)it.update(levels,accent)
        }
        labLedRhythm?.let{run->if(run.active)run.sample=LabLedRhythm.Sample(levels.take(6).maxOrNull()?.coerceIn(0f,1f) ?: 0f,at)}
        labLedPreview?.let{led->
            if(at-labLedLastPulse>=250L){
                labLedLastPulse=at
                val energy=levels.take(6).maxOrNull()?.coerceIn(0f,1f) ?: 0f
                led.alpha=0.35f+0.65f*energy;led.setTextColor(accent);led.text=ui(if(labLedRhythm?.active==true)"LED · đang nghe nhạc thật" else "LED · nhịp nhạc (màn hình)")
            }
        }
    }
    private val spectrumMic=SpectrumMicCapture()
    private var spectrumMicNextAttemptAt=0L
    private var spectrumMicLastFrameAt=0L
    private fun chooseSpectrumMic(){
        stopMusicMotion()
        prefs.edit().putBoolean("audioSpectrum",true).putString("spectrumSource","mic").apply()
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),45);return
        }
        updateMusicMotion(mediaSnapshot.state?.state==PlaybackState.STATE_PLAYING)
    }
    private fun stopSpectrumMic(){
        main.removeCallbacks(spectrumMicPoll)
        if(spectrumMic.active)spectrumMic.stop()
        spectrumMicLastFrameAt=0L
    }
    private fun startSpectrumMic(at:Long){
        if(!spectrumAllowed() || !prefs.getBoolean("audioSpectrum",false))return
        if(spectrumMic.active || at<spectrumMicNextAttemptAt)return
        releaseSpectrumCapture()
        spectrumMicNextAttemptAt=at+3000L
        spectrumMic.start()
        main.removeCallbacks(spectrumMicPoll);main.post(spectrumMicPoll)
    }
    private val spectrumMicPoll=object:Runnable{
        override fun run(){
            if(!spectrumAllowed() || !prefs.getBoolean("audioSpectrum",false) ||
                !(mediaSnapshot.state?.state==PlaybackState.STATE_PLAYING || runCatching{audio.isMusicActive}.getOrDefault(false))){
                stopSpectrumMic();return
            }
            if(!spectrumMic.active){
                spectrumDiagnosticError=spectrumMic.status;return
            }
            val at=SystemClock.elapsedRealtime()
            val sample=spectrumMic.sample
            if(sample!=null && at-sample.at<1000L && sample.at!=spectrumMicLastFrameAt){
                spectrumMicLastFrameAt=sample.at
                val levels=sample.bands
                noteSpectrumSample("Micro môi trường",levels,sample.at)
                activeSpectrum()?.let{
                    if(it.visibility!=View.VISIBLE)it.visibility=View.VISIBLE
                    it.update(levels,accent)
                }
            }else if(sample==null || at-sample.at>=1000L){
                activeSpectrum()?.let{if(it.visibility!=View.GONE){it.visibility=View.GONE;it.clear()}}
            }
            main.postDelayed(this,40L)
        }
    }
    private fun updateMusicMotion(playing:Boolean){
        if(!spectrumAllowed() || !(playing || runCatching{audio.isMusicActive}.getOrDefault(false) || labLedPreview!=null || labLedRhythm?.active==true)){
            stopMusicMotion();return
        }
        val now=SystemClock.elapsedRealtime()
        val canUseMic=prefs.getBoolean("audioSpectrum",false) && labLedPreview==null && labLedRhythm?.active!=true
        val source=prefs.getString("spectrumSource","auto")
        if(canUseMic && (source=="mic" || (source=="auto" && spectrumFailures>=1))){
            startSpectrumMic(now);return
        }
        if(spectrumMic.active)stopSpectrumMic()
        if(musicVisualizer!=null && (now-lastSpectrumAt>4000L || now-lastSpectrumSignalAt>7000L)){
            spectrumDiagnosticError=if(now-lastSpectrumAt>4000L)"Không nhận được FFT / waveform" else "Có mẫu nhưng không có tín hiệu"
            if(!spectrumDiagnosticHintShown && prefs.getBoolean("audioSpectrum",false)){
                spectrumDiagnosticHintShown=true
                feedback("Visualizer chưa nhận tín hiệu. Spectrum có thể chuyển sang micro.")
            }
            retrySpectrum(now)
            if(canUseMic && source=="auto"){startSpectrumMic(now);return}
        }
        if(musicVisualizer!=null || now<nextSpectrumAttemptAt)return
        var effect:android.media.audiofx.Visualizer?=null
        try{
            val v=android.media.audiofx.Visualizer(0);effect=v
            val range=android.media.audiofx.Visualizer.getCaptureSizeRange()
            val requested=when(spectrumFailures%3){0->1024;1->512;else->256}
            v.captureSize=requested.coerceIn(range[0],range[1])
            lastSpectrumAt=now;lastSpectrumSignalAt=now;lastFftSignalAt=0L;lastWaveAt=0L
            val listener=object:android.media.audiofx.Visualizer.OnDataCaptureListener{
                override fun onWaveFormDataCapture(effect:android.media.audiofx.Visualizer?,wave:ByteArray?,rate:Int){
                    val samples=wave?.copyOf() ?: return
                    main.post{
                        if(musicVisualizer!==v || !spectrumAllowed())return@post
                        val at=SystemClock.elapsedRealtime()
                        if(at-lastFftSignalAt<750L || at-lastWaveAt<40L)return@post
                        lastWaveAt=at
                        acceptSpectrum(v,waveformSpectrum(samples,rate),at)
                    }
                }
                override fun onFftDataCapture(effect:android.media.audiofx.Visualizer?,fft:ByteArray?,rate:Int){
                    val samples=fft?.copyOf() ?: return
                    main.post{
                        if(musicVisualizer!==v || !spectrumAllowed() || samples.size<8 || rate<=0)return@post
                        val at=SystemClock.elapsedRealtime()
                        val levels=SpectrumView.bands(samples,rate)
                        if(levels.any{it>0f}){
                            lastFftSignalAt=at
                            acceptSpectrum(v,levels,at)
                        }else if(at-lastWaveAt>750L)acceptSpectrum(v,levels,at)
                    }
                }
            }
            val rate=minOf(25000,android.media.audiofx.Visualizer.getMaxCaptureRate())
            require(rate>0)
            val mode=spectrumFailures%3
            val result=v.setDataCaptureListener(listener,rate,mode!=1,mode!=2)
            require(result==android.media.audiofx.Visualizer.SUCCESS)
            musicVisualizer=v
            require(v.setEnabled(true)==android.media.audiofx.Visualizer.SUCCESS)
        }catch(e:Exception){
            if(musicVisualizer!==effect)runCatching{effect?.release()}
            spectrumDiagnosticError=e.javaClass.simpleName+": "+(e.message ?: "Không khởi tạo được Visualizer")
            retrySpectrum(now)
            if(canUseMic && source=="auto")startSpectrumMic(now)
            android.util.Log.i("BOOM","Audio spectrum capture unavailable; retrying",e)
        }
    }
    private fun stopMusicMotion(){
        stopSpectrumMic();spectrumMicNextAttemptAt=0L
        labStopLedRhythm()
        releaseSpectrumCapture();nextSpectrumAttemptAt=0L;spectrumFailures=0
        lastSpectrumAt=0L;lastSpectrumSignalAt=0L;lastFftSignalAt=0L;lastWaveAt=0L
    }

    private lateinit var dashboardContent:LinearLayout
    private fun tapHaptic(view:View){
        if(prefs.getBoolean("tapHaptic",true))view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
    private fun roundOutline():GradientDrawable=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(0x0affffff);setStroke(dp(1),Color.WHITE)}
    private fun thickenSeek(seek:SeekBar){
        val track=bg(0x38ffffff,8)
        val progress=android.graphics.drawable.ClipDrawable(bg(accent,8),Gravity.LEFT,android.graphics.drawable.ClipDrawable.HORIZONTAL)
        val layers=android.graphics.drawable.LayerDrawable(arrayOf(track,progress))
        layers.setId(0,android.R.id.background);layers.setId(1,android.R.id.progress)
        for(i in 0..1){layers.setLayerHeight(i,dp(5));layers.setLayerGravity(i,Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)}
        seek.progressDrawable=layers
        val thumb=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(accent);setSize(dp(13),dp(13))}
        seek.thumb=thumb;seek.thumbOffset=dp(6)
        seek.setPadding(dp(10),0,dp(10),0);seek.minimumHeight=dp(48);seek.minHeight=dp(48)
    }
    private fun launchPlayerPackage(sourcePackage:String):Boolean{
        if(sourcePackage.isBlank() || sourcePackage==packageName)return false
        // Direct foreground activity launch avoids a silently blocked PendingIntent on newer Android.
        val direct=packageManager.getLaunchIntentForPackage(sourcePackage)
        if(direct!=null && runCatching{startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));true}.getOrDefault(false))return true
        val launcher=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(sourcePackage).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if(runCatching{startActivity(launcher);true}.getOrDefault(false))return true
        return Build.VERSION.SDK_INT>=33 && runCatching{
            packageManager.getLaunchIntentSenderForPackage(sourcePackage).sendIntent(this,0,null,null,null);true
        }.getOrDefault(false)
    }

    private fun openDefaultPlayer():Boolean{
        val music=Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_MUSIC)
        if(runCatching{startActivity(music);true}.getOrDefault(false))return true
        val saved=prefs.getString("lastPlayerPackage",null)
        return saved!=null && launchPlayerPackage(saved)
    }

    private fun bindMediaOpenArea(view:View){
        view.setOnClickListener{tapHaptic(view);openCurrentPlayer()}
        view.isFocusable=true
        view.contentDescription=ui("Mở ứng dụng nguồn đang phát nhạc")
        view.foreground=android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x15ffffff),null,bg(Color.WHITE,12))
    }
    private fun openCurrentPlayer(){
        if(!ensureMediaAccess())return
        // Resolve the same live media session as the card, even when metadata is missing.
        // Never silently launch an unrelated player when a source session exists.
        val controller=runCatching{
            val sessions=if(mediaAccessGranted())getSystemService(MediaSessionManager::class.java).getActiveSessions(mediaComponent) else emptyList()
            val displayed=mediaSnapshot.controller
            sessions.firstOrNull{it.sessionToken==displayed?.sessionToken && it.playbackState?.state==PlaybackState.STATE_PLAYING}
                ?: sessions.firstOrNull{it.playbackState?.state==PlaybackState.STATE_PLAYING}
                ?: sessions.firstOrNull{it.sessionToken==displayed?.sessionToken}
                ?: sessions.firstOrNull()
        }.getOrNull() ?: mediaSnapshot.controller
        if(controller==null){
            if(!openDefaultPlayer())feedback("Không tìm thấy ứng dụng phát nhạc mặc định.")
            return
        }
        val source=controller.packageName
        if(launchPlayerPackage(source))return
        val opened=runCatching{
            val pending=controller.sessionActivity ?: return@runCatching false
            if(pending.creatorPackage!=source || !pending.isActivity)return@runCatching false
            val options=android.app.ActivityOptions.makeBasic()
            if(Build.VERSION.SDK_INT>=34)options.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            pending.send(this,0,null,null,null,null,options.toBundle());true
        }.getOrDefault(false)
        if(!opened)feedback("Không mở được ứng dụng nguồn: "+source)
    }
    
    private var swipeX=0f
    private var swipeY=0f
    private var mediaTapCandidate:View?=null
    private lateinit var topControls:View
    private lateinit var musicPanel:View
    private lateinit var volumePanel:View
    private lateinit var artFrame:FrameLayout
    private lateinit var trackTitle:TextView
    private lateinit var trackArtist:TextView
    private lateinit var trackImage:ImageView
    private lateinit var trackSeek:SeekBar
    private lateinit var trackTime:TextView
    private lateinit var trackTotal:TextView
    private lateinit var playButton:Button
    private var mediaController:MediaController?=null
    private data class MediaSnapshot(val controller:MediaController?,val metadata:MediaMetadata?,val state:PlaybackState?,val granted:Boolean,val tint:Int?=null,val cover:Bitmap?=null,val coverKey:String?=null,val square:Bitmap?=null)
    private var mediaSnapshot=MediaSnapshot(null,null,null,false)
    private var mediaReadInFlight=false
    private var mediaLastRead=0L
    private var mediaEpoch=0
    private var mediaCommandEpoch=0
    private fun mediaIdentity(metadata:MediaMetadata?):String?=metadata?.let{
        listOf(it.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),it.getString(MediaMetadata.METADATA_KEY_TITLE),it.getString(MediaMetadata.METADATA_KEY_ARTIST),it.getLong(MediaMetadata.METADATA_KEY_DURATION).toString()).joinToString("\u001f")
    }
    private var workerCoverKey:String?=null
    private var workerCover:Bitmap?=null
    private var workerSquare:Bitmap?=null
    private fun refreshMedia(force:Boolean=false){
        if(destroyed || !foreground || mediaReadInFlight)return
        val now=SystemClock.elapsedRealtime()
        if(!force && mediaLastRead!=0L && now-mediaLastRead<900)return
        mediaReadInFlight=true;mediaLastRead=now
        val epoch=mediaEpoch
        mediaWorker.execute{
            val snapshot=runCatching{
                val granted=mediaAccessGranted()
                val sessions=if(granted)getSystemService(MediaSessionManager::class.java).getActiveSessions(mediaComponent) else emptyList()
                val states=sessions.map{it to it.playbackState}
                val selected=states.firstOrNull{it.second?.state==PlaybackState.STATE_PLAYING} ?: states.firstOrNull()
                val metadata=selected?.first?.metadata
                val tint=runCatching{
                    val art=metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    art?.let{bitmap->
                        val buckets=HashMap<Int,Int>()
                        for(y in 1..5)for(x in 1..5){
                            val pixel=bitmap.getPixel(bitmap.width*x/6,bitmap.height*y/6)
                            if(Color.alpha(pixel)>128){
                                val r=Color.red(pixel);val g=Color.green(pixel);val b=Color.blue(pixel)
                                if(maxOf(r,g,b)-minOf(r,g,b)>28){
                                    val key=Color.rgb((r/32)*32+16,(g/32)*32+16,(b/32)*32+16)
                                    buckets[key]=(buckets[key] ?: 0)+1
                                }
                            }
                        }
                        buckets.maxByOrNull{it.value}?.key
                    }
                }.getOrNull()
                val image=metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                val key=if(image==null)null else mediaIdentity(metadata)+"/"+image.width+"/"+image.height+"/"+(tint ?: 0)
                if(key!=workerCoverKey){
                    workerCoverKey=key
                    workerSquare=image?.let{runCatching{CoverBlur.square(it)}.getOrNull()}
                    workerCover=workerSquare?.let{runCatching{CoverBlur.create(it)}.getOrNull()}
                }
                MediaSnapshot(selected?.first,metadata,selected?.second,granted,tint,workerCover,key,workerSquare)
            }.getOrElse{MediaSnapshot(null,null,null,false)}
            main.post{
                mediaReadInFlight=false
                if(destroyed || !foreground)return@post
                if(epoch!=mediaEpoch){refreshMedia(true);return@post}
                if(mediaController?.sessionToken!=snapshot.controller?.sessionToken){mediaExpectedPlaying=null;cancelSeek()}
                else if(seekIdentity(mediaSnapshot.metadata)!=seekIdentity(snapshot.metadata)){cancelSeek()}
                mediaSnapshot=snapshot;mediaController=snapshot.controller
                if(!snapshot.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()){
                    snapshot.controller?.packageName?.let{pkg->
                        if(prefs.getString("lastPlayerPackage",null)!=pkg)prefs.edit().putString("lastPlayerPackage",pkg).apply()
                    }
                }
                paintMedia()
            }
        }
    }
    private val mediaComponent get()=ComponentName(this,BoomMediaListener::class.java)
    private fun mediaAccessGranted():Boolean=runCatching{
        if(Build.VERSION.SDK_INT>=27)getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(mediaComponent)
        else Settings.Secure.getString(contentResolver,"enabled_notification_listeners").orEmpty().split(":").any{ComponentName.unflattenFromString(it)==mediaComponent}
    }.getOrDefault(false)
    private var mediaPermissionDialog:AlertDialog?=null
    private var mediaSetupVisited=false
    private fun ensureMediaAccess():Boolean{
        if(mediaAccessGranted())return true
        showMediaPermissionGuide()
        return false
    }
    private fun showMediaPermissionGuide(){
        if(destroyed || isFinishing || mediaAccessGranted() || mediaPermissionDialog?.isShowing==true)return
        val appName=applicationInfo.loadLabel(packageManager).toString()
        val intro=ui("Để hiện tên bài hát, ảnh bìa và điều khiển nhạc, cần cho phép {app} truy cập thông báo.").replace("{app}",appName)
        val steps=if(Build.VERSION.SDK_INT>=33)listOf(
            "Nếu Android báo cài đặt bị hạn chế: chọn Thông tin ứng dụng, bấm ⋮ góc trên, chọn Cho phép cài đặt bị hạn chế (nếu có), xác nhận rồi quay lại. Nếu không bị chặn, bỏ qua bước này.",
            "Chọn Mở quyền thông báo, bật quyền truy cập thông báo cho {app} và xác nhận Cho phép.",
            "Quay lại ứng dụng. Khi quyền được cấp, khung nhạc tự cập nhật và thao tác bình thường."
        )else listOf(
            "Chọn Mở quyền thông báo.",
            "Chọn {app}, bật quyền truy cập thông báo và xác nhận Cho phép.",
            "Quay lại ứng dụng. Nếu cần kiểm tra cài đặt, chọn Thông tin ứng dụng."
        )
        val instructions=intro+"\n\n"+steps.mapIndexed{index,step->"${index+1}. "+ui(step).replace("{app}",appName)}.joinToString("\n\n")
        val content=column().apply{setPadding(dp(20),dp(6),dp(20),dp(16))}
        content.addBlock(label(instructions,14f,Color.WHITE),0)
        content.addBlock(button("Thông tin ứng dụng"){mediaSetupVisited=true;openOwnAppInfo()},14)
        content.addBlock(button("Mở quyền thông báo"){mediaSetupVisited=true;openMediaAccess()},8)
        val scroll=ScrollView(this).apply{addView(content)}
        val dialog=AlertDialog.Builder(this).setTitle(ui("Cấp quyền đọc bài hát")).setView(scroll).create()
        mediaPermissionDialog=dialog
        showThemedDialog(dialog){if(mediaPermissionDialog===dialog)mediaPermissionDialog=null}
    }
    private var mediaSettingsPending=false
    private fun openMediaAccess(){
        if(mediaAccessGranted()){updateMedia();return}
        val direct=Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,mediaComponent.flattenToString())
        mediaSettingsPending=true
        if(!runCatching{startActivity(direct);true}.getOrDefault(false)){
            if(!runCatching{startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));true}.getOrDefault(false)){
                mediaSettingsPending=false
                feedback("Không tìm thấy trang cấp quyền trên thiết bị.")
            }
        }
    }
    private fun openOwnAppInfo(){
        runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.fromParts("package",packageName,null)))}
            .onFailure{feedback("Mở Cài đặt > Ứng dụng > BOOM Control.")}
    }
    private fun checkMediaAccessReturn(){
        if(mediaAccessGranted() && (mediaPermissionDialog!=null || mediaSetupVisited)){
            mediaPermissionDialog?.dismiss();mediaSetupVisited=false;mediaSettingsPending=false
            mediaLastRead=0;refreshMedia(true)
        }else if(mediaSetupVisited && mediaPermissionDialog?.isShowing!=true){
            mediaSetupVisited=false;showMediaPermissionGuide()
        }
        if(!mediaSettingsPending)return
        mediaSettingsPending=false
        if(mediaAccessGranted() || mediaPermissionDialog?.isShowing==true || Build.VERSION.SDK_INT<33)return
        feedback("Quyền đọc bài hát chưa được cấp; kiểm tra Thông tin ứng dụng trong Cài đặt.")
    }
    private var mediaDragging=false
    private var seekToken:android.media.session.MediaSession.Token?=null
    private var seekDuration=0L
    private var seekMediaId:String?=null
    private data class PendingSeek(val token:android.media.session.MediaSession.Token,val identity:String?,val target:Long,val requestedAt:Long,val serial:Long)
    private var pendingSeek:PendingSeek?=null
    @Volatile private var seekSerial=0L
    private fun seekIdentity(metadata:MediaMetadata?):String?=metadata?.let{
        SeekPolicy.identity(it.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),it.getString(MediaMetadata.METADATA_KEY_TITLE),it.getString(MediaMetadata.METADATA_KEY_ARTIST))
    }
    private fun cancelSeek(){mediaDragging=false;seekToken=null;pendingSeek=null;seekSerial++}
    private fun commitSeek(progress:Int){
        val controller=mediaController ?: return
        if(mediaDuration<=0 || !trackSeek.isEnabled)return
        if(mediaDragging && (seekToken!=controller.sessionToken || seekMediaId!=seekIdentity(mediaSnapshot.metadata)))return
        val duration=if(mediaDragging)seekDuration else mediaDuration
        val target=(duration*progress.coerceIn(0,1000)/1000).coerceIn(0,mediaDuration)
        sendSeek(controller,target,seekIdentity(mediaSnapshot.metadata))
    }
    private var mediaDuration=0L
    private val mediaPoll=object:Runnable{override fun run(){if(!foreground || destroyed)return;updateMedia();main.postDelayed(this,1000)}}
    @Volatile private var volumeRevision=0L
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var pin: TextView
    private lateinit var volumeLabel: TextView
    private lateinit var volumeSlider: SeekBar
    private lateinit var powerButton: Button
    private lateinit var selectButton: Button
    private lateinit var refreshButton: Button
    private lateinit var muteButton: Button
    private lateinit var minusButton: Button
    private lateinit var plusButton: Button
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun bg(color: Int, radius: Int=24) = GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
    private fun label(text: String, size: Float, color: Int=Color.WHITE, bold: Boolean=false) = TextView(this).apply {
        this.text=ui(text); textSize=size; setTextColor(color); if(bold) typeface=Typeface.create("sans-serif-medium",Typeface.BOLD)
    }
    private class SmoothCircle(color:Int):android.graphics.drawable.Drawable(){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{this.color=color}
        override fun draw(canvas:Canvas){
            val radius=minOf(bounds.width(),bounds.height())/2f
            canvas.drawCircle(bounds.exactCenterX(),bounds.exactCenterY(),radius,paint)
        }
        override fun setAlpha(alpha:Int){paint.alpha=alpha;invalidateSelf()}
        override fun setColorFilter(filter:ColorFilter?){paint.colorFilter=filter;invalidateSelf()}
        override fun getOpacity()=android.graphics.PixelFormat.TRANSLUCENT
    }
    private inner class VectorButton:Button(this@MainActivity){
        var artworkName=""
        var artworkColor=Color.WHITE
        private val micPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeWidth=1.8f;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
        private fun drawMic(canvas:Canvas,size:Float){
            canvas.save()
            canvas.translate((width-size)/2f,(height-size)/2f)
            canvas.scale(size/24f,size/24f)
            micPaint.color=artworkColor
            if(!isEnabled)micPaint.alpha=115
            micPaint.strokeWidth=1.8f
            canvas.drawRoundRect(9f,2f,15f,14f,3f,3f,micPaint)
            canvas.drawArc(5f,4f,19f,18f,0f,180f,false,micPaint)
            canvas.drawLine(5f,10f,5f,11f,micPaint);canvas.drawLine(19f,10f,19f,11f,micPaint)
            canvas.drawLine(12f,18f,12f,21f,micPaint);canvas.drawLine(8f,21f,16f,21f,micPaint)
            if(artworkName=="mic_off"){micPaint.strokeWidth=2f;canvas.drawLine(4f,4f,20f,20f,micPaint)}
            canvas.restore()
        }
        var artwork:android.graphics.drawable.Drawable?=null
        var artworkSize=24
        var artworkKey=""
        private val loadingPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND}
        private var loadingSince=0L
        private var loadingColor=Color.WHITE
        fun setLoading(value:Boolean,color:Int){
            val wasLoading=loadingSince!=0L
            if(value && !wasLoading)loadingSince=SystemClock.uptimeMillis().coerceAtLeast(1)
            if(!value)loadingSince=0
            if(wasLoading!=value || loadingColor!=color){loadingColor=color;invalidate()}
        }
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            if(loadingSince!=0L){
                val radius=dp(13).toFloat().coerceAtMost(minOf(width,height)/2f-dp(3))
                if(radius>0){
                    val cx=width/2f;val cy=height/2f
                    val rect=RectF(cx-radius,cy-radius,cx+radius,cy+radius)
                    loadingPaint.strokeWidth=dp(2).toFloat().coerceAtLeast(1f)
                    loadingPaint.color=translucent(loadingColor,0.2f);canvas.drawOval(rect,loadingPaint)
                    val elapsed=(SystemClock.uptimeMillis()-loadingSince).coerceAtLeast(0L)
                    loadingPaint.color=loadingColor;canvas.drawArc(rect,(elapsed%900L)/900f*360f-90f,105f,false,loadingPaint)
                }
                if(this@MainActivity.foreground && isShown && isAttachedToWindow)postInvalidateOnAnimation()
                return
            }
            if(artworkName=="mic" || artworkName=="mic_off"){
                val size=(artworkSize*resources.displayMetrics.density).coerceAtMost(minOf(width,height).toFloat())
                if(size>0)drawMic(canvas,size)
                return
            }
            val d=artwork ?: return
            val size=dp(artworkSize).coerceAtMost(minOf(width,height))
            val left=(width-size)/2;val top=(height-size)/2
            d.setBounds(left,top,left+size,top+size);d.alpha=if(isEnabled)255 else 115;d.draw(canvas)
        }
    }
    private fun vector(name:String,color:Int):android.graphics.drawable.Drawable?{
        val id=resources.getIdentifier("boom_"+name,"drawable",packageName)
        return if(id==0)null else getDrawable(id)?.mutate()?.apply{setTint(color)}
    }
    private fun icon(view:Button,name:String,color:Int,size:Int=24){
        val v=view as? VectorButton ?: return
        val key="$name/$color/$size"
        if(v.artworkKey==key)return
        v.artworkKey=key;v.text="";v.artworkName=name;v.artworkColor=color;v.artwork=vector(name,color);v.artworkSize=size;v.invalidate()
    }
    private inner class BatteryArtwork(private val percent:Int?,private val color:Int,private val inside:Boolean):android.graphics.drawable.Drawable(){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(canvas:Canvas){
            val wide=if(inside)42f else 24f
            val right=wide-4f
            canvas.save();canvas.translate(bounds.left.toFloat(),bounds.top.toFloat());canvas.scale(bounds.width()/wide,bounds.height()/20f)
            paint.color=color;paint.style=Paint.Style.STROKE;paint.strokeWidth=1.1f
            canvas.drawRoundRect(1.5f,2.5f,right,17.5f,3.6f,3.6f,paint)
            paint.style=Paint.Style.FILL;canvas.drawRoundRect(right+1.5f,6.5f,wide-0.5f,13.5f,1f,1f,paint)
            val fraction=(percent ?: 0).coerceIn(0,100)/100f
            val fillRight=4f+(right-6.5f)*fraction
            if(fraction>0f){canvas.drawRoundRect(4f,5f,fillRight,15f,1.8f,1.8f,paint)}
            if(inside){
                val value=percent?.let{"$it%"} ?: "—"
                paint.typeface=Typeface.create("sans-serif-medium",Typeface.BOLD);paint.textSize=10.5f;paint.textAlign=Paint.Align.CENTER
                val x=(1.5f+right)/2;val y=10f-(paint.ascent()+paint.descent())/2
                canvas.drawText(value,x,y,paint)
                if(fraction>0f){canvas.save();canvas.clipRect(4f,5f,fillRight,15f);paint.color=0xff10201e.toInt();canvas.drawText(value,x,y,paint);canvas.restore()}
            }
            canvas.restore()
        }
        override fun setAlpha(alpha:Int){paint.alpha=alpha}
        override fun setColorFilter(filter:ColorFilter?){paint.colorFilter=filter}
        override fun getOpacity()=android.graphics.PixelFormat.TRANSLUCENT
    }
    private fun batteryIcon(view:TextView,color:Int){
        val inside=true
        val key="battery/$batteryValue/$color/$inside"
        if(view.tag==key)return
        view.tag=key
        view.text=if(inside)"" else batteryValue?.let{"$it%"} ?: "—"
        view.contentDescription="Quản lý pin, "+(batteryValue?.let{"$it phần trăm"} ?: "chưa rõ")
        val d=BatteryArtwork(batteryValue,color,inside)
        d.setBounds(0,0,dp(if(inside)36 else 22),dp(18))
        view.setCompoundDrawables(d,null,null,null);view.compoundDrawablePadding=if(inside)0 else dp(4)
    }
    private fun settingsIcon():Button=button(""){settings()}.apply{
        contentDescription=ui("Cài đặt");icon(this,"settings",Color.WHITE,20)
        minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0;setPadding(0,0,0,0)
        background=bg(0x18ffffff,20)
    }
    private fun batteryLabel():TextView=label("",11f,0xffc9dfdf.toInt(),true).apply{
        gravity=Gravity.CENTER;setPadding(dp(5),0,dp(5),0);minHeight=dp(40)
        setOnClickListener{tapHaptic(this);batteryDashboard()};installPressFeedback(this)
    }
    private fun button(text: String, primary: Boolean=false, click: () -> Unit):Button = VectorButton().apply {
        this.text=ui(text); isAllCaps=false; textSize=13f; minHeight=dp(44); minimumHeight=dp(44); setPadding(dp(8),0,dp(8),0);stateListAnimator=null
        setTextColor(if(primary) 0xff092321.toInt() else Color.WHITE)
        background=android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x33ffffff),bg(if(primary) accent else controlColor,12),null); setOnClickListener { tapHaptic(this);click() };installPressFeedback(this)
    }
    private fun column() = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
    private fun LinearLayout.addBlock(v: View, top: Int=12) { addView(v,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(top) }) }
    private fun LinearLayout.addWeight(v: View, left: Int=0) { addView(v,LinearLayout.LayoutParams(0,-2,1f).apply { leftMargin=dp(left) }) }
    private fun card() = column().apply { background=GradientDrawable().apply { setColor(0x14ffffff); cornerRadius=dp(12).toFloat();setStroke(dp(1),0x15ffffff) }; setPadding(dp(15),dp(13),dp(15),dp(13)) }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        firstBluetoothSetup=!intent.getBooleanExtra("skipBluetoothSetup",false) && !prefs.getBoolean("systemBluetoothSetupShown",false) && !prefs.contains("classicAddress")
        if(prefs.getInt("spectrumCatalogVersion",0)<2){
            prefs.edit().putInt("spectrumEffect",SpectrumView.migrateEffect(prefs.getInt("spectrumEffect",0))).putInt("spectrumCatalogVersion",2).apply()
        }
        prefs.edit().remove("musicMotion").remove("manualPowerHost").remove("host").remove("speakerVolumeSwipe").remove("fadeBeforeOff").apply()
        finishId=prefs.getString("speakerFinishID","tropical") ?: "tropical"
        prefs.edit().remove("lastDashboardExpanded").apply()
        window.statusBarColor=base;window.navigationBarColor=base
        volumeControlStream=AudioManager.STREAM_MUSIC
        android.util.Log.i("BOOM","Starting dashboard; expanded=$immersive")
        render()
        android.util.Log.i("BOOM","Dashboard rendered")
        runCatching{audio.registerAudioDeviceCallback(routeCallback,main)}.onFailure{android.util.Log.e("BOOM","Audio callback",it)}
        runCatching{
            val filter=IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            if(Build.VERSION.SDK_INT>=33)registerReceiver(a2dpReceiver,filter,Context.RECEIVER_EXPORTED) else registerReceiver(a2dpReceiver,filter)
            a2dpReceiverRegistered=true
        }
        if(Build.VERSION.SDK_INT<31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED) {
            try { val saved=prefs.getString("classicAddress",null); classic=adapter?.bondedDevices?.firstOrNull{it.address==saved}; labRestoreAppearance();render();sync() } catch(_:Exception){}
        }
    }
    override fun onResume(){super.onResume();foreground=true;ensureA2dpProfile();autoSelectClassic();handleBluetoothResume();classic?.address?.let{if(LabLedService.desired(this,it) && !LabLedService.enabled(it) && checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)LabLedService.start(this,it)};checkVoiceUpdate();main.removeCallbacks(labBackgroundPoll);prefs.unregisterOnSharedPreferenceChangeListener(labModeListener);prefs.registerOnSharedPreferenceChangeListener(labModeListener);labStartBackgroundIfEnabled();labRefreshScreenPolicy();ScheduleService.uiForeground=true;runCatching{schedules.clear();schedules.addAll(loadSchedules());refreshScheduleService()}.onFailure{android.util.Log.e("BOOM","Schedule startup",it)};mediaLastRead=0;routeCheckedAt=0;resetVolumeRecovery();if(classic!=null)volumeVerified=false;applyFullscreen();if(micStartOnResume){micStartOnResume=false;if(immersive)toggleMic()};if(::powerButton.isInitialized){sync();powerButton.invalidate()};if(wakeRequestedAt>0)scheduleWakeRead(powerEpoch);requestOriginalArtwork();main.removeCallbacks(batteryPoll);main.postDelayed(batteryPoll,200);main.removeCallbacks(mediaPoll);main.post(mediaPoll);checkMediaAccessReturn();main.removeCallbacks(comfortPoll);main.post(comfortPoll);if(pendingInstaller && packageManager.canRequestPackageInstalls())installDownloaded()}
    override fun onPause(){stopConnectionObservation();connectionSample=null;manualWakeGeneration++;labVoiceWaitToken++;labVoiceWaiting=false;labVoiceStop?.invoke();labVoiceReading=false;labLedManualTest?.set(false);labStopLedRhythm();magicTapFinish("Ứng dụng rời màn hình");labControlStressStop();val address=classic?.address;val keep=address!=null && labRemoteEnabled(address) && LabBackgroundService.requestedFor(address);foreground=false;cancelWakeProbe();labRefreshScreenPolicy();if(!keep){if(labProgressRemoteActive)labStopProgress();labProbeStop();recoveryEpoch++}else if(labProbeRun!=null && labRemoteSuiteAddress!=address)labProbeStop();labProgressDialog?.dismiss();labBatchDialog?.dismiss();stopMagic();labQueuedAction=null;labQueuedAddress=null;ScheduleService.uiBusy=busy || gattBusy || activePower!=null || queuedPower!=null || liveVolume;ScheduleService.uiForeground=false;main.removeCallbacks(comfortPoll);idleSince=0;stopMusicMotion();mediaEpoch++;mediaExpectedPlaying=null;cancelSeek();desiredVolume.set(-1);pendingRelative=0;queuedMute=false;main.removeCallbacks(liveStart);liveScheduled=false;if(micState!=0)stopMic();main.removeCallbacks(wakeUiPoll);stopHolds();main.removeCallbacks(batteryPoll);main.removeCallbacks(mediaPoll);main.removeCallbacks(labBackgroundPoll);if(keep)main.post(labBackgroundPoll);super.onPause()}
    private fun render(){stopMusicMotion();timerLabel=null;mediaControls=null;mediaTimes=null;draggingVolume=false;mediaDragging=false;seekToken=null;micButton=null;micStateLabel=null;renderExpanded();applyFullscreen();updateDialogBlur();loadDashboardArtwork();requestOriginalArtwork()}
    private fun renderExpanded() {
        window.statusBarColor=base
        stopHolds();holdStops.clear();soundButtons.clear()
        backdropDimmed=null
        ensureDashboardRoot()
        val body=column().apply { setPadding(dp(16),dp(4),dp(16),dp(12)) }
        attachDashboard(body);dashboardContent=body
        val info=row()
        info.addView(settingsIcon(),LinearLayout.LayoutParams(dp(40),dp(40)))
        info.addView(scheduleIcon(),LinearLayout.LayoutParams(dp(40),dp(40)).apply{leftMargin=dp(5)})
        status=label("",11f,accent,true)
        micStateLabel=label("",10f,accent,true).apply{gravity=Gravity.CENTER;maxLines=2};info.addWeight(micStateLabel!!)
        pin=batteryLabel();info.addView(pin,LinearLayout.LayoutParams(-2,dp(40)))
        body.addBlock(info,0);topControls=info
        val hero=column().apply{gravity=Gravity.CENTER_HORIZONTAL};heroPanel=hero
        body.addView(hero,LinearLayout.LayoutParams(-1,0,1f))
        val art=FrameLayout(this);artFrame=art
        speakerArt=ImageView(this).apply {
            setImageBitmap(speakerBitmap(finish.id));scaleType=ImageView.ScaleType.FIT_CENTER
            contentDescription=ui("Loa: chạm để bật, giữ 1 giây để tắt");isClickable=true
            installSpeakerPowerGesture(this)
        }
        art.addView(speakerArt,FrameLayout.LayoutParams(-1,-1))
        artPlus=View(this).apply{contentDescription=ui("Tăng âm lượng trên loa");isClickable=true;setOnClickListener{tapHaptic(this);adjust(1)}}
        artMinus=View(this).apply{contentDescription=ui("Giảm âm lượng trên loa");isClickable=true;setOnClickListener{tapHaptic(this);adjust(-1)}}
        art.addView(artPlus,FrameLayout.LayoutParams(1,1));art.addView(artMinus,FrameLayout.LayoutParams(1,1))
        art.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->if(art===artFrame)layoutHotspots(art)}
        val canvasWidth=minOf(dp((220*speakerPercent/125f).roundToInt()),(resources.displayMetrics.widthPixels-dp(32)).coerceAtLeast(dp(120)))
        hero.addView(art,LinearLayout.LayoutParams(canvasWidth,0,1f).apply{gravity=Gravity.CENTER_HORIZONTAL;topMargin=dp(4)})
        title=label("BOOM 3",21f,bold=true).apply{gravity=Gravity.CENTER;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END}
        val nameRow=row()
        micButton=button(""){toggleMic()}.apply{minWidth=0;minimumWidth=0;setPadding(0,0,0,0)}
        if(!prefs.getBoolean("swapMainButtons",false))nameRow.addView(micButton,LinearLayout.LayoutParams(buttonSize(48),buttonSize(48)))
        updateMicState(micState,micMessage)
        nameRow.addWeight(title)
        powerButton=button(""){toggleSpeakerPower()}.apply{contentDescription=ui("Nguồn loa");setOnLongClickListener{powerDialog();true};textSize=27f;minWidth=0;minimumWidth=0;setPadding(0,0,0,0)}
        if(prefs.getBoolean("swapMainButtons",false)){nameRow.addView(powerButton,0,LinearLayout.LayoutParams(buttonSize(48),buttonSize(48)));nameRow.addView(micButton,LinearLayout.LayoutParams(buttonSize(48),buttonSize(48)))}else nameRow.addView(powerButton,LinearLayout.LayoutParams(buttonSize(48),buttonSize(48)))
        hero.addBlock(nameRow,2);status.gravity=Gravity.CENTER;status.maxLines=2;status.visibility=View.GONE;hero.addBlock(status,2);bindName();addTimerLabel(hero)
        installHold(artPlus,1);installHold(artMinus,-1)
        val media=card().apply{setPadding(dp(14),dp(10),dp(14),dp(9))}
        musicPanel=media
        val meta=row().apply{gravity=Gravity.CENTER_VERTICAL}
        trackImage=ImageView(this).apply{scaleType=ImageView.ScaleType.CENTER_CROP;background=bg(0x22ffffff,8);clipToOutline=true;visibility=View.GONE}
        meta.addView(trackImage,LinearLayout.LayoutParams(dp(54),dp(54)).apply{rightMargin=dp(10)})
        val trackInfo=column()
        trackTitle=label("Chưa có bài hát",15f,bold=true).apply{setSingleLine(true);ellipsize=android.text.TextUtils.TruncateAt.MARQUEE;marqueeRepeatLimit=-1;isSelected=true}
        trackArtist=label("Mở ứng dụng phát nhạc",11f,0xffb6c7ca.toInt()).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END}
        trackInfo.addBlock(trackTitle,0);trackInfo.addBlock(trackArtist,4);meta.addWeight(trackInfo)
        bindMediaOpenArea(media)
        bindMediaOpenArea(meta)
        for(v in listOf(trackImage,trackTitle,trackArtist,trackInfo)){
            v.setOnClickListener{tapHaptic(meta);openCurrentPlayer()}
        }
        media.addBlock(meta,0);attachSpectrum(media)
        trackSeek=SeekBar(this).apply{max=1000;progressTintList=ColorStateList.valueOf(accent);thumbTintList=ColorStateList.valueOf(accent);contentDescription="Tua bài hát";isEnabled=false
            // Handle a tap and a drag through the same path, including the very first tap.
            setOnTouchListener{view,event->
                val slider=view as SeekBar
                if(!slider.isEnabled)return@setOnTouchListener false
                fun updateTouch(){
                    val fraction=SeekPolicy.fraction(event.x,slider.width,slider.paddingLeft,slider.paddingRight,slider.layoutDirection==View.LAYOUT_DIRECTION_RTL)
                    slider.progress=(fraction*slider.max).roundToInt()
                    showTrackTimes(seekDuration*slider.progress/1000,seekDuration)
                }
                when(event.actionMasked){
                    MotionEvent.ACTION_DOWN->{
                        if(mediaController==null || mediaDuration<=0)return@setOnTouchListener false
                        slider.parent?.requestDisallowInterceptTouchEvent(true)
                        tapHaptic(slider);mediaDragging=true;seekToken=mediaController?.sessionToken;seekDuration=mediaDuration;seekMediaId=seekIdentity(mediaSnapshot.metadata)
                        slider.isPressed=true;updateTouch();true
                    }
                    MotionEvent.ACTION_MOVE->{if(mediaDragging)updateTouch();true}
                    MotionEvent.ACTION_UP->{
                        if(mediaDragging){updateTouch();commitSeek(slider.progress)}
                        mediaDragging=false;seekToken=null;slider.isPressed=false;slider.parent?.requestDisallowInterceptTouchEvent(false);slider.performClick();paintMedia();true
                    }
                    MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->{
                        mediaDragging=false;seekToken=null;slider.isPressed=false;slider.parent?.requestDisallowInterceptTouchEvent(false);paintMedia();true
                    }
                    else->true
                }
            }
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(s:SeekBar){}
                override fun onProgressChanged(s:SeekBar,p:Int,user:Boolean){if(user && !mediaDragging)commitSeek(p)}
                override fun onStopTrackingTouch(s:SeekBar){}
            })
        }
        thickenSeek(trackSeek);trackSeek.minimumHeight=dp(34);trackSeek.minHeight=dp(34)
        media.addView(trackSeek,LinearLayout.LayoutParams(-1,dp(36)).apply{topMargin=dp(1)})
        val times=row().apply{setPadding(dp(10),0,dp(10),0)}
        trackTime=label("—",10f,0xffb6c7ca.toInt());times.addWeight(trackTime)
        trackTotal=label("—",10f,0xffb6c7ca.toInt()).apply{gravity=Gravity.END};times.addWeight(trackTotal)
        media.addBlock(times,0);mediaTimes=times
        val keys=row().apply{gravity=Gravity.CENTER}
        keys.addView(button(""){mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)}.apply{icon(this,"previous",Color.WHITE,24);contentDescription=ui("Bài trước");background=bg(Color.TRANSPARENT)},LinearLayout.LayoutParams(0,dp(52),1f))
        playButton=button(""){mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)}.apply{contentDescription=ui("Phát hoặc dừng");minWidth=0;minimumWidth=0;setPadding(0,0,0,0);background=roundOutline();icon(this,"play",Color.WHITE,26)}
        keys.addView(playButton,LinearLayout.LayoutParams(dp(52),dp(52)))
        keys.addView(button(""){mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)}.apply{icon(this,"next",Color.WHITE,24);contentDescription=ui("Bài tiếp");background=bg(Color.TRANSPARENT)},LinearLayout.LayoutParams(0,dp(52),1f));media.addBlock(keys,4);mediaControls=keys
        body.addBlock(media,8)
        val controls=row();volumePanel=controls
        muteButton=button(""){mute()}.apply{contentDescription=ui("Tắt hoặc bật tiếng");textSize=18f;minWidth=0;minimumWidth=0;background=bg(Color.TRANSPARENT)}
        controls.addView(muteButton,LinearLayout.LayoutParams(dp(44),dp(44)))
        volumeLabel=label("—",15f,Color.WHITE,true).apply{gravity=Gravity.END}
        volumeSlider=SeekBar(this).apply {
            max=31;progressTintList=ColorStateList.valueOf(accent);thumbTintList=ColorStateList.valueOf(accent);contentDescription=ui("Âm lượng loa, 0 đến 31")
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(s:SeekBar){draggingVolume=true;tapHaptic(s)}
                override fun onProgressChanged(s:SeekBar,p:Int,user:Boolean){if(user){volumeRevision++;volumeLabel.text="${(p*100f/31).roundToInt()}%";desiredVolume.set(p);if(prefs.getBoolean("liveSlider",true) && !liveScheduled && !liveVolume){liveScheduled=true;main.postDelayed(liveStart,40)}}}
                override fun onStopTrackingTouch(s:SeekBar){draggingVolume=false;volumeRevision++;desiredVolume.set(s.progress);main.removeCallbacks(liveStart);liveScheduled=false;startLiveVolume()}
            })
        }
        thickenSeek(volumeSlider);controls.addView(volumeSlider,LinearLayout.LayoutParams(0,dp(52),1f));controls.addView(volumeLabel,LinearLayout.LayoutParams(dp(52),-2));body.addBlock(controls,4)
        // Legacy controls remain available via settings, not on the dashboard.
        selectButton=button("Chọn loa"){choose()};refreshButton=button("Đồng bộ âm lượng"){direct("Đọc âm lượng"){readVolume(it)}}
        minusButton=button("−"){adjust(-1)};plusButton=button("+"){adjust(1)}
        soundStatus=label("",11f);detail=label(lastDetail,12f)
        sync();updateMedia()
    }
    private fun showTrackTimes(position:Long,total:Long){setTextIfChanged(trackTime,if(total>0)mediaClock(position) else "—");setTextIfChanged(trackTotal,if(total>0)mediaClock(total) else "—")}
    private fun mediaClock(ms:Long):String {val seconds=ms.coerceAtLeast(0)/1000;return "%d:%02d".format(seconds/60,seconds%60)}
    private fun updateMedia(){refreshMedia();paintMedia()}
    private fun paintMedia(){
        if(!::playButton.isInitialized || destroyed)return
        val controller=mediaSnapshot.controller
        val metadata=mediaSnapshot.metadata
        val state=mediaSnapshot.state
        val playing=state?.state==PlaybackState.STATE_PLAYING
        val pending=mediaExpectedPlaying
        if(pending!=null && (playing==pending || SystemClock.elapsedRealtime()>=mediaOptimisticUntil))mediaExpectedPlaying=null
        icon(playButton,if(mediaExpectedPlaying ?: playing)"pause" else "play",Color.WHITE,if(immersive)26 else 22)
        if(coverIdentity!=mediaSnapshot.coverKey || coverBitmap!==mediaSnapshot.cover){coverIdentity=mediaSnapshot.coverKey;coverBitmap=mediaSnapshot.cover}
        applyCoverBackdrop();updateTrackTint(mediaSnapshot.tint);updateMusicMotion(playing)
        if(!immersive)return
        val compact=mediaSnapshot.granted && controller==null
        val visibility=if(compact)View.GONE else View.VISIBLE
        trackSeek.visibility=visibility;mediaTimes?.visibility=visibility;mediaControls?.visibility=visibility
        setTextIfChanged(trackTitle,metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Chưa có bài hát")
        setTextIfChanged(trackArtist,metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: if(controller==null && !mediaSnapshot.granted)"Chạm để cấp quyền đọc bài hát" else if(controller==null)"Mở ứng dụng phát nhạc" else "")
        val image=mediaSnapshot.square
        trackImage.visibility=if(image==null)View.GONE else View.VISIBLE
        if(trackImage.tag!==image){trackImage.tag=image;trackImage.setImageBitmap(image)}
        mediaDuration=metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0
        trackSeek.isEnabled=mediaDuration>0 && ((state?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO)!=0L
        if(!mediaDragging){
            val now=SystemClock.elapsedRealtime()
            val elapsed=if(playing && state!=null && state.lastPositionUpdateTime>0)(now-state.lastPositionUpdateTime).coerceAtLeast(0)*state.playbackSpeed else 0f
            val position=((state?.position ?: 0L)+elapsed.toLong()).coerceIn(0,mediaDuration)
            val requested=pendingSeek
            var shown=position
            if(requested!=null){
                if(requested.token!=controller?.sessionToken || requested.identity!=seekIdentity(metadata) || mediaDuration<=0){pendingSeek=null}
                else{
                    val expected=(requested.target+if(playing)((now-requested.requestedAt).coerceAtLeast(0)*(state?.playbackSpeed ?: 1f)).toLong() else 0L).coerceIn(0,mediaDuration)
                    if(SeekPolicy.acknowledged(state?.lastPositionUpdateTime ?: 0L,requested.requestedAt,position,expected))pendingSeek=null
                    else if(now-requested.requestedAt>=SeekPolicy.HOLD_MS){pendingSeek=null;feedback("Ứng dụng nguồn chưa xác nhận vị trí tua.")}
                    else shown=expected
                }
            }
            trackSeek.progress=if(mediaDuration>0)(shown*1000/mediaDuration).toInt() else 0;showTrackTimes(shown,mediaDuration)
        }
    }
    private fun within(view:View,x:Float,y:Float):Boolean {
        if(!view.isShown || !view.isAttachedToWindow)return false
        val loc=IntArray(2);view.getLocationOnScreen(loc)
        return x>=loc[0] && x<=loc[0]+view.width && y>=loc[1] && y<=loc[1]+view.height
    }
    private fun mediaControlAt(view:View,x:Float,y:Float):Boolean{
        if(!within(view,x,y))return false
        if(view is Button || view is SeekBar)return true
        if(view is ViewGroup)for(i in 0 until view.childCount)if(mediaControlAt(view.getChildAt(i),x,y))return true
        return false
    }
    override fun dispatchTouchEvent(ev:MotionEvent):Boolean{
        if(!::artFrame.isInitialized || themedDialogs.isNotEmpty()){mediaTapCandidate=null;return super.dispatchTouchEvent(ev)}
        when(ev.actionMasked){
            MotionEvent.ACTION_DOWN->{
                swipeX=ev.rawX;swipeY=ev.rawY
                val inMedia=::musicPanel.isInitialized && within(musicPanel,swipeX,swipeY)
                mediaTapCandidate=if(inMedia && !mediaControlAt(musicPanel,swipeX,swipeY))musicPanel else null
            }
            MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_CANCEL->{mediaTapCandidate=null}
            MotionEvent.ACTION_MOVE->{
                val dx=ev.rawX-swipeX;val dy=ev.rawY-swipeY
                if(!DashboardPolicy.isMediaTap(dx,dy,ViewConfiguration.get(this).scaledTouchSlop.toFloat(),true,false))mediaTapCandidate=null

            }
            MotionEvent.ACTION_UP->{
                val panel=mediaTapCandidate;mediaTapCandidate=null
                if(panel!=null && panel===musicPanel &&
                    DashboardPolicy.isMediaTap(ev.rawX-swipeX,ev.rawY-swipeY,ViewConfiguration.get(this).scaledTouchSlop.toFloat(),within(panel,ev.rawX,ev.rawY),mediaControlAt(panel,ev.rawX,ev.rawY))){
                    // Cancel the original child gesture so marquee, image, spectrum and parent cannot launch twice.
                    val cancel=MotionEvent.obtain(ev);cancel.action=MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel);cancel.recycle()
                    panel.performClick();return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }
    private fun setTextIfChanged(view:TextView,value:String){val localized=ui(value);if(view.text.toString()!=localized)view.text=localized}
    private fun sync() {
        if(destroyed) return
        ScheduleService.uiBusy=observationPriority() || busy || gattBusy || activePower!=null || queuedPower!=null || liveVolume
        expirePowerEvidence()
        setTextIfChanged(title,displayName())
        val remoteLikely=observedConnection()==LabConnectionObservation.State.OTHER_LIKELY && !powerRequestedOff && activePower==null && queuedPower==null
        setTextIfChanged(status,when { remoteLikely -> "● Có thể đang nối máy khác · chạm để kết nối";activePower==true || queuedPower==true -> "● Đang bật loa";activePower==false || queuedPower==false -> "● Đang tắt loa";waitingForOff() -> "● Đang chờ loa ngắt kết nối";powerRequestedOff -> if(offSettled && offRouteSeen && !routedToSpeaker())"○ Loa đã ngắt kết nối" else "○ Đã gửi tắt · chưa xác nhận";wakeRequestedAt>0 -> if(routedToSpeaker())"● Đã nối âm thanh · đang nối điều khiển" else if(freshVolumeEvidence())"● Đã nối điều khiển · đang nối âm thanh" else "● Đã gửi bật · chờ kết nối";wakeReconnectNeeded -> if(routedToSpeaker())"● Đã nối âm thanh · chạm để nối điều khiển" else if(freshVolumeEvidence())"● Đã nối điều khiển · chạm để nối âm thanh" else "○ Chạm để kết nối lại loa";freshVolumeEvidence() -> if(routedToSpeaker())"● Loa đã kết nối" else "● Đã nối điều khiển";routedToSpeaker() -> "● Đã nối âm thanh";busy || gattBusy -> "● Đang đồng bộ";classic!=null -> "○ Chưa rõ nguồn";else -> "○ Chưa chọn loa" })
        status.setOnClickListener(if(remoteLikely) View.OnClickListener{openSystemBluetooth()} else if(wakeReconnectNeeded) View.OnClickListener{wakeReconnectMenu()} else null)
        status.isClickable=remoteLikely || wakeReconnectNeeded
        status.visibility=if(remoteLikely || wakeReconnectNeeded || wakeRequestedAt>0 || routedToSpeaker()!=freshVolumeEvidence())View.VISIBLE else View.GONE
        pin.setTextColor(if(batteryValue!=null)accent else 0xffa6afc3.toInt());batteryIcon(pin,if(batteryValue!=null)accent else 0xffa6afc3.toInt())
        val dimmed=!wantsOff() || activePower==false
        updateBackdrop(dimmed)
        val artAlpha=if(dimmed)0.48f else 1f
        if(speakerArt.alpha!=artAlpha){speakerArt.alpha=artAlpha;speakerArt.colorFilter=if(dimmed)artDimFilter else null}
        else if(dimmed && speakerArt.colorFilter==null)speakerArt.colorFilter=artDimFilter
        artPlus.visibility=if(classic!=null && !powerRequestedOff && wantedLabArtwork()==null)View.VISIBLE else View.GONE;artMinus.visibility=artPlus.visibility
        artPlus.isEnabled=classic!=null && !powerRequestedOff && activePower==null && queuedPower==null;artMinus.isEnabled=artPlus.isEnabled
        if(!draggingVolume){
            val target=desiredVolume.get()
            val route=if(!volumeVerified)routedLevel() else null
            val shown=if(target>=0)target else knownVolume() ?: volume
            setTextIfChanged(volumeLabel,shown?.let{"${(it*100f/31).roundToInt()}%"} ?: "—")
            volumeLabel.contentDescription=if(route!=null)"Âm lượng phát qua loa Bluetooth, chưa xác nhận âm lượng phần cứng" else "Âm lượng loa"
            if(volumeSlider.progress!=(shown ?: 0))volumeSlider.progress=shown ?: 0
        }
        volumeSlider.isEnabled=classic!=null && !powerRequestedOff && activePower==null && queuedPower==null
        soundButtons.forEach { it.isEnabled=classic!=null && !busy && !gattBusy }
        soundStatus.text=ui(when(soundRequest){true->"Âm báo: Bật";false->"Âm báo: Tắt";null->"Âm báo: chưa xác nhận"})
        paintSoundControls()
        for(b in listOf(minusButton,plusButton,muteButton)) b.isEnabled=classic!=null && !powerRequestedOff && activePower==null && queuedPower==null
        refreshButton.isEnabled=classic!=null && !busy && !gattBusy
        val muted=(desiredVolume.get().takeIf{it>=0} ?: knownVolume() ?: volume)==0
        icon(muteButton,if(muted)"mute" else "volume",Color.WHITE,23)
        selectButton.isEnabled=!busy && !gattBusy
        val transition=activePower ?: queuedPower
        val turningOff=transition==false || waitingForOff()
        val loading=powerLoading()
        if(immersive){
            icon(powerButton,"power",if(wantsOff())accent else 0xffa6afc3.toInt(),26)
            (powerButton as? VectorButton)?.setLoading(loading,accent)
            val backgroundKey="power/$loading/${wantsOff()}/$accent"
            if(powerButton.tag!=backgroundKey){powerButton.tag=backgroundKey;powerButton.background=bg(if(loading || wantsOff())translucent(accent,0.16f) else 0x20ffffff,24)}
        }else{
            powerButton.text=ui(when(transition){true->"Đang bật…";false->"Đang tắt…";null->if(loading)"Đang chờ kết nối…" else if(wantsOff())"Tắt loa" else "Bật loa"})
        }
        powerButton.contentDescription=if(turningOff)"Đang tắt loa, chờ ngắt kết nối" else if(loading)"Đang bật loa, chờ xác nhận kết nối" else if(wantsOff())"Tắt loa" else "Bật loa"
        // Long-press must remain available during wake or another Bluetooth operation.
        // toggleSpeakerPower() still guards all ordinary power commands.
        powerButton.isEnabled=true
        scheduleWakeUi()
        speakerArt.isEnabled=true
    }
    private var feedbackGeneration=0
    private fun feedback(message:String,duration:Long=3800L){if(destroyed)return;lastDetail=message;if(::detail.isInitialized)detail.text=ui(message);val token=++feedbackGeneration;if(immersive && micState==0){micStateLabel?.text=ui(message);main.postDelayed({if(!destroyed && feedbackGeneration==token && micState==0)micStateLabel?.text=""},duration)}}
    private fun note(s: String) {
        lastDetail=s
        if(!destroyed && ::detail.isInitialized)detail.text=ui(s)
        if(immersive && (s.startsWith("Chưa xác nhận:") || s.startsWith("Lỗi") || s.startsWith("Không thể") || s.startsWith("Hãy bật Bluetooth") || s.contains("thất bại",true)))feedback(s)
    }
    private fun withPermission(onDenied:()->Unit={},action: () -> Unit) {
        if(destroyed){onDenied();return}
        val perms=if(Build.VERSION.SDK_INT>=31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val missing=perms.filter { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }
        if(missing.isNotEmpty()){
            if(!foreground){onDenied();return}
            if(pendingPermission!=null){onDenied();feedback("Đang chờ cấp quyền Bluetooth.");return}
            pendingPermission=action;pendingPermissionDenied=onDenied
            try{requestPermissions(missing.toTypedArray(),42)}catch(e:Exception){pendingPermission=null;pendingPermissionDenied=null;onDenied();feedback("Không mở được quyền Bluetooth.")}
            return
        }
        if(adapter==null || !adapter.isEnabled){onDenied();if(foreground){note("Hãy bật Bluetooth.");runCatching{startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))}};return}
        action()
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if(code==44){refreshScheduleService();requestSchedulePermissions();return}
        if(code==46){
            val address=pendingMusicLedAddress;pendingMusicLedAddress=null
            if(results.firstOrNull()==PackageManager.PERMISSION_GRANTED && foreground)classic?.takeIf{it.address==address}?.let{startMusicLed(it)}
            return
        }
        if(code==45){render();return}
        if(code==43){
            val requested=micPermissionPending;micPermissionPending=false
            if(requested && results.firstOrNull()==PackageManager.PERMISSION_GRANTED){
                if(foreground && immersive)toggleMic() else micStartOnResume=true
            }else if(requested)updateMicState(0,"Micro chưa được cấp quyền")
            return
        }
        if(code==42){
            val action=pendingPermission;val denied=pendingPermissionDenied
            pendingPermission=null;pendingPermissionDenied=null
            if(results.isNotEmpty() && results.all { it==PackageManager.PERMISSION_GRANTED } && action!=null)withPermission(denied ?: {},action)
            else{denied?.invoke();note("Cần quyền thiết bị lân cận để kết nối loa.")}
        }
    }
    private data class Choice(val title:String,val subtitle:String="",val selected:Boolean=false,val enabled:Boolean=true,val action:()->Unit)
    private fun choiceRow(choice:Choice):LinearLayout=column().apply{
        setPadding(dp(14),dp(12),dp(14),dp(12));minimumHeight=dp(54)
        background=GradientDrawable().apply{cornerRadius=dp(14).toFloat();setColor(if(choice.selected)translucent(accent,0.16f) else 0x0dffffff);setStroke(dp(1),if(choice.selected)translucent(accent,0.45f) else 0x0bffffff)}
        addBlock(label((if(choice.selected)"✓  " else "")+choice.title,15f,if(choice.selected)accent else Color.WHITE,true),0)
        if(choice.subtitle.isNotEmpty())addBlock(label(choice.subtitle,12f,0xffb6c7ca.toInt()),4)
        isEnabled=choice.enabled;alpha=if(choice.enabled)1f else 0.45f
        setOnClickListener{tapHaptic(this);choice.action()};installPressFeedback(this)
    }
    private fun showChoices(heading:String,description:String="",choices:List<Choice>){
        val box=column().apply{setPadding(dp(16),dp(8),dp(16),dp(12))}
        val scroll=ScrollView(this).apply{isVerticalScrollBarEnabled=false;addView(box)}
        val dialog=AlertDialog.Builder(this).setTitle(ui(heading)).setView(scroll).setNegativeButton(ui("Đóng"),null).create()
        if(description.isNotEmpty())box.addBlock(label(description,12f,0xffb6c7ca.toInt()),0)
        for(choice in choices)box.addBlock(choiceRow(choice.copy(action={dialog.dismiss();choice.action()})),8)
        showThemedDialog(dialog)
    }
    private fun connectionBusy()=LabLedService.inFlight || ScheduleService.running || busy || gattBusy || activePower!=null || queuedPower!=null || waitingForWake() || liveVolume
    private fun choose() = withPermission {
        if(classic==null){chooseClassic();return@withPermission}
        showChoices("Kết nối loa",classic?.name?.let{"Loa đang chọn: $it"} ?: "Chọn loa đã ghép đôi để bắt đầu.",listOf(
            Choice("Chọn loa đã ghép đôi","Điều khiển âm lượng và liên kết loa",classic!=null,!connectionBusy()){chooseClassic()},
            Choice("Tự xác minh kết nối","Tự tìm nguồn và pin của loa đã chọn",linkedBle()!=null,!connectionBusy()){scan()},
            Choice("Nhận diện và đổi tên thật (LAB)","Model, màu và tên Bluetooth",false,classic!=null){labIdentityMenu()},
            Choice("Khôi phục kết nối điều khiển","Kiểm tra cổng RFCOMM · xử lý app khác giữ kết nối"){rfcommRecoveryMenu()},
            Choice("Mở Bluetooth","Ghép đôi hoặc kết nối âm thanh"){startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))},
            Choice("Xóa loa đã lưu","Chỉ xóa lựa chọn trong ứng dụng",false,!connectionBusy() && classic!=null){confirmForget()}
        ))
    }
    private fun confirmForget(){
        showChoices("Xóa loa đã lưu?","Bạn có thể chọn lại loa bất kỳ lúc nào.",listOf(
            Choice("Xóa lựa chọn","Không hủy ghép đôi Bluetooth"){if(!connectionBusy())forgetSelection()}
        ))
    }
    private fun forgetSelection(){
        stopMagic()
        idleSince=0;resetLowBatteryObservation();paintSleep()
        if(micState!=0)stopMic()
        pendingWake=false;cancelWakeProbe();stopScan();prefs.edit().remove(linkKey()).remove(batteryLinkKey()).remove(bleProofKey("verifiedBLE.")).remove(bleProofKey("batteryBLE.")).putBoolean("lab.autoSelectPaused",true).apply()
        closeGatt();batteryValue=null;pinUpdated=0;lastBatteryAttempt=0;batteryRetryAfter=0;powerRequestedOff=false;wakeRequestedAt=0;wakeReconnectNeeded=false;offRequestedAt=0;lastVolumeEvidenceAt=0;powerEpoch++;powerCooldownUntil=0;activePower=null;queuedPower=null;desiredVolume.set(-1);pendingRelative=0;queuedMute=false;bleDevice=null;classic=null;invalidateSoundState();volumeVerified=false;volume=null;lastNonzero=null
        prefs.edit().remove("classicAddress").remove("bleAddress").apply();render();sync();refreshScheduleService();QuickControls.refresh(this);note("Đã xóa lựa chọn.")
    }
    private fun bondedSpeakerCandidates():List<BluetoothDevice> = runCatching{
        adapter.bondedDevices.filter{d->d==classic || LabAutoSelection.eligible(LabAutoSelection.Speaker(d.address,d.name,labCachedCode(d.address)!=null))}
            .sortedBy{it.name.orEmpty()}
    }.getOrDefault(emptyList())
    private fun selectClassic(device:BluetoothDevice,discover:Boolean){
        if(destroyed || connectionBusy() || scanDialog!=null || scanCallback!=null || device.bondState!=BluetoothDevice.BOND_BONDED)return
        if(device!=classic){
            stopConnectionObservation();connectionSample=null
            stopMagic();classic?.address?.let{LabBackgroundService.end(this,it)}
            idleSince=0;resetLowBatteryObservation();paintSleep()
            if(micState!=0)stopMic()
            pendingWake=false;cancelWakeProbe();closeGatt();batteryValue=null;pinUpdated=0;lastBatteryAttempt=0;batteryRetryAfter=0
            powerRequestedOff=false;wakeRequestedAt=0;wakeReconnectNeeded=false;offRequestedAt=0;lastVolumeEvidenceAt=0;powerEpoch++;powerCooldownUntil=0
            desiredVolume.set(-1);pendingRelative=0;queuedMute=false;bleDevice=null;volumeVerified=false;invalidateSoundState()
            classic=device;routeCheckedAt=0
            prefs.edit().putString("classicAddress",device.address).remove("bleAddress").remove("lab.autoSelectPaused").apply()
            volume=null;lastNonzero=null;labAutoAttempts.remove(device.address);labRestoreAppearance()
            render();sync();refreshScheduleService();QuickControls.refresh(this)
            feedback("Đã chọn "+(device.name ?: "loa đã ghép đôi"))
        }
        if(discover)scan()
    }
    private fun autoSelectClassic(explicit:Boolean=false):Boolean{
        if(classic!=null)return true
        if(destroyed || !foreground || connectionBusy() || scanDialog!=null || scanCallback!=null)return false
        if(!explicit && prefs.getBoolean("lab.autoSelectPaused",false))return false
        if(Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)return false
        if(adapter?.isEnabled!=true)return false
        val list=bondedSpeakerCandidates()
        val routed=activeMediaAddress() ?: if(Build.VERSION.SDK_INT>=28)runCatching{audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter{it.type==android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP}.map{it.address}.distinct().singleOrNull()}.getOrNull() else null
        val address=LabAutoSelection.pick(list.map{LabAutoSelection.Speaker(it.address,it.name,labCachedCode(it.address)!=null)},prefs.getString("classicAddress",null),routed)
        val device=list.firstOrNull{LabAutoSelection.same(it.address,address)} ?: return false
        selectClassic(device,false)
        return classic==device
    }
    private fun chooseClassic(){
        stopMagic()
        if(connectionBusy() || scanDialog!=null || scanCallback!=null){feedback("Loa đang xử lý, chưa thể đổi lựa chọn.");return}
        prefs.edit().remove("lab.autoSelectPaused").apply()
        if(classic==null && autoSelectClassic(true)){scan();return}
        val list=bondedSpeakerCandidates()
        if(list.size==1){selectClassic(list.single(),true);return}
        val choices=list.filter{d->!d.name.isNullOrBlank() && list.count{it.name.equals(d.name,true)}==1}.map{device->
            Choice(device.name ?: "Loa",if(device==classic)"Đang sử dụng" else "Loa đã ghép đôi",device==classic){selectClassic(device,true)}
        }
        showChoices("Kết nối loa",if(list.isEmpty())"Ghép đôi loa trong Bluetooth trước. Ứng dụng sẽ tự tìm lại khi quay về." else "Có nhiều loa đã ghép đôi. Chỉ chọn tên loa bạn muốn dùng, hoặc kết nối âm thanh tới loa đó trong Bluetooth. Không cần chọn địa chỉ BLE.",choices+Choice("Mở Bluetooth","Kết nối đúng loa trong cài đặt điện thoại"){startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))})
    }
    // Similar to macOS's refreshed service retry: wait for the SDP result,
    // but keep a bounded deadline so a missing Android broadcast cannot stall.
    private var rfcommFailureOwner:String?=null
    private var rfcommFailureDetail:String?=null
    private fun rfcommRecoveryMenu(){
        val device=classic ?: run{feedback("Chọn loa trước.");return}
        val reason=rfcommFailureDetail?.takeIf{rfcommFailureOwner==device.address}
        showChoices("Khôi phục kết nối điều khiển loa",listOfNotNull(reason,
            "Kết nối nhạc Bluetooth vẫn có thể hoạt động khi cổng điều khiển SPP bị app khác giữ. Dừng hẳn app UE chính hãng và bản BOOM Control khác rồi thử lại. Không cần xóa ghép đôi.").joinToString("\n\n"),listOf(
            Choice("Mở thông tin app UE chính hãng","Chọn Buộc dừng; chỉ bạn mới có thể xác nhận"){
                runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:com.logitech.ueboom")))}.onFailure{feedback("Mở Cài đặt ứng dụng và buộc dừng UE BOOM.")}
            },
            Choice("Mở thông tin BOOM Control Mobile","Buộc dừng nếu đang cài và chạy bản khác"){
                runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:com.trisanghy.ueboomcontrol")))}.onFailure{feedback("Không mở được thông tin bản Mobile.")}
            },
            Choice("Kiểm tra lại cổng điều khiển","Đọc âm lượng trực tiếp bằng RFCOMM, không đổi âm lượng"){
                stopMagic();magicRetryAt=SystemClock.elapsedRealtime()+30000L
                labHciCapture=false
                if(connectionBusy()){feedback("Bluetooth đang bận. Thử lại sau khi lệnh hiện tại kết thúc.");return@Choice}
                var failure:String?=null
                direct("Kiểm tra RFCOMM",recoverConnect=true,onTransportFailure={failure=it},completion={value->
                    if(!destroyed && foreground && classic==device){
                        if(value!=null)showUpdateResult("Kết nối điều khiển","Đã đọc âm lượng trực tiếp từ loa: "+value+"/31. Hãy thử EQ, âm báo hoặc Magic.")
                        else rfcommRecoveryMenu()
                    }
                }){s->readVolume(s)}
            },
            Choice("Mở Bluetooth","Ngắt/kết nối lại loa nếu đã dừng các app trên"){startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))}
        ))
    }
    private fun refreshRfcommService(device:BluetoothDevice):Boolean?{
        val latch=java.util.concurrent.CountDownLatch(1)
        val advertised=java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        val receiver=object:BroadcastReceiver(){
            override fun onReceive(context:Context?,intent:Intent?){
                if(intent?.action!=BluetoothDevice.ACTION_UUID)return
                @Suppress("DEPRECATION")
                val found=intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                if(found?.address==device.address){
                    @Suppress("DEPRECATION")
                    val uuids=intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)
                    if(uuids!=null)advertised.set(uuids.filterIsInstance<android.os.ParcelUuid>().any{it.uuid==spp})
                    latch.countDown()
                }
            }
        }
        var registered=false
        try{
            val filter=IntentFilter(BluetoothDevice.ACTION_UUID)
            if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,filter,Context.RECEIVER_EXPORTED) else registerReceiver(receiver,filter)
            registered=true
            if(device.fetchUuidsWithSdp())latch.await(1800,TimeUnit.MILLISECONDS)
        }catch(e:InterruptedException){Thread.currentThread().interrupt();throw e}
        catch(e:Exception){android.util.Log.d("BOOM","SDP refresh unavailable",e)}
        finally{if(registered)runCatching{unregisterReceiver(receiver)}}
        return advertised.get()
    }
    private fun direct(action:String, completion:((Int?)->Unit)?=null, passive:Boolean=false, testTimeoutSeconds:Int?=null,
        recoverConnect:Boolean=false,onTransportFailure:(String)->Unit={},operationTimeoutSeconds:Int?=null,task:(BluetoothSocket)->Int?) {
        val device=classic ?: run{feedback("Chọn loa trước khi thực hiện.");completion?.invoke(null);return}
        if(observationPriority() && labControlStress==null){onTransportFailure("Đã hủy để kiểm tra kết nối");completion?.invoke(null);return}
        if(LabLedService.inFlight){
            val retryEpoch=recoveryEpoch
            main.postDelayed({
                if(!destroyed && classic==device && foreground && retryEpoch==recoveryEpoch && !observationPriority())direct(action,completion,passive,testTimeoutSeconds,recoverConnect,onTransportFailure,operationTimeoutSeconds,task)
                else{onTransportFailure("Kết nối thay đổi");completion?.invoke(null)}
            },120L);return
        }
        if(ScheduleService.running || busy || gattBusy){feedback("Loa đang xử lý lệnh khác.");onTransportFailure("Bluetooth đang bận");completion?.invoke(null);return}
        withPermission(onDenied={onTransportFailure("Thiếu quyền Bluetooth");completion?.invoke(null);if(!destroyed)sync()}) {
            if(destroyed || classic!=device || ScheduleService.running || busy || gattBusy || (observationPriority() && labControlStress==null)){onTransportFailure("Kết nối thay đổi hoặc Bluetooth đang bận");completion?.invoke(null);return@withPermission}
            stopMagic()
            val volumeOperation=action=="Đọc âm lượng" || action=="Đặt âm lượng"
            val epoch=recoveryEpoch
            val preferred=prefs.getBoolean("rfcommCompat."+device.address,false)
            val startCompat=volumeOperation && VolumeRecoveryPolicy.compatibilityMode(preferred,recoveryFailures,0)
            val sharedRecovery=VolumeRecoveryPolicy.manualConnection(passive,recoverConnect)
            val learnHost=volumeOperation && routedToSpeaker() && preferDirectVolume(device.address) && (prefs.getString("lab.wakeHost."+device.address,null)==null || System.currentTimeMillis()-prefs.getLong("lab.wakeHostAt."+device.address,0L)>86400000L)
            if(!passive)magicRetryAt=maxOf(magicRetryAt,SystemClock.elapsedRealtime()+2500L)
            passiveVolumeSocket=passive
            busy=true; sync(); if(!passive && action!="Đọc pin giọng nói" && action!="Loa đọc pin")note("$action…")
            worker.execute {
                var result:Int?=null
                var failed=false
                var transportFailure:String?=null
                var message="Đã gửi lệnh; chưa xác minh trạng thái vật lý."
                for(attempt in 0..(if(passive)0 else 1)){
                    var local:BluetoothSocket?=null
                    var deadline:java.util.concurrent.ScheduledFuture<*>?=null
                    initialVolumeConfirmed=false
                    var taskStarted=false
                    var phase="Mở RFCOMM"
                    var serviceHint=""
                    try{
                        val identityOperation=action=="Đọc model và màu loa" || action=="Đổi tên thật" || action=="Đọc thông tin bổ sung" || action=="Ghi dữ liệu pin" || action=="Kiểm tra giao thức pin"
                        val compat=if(sharedRecovery)VolumeRecoveryPolicy.connectionMode(if(volumeOperation)startCompat else preferred,attempt)
                            else identityOperation || (volumeOperation && (if(attempt==0)startCompat else !startCompat))
                        phase="Mở RFCOMM ("+LabMagicButton.modeLabel(compat)+")"
                        if(attempt>0 || (passive && startCompat!=preferred)){
                            if(epoch!=recoveryEpoch || Thread.currentThread().isInterrupted)throw java.io.InterruptedIOException("Đã hủy kết nối")
                            serviceHint=VolumeRecoveryPolicy.serviceHint(refreshRfcommService(device))
                            Thread.sleep(450)
                            if(epoch!=recoveryEpoch)throw java.io.InterruptedIOException("Đã hủy kết nối")
                        }
                        if(epoch!=recoveryEpoch)throw java.io.InterruptedIOException("Đã hủy kết nối")
                        // Only use the compatibility transport on the explicitly selected bonded speaker.
                        val active=if(compat && device.bondState==BluetoothDevice.BOND_BONDED)device.createInsecureRfcommSocketToServiceRecord(spp) else device.createRfcommSocketToServiceRecord(spp)
                        local=active;socket=active
                        if(epoch!=recoveryEpoch)throw java.io.InterruptedIOException("Đã hủy kết nối")
                        deadline=timer.schedule({runCatching{active.close()}},if(testTimeoutSeconds!=null && passive)testTimeoutSeconds.coerceIn(5,18).toLong() else if(action=="Ghi dữ liệu pin" || action=="Kiểm tra giao thức pin")8 else if(passive)5 else if(action=="Tắt nguồn")15 else if(action=="Đọc âm lượng")8 else if(action=="Đặt âm lượng")25 else if(operationTimeoutSeconds!=null && recoverConnect)operationTimeoutSeconds.coerceIn(20,40).toLong() else if(recoverConnect)20 else 12,TimeUnit.SECONDS)
                        adapter.cancelDiscovery();active.connect()
                        phase="Chuẩn bị phiên"
                        if(sharedRecovery || volumeOperation || identityOperation)Thread.sleep(if(attempt==0)180L else 450L)
                        if(epoch!=recoveryEpoch)throw java.io.InterruptedIOException("Đã hủy kết nối")
                        phase="Trao đổi dữ liệu";taskStarted=true
                        result=task(active)
                        if(learnHost && result!=null && initialVolumeConfirmed && epoch==recoveryEpoch){
                            val host=runCatching{Protocol.readSourceHost(active.inputStream,active.outputStream)}.getOrNull()
                            if(host!=null && epoch==recoveryEpoch){prefs.edit().putString("lab.wakeHost."+device.address,host).putLong("lab.wakeHostAt."+device.address,System.currentTimeMillis()).apply()}
                        }
                        if(sharedRecovery)prefs.edit().putBoolean("rfcommCompat."+device.address,compat).apply()
                        transportFailure=null
                        if(volumeOperation && initialVolumeConfirmed)prefs.edit().putBoolean("rfcommCompat."+device.address,compat).apply()
                        failed=false
                        if(result!=null)message="Đã đọc lại mức âm lượng từ loa."
                        break
                    }catch(e:Exception){
                        failed=true
                        android.util.Log.w("BOOM","RFCOMM "+action+" attempt "+(attempt+1),e)
                        transportFailure=phase+": "+(e.message ?: e.javaClass.simpleName)+(if(!taskStarted && serviceHint.isNotEmpty())" · "+serviceHint else "")
                        val ioFailure=e is java.io.IOException && e !is java.io.InterruptedIOException
                        val retry=!passive && (VolumeRecoveryPolicy.canRetry(volumeOperation,attempt,initialVolumeConfirmed,ioFailure,epoch==recoveryEpoch) ||
                            (sharedRecovery && VolumeRecoveryPolicy.canRetryConnection(attempt,taskStarted,ioFailure,epoch==recoveryEpoch)))
                        message=if(volumeOperation)"Chưa đồng bộ được âm lượng loa." else "Chưa xác nhận: "+(e.message ?: "lỗi kết nối")
                        if(!retry)break
                    }finally{
                        deadline?.cancel(false);runCatching{local?.close()};socket=null
                    }
                }
                main.post{
                    if(!destroyed){
                        busy=false;passiveVolumeSocket=false
                        if(epoch!=recoveryEpoch && observationPriority()){
                            completion?.invoke(null);sync();return@post
                        }
                        if(passive && epoch!=recoveryEpoch)result=null
                        if(classic==device){
                            if(result!=null){
                                volume=result;volumeVerified=true;lastVolumeEvidenceAt=SystemClock.elapsedRealtime();powerRequestedOff=false;offRequestedAt=0
                                if(wakeRequestedAt==0L && routedToSpeaker()){wakeReconnectNeeded=false;cancelWakeProbe()}
                                recoveryFailures=0;recoveryDueAt=0
                                if(result!!>0 && desiredVolume.get()!=0){lastNonzero=result;rememberVolume(result!!)}
                            }else if(volumeOperation || action=="Tắt nguồn" || action=="Chỉnh âm lượng" || action=="Đổi trạng thái tắt tiếng"){
                                volumeVerified=false
                                if(action=="Tắt nguồn")volume=null
                                if(volumeOperation && failed){recoveryFailures=(recoveryFailures+1).coerceAtMost(10);recoveryDueAt=SystemClock.elapsedRealtime()+VolumeRecoveryPolicy.delay(recoveryFailures)}
                            }
                            if(!passive){
                                if(failed){rfcommFailureOwner=device.address;rfcommFailureDetail=transportFailure
                                    if(transportFailure?.startsWith("Mở RFCOMM")==true)magicRetryAt=maxOf(magicRetryAt,SystemClock.elapsedRealtime()+30000L)
                                } else if(rfcommFailureOwner==device.address){rfcommFailureOwner=null;rfcommFailureDetail=null}
                            }
                            if((!passive || result!=null) && action!="Đọc pin giọng nói" && action!="Loa đọc pin")note(if(failed && transportFailure!=null)"Chưa xác nhận: "+transportFailure else message)
                        }
                        if(failed)transportFailure?.let(onTransportFailure)
                        completion?.invoke(result);sync();drainActions()
                        if(foreground && !connectionBusy())autoBattery()
                    }
                }
            }
        }
    }
    private var mediaExpectedPlaying:Boolean?=null
    private var mediaOptimisticUntil=0L
    private fun sendSeek(controller:MediaController,position:Long,identity:String?){
        if(destroyed || !foreground)return
        val serial=++seekSerial
        val requested=PendingSeek(controller.sessionToken,identity,position,SystemClock.elapsedRealtime(),serial)
        pendingSeek=requested
        if(immersive && ::trackSeek.isInitialized && mediaDuration>0){
            trackSeek.progress=(position*1000/mediaDuration).toInt().coerceIn(0,1000);showTrackTimes(position,mediaDuration)
        }
        mediaCommands.execute{
            if(serial!=seekSerial)return@execute
            val ok=runCatching{
                if(identity!=null && seekIdentity(controller.metadata)!=identity)return@runCatching false
                controller.transportControls.seekTo(position);true
            }.getOrDefault(false)
            main.post{
                if(destroyed || !foreground || serial!=seekSerial)return@post
                if(!ok){pendingSeek=null;feedback("Bài hát đã đổi hoặc không thể tua.");paintMedia()}
                else{
                    // Keep the requested position visible until the source publishes a fresh acknowledgement.
                    for(delay in listOf(150L,450L,1000L,2200L,SeekPolicy.HOLD_MS+50L))main.postDelayed({
                        if(!destroyed && foreground && serial==seekSerial && pendingSeek?.serial==serial){refreshMedia(true);paintMedia()}
                    },delay)
                }
            }
        }
    }
    private fun mediaKey(code:Int) {
        if(destroyed || !foreground)return
        if(!ensureMediaAccess())return
        val controller=mediaSnapshot.controller
        val actions=mediaSnapshot.state?.actions ?: 0L
        val want=when(code){KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE->!(mediaExpectedPlaying ?: (mediaSnapshot.state?.state==PlaybackState.STATE_PLAYING));KeyEvent.KEYCODE_MEDIA_PLAY->true;KeyEvent.KEYCODE_MEDIA_PAUSE->false;else->null}
        val command=++mediaCommandEpoch
        if(want!=null && ::playButton.isInitialized){
            mediaExpectedPlaying=want;mediaOptimisticUntil=SystemClock.elapsedRealtime()+1600
            icon(playButton,if(want)"pause" else "play",Color.WHITE,if(immersive)26 else 22)
        }
        mediaCommands.execute{
            val error=runCatching{
                var sent=false
                if(controller!=null){
                    if(want!=null){
                        val required=if(want)PlaybackState.ACTION_PLAY else PlaybackState.ACTION_PAUSE
                        if(actions and required!=0L){if(want)controller.transportControls.play() else controller.transportControls.pause();sent=true}
                    }else if(code==KeyEvent.KEYCODE_MEDIA_PREVIOUS && actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS!=0L){controller.transportControls.skipToPrevious();sent=true}
                    else if(code==KeyEvent.KEYCODE_MEDIA_NEXT && actions and PlaybackState.ACTION_SKIP_TO_NEXT!=0L){controller.transportControls.skipToNext();sent=true}
                }
                if(!sent){audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,code));audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP,code))}
            }.exceptionOrNull()
            main.post{
                if(destroyed || !foreground)return@post
                if(error!=null && command==mediaCommandEpoch){mediaExpectedPlaying=null;feedback("Không điều khiển được phiên nhạc: "+error.message);paintMedia()}
                main.postDelayed({if(!destroyed && foreground)refreshMedia(true)},180)
            }
        }
    }
    private fun speakerCommand(name:String,packet:ByteArray) {
        val device=classic ?: run{feedback("Chọn loa trước.");return}
        if(packet.contentEquals(Protocol.announceBattery) && labVietnamese(device.address)){
            labReadVietnameseBattery(device);return
        }
        if(connectionBusy() || scanDialog!=null || scanCallback!=null){
            if(labQueuedAction!=null){feedback("Đang có lệnh chờ.");return}
            labWhenReady(device){speakerCommand(name,packet)};return
        }
        var acked=false
        var failure:String?=null
        direct(name,recoverConnect=true,onTransportFailure={failure=it},completion={
            if(!destroyed && foreground && classic==device){
                if(acked){if(!packet.contentEquals(Protocol.announceBattery)){feedback(name+" · loa đã ACK");Toast.makeText(this,name+" · loa đã ACK",Toast.LENGTH_SHORT).show()}}
                else if(!packet.contentEquals(Protocol.announceBattery))showChoices(name,failure ?: "Chưa nhận ACK từ loa.",listOf(
                    Choice("Khôi phục kết nối"){rfcommRecoveryMenu()},
                    Choice("Thử lại","Chỉ gửi khi bạn chọn lại"){speakerCommand(name,packet)}
                ))
            }
        }) { s -> Protocol.ack(s.inputStream,s.outputStream,packet);acked=true;null }
    }
    private var settingsSoundLabel:TextView?=null
    private var soundMenuDialog:AlertDialog?=null
    private var soundMenuRefresh:(()->Unit)?=null
    private var soundReading=false
    private var soundPollAt=0L
    private var soundGeneration=0L
    private var soundFailure:String?=null
    private fun soundSettingText()=when{
        classic==null->"Chưa kết nối loa"
        powerRequestedOff->"Chưa xác nhận · loa đã gửi tắt nguồn"
        soundRequest==true->"Đang bật"
        soundRequest==false->"Đang tắt"
        soundReading->"Đang đọc trạng thái…"
        else->"Chưa xác nhận"
    }
    private fun paintSoundControls(){
        settingsSoundLabel?.let{setTextIfChanged(it,soundSettingText())}
        soundMenuRefresh?.invoke()
    }
    private fun invalidateSoundState(){
        soundGeneration++;soundRequest=null;soundPollAt=0L;soundFailure=null
    }
    private fun soundMenu(device:BluetoothDevice){
        if(destroyed || !foreground || classic!=device)return
        if(soundMenuDialog?.isShowing==true)return
        val body=column().apply{setPadding(dp(16),dp(8),dp(16),dp(12))}
        val caption=label("",12f,0xffb6c7ca.toInt())
        body.addBlock(caption,0)
        val rows=column()
        body.addBlock(rows,0)
        val scroll=ScrollView(this).apply{isVerticalScrollBarEnabled=false;addView(body)}
        val dialog=AlertDialog.Builder(this).setTitle(ui("Âm báo loa")).setView(scroll).setNegativeButton(ui("Đóng"),null).create()
        var painted:Triple<Boolean?,Boolean,String>?=null
        soundMenuRefresh={
            val enabled=classic==device && !soundReading && !connectionBusy() && powerReady() && !powerRequestedOff
            val description=soundFailure ?: when(soundRequest){true->"Loa xác nhận: Bật";false->"Loa xác nhận: Tắt";null->soundSettingText()}
            val state=Triple(soundRequest,enabled,description)
            if(state!=painted){
                painted=state
                setTextIfChanged(caption,description)
                rows.removeAllViews()
                rows.addBlock(choiceRow(Choice("Bật",selected=soundRequest==true,enabled=enabled){readOrSetSound(device,true)}),8)
                rows.addBlock(choiceRow(Choice("Tắt",selected=soundRequest==false,enabled=enabled){readOrSetSound(device,false)}),8)
                rows.addBlock(choiceRow(Choice("Kiểm thử",enabled=enabled){speakerCommand("Thử âm báo loa",Protocol.testSound)}),8)
            }
        }
        soundMenuDialog=dialog
        paintSoundControls()
        showThemedDialog(dialog){if(soundMenuDialog===dialog){soundMenuDialog=null;soundMenuRefresh=null}}
        pollSoundSetting()
    }
    private fun pollSoundSetting():Boolean{
        if(observationPriority())return false
        if(destroyed || !foreground || soundReading || connectionBusy() || !powerReady() || powerRequestedOff || labHciCapture || labControlStress!=null || magicSession!=null || labProbeRun!=null || labProgressRemoteActive ||
            labQueuedAction!=null || desiredVolume.get()>=0 || pendingRelative!=0 || queuedMute || micState!=0 || draggingVolume || mediaDragging)return false
        val visible=themedDialogs.lastOrNull()
        if(visible==null || (visible!==settingsDialog && visible!==soundMenuDialog) || !visible.isShowing)return false
        val device=classic ?: return false
        if(!(routedToSpeaker() || freshVolumeEvidence()) || adapter?.isEnabled!=true)return false
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED))return false
        if(Build.VERSION.SDK_INT<31 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return false
        val now=SystemClock.elapsedRealtime()
        if(soundPollAt!=0L && now-soundPollAt<(if(soundRequest==null)15000L else 30000L))return false
        readOrSetSound(device,null)
        return true
    }
    private fun readOrSetSound(device:BluetoothDevice,target:Boolean?){
        if(destroyed || !foreground || classic!=device || soundReading || connectionBusy() || !powerReady() || powerRequestedOff)return
        val captured=labUniversalMenuProfile(device)?.capturedBoom3==true
        val generation=soundGeneration
        val epoch=powerEpoch
        var actual:Boolean?=null
        var failure:String?=null
        soundReading=true;soundPollAt=SystemClock.elapsedRealtime();soundFailure=null
        if(target!=null)soundRequest=null
        paintSoundControls()
        direct("Đọc thông tin bổ sung",passive=target==null,recoverConnect=target!=null,onTransportFailure={reason->if(failure==null)failure=reason},completion={
            soundReading=false
            if(!destroyed && classic==device && generation==soundGeneration && epoch==powerEpoch){
                soundRequest=actual
                soundFailure=if(actual==null)failure ?: "Chưa nhận được phản hồi từ loa" else null
                soundPollAt=SystemClock.elapsedRealtime()
            }
            if(!destroyed)paintSoundControls()
        }){s->
            try{
                // Preserve the explicit absolute toggle observed in the BOOM 3 HCI capture.
                actual=if(target!=null && captured){
                    SpeakerSoundState.set(s.inputStream,s.outputStream,target)
                }else{
                    val before=SpeakerSoundState.read(s.inputStream,s.outputStream)
                    if(target==null || target==before)before else SpeakerSoundState.set(s.inputStream,s.outputStream,target)
                }
            }catch(e:Exception){failure=e.message ?: "Không đọc được âm báo";throw e}
            null
        }
    }
    private fun preferDirectVolume(address:String):Boolean=Protocol.preferDirect32(labCachedCode(address)?.let{LabIdentity.lookup(it)?.model},labCachedInfo(address,"firmware"))
    private fun startLiveVolume(){
        if(observationPriority()){desiredVolume.set(-1);return}
        if(ScheduleService.running || destroyed || !foreground || classic==null || desiredVolume.get()<0 || queuedPower!=null || powerRequestedOff || activePower!=null)return
        if(applyRoutedTarget(desiredVolume.get()))return
        if(busy || gattBusy || liveVolume)return
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED)){withPermission(onDenied={desiredVolume.set(-1);sync()}){startLiveVolume()};return}
        if(Build.VERSION.SDK_INT<31 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){withPermission(onDenied={desiredVolume.set(-1);sync()}){startLiveVolume()};return}
        if(adapter?.isEnabled!=true){desiredVolume.set(-1);note("Hãy bật Bluetooth.");return}
        liveVolume=true
        val revision=volumeRevision
        direct("Đặt âm lượng",completion={result ->
            liveVolume=false
            if(result==null && !initialVolumeConfirmed && desiredVolume.get()>=0 && applyRoutedTarget(desiredVolume.get()))return@direct
            if(desiredVolume.get()>=0 && ((result!=null && desiredVolume.get()!=result) || (result==null && volumeRevision!=revision)) && !powerRequestedOff && queuedPower==null){liveScheduled=true;main.postDelayed(liveStart,150)}
            else {desiredVolume.set(-1);if(!draggingVolume)sync()}
        }) { s ->
            var current=readVolume(s)
            do {
                current=Protocol.trackPreferredVolume(current,{desiredVolume.get()},{readVolume(s)},{p->Protocol.volumeWrite(s.inputStream,s.outputStream,p)},{ms->Thread.sleep(ms)},preferDirectVolume(s.remoteDevice.address),{v->main.post{if(!destroyed){volume=v;volumeVerified=true;lastVolumeEvidenceAt=SystemClock.elapsedRealtime();if(v>0 && desiredVolume.get()!=0)lastNonzero=v}}})
                Thread.sleep(180)
            }while(desiredVolume.get()>=0 && desiredVolume.get()!=current)
            current
        }
    }
    private fun readVolume(s:BluetoothSocket):Int{
        val value=Protocol.timedVolume(s.inputStream,s.outputStream,if(initialVolumeConfirmed)650L else 1800L)
        initialVolumeConfirmed=true
        return value
    }
    private fun setVolume(s:BluetoothSocket,target:Int,initial:Int=readVolume(s)):Int =
        Protocol.trackPreferredVolume(initial,{target},{readVolume(s)},{packet->Protocol.volumeWrite(s.inputStream,s.outputStream,packet)},{ms->Thread.sleep(ms)},preferDirectVolume(s.remoteDevice.address))
    // Port of macOS SpeakerHotspotLayout: coordinates are in the actual
    // transparent artwork, including its aspect-fit letterbox.
    private fun layoutHotspots(art:FrameLayout){
        val d=speakerArt.drawable ?: return
        if(d.intrinsicWidth<=0 || d.intrinsicHeight<=0 || art.width<=0 || art.height<=0)return
        val scale=minOf(art.width.toFloat()/d.intrinsicWidth,art.height.toFloat()/d.intrinsicHeight)
        val w=d.intrinsicWidth*scale;val h=d.intrinsicHeight*scale
        val left=(art.width-w)/2;val top=(art.height-h)/2
        for((v,up) in listOf(artPlus to true,artMinus to false)){
            val width=(w*(if(up)0.46f else 0.24f)).roundToInt().coerceAtLeast(1)
            val height=(h*(0.22f)).roundToInt().coerceAtLeast(1)
            val p=FrameLayout.LayoutParams(width,height);p.leftMargin=(left+(w-width)/2).roundToInt();p.topMargin=(top+h*(if(up)0.25f else 0.49f)-height/2).roundToInt()
            val old=v.layoutParams as FrameLayout.LayoutParams
            if(old.width!=width || old.height!=height || old.topMargin!=p.topMargin || old.leftMargin!=p.leftMargin)v.layoutParams=p
        }
    }
    private fun speakerPowerGesture(on:Boolean){
        if(!(powerReady() || !on && canInterruptWakeForOff())){feedback("Loa đang xử lý lệnh nguồn.");return}
        if(classic==null){if(on)choose() else feedback("Chưa chọn loa.");return}
        if(on && wantsOff()){feedback("Loa đang bật.");return}
        if(!on && powerRequestedOff){feedback("Đã gửi lệnh tắt loa.");return}
        if(!on && !wantsOff() && !routedToSpeaker() && linkedBle()==null && !canInterruptWakeForOff()){feedback("Chưa xác định loa đang bật.");return}
        feedback(if(on)"Đang gửi lệnh bật loa…" else "Đang gửi lệnh tắt loa…")
        requestPower(on)
    }
    private fun installSpeakerPowerGesture(view:ImageView){
        var tracking=false
        var fired=false
        var startX=0f
        var startY=0f
        var startedAt=0L
        val slop=ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        fun restore(){
            view.isPressed=false
            view.animate().cancel()
            view.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        val hold=Runnable{
            if(tracking && !fired && !destroyed && foreground && view.isAttachedToWindow){
                fired=true;tapHaptic(view);restore();speakerPowerGesture(false)
            }
        }
        fun cancel(){tracking=false;main.removeCallbacks(hold);restore()}
        holdStops.add{cancel()}
        view.setOnClickListener{tapHaptic(view);speakerPowerGesture(true)}
        view.setOnLongClickListener{tapHaptic(view);speakerPowerGesture(false);true}
        view.setOnTouchListener{_,event->
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN->{
                    main.removeCallbacks(hold);tracking=true;fired=false
                    startX=event.rawX;startY=event.rawY;startedAt=event.eventTime
                    view.isPressed=true;view.animate().cancel()
                    view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(100).start()
                    main.postDelayed(hold,1000);true
                }
                MotionEvent.ACTION_MOVE->{
                    if(tracking && (kotlin.math.abs(event.rawX-startX)>slop || kotlin.math.abs(event.rawY-startY)>slop))cancel()
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_CANCEL->{cancel();true}
                MotionEvent.ACTION_UP->{
                    val valid=tracking && !fired && foreground && !destroyed
                    val long=event.eventTime-startedAt>=1000L
                    cancel()
                    if(valid){
                        if(long){tapHaptic(view);speakerPowerGesture(false)}
                        else view.performClick()
                    }
                    true
                }
                else->true
            }
        }
    }
    private fun installPressFeedback(v:View){
        v.setOnTouchListener{view,event->
            val pressed=event.actionMasked==MotionEvent.ACTION_DOWN
            if(pressed || event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL || event.actionMasked==MotionEvent.ACTION_POINTER_DOWN){
                view.animate().cancel();if(pressed){view.scaleX=0.97f;view.scaleY=0.97f}else view.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(120).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            };false
        }
    }
    private fun pulseSpeaker(){
        speakerArt.animate().cancel();speakerArt.scaleX=0.975f;speakerArt.scaleY=0.975f
        speakerArt.animate().scaleX(1f).scaleY(1f).setDuration(130).start()
    }
    private fun volumeBoundary(delta:Int):Boolean {
        val value=desiredVolume.get().takeIf{it>=0} ?: knownVolume() ?: return false
        return (delta>0 && value>=31) || (delta<0 && value<=0)
    }
    private fun installHold(view:View,delta:Int){
        var holding=false
        val hotspot=view !is Button
        fun feedback(pressed:Boolean){
            view.isPressed=pressed
            if(hotspot){view.background=null;if(pressed)pulseSpeaker()}
            else {view.animate().cancel();view.animate().scaleX(if(pressed)0.94f else 1f).scaleY(if(pressed)0.94f else 1f).setDuration(if(pressed)80 else 160).start()}
        }
        val repeat=object:Runnable{override fun run(){
            if(!holding || destroyed || !foreground || !view.isAttachedToWindow || !view.isEnabled || volumeBoundary(delta)){holding=false;feedback(false);view.parent?.requestDisallowInterceptTouchEvent(false);return}
            tapHaptic(view);adjust(delta);main.postDelayed(this,180)
        }}
        val stop:()->Unit={holding=false;main.removeCallbacks(repeat);feedback(false);view.parent?.requestDisallowInterceptTouchEvent(false)}
        holdStops.add(stop)
        view.setOnTouchListener{v,event->
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN->{if(!v.isEnabled)return@setOnTouchListener true;holding=true;feedback(true);v.parent.requestDisallowInterceptTouchEvent(true);v.performClick();main.postDelayed(repeat,350);true}
                MotionEvent.ACTION_MOVE->{if(event.x<0 || event.y<0 || event.x>=v.width || event.y>=v.height){stop();v.parent.requestDisallowInterceptTouchEvent(false)};true}
                MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->{stop();v.parent?.requestDisallowInterceptTouchEvent(false);true}
                else->true
            }
        }
    }
    private fun displayTarget(target:Int){
        volumeRevision++;desiredVolume.set(target.coerceIn(0,31));if(passiveVolumeSocket && routedLevel()==null){recoveryEpoch++;runCatching{socket?.close()}};volumeSlider.progress=desiredVolume.get()
        volumeLabel.text="${(desiredVolume.get()*100f/31).roundToInt()}%"
        icon(muteButton,if(desiredVolume.get()==0)"mute" else "volume",Color.WHITE,23)
        startLiveVolume()
    }
    private fun adjust(delta:Int){
        if(observationPriority())return
        if(classic==null || powerRequestedOff || activePower!=null || queuedPower!=null){feedback(if(classic==null)"Chọn loa trước." else "Loa chưa sẵn sàng.");return}
        if(volumeBoundary(delta)){pulseSpeaker();feedback(if(delta>0)"Âm lượng tối đa" else "Âm lượng tối thiểu");return}
        if(!volumeVerified){
            val route=routedLevel()
            if(route!=null){
                displayTarget(RoutedVolumePolicy.normalize((route.index+delta).coerceIn(0,route.maximum),route.maximum));return
            }
        }
        val current=desiredVolume.get().takeIf{it>=0} ?: knownVolume()
        if(current==null){pendingRelative=(pendingRelative+delta).coerceIn(-31,31);if(!busy && !gattBusy)direct("Đọc âm lượng"){readVolume(it)};return}
        displayTarget(current+delta)
    }
    private fun mute(){
        if(observationPriority())return
        if(classic==null || powerRequestedOff || activePower!=null || queuedPower!=null){feedback("Loa chưa sẵn sàng.");return}
        if(!volumeVerified){
            val route=routedLevel()
            if(route!=null){
                displayTarget(if(route.index>0)0 else routedMuteRestore[route.address] ?: RoutedVolumePolicy.normalize(1,route.maximum));return
            }
        }
        val current=desiredVolume.get().takeIf{it>=0} ?: knownVolume()
        if(current==null){queuedMute=true;if(!busy && !gattBusy)direct("Đọc âm lượng"){readVolume(it)};return}
        if(current>0){lastNonzero=current;displayTarget(0)}else displayTarget(lastNonzero ?: rememberedVolume() ?: 1)
    }
    private fun drainActions(){
        if(observationPriority())return
        if(destroyed || busy || gattBusy || liveVolume || scanDialog!=null)return
        val next=queuedPower
        if(next!=null){queuedPower=null;desiredVolume.set(-1);pendingRelative=0;queuedMute=false;requestPower(next);return}
        if(pendingRelative!=0){val delta=pendingRelative;pendingRelative=0;if(knownVolume()!=null){adjust(delta);return}else feedback("Chưa đọc được âm lượng loa.")}
        if(queuedMute){queuedMute=false;if(knownVolume()!=null){mute();return}else feedback("Chưa đọc được âm lượng loa.")}
        if(desiredVolume.get()>=0)startLiveVolume()
    }
    private fun autoBattery():Boolean{
        if(observationPriority())return false
        if(labVoiceWaiting || labVoiceReading || labVoiceStop!=null)return false
        if(labHciCapture)return false
        if(labEqDialog?.isShowing==true)return false
        // Allow the bounded Magic listener to finish its current window.
        if(magicSession!=null)return false
        if(labControlStress!=null)return false
        if(labQueuedAction!=null)return false
        if(ScheduleService.running || activePower!=null || wakeRequestedAt!=0L || !foreground || !prefs.getBoolean("autoBattery",true) || classic==null || powerRequestedOff || busy || gattBusy || queuedPower!=null || scanCallback!=null || scanDialog!=null || desiredVolume.get()>=0 || pendingRelative!=0 || queuedMute)return false
        val now=SystemClock.elapsedRealtime()
        val interval=BatteryAnalytics.pollInterval(batteryDialog?.isShowing==true)
        if(now<batteryRetryAfter || (lastBatteryAttempt!=0L && now-lastBatteryAttempt<(if(batteryValue==null)minOf(15000L,interval) else interval)) || (batteryDialog?.isShowing!=true && pinUpdated!=0L && now-pinUpdated<interval))return false
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED))return false
        if(adapter?.isEnabled!=true || (!volumeVerified && !routedToSpeaker() && batteryLinkedBle()==null))return false
        val selected=classic ?: return false
        if(labRemoteEnabled(selected.address) && (labRemoteBusy || labProgressRemoteActive || (labRemoteQueueAddress==selected.address && labRemoteQueueCount>0)))return false
        if(readPairedBattery(selected))return true
        val d=batteryLinkedBle() ?: selected
        lastBatteryAttempt=now;connectBle(d,BleTask.BATTERY)
        return gattBusy
    }
    private fun toggleSpeakerPower(){if(observationPriority())return;if(canInterruptWakeForOff()){requestPower(false);return};if(powerReady()){if(wakeReconnectNeeded && !wantsOff())wakeReconnectMenu() else requestPower(!wantsOff())}}
    private fun requestPower(on:Boolean){
        if(observationPriority() && labControlStress==null)return
        connectionSample=null
        if(LabLedService.inFlight){val token=powerEpoch;main.postDelayed({if(!destroyed && foreground && token==powerEpoch && !observationPriority())requestPower(on)},120L);return}
        stopMagic()
        recoveryEpoch++
        if(ScheduleService.running){feedback("Đang thực hiện lịch nền.");return}
        bleTrace("Power request: "+(if(on)"WAKE" else "OFF"))
        if(classic==null && !autoSelectClassic(true)){bleTrace("Power blocked: no Classic selection");if(on)openSystemBluetooth() else choose();return}
        if(activePower!=null || scanDialog!=null || waitingForOff())return
        if(!on && wakeRequestedAt!=0L){
            bleTrace("OFF preempts passive wake recovery")
            powerEpoch++;wakeRequestedAt=0;wakeReconnectNeeded=false;cancelWakeProbe()
        }
        if(on){offRouteSeen=false;offDisconnectedAt=0;offSettled=false}else offRouteSeen=offRouteSeen || routedToSpeaker()
        if(gattBusy && bleTask==BleTask.BATTERY){bleTrace("Power priority: cancel passive battery");closeGatt();pendingBattery=false}
        if(busy || gattBusy){queuedPower=on;if(passiveVolumeSocket)runCatching{socket?.close()};desiredVolume.set(-1);main.removeCallbacks(liveStart);liveScheduled=false;stopHolds();bleTrace("Power queued: Classic/GATT busy");note("Đã xếp lệnh nguồn.");sync();return}
        powerEpoch++;stopHolds();desiredVolume.set(-1);pendingRelative=0;queuedMute=false
        wakeRequestedAt=0;wakeReconnectNeeded=false;cancelWakeProbe()
        if(on){if(routedToSpeaker()){recoverWakeConnection()}else {armManualWakeFallback(25000L);wake()};return}
        manualWakeGeneration++
        idleSince=0
        if(micState!=0)stopMic()
        withPermission {
            val verified=linkedBle()
            if(verified!=null || routedToSpeaker() || freshVolumeEvidence()){
                val address=classic?.address
                if(address!=null && PowerOffMedia.pause(this,address,mediaSnapshot.controller)){
                    mediaExpectedPlaying=false;mediaOptimisticUntil=SystemClock.elapsedRealtime()+1600
                    if(::playButton.isInitialized)icon(playButton,"play",Color.WHITE,if(immersive)26 else 22)
                    main.postDelayed({if(!destroyed && foreground)refreshMedia(true)},180)
                }
            }
            if(routedToSpeaker() || freshVolumeEvidence()){
                sendClassicOff(allowBleFallback=true)
            }else if(verified!=null){
                bleTrace("OFF: no Classic connection evidence; verified BLE fallback")
                connectBle(verified,BleTask.OFF)
            }else {note("Chưa có BLE đã xác minh hoặc Classic đang kết nối để tắt loa.");sync()}
        }
    }
    private fun sendClassicOff(allowBleFallback:Boolean){
        val target=classic ?: return
        val epoch=powerEpoch
        // Once the command exchange begins, a lost ACK cannot prove OFF was not sent.
        val started=java.util.concurrent.atomic.AtomicBoolean(false)
        var failure=false
        activePower=false;sync()
        bleTrace("OFF: Classic first / 02 01 B6")
        direct("Tắt nguồn",recoverConnect=true,onTransportFailure={reason->failure=true;bleTrace("Classic OFF: "+reason)},completion={
            activePower=null
            val verified=linkedBle()
            if(PowerPolicy.bleOffFallback(allowBleFallback,started.get(),failure,
                classic==target && powerEpoch==epoch,verified!=null,
                foreground && !destroyed && queuedPower==null && !busy && !gattBusy && !ScheduleService.running && !LabLedService.inFlight)){
                bleTrace("OFF Classic not submitted; verified BLE fallback")
                verified?.let{connectBle(it,BleTask.OFF)}
            }else sync()
        }){s->
            started.set(true)
            Protocol.ack(s.inputStream,s.outputStream,byteArrayOf(2,1,0xb6.toByte()))
            main.post{if(!destroyed && classic==target && powerEpoch==epoch){recordPowerSent(false)}};null
        }
    }
    private enum class BleTask { VERIFY, BATTERY, WAKE, OFF, IDENTITY }
    private var bleTask=BleTask.VERIFY
    private var bleGeneration=0
    private var gattDeadlineToken=0
    private var bleAttempt=0
    private var bleSubmitted=false
    private var batteryIdentityConfirmed=false
    private var bleLog=ArrayDeque<String>()
    private fun bleTrace(message:String) {
        if(bleLog.size>=120)bleLog.removeFirst()
        bleLog.addLast(message)
    }
    private var bleOwner:String?=null
    private var bleProofOwner:String?=null
    private var bleCanRediscover=false
    private fun linkKey()="verifiedBLE."+(classic?.address ?: "")
    private fun batteryLinkKey()="batteryBLE."+(classic?.address ?: "")
    private fun bleProofKey(prefix:String)="lab.ble.proof."+prefix+(classic?.address ?: "")
    private fun trustedBle(key:String):BluetoothDevice? {
        val owner=classic?.address ?: return null
        val address=LabAutoSelection.trustedBinding(owner,prefs.getString(key,null),prefs.getString(bleProofKey(if(key==linkKey())"verifiedBLE." else "batteryBLE."),null)) ?: return null
        return runCatching{adapter.getRemoteDevice(address)}.getOrNull()
    }
    private fun linkedBle()=trustedBle(linkKey())
    private fun batteryLinkedBle()=linkedBle() ?: trustedBle(batteryLinkKey())
    private fun stopScan() { val cb=scanCallback;scanCallback=null;if(cb!=null)runCatching{scanner?.stopScan(cb)};scanner=null }
    private fun scan(wake:Boolean=false,forBattery:Boolean=false,skipSaved:Boolean=false){
        if(observationPriority() && labControlStress==null)return
        stopMagic()
        if(connectionBusy() || scanDialog!=null || scanCallback!=null){feedback("Loa đang xử lý Bluetooth.");return}
        val selected=classic ?: run{chooseClassic();return}
        if(selected.bondState!=BluetoothDevice.BOND_BONDED){feedback("Loa chưa ghép đôi; mở Bluetooth để kết nối.");return}
        val task=if(wake)BleTask.WAKE else if(forBattery)BleTask.BATTERY else BleTask.VERIFY
        val saved=if(forBattery)batteryLinkedBle() else linkedBle()
        if(!skipSaved && saved!=null){connectBle(saved,task,canRediscover=true);return}
        val found=linkedMapOf<String,LabAutoSelection.Radio>()
        val seen=mutableMapOf<String,Long>()
        val devices=mutableMapOf<String,BluetoothDevice>()
        val status=label("Đang tự tìm đúng loa đã ghép đôi…",14f,Color.WHITE)
        val box=column().apply{setPadding(dp(16),dp(10),dp(16),dp(12));addBlock(status,4)}
        val dialog=AlertDialog.Builder(this).setTitle(ui("Tự xác minh loa")).setView(box).setNegativeButton(ui("Hủy"),null).create()
        scanDialog=dialog;showThemedDialog(dialog,compact=true){if(scanDialog===dialog){stopScan();scanDialog=null;drainActions()}}
        val sc=adapter.bluetoothLeScanner
        if(sc==null){dialog.dismiss();feedback("Bluetooth LE chưa sẵn sàng.");return}
        scanner=sc
        val cb=object:ScanCallback(){
            override fun onScanResult(type:Int,result:ScanResult){main.post{
                if(scanCallback!==this || destroyed || !foreground || classic!=selected)return@post
                val d=result.device;val rec=result.scanRecord
                val fe61=rec?.serviceUuids.orEmpty().any{it.uuid.toString().equals("0000fe61-0000-1000-8000-00805f9b34fb",true)}
                val model=labCachedCode(selected.address)?.let{LabIdentity.lookup(it)?.model}
                val proof=LabPassiveBeacon.decode(rec?.getManufacturerSpecificData(0x0003),fe61,selected.address,model)
                val exact=LabAutoSelection.same(d.address,selected.address)
                if(!exact && proof==null)return@post
                found[d.address]=LabAutoSelection.Radio(d.address,result.isConnectable,exact,false,proof!=null)
                devices[d.address]=d;seen[d.address]=SystemClock.elapsedRealtime()
                status.text=if(proof!=null)listOfNotNull("Đã nhận gói quảng bá khớp loa",proof.battery?.let{"Pin $it%"},if(proof.awake)"Đang bật" else "Standby").joinToString(" · ") else "Đã thấy địa chỉ của loa đã ghép đôi."
            }}
            override fun onScanFailed(code:Int){main.post{if(scanCallback===this){stopScan();dialog.dismiss();feedback("Không thể tự quét loa ($code). Hãy kiểm tra Bluetooth.")}}}
        }
        scanCallback=cb
        try{sc.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(),cb)}
        catch(e:Exception){stopScan();dialog.dismiss();feedback("Không thể quét BLE.");return}
        main.postDelayed({
            if(scanCallback!==cb || scanDialog!==dialog)return@postDelayed
            stopScan();scanDialog=null;dialog.dismiss()
            if(destroyed || !foreground || classic!=selected)return@postDelayed
            val now=SystemClock.elapsedRealtime()
            val live=found.values.filter{seen[it.address]?.let{at->LabPassiveBeacon.fresh(at,now)}==true}
            val radio=LabAutoSelection.pickRadio(live)
            val d=radio?.let{devices[it.address]}
            if(d!=null){connectBle(d,task,proofOwner=selected.address.takeIf{radio?.freshProof==true})}
            else if(live.none{it.connectable && (it.exact || it.freshProof)}){
                // Direct attempt only at the already bonded address, not a guessed LE address.
                connectBle(selected,task)
            }else{
                showUpdateResult("Chưa xác minh được loa","Có nhiều tín hiệu khớp. Hãy bật loa cần dùng bằng nút vật lý rồi thử lại. Không có lệnh nguồn nào được gửi.")
            }
        },12000)
    }
    private fun closeGatt(){
        val old=gatt;gatt=null;power=null;battery=null;gattBusy=false;bleName="";bleOwner=null;bleProofOwner=null;bleCanRediscover=false;batteryIdentityConfirmed=false;bleGeneration++;gattDeadlineToken++
        runCatching{old?.disconnect()};runCatching{old?.close()}
    }
    private fun finishBle(message:String) {
        val wasBattery=bleTask==BleTask.BATTERY
        val identityDevice=classic?.takeIf{bleTask==BleTask.IDENTITY && it.address==labIdentityTarget}
        val identityCode=labBleCode;val identityName=labBleName
        val extrasOnly=labExtrasOnly;val manualExtras=labManualExtras;val batteryProbe=labBatteryProbe && identityDevice!=null;val identityInfo=labBleInfo.toMap()
        labBatteryProbe=false
        if(identityDevice!=null)labIdentityTarget=null
        if(wasBattery && !message.startsWith("Pin loa:"))batteryRetryAfter=SystemClock.elapsedRealtime()+15000L
        bleTrace(message);closeGatt();activePower=null;pendingWake=false;pendingBattery=false;bleSubmitted=false
        sync();note(message);drainActions()
        if(identityDevice!=null && foreground && classic==identityDevice){
            if(identityInfo.isNotEmpty()){
                val edit=prefs.edit()
                if(batteryProbe && identityInfo.containsKey("basCapabilities"))for(key in labBasFields.values)edit.remove("lab.info."+key+"."+identityDevice.address)
                identityInfo.forEach{(key,value)->edit.putString("lab.info."+key+"."+identityDevice.address,value)}
                edit.apply()
            }
            if(batteryProbe){
                if(identityInfo.containsKey("basHealth"))prefs.edit().putLong("lab.infoAt.basHealth."+identityDevice.address,System.currentTimeMillis()).apply()
                if(batteryDialog?.isShowing==true)refreshBatteryDashboard()
                Toast.makeText(this,if(identityInfo.containsKey("basHealth"))"Đã nhận dữ liệu sức khỏe pin" else if(identityInfo["basCapabilities"]=="none")"Loa không công bố dữ liệu pin BLE nâng cao" else "Chưa nhận được sức khỏe pin BLE",Toast.LENGTH_LONG).show()
                return
            }
            if(extrasOnly){
                val missing=listOf("firmware","serial").filter{identityInfo[it]==null && labCachedInfo(identityDevice.address,it)==null}
                if(manualExtras && missing.isNotEmpty() && labQueuedAction==null && labCachedCode(identityDevice.address)?.let{LabIdentity.canRename(it)}==true){
                    labReadLegacyExtras(identityDevice,missing)
                }else feedback(if(identityInfo.isNotEmpty())"Đã cập nhật thông tin loa" else "Thông tin bổ sung chưa có")
                return
            }
            val identified=labStoreIdentity(identityDevice,identityCode,identityName)
            if((!identified || (labForceIdentity && (identityCode==null || identityName==null))) && labQueuedAction==null)labWhenReady(identityDevice){labReadSpp(identityDevice)}
        }
        if(wasBattery && foreground && !connectionBusy())main.postDelayed({autoVolumeRecovery()},250L)
    }
    private fun retryBle(g:BluetoothGatt,message:String) {
        if(gatt!==g)return
        val d=g.device;val task=bleTask;val proof=bleProofOwner;val rediscover=bleCanRediscover;val owner=bleOwner
        if(bleSubmitted){recordPowerSent(task==BleTask.WAKE);finishBle("$message; lệnh đã gửi, nguồn chưa xác nhận.");return}
        if(bleAttempt>=1){
            if(rediscover && foreground && !destroyed && queuedPower==null && !busy && !ScheduleService.running && LabAutoSelection.same(owner,classic?.address) && task in listOf(BleTask.WAKE,BleTask.BATTERY,BleTask.VERIFY)){
                // No write was submitted. Recover stale saved transport once; do not loop.
                closeGatt();activePower=null;pendingWake=false;pendingBattery=false;bleSubmitted=false;sync()
                scan(wake=task==BleTask.WAKE,forBattery=task==BleTask.BATTERY,skipSaved=true)
            }else finishBle(message)
            return
        }
        bleTrace("$message; retry GATT once")
        closeGatt();gattBusy=true;sync()
        val token=bleGeneration
        main.postDelayed({if(!destroyed && bleGeneration==token)connectBle(d,task,1,proofOwner=proof,canRediscover=rediscover)},700)
    }
    private val callback=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(g:BluetoothGatt,s:Int,state:Int){main.post {
            if(gatt!==g)return@post
            bleTrace("GATT state=$state status=$s")
            if(s==BluetoothGatt.GATT_SUCCESS && state==BluetoothProfile.STATE_CONNECTED){
                if(!g.discoverServices())retryBle(g,"Không thể tìm dịch vụ BLE.")
            }else if(bleSubmitted){recordPowerSent(bleTask==BleTask.WAKE);finishBle("BLE ngắt sau khi gửi lệnh; nguồn chưa xác nhận.")}
            else retryBle(g,"BLE kết nối thất bại (GATT $s, state $state).")
        }}
        override fun onServicesDiscovered(g:BluetoothGatt,s:Int){main.post{
            if(gatt!==g)return@post
            if(s!=BluetoothGatt.GATT_SUCCESS){retryBle(g,"Lỗi tìm dịch vụ BLE ($s).");return@post}
            if(!batteryIdentityConfirmed || !LabAutoSelection.same(bleOwner,classic?.address)){finishBle("Loa chưa được xác minh.");return@post}
            val chars=g.services.flatMap{it.characteristics}
            bleTrace("GATT services: "+g.services.joinToString{it.uuid.toString()})
            power=chars.filter{it.uuid==powerId && it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0}.singleOrNull()
            battery=chars.firstOrNull{it.uuid==batteryId && it.properties and BluetoothGattCharacteristic.PROPERTY_READ!=0}
            bleTrace("Characteristics: "+chars.joinToString{it.uuid.toString()+"/"+it.properties})
            val batteryOnly=(bleTask==BleTask.BATTERY || bleTask==BleTask.IDENTITY || bleTask==BleTask.VERIFY) && battery!=null && batteryIdentityConfirmed
            if(power==null && !batteryOnly){finishBle("Chưa thấy dịch vụ phù hợp. Hãy bật loa bằng nút vật lý rồi thử lại.");return@post}
            if(power!=null){bleDevice=g.device;prefs.edit().putString(linkKey(),g.device.address).putString(bleProofKey("verifiedBLE."),g.device.address).apply()}
            else bleTrace("Read battery only: matching selected speaker; no wake binding")
            gattBusy=false
            when(bleTask){
                BleTask.IDENTITY->{
                    labReads.clear();labReading=null;labBleCode=null;labBleName=null;labBleInfo.clear()
                    val address=labIdentityTarget
                    if(labBatteryProbe){
                        val services=g.services.filter{it.uuid==labBasService}
                        val candidates=services.flatMap{it.characteristics}.filter{it.uuid in labBasFields.keys}
                        if(services.size==1){
                            for(c in candidates.distinctBy{it.uuid})if(c.properties and BluetoothGattCharacteristic.PROPERTY_READ!=0)labReads.addLast(c)
                            labBleInfo["basCapabilities"]=candidates.joinToString(","){labBasFields.getValue(it.uuid)}.ifBlank{"none"}
                        }else labBleInfo["basCapabilities"]=if(services.isEmpty())"none" else "multiple"
                        labNextRead(g)
                        return@post
                    }
                    val ids=mutableListOf<UUID>()
                    if(!labExtrasOnly && (labForceIdentity || address==null || labCachedCode(address)==null))ids.addAll(listOf(labColor4Id,labColor3Id))
                    if(!labExtrasOnly && (labForceIdentity || address==null || LabFirstConnectionPolicy.needsName(labCachedName(address))))ids.add(labNameId)
                    for(id in ids){
                        chars.firstOrNull{it.uuid==id && it.properties and BluetoothGattCharacteristic.PROPERTY_READ!=0}?.let{labReads.addLast(it)}
                    }
                    val info=g.getService(labDeviceInfoService)
                    // Legacy UE identifies characteristics by UUID even outside standard DIS.
                    // Only use the expanded search on the already confirmed selected speaker.
                    val legacy=address?.let{labCachedCode(it)}?.let{LabIdentity.canRename(it)}==true
                    for(id in labInfoFields.keys){
                        val field=if(legacy && labInfoFields[id]=="software")"firmware" else labInfoFields.getValue(id)
                        if(!labExtrasOnly && !labForceIdentity && address!=null && labCachedInfo(address,field)!=null)continue
                        val characteristic=if(legacy && field in listOf("serial","firmware","hardware"))
                            chars.firstOrNull{it.uuid==id && it.properties and BluetoothGattCharacteristic.PROPERTY_READ!=0}
                            else info?.getCharacteristic(id)
                        characteristic?.takeIf{it.properties and BluetoothGattCharacteristic.PROPERTY_READ!=0}?.let{labReads.addLast(it)}
                    }
                    if(address!=null)prefs.edit().putBoolean("lab.infoChecked."+address,true).apply()
                    if(labExtrasOnly)battery?.let{labReads.addLast(it)}
                    labNextRead(g)
                }
                BleTask.WAKE,BleTask.OFF->sendPower(bleTask==BleTask.WAKE)
                BleTask.VERIFY,BleTask.BATTERY->{
                    val c=battery
                    if(c==null)finishBle("Đã xác minh GATT nguồn UE; không tìm thấy đặc tính pin.")
                    else {gattBusy=g.readCharacteristic(c);sync();if(gattBusy)gattTimeout(g)else finishBle("Đã xác minh BLE nhưng không thể yêu cầu đọc pin.")}
                }
            }
        }}
        private fun receiveBattery(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray?,s:Int){main.post{
            if(gatt!==g || !batteryIdentityConfirmed || !LabAutoSelection.same(bleOwner,classic?.address))return@post
            if(bleTask==BleTask.IDENTITY){
                if(c!==labReading)return@post
                if(s==BluetoothGatt.GATT_SUCCESS && value!=null){
                    when{
                        c.uuid==labNameId->labBleName=LabIdentity.parseBleName(value)
                        c.uuid==labColor4Id || c.uuid==labColor3Id->labBleCode=LabIdentity.parseBleColor(value)
                        c.uuid==batteryId->{
                            val v=value.singleOrNull()?.toInt()?.and(255)
                            if(v!=null && v<=100 && classic?.address==labIdentityTarget){
                                batteryValue=v;batteryRetryAfter=0;pinUpdated=SystemClock.elapsedRealtime()
                                recordBatterySample(v);refreshScheduleService()
                            }
                        }
                        labBatteryProbe && c.uuid in labBasFields.keys->{
                            if(value.size in 1..62)labBleInfo[labBasFields.getValue(c.uuid)]=LabDiagnostics.hex(value)
                        }
                        labInfoFields.containsKey(c.uuid)->{
                            val legacy=(labBleCode ?: labIdentityTarget?.let{labCachedCode(it)})?.let{LabIdentity.canRename(it)}==true
                            val field=labInfoFields.getValue(c.uuid)
                            when{
                                legacy && field=="software"->LabIdentity.parseFirmware(value)?.let{labBleInfo["firmware"]=it}
                                legacy && field=="hardware"->LabIdentity.parseHardware(value)?.let{labBleInfo["hardware"]=it}
                                else->LabIdentity.parseBleName(value)?.takeIf{it.length<=128}?.let{labBleInfo[field]=it}
                            }
                        }
                    }
                }
                labReading=null;labNextRead(g);return@post
            }
            if(c.uuid!=batteryId)return@post
            val v=value?.singleOrNull()?.toInt()?.and(255)
            if(s==BluetoothGatt.GATT_SUCCESS && v!=null && v<=100){batteryValue=v;batteryRetryAfter=0;pinUpdated=SystemClock.elapsedRealtime();if(classic!=null){prefs.edit().putString(batteryLinkKey(),g.device.address).putString(bleProofKey("batteryBLE."),g.device.address).apply();recordBatterySample(v);refreshScheduleService()};finishBle("Pin loa: $v% (BLE)")}
            else finishBle("Đọc pin BLE thất bại ($s). Dùng nút Loa đọc pin.")
        }}
        override fun onCharacteristicRead(g:BluetoothGatt,c:BluetoothGattCharacteristic,s:Int){receiveBattery(g,c,c.value?.clone(),s)}
        override fun onCharacteristicRead(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray,s:Int){receiveBattery(g,c,value.clone(),s)}
        override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,s:Int){main.post{
            if(gatt!==g || c.uuid!=powerId)return@post
            if(s==BluetoothGatt.GATT_SUCCESS){
                recordPowerSent(bleTask==BleTask.WAKE)
            }
            finishBle(if(s==BluetoothGatt.GATT_SUCCESS)"Loa đã ACK lệnh BLE; nguồn chưa xác nhận." else "Gửi lệnh nguồn thất bại ($s).")
        }}
    }
    private fun connectBle(d:BluetoothDevice,task:BleTask=BleTask.VERIFY,attempt:Int=0,proofOwner:String?=null,canRediscover:Boolean=false){
        if(observationPriority() && labControlStress==null)return
        stopMagic()
        if(destroyed || busy || ScheduleService.running || LabLedService.inFlight)return
        if(attempt==0 && (gattBusy || activePower!=null || queuedPower!=null)){feedback("Loa đang xử lý lệnh khác.");return}
        val owner=classic ?: return
        if(owner.bondState!=BluetoothDevice.BOND_BONDED){feedback("Loa chưa ghép đôi.");return}
        val proof=LabAutoSelection.same(proofOwner,owner.address)
        val linked=LabAutoSelection.same(d.address,linkedBle()?.address)
        val batteryLinked=LabAutoSelection.same(d.address,batteryLinkedBle()?.address)
        val readTask=task==BleTask.BATTERY || task==BleTask.IDENTITY || task==BleTask.VERIFY
        if(!LabAutoSelection.same(d.address,owner.address) && !linked && !proof && !(readTask && batteryLinked)){feedback("Chưa xác minh được đúng loa.");return}
        stopScan();closeGatt();bleOwner=owner.address;bleProofOwner=proofOwner.takeIf{proof};bleCanRediscover=canRediscover;bleTask=task
        if(task==BleTask.WAKE || task==BleTask.OFF){activePower=task==BleTask.WAKE;stopHolds()}
        bleAttempt=attempt;bleSubmitted=false;batteryIdentityConfirmed=true;bleName=d.name ?: "BOOM";gattBusy=true
        note("Đang kết nối BLE…");sync();bleTrace("Connect ${d.address.takeLast(5)} task=$task attempt=$attempt")
        try{gatt=d.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE)}catch(e:Exception){finishBle("Không thể kết nối BLE: ${e.message}");return}
        val g=gatt ?: run{finishBle("Android không tạo được kết nối GATT.");return}
        val token=bleGeneration
        main.postDelayed({if(gatt===g && token==bleGeneration && power==null)retryBle(g,"Hết thời gian xác minh GATT.")},22000)
    }
    private fun gattTimeout(g:BluetoothGatt){
        val token=++gattDeadlineToken
        main.postDelayed({if(gatt===g && gattBusy && gattDeadlineToken==token){if(bleSubmitted)recordPowerSent(bleTask==BleTask.WAKE);finishBle("BLE hết thời gian phản hồi; không tự gửi lại.")}},9000)
    }
    private fun readBattery()=withPermission {
        if(classic==null && !autoSelectClassic(true)){chooseClassic();return@withPermission}
        if(ScheduleService.running || busy || gattBusy){feedback("Đang xử lý Bluetooth, thử lại sau.");return@withPermission}
        feedback("Đang đọc pin loa…")
        if(classic?.let{readPairedBattery(it)}==true)return@withPermission
        scan(forBattery=true)
    }
    private fun powerDialog(){
        val selected=classic!=null
        showChoices("Nguồn loa",choices=listOf(
            Choice("Bật loa",enabled=selected && !observationPriority() && powerReady()){if(classic!=null && powerReady())requestPower(true)},
            Choice("Tắt loa",enabled=selected && !observationPriority() && userPowerReady()){if(classic!=null && userPowerReady())requestPower(false)},
            Choice("Mở Bluetooth hệ thống"){openSystemBluetooth()},
            Choice(if(observationPriority())"Dừng kiểm tra kết nối (LAB)" else "Kiểm tra kết nối loa (LAB)",enabled=selected){if(observationPriority()){stopConnectionObservation();sync()}else withPermission{queueConnectionObservation()}},
            Choice("Sao chép log kết nối (LAB)",enabled=connectionReports.isNotEmpty()){copyConnectionReport()}
        ))
    }
    private fun wake() = withPermission {
        if(classic==null && !autoSelectClassic(true)){chooseClassic();return@withPermission}
        bleTrace("WAKE: verified binding or automatic discovery")
        scan(true)
    }
    private fun sendPower(on:Boolean){
        val g=gatt ?: return; val c=power ?: return
        if(!batteryIdentityConfirmed || !LabAutoSelection.same(bleOwner,classic?.address)){finishBle("Loa chưa được xác minh.");return}
        if(gattBusy || busy)return
        val host=classic?.address?.takeIf{preferDirectVolume(it)}?.let{prefs.getString("lab.wakeHost."+it,null)}
        val payload=if(on)Protocol.wakePayload(host) else Protocol.offPayload(host)
        bleTrace((if(on)"WAKE" else "OFF")+if(payload.take(6).any{it!=0.toByte()})": learned local host" else ": automatic host (not learned yet)")
        try {
            c.writeType=if(c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE!=0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            bleTrace("GATT power write: "+(if(on)"WAKE" else "OFF")+" / 7 bytes / type="+c.writeType)
            gattBusy=if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(c,payload,c.writeType)==BluetoothStatusCodes.SUCCESS else {c.value=payload;g.writeCharacteristic(c)};bleSubmitted=gattBusy;sync()
            if(!gattBusy){finishBle("Không thể gửi lệnh GATT.");return}
            if(c.writeType==BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)main.postDelayed({if(gatt===g && gattBusy){recordPowerSent(on);finishBle("Đã gửi BLE không phản hồi; nguồn chưa xác nhận.")}},1500) else gattTimeout(g)
        }catch(e:Exception){finishBle("Lỗi gửi nguồn BLE: ${e.message}")}
    }
    private fun settingsSection(box:LinearLayout,heading:String):LinearLayout{
        box.addBlock(label(heading.uppercase(),11f,accent,true).apply{letterSpacing=0.09f},14)
        return column().apply{
            setPadding(dp(7),dp(4),dp(7),dp(4))
            background=GradientDrawable().apply{cornerRadius=dp(18).toFloat();setColor(0x06ffffff);setStroke(dp(1),0x10ffffff)}
            box.addBlock(this,6)
        }
    }
    private fun settingAction(section:LinearLayout,title:String,subtitle:String="",description:String=title,action:()->Unit):View{
        val v=choiceRow(Choice(title,subtitle){action()}).apply{contentDescription=ui(description)}
        section.addBlock(v,5);return v
    }
    private fun settingToggle(section:LinearLayout,title:String,key:String,default:Boolean,subtitle:String="",changed:(Boolean)->Unit={}){
        val line=row().apply{setPadding(dp(12),dp(7),dp(10),dp(7));minimumHeight=dp(52);background=bg(0x0dffffff,14)}
        val words=column()
        words.addBlock(label(title,14f,Color.WHITE,true),0)
        if(subtitle.isNotEmpty())words.addBlock(label(subtitle,11f,0xffb6c7ca.toInt()),3)
        line.addWeight(words)
        val sw=Switch(this).apply{
            isChecked=prefs.getBoolean(key,default);contentDescription=title
            thumbTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(accent,0xffb8c1c4.toInt()))
            trackTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(translucent(accent,0.55f),0x44ffffff))
            setOnCheckedChangeListener{v,checked->prefs.edit().putBoolean(key,checked).apply();tapHaptic(v);changed(checked)}
        }
        line.addView(sw);line.setOnClickListener{sw.isChecked=!sw.isChecked}
        section.addBlock(line,5)
    }
    // Browser-based audio transport proof of concept; no microphone or
    // unsolicited playback, and never claim that A2DP is the active output.
    private fun labOpenCast(mode:String){
        if(mode!="lan" && mode!="rtc")return
        if(classic==null){feedback("Chọn loa trước khi kiểm tra.");return}
        withPermission{
            routeCheckedAt=0L
            if(!routedToSpeaker()){
                showChoices("BOOM Cast (LAB)","Kết nối âm thanh với loa trước khi mở máy nhận.",listOf(
                    Choice("Mở Bluetooth hệ thống"){openSystemBluetooth()}
                ))
                return@withPermission
            }
            val title=if(mode=="lan")"Test LAN" else "Test WebRTC"
            val detail=if(mode=="lan")"Chạy máy chủ LAN trên Mac, nhập IP của Mac và mã 6 số trên trang nhận."
                else "Mở trang gửi trên Mac. Trao đổi offer/answer với trang nhận; có thể cần TURN."
            showChoices(title,detail+" Kiểm tra đầu ra âm thanh đang là loa Bluetooth. Giữ trình duyệt mở, thử âm lượng nhỏ; dừng nếu âm thanh ra sai thiết bị.",listOf(
                Choice("Mở máy nhận"){
                    routeCheckedAt=0L
                    if(routedToSpeaker())openProjectLink("https://trisanghy.github.io/ue/cast.html?mode="+mode+"&role=receiver")
                    else feedback("Loa đã ngắt kết nối âm thanh.")
                },
                Choice("Mở Bluetooth hệ thống"){openSystemBluetooth()}
            ))
        }
    }
    private fun openProjectLink(url:String){
        runCatching{startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)))}.onFailure{feedback("Không mở được liên kết.")}
    }
    private fun quickControlsSettings(){
        showChoices("Điều khiển nhanh","Chọn loa trong ứng dụng trước khi điều khiển từ màn hình chính.",listOf(
            Choice("Thêm widget","Bật/tắt loa từ màn hình chính"){
                val manager=android.appwidget.AppWidgetManager.getInstance(this)
                if(manager.isRequestPinAppWidgetSupported)manager.requestPinAppWidget(ComponentName(this,BoomWidget::class.java),null,null)
                else showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Widget")).setMessage(ui("Nhấn giữ màn hình chính, chọn Tiện ích và thêm BOOM Control.")).setPositiveButton(ui("Xong"),null).create())
            },
            Choice("Thêm nút Quick Settings","Bật/tắt loa từ bảng cài đặt nhanh"){
                if(Build.VERSION.SDK_INT>=33){
                    runCatching{getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(ComponentName(this,BoomTile::class.java),"BOOM Control",android.graphics.drawable.Icon.createWithResource(this,R.drawable.boom_power),mainExecutor){result->feedback(if(result==2 || result==1)"Nút BOOM đã được thêm." else "Chưa thêm nút BOOM.")}}
                        .onFailure{feedback("Mở bảng cài đặt nhanh, chọn chỉnh sửa và thêm BOOM Control.")}
                }else showThemedDialog(AlertDialog.Builder(this).setTitle(ui("Quick Settings")).setMessage(ui("Mở bảng cài đặt nhanh, chọn chỉnh sửa và kéo BOOM Control vào.")).setPositiveButton(ui("Xong"),null).create())
            }
        ))
    }
    private fun spectrumGallery(onSelected:(Int)->Unit){
        val box=column().apply{setPadding(dp(12),dp(6),dp(12),dp(14))}
        val scroll=ScrollView(this).apply{addView(box);isVerticalScrollBarEnabled=false}
        var current=spectrumEffect()
        val summary=label("Đang chọn: "+SpectrumView.styles[current],12f,accent,true)
        box.addBlock(label("Hình xem trước dùng dữ liệu minh họa. Khi phát nhạc, hiệu ứng dùng FFT thật.",12f,0xffb6c7ca.toInt()),0)
        box.addBlock(summary,8)
        val cards=mutableListOf<LinearLayout>()
        val titles=mutableListOf<TextView>()
        fun refreshSelection(){
            summary.text=ui("Đang chọn: ")+ui(SpectrumView.styles[current])
            for(i in cards.indices){
                val selected=i==current
                cards[i].background=GradientDrawable().apply{
                    cornerRadius=dp(14).toFloat()
                    setColor(if(selected)translucent(accent,0.16f) else 0x0dffffff)
                    setStroke(dp(if(selected)2 else 1),if(selected)translucent(accent,0.85f) else 0x15ffffff)
                }
                cards[i].isSelected=selected
                titles[i].text=(if(selected)"✓  " else "")+ui(SpectrumView.styles[i])
                titles[i].setTextColor(if(selected)accent else Color.WHITE)
            }
        }
        for(group in SpectrumView.styles.indices.chunked(2)){
            val line=row().apply{gravity=Gravity.TOP}
            for(index in group){
                val tile=column().apply{setPadding(dp(8),dp(8),dp(8),dp(8));isFocusable=true}
                val demo=FrameLayout(this).apply{background=bg(0x44000000,10);clipToOutline=true}
                val preview=SpectrumView(this).apply{effect=index;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
                demo.addView(preview,FrameLayout.LayoutParams(-1,-1))
                preview.showPreview(accent)
                tile.addView(demo,LinearLayout.LayoutParams(-1,dp(84)))
                val title=label(SpectrumView.styles[index],12f,Color.WHITE,true).apply{gravity=Gravity.CENTER;minLines=2;maxLines=2}
                tile.addBlock(title,6)
                cards.add(tile);titles.add(title)
                tile.contentDescription=ui(SpectrumView.styles[index])
                tile.setOnClickListener{
                    tapHaptic(tile)
                    if(current!=index){current=index;onSelected(index);refreshSelection()}
                }
                installPressFeedback(tile)
                line.addWeight(tile,if(index%2==0)0 else 8)
            }
            if(group.size==1)line.addWeight(View(this),8)
            box.addBlock(line,8)
        }
        refreshSelection()
        val dialog=AlertDialog.Builder(this).setTitle(ui("${SpectrumView.styles.size} hiệu ứng spectrum")).setView(scroll).setPositiveButton(ui("Xong"),null).create()
        showThemedDialog(dialog)
        scroll.post{if(dialog.isShowing)scroll.scrollTo(0,(cards.getOrNull(current)?.parent as? View)?.top ?: 0)}
    }

    private data class MobileCreditsApp(val name:String,val repo:String,val vi:String,val en:String,val home:String,val mac:String?,val win:String?)
    private fun mobileEcosystemCredits():LinearLayout {
        fun t(vi:String,en:String)=if(languageCode()=="vi")vi else en
        val apps=listOf(
            MobileCreditsApp("Open Media Player", "open-media-player", "Trình phát nhạc và quản lý thư viện", "Media player and library", "https://trisanghy.github.io/#du-an", "/bin/bash -c 'set -e; p=\$(mktemp); trap \"rm -f \\\"\$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/open-media-player/main/open-media-player/install-mac-stable.sh -o \"\$p\"; /bin/bash \"\$p\"'", "powershell.exe -NoProfile -Command \"& ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing 'https://raw.githubusercontent.com/trisanghy/open-media-player/main/open-media-player/install-windows-stable.ps1').Content))\""),
            MobileCreditsApp("Open IPTV Pro", "open-iptv-pro", "Xem truyền hình trực tuyến", "Online television", "https://trisanghy.github.io/projects/open-iptv-pro/", "/bin/bash -c 'set -e; p=\$(mktemp); trap \"rm -f \\\"\$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/open-iptv-pro/main/scripts/install-mac-stable.sh -o \"\$p\"; /bin/bash \"\$p\" electron'", "powershell.exe -NoProfile -Command \"& ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing 'https://raw.githubusercontent.com/trisanghy/open-iptv-pro/main/scripts/install-windows-stable.ps1').Content)) -Edition electron\""),
            MobileCreditsApp("Keep Screen On", "keep-screen-on-apps-schedule", "Quản lý màn hình và lịch trình", "Screen and schedule management", "https://trisanghy.github.io/projects/open-awake/", "/bin/bash -c 'set -e; p=\$(mktemp); trap \"rm -f \\\"\$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/keep-screen-on-apps-schedule/main/scripts/INSTALL_MAC_STABLE.sh -o \"\$p\"; /bin/bash \"\$p\"'", "powershell.exe -NoProfile -Command \"& ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing 'https://raw.githubusercontent.com/trisanghy/keep-screen-on-apps-schedule/main/scripts/INSTALL_WINDOWS_STABLE.ps1').Content))\""),
            MobileCreditsApp("UE BOOM Control", "ue-boom-control", "Quản lý và điều khiển loa", "Speaker control", "https://trisanghy.github.io/ue/", "/bin/bash -c 'set -e; p=\$(mktemp); trap \"rm -f \\\"\$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/ue-boom-control/main/ue-boom-control/scripts/install-mac-stable.sh -o \"\$p\"; /bin/bash \"\$p\"'", null),
            MobileCreditsApp("Open Clipboard Pro", "open-clipboard-pro", "Lịch sử và đồng bộ clipboard", "Clipboard history and sync", "https://trisanghy.github.io/projects/open-clipboard-pro/", "/bin/bash -c 'set -e; p=\$(mktemp); trap \"rm -f \\\"\$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/open-clipboard-pro/main/install/macos.sh -o \"\$p\"; /bin/bash \"\$p\" --stable'", "powershell.exe -NoProfile -Command \"& ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing 'https://raw.githubusercontent.com/trisanghy/open-clipboard-pro/main/install/windows.ps1').Content))\"")
        )
        val root=column()
        val content=column().apply{visibility=View.GONE}
        val title=t("Credits & Khám phá ứng dụng","Credits & Discover apps")
        val details=mutableListOf<LinearLayout>()
        val headers=mutableListOf<Button>()
        var selected=-1
        fun header(text:String,action:()->Unit)=button(text,false,action).apply{
            gravity=Gravity.CENTER_VERTICAL or Gravity.START;setPadding(dp(12),dp(10),dp(12),dp(10))
            background=android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x22ffffff),bg(0x18ffffff,10),null)
            this.text=text
        }
        fun link(parent:LinearLayout,text:String,url:String){parent.addBlock(button(text){openProjectLink(url)},4)}
        fun closeApps(){selected=-1;details.forEach{it.visibility=View.GONE};headers.forEachIndexed{i,b->b.text=apps[i].name+"  ›"}}
        val top=header(title+"  ›"){
            val open=content.visibility!=View.VISIBLE
            content.visibility=if(open)View.VISIBLE else View.GONE
            (root.getChildAt(0) as Button).text=title+if(open)"  ⌄" else "  ›"
            if(!open)closeApps()
        }
        root.addBlock(top,4);root.addBlock(content,6)
        content.addBlock(label("Developed by Trisanghy",12f,0xffb6c7ca.toInt()),4)
        link(content,"GitHub","https://github.com/trisanghy")
        link(content,t("Trang chủ","Homepage"),"https://trisanghy.github.io/")
        apps.forEachIndexed{i,app->
            val detail=column().apply{visibility=View.GONE;setPadding(dp(8),dp(4),dp(8),dp(8))}
            val head=header(app.name+"  ›"){
                val open=selected!=i;closeApps()
                if(open){selected=i;detail.visibility=View.VISIBLE;headers[i].text=app.name+"  ⌄"}
            }
            headers.add(head);details.add(detail);content.addBlock(head,8);content.addBlock(detail,0)
            detail.addBlock(label(t(app.vi,app.en),12f,0xffb6c7ca.toInt()),4)
            link(detail,"GitHub","https://github.com/trisanghy/"+app.repo)
            link(detail,t("Trang chủ","Homepage"),app.home)
            link(detail,"GitHub Releases","https://github.com/trisanghy/"+app.repo+"/releases")
            if(app.repo=="open-iptv-pro")link(detail,t("Mở bản Web trên điện thoại","Open mobile Web player"),"https://trisanghy.github.io/open-iptv-pro/")
            if(app.repo=="ue-boom-control"||app.repo=="open-iptv-pro"){
                link(detail,t("Hướng dẫn cài đặt Android / iOS","Android / iOS installation guide"),"https://github.com/trisanghy/"+app.repo+"/blob/main/"+(if(app.repo=="ue-boom-control")"README.md" else "docs/MOBILE_ANDROID_IOS.md"))
                detail.addBlock(label(if(app.repo=="ue-boom-control")t("Android 8+: mở Releases, chọn APK Stable phù hợp, tải và mở file. Chỉ cho phép nguồn tải chính thức nếu hệ thống yêu cầu, rồi làm theo hướng dẫn.","Android 8+: open Releases, choose the compatible Stable APK, download and open it. Allow the official download source only if prompted, then follow system instructions.") else t("Android: bản Mobile là Beta, APK debug; xem hướng dẫn để tải và kiểm tra đúng gói. Hoặc mở bản Web không cần cài.","Android: Mobile is a Beta with a debug APK. Follow the guide to download and verify the correct package, or use the Web player."),12f,0xffb6c7ca.toInt()),6)
                detail.addBlock(label(t("iPhone / iPad: IPA phát hành là gói chưa ký, không cài trực tiếp bằng cách mở file. Cần ký và provisioning hợp lệ theo hướng dẫn. Không chạy lệnh Terminal hoặc PowerShell trên điện thoại.","iPhone / iPad: the published IPA is unsigned and cannot be installed just by opening the file. Follow the guide for valid signing and provisioning. Do not run Terminal or PowerShell commands on a phone."),12f,0xffb6c7ca.toInt()),6)
            }
            for((platform,command) in listOf("macOS" to app.mac,"Windows" to app.win)){
                detail.addBlock(label(platform+" · Stable",13f,Color.WHITE,true),10)
                if(command==null){detail.addBlock(label(t("Chưa có lệnh cài cho nền tảng này","No installation command for this platform"),12f,0xffb6c7ca.toInt()),4);continue}
                detail.addBlock(button(t("Sao chép lệnh","Copy command")){
                    runCatching{
                        val clipboard=getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Install command",command))
                    }.onSuccess{feedback(t("Đã sao chép lệnh","Command copied"))}.onFailure{feedback(t("Không sao chép được","Copy failed"))}
                },4)
                detail.addBlock(label(if(platform=="macOS")t("Trên máy Mac: mở Terminal bằng ⌘ + Space. Gửi lệnh đã sao chép sang Mac, dán bằng ⌘ + V, nhấn Return và làm theo thông báo.","On your Mac: open Terminal with ⌘ + Space. Transfer the copied command to your Mac, paste with ⌘ + V, press Return and follow the prompts.") else t("Trên PC: mở Start và tìm Windows PowerShell. Gửi lệnh đã sao chép sang PC, dán bằng Ctrl + V, nhấn Enter và làm theo thông báo.","On your PC: open Start and search for Windows PowerShell. Transfer the copied command to your PC, paste with Ctrl + V, press Enter and follow the prompts."),12f,0xffb6c7ca.toInt()),4)
            }
        }
        return root
    }

    private fun settings(scrollOffset:Int=0){
        stopMagic()
        val box=column().apply{setPadding(dp(14),0,dp(14),dp(14))}
        val scroll=ScrollView(this).apply{addView(box);isVerticalScrollBarEnabled=false}
        val language=settingsSection(box,"Ngôn ngữ ứng dụng")
        settingAction(language,"Ngôn ngữ",UiLanguage.choices.first{it.first==languageCode()}.second){languageMenu()}
        val connection=settingsSection(box,"Kết nối")
        settingAction(connection,"Chọn loa",if(classic!=null)displayName() else "Chưa chọn loa"){choose()}
        settingAction(connection,"Các mẫu loa","Danh sách 12 nhóm có hình minh họa"){labSpeakerCatalog()}
        settingAction(connection,"Kết nối lại loa","Sau khi chuyển loa sang máy khác"){wakeReconnectMenu()}
        settingAction(connection,"Khôi phục kết nối điều khiển","EQ, Magic, đọc pin, âm báo không phản hồi"){rfcommRecoveryMenu()}
        val detected=classic?.address?.let{labCachedCode(it)}?.let{LabIdentity.lookup(it)}
        settingAction(connection,"Thông tin loa",detected?.let{it.model+" · "+it.color} ?: "Chưa nhận diện"){labIdentityMenu()}
        if(classic!=null)settingAction(connection,"Đổi tên loa",classic?.address?.let{labCachedName(it)} ?: displayName()){labRename()}
        val display=settingsSection(box,"Giao diện loa")
        settingAction(display,"Mẫu loa",finish.name,"Đổi giao diện loa"){appearance()}
        if(detected!=null)settingAction(display,"Ảnh theo màu loa",if(labAutoColor())"Đang sử dụng · "+detected.color else "Đổi theo "+detected.color){labSetAutoAppearance(!labAutoColor());val old=settingsDialog;if(old?.isShowing==true){val offset=settingsScroll?.scrollY ?: 0;old.dismiss();settings(offset)}}
        settingAction(display,"Kích thước hình loa","$speakerPercent%"){
            showChoices("Kích thước hình loa","Giữ nguyên tỷ lệ ảnh, tự lưu lựa chọn.",sizeOptions.map{percent->Choice("$percent%",selected=percent==speakerPercent){prefs.edit().putInt("speakerImagePercent",percent).apply();render()}})
        }
        settingToggle(display,"Full màn hoàn toàn","hideSystemBars",false,"Ẩn thanh trạng thái và điều hướng"){applyFullscreen()}
        settingToggle(display,"Rung khi ấn","tapHaptic",true)
        settingToggle(display,"Spectrum (thử nghiệm)","audioSpectrum",false,"48 dải tần · 22 hiệu ứng mượt · RGB"){enabled->
            if(enabled && checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),45)
            else{render()}
        }
        settingAction(display,"Nguồn Spectrum",when(prefs.getString("spectrumSource","auto")){"mic"->"Micro môi trường";"visualizer"->"Visualizer";else->"Tự động"}){
            showChoices("Nguồn Spectrum","Không cần quyền ghi màn hình. Micro có thể nhận tiếng môi trường.",listOf(
                Choice("Tự động","Ưu tiên Visualizer, dự phòng micro"){stopMusicMotion();prefs.edit().putString("spectrumSource","auto").apply()},
                Choice("Micro môi trường","Chỉ quyền micro"){chooseSpectrumMic()},
                Choice("Visualizer","Âm thanh hệ thống nếu thiết bị hỗ trợ"){stopMusicMotion();prefs.edit().putString("spectrumSource","visualizer").apply()}
            ))
        }
        settingAction(display,"Chẩn đoán Spectrum","Kiểm tra quyền và tín hiệu thật"){spectrumDiagnostic()}
        val spectrumStyleRow=choiceRow(Choice("Kiểu hiệu ứng spectrum",SpectrumView.styles[spectrumEffect()]){})
        display.addBlock(spectrumStyleRow,5)
        spectrumStyleRow.setOnClickListener{
            tapHaptic(spectrumStyleRow)
            spectrumGallery{index->
                prefs.edit().putInt("spectrumEffect",index).apply()
                (spectrumStyleRow.getChildAt(1) as? TextView)?.text=ui(SpectrumView.styles[index])
                render()
            }
        }
        settingToggle(display,"Nền ảnh cover","coverBackground",true,"Làm mờ ảnh bìa đang phát; tắt để dùng màu loa"){applyCoverBackdrop();updateTrackTint(mediaSnapshot.tint)}
        settingToggle(display,"Đổi vị trí micro và nguồn","swapMainButtons",false){render()}
        settingAction(display,"Kích thước nút nguồn và micro","90–120%"){
            showChoices("Kích thước nút",choices=listOf(90,100,110,120).map{v->Choice("$v%",selected=prefs.getInt("controlScale",100)==v){prefs.edit().putInt("controlScale",v).apply();render()}})
        }
        val speaker=settingsSection(box,"Điều khiển loa")
        settingAction(speaker,"Giao thức và EQ (LAB)","Nhận diện phần cứng · EQ · Standby · PartyUp"){labUniversalMenu()}
        settingAction(speaker,"Ngôn ngữ loa",labLanguageLabel()){classic?.let{labLanguageMenu(it)} ?: feedback("Kết nối loa trước.")}
        settingAction(speaker,"Magic Button (thử nghiệm)",magicAction().label){magicMenu()}
        settingAction(speaker,"Spotify · 4 preset","Lưu preset và gán Magic"){classic?.let{labSpotifyMenu(it)} ?: feedback("Kết nối loa trước.")}
        musicLedSwitch(speaker)
        settingAction(speaker,"Nghe lệnh Bluetooth và sao chép log","HCI · lọc EQ, Magic, ngôn ngữ, PartyUp của loa đang chọn"){labHciMenu()}
        settingToggle(speaker,"Loa báo khi pin yếu","voiceLowBattery",false)
        settingAction(speaker,"Tự tắt khi ngừng nhạc","Chỉ khi ứng dụng đang mở"){
            showChoices("Tự tắt khi ngừng nhạc","Cần quyền đọc nhạc và trạng thái dừng xác định.",listOf(0,5,15,30,60).map{v->Choice(if(v==0)"Không tự tắt" else "$v phút",selected=prefs.getInt("idleMinutes",0)==v){prefs.edit().putInt("idleMinutes",v).apply();idleSince=0}})
        }
        settingAction(speaker,"Cho phép lịch chạy nền","Pin và lịch báo thức Android"){
            showChoices("Quyền chạy nền","Android vẫn có thể dừng ứng dụng khi bị buộc dừng hoặc giới hạn bởi hãng điện thoại.",listOf(
                Choice("Bỏ tối ưu hóa pin"){runCatching{startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,android.net.Uri.parse("package:"+packageName)))}.onFailure{startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}},
                Choice("Cho phép báo thức chính xác"){if(Build.VERSION.SDK_INT>=31)runCatching{startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,android.net.Uri.parse("package:"+packageName)))} else feedback("Android đã hỗ trợ báo thức chính xác.")}
            ))
        }
        settingAction(speaker,"Điều khiển nhanh","Widget và Quick Settings"){quickControlsSettings()}
        settingAction(speaker,"Loa đọc pin"){speakerCommand("Loa đọc pin",Protocol.announceBattery)}
        val soundRow=settingAction(speaker,"Âm báo loa",soundSettingText()){
            classic?.let{soundMenu(it)} ?: feedback("Kết nối loa trước.")
        } as LinearLayout
        settingsSoundLabel=soundRow.getChildAt(1) as? TextView
        val media=settingsSection(box,"Âm thanh và nhạc")
        settingAction(media,"Quyền đọc bài hát",if(mediaAccessGranted())"Đã cấp quyền" else "Chưa cấp quyền"){if(mediaAccessGranted())updateMedia() else showMediaPermissionGuide()}
        settingAction(media,"Thông tin ứng dụng","Kiểm tra cài đặt bị hạn chế nếu Android chặn quyền"){openOwnAppInfo()}
        val cast=settingsSection(box,"BOOM Cast (LAB)")
        settingAction(cast,"Test LAN","Nhận PCM qua mạng nội bộ"){labOpenCast("lan")}
        settingAction(cast,"Test WebRTC","Nhận nhạc Internet · ICE / TURN"){labOpenCast("rtc")}
        val tests=settingsSection(box,"Kiểm thử chức năng")
        val testAddress=classic?.address
        if(testAddress!=null)labUploadControls(tests,testAddress)
        else{
            tests.addBlock(label("Chọn loa để bắt đầu kiểm thử.",12f,0xffb6c7ca.toInt()),4)
            val remove=button("Xóa mã GitHub"){labDeleteGitToken()}
            remove.isEnabled=!prefs.getString("lab.git.token","").isNullOrBlank()
            tests.addBlock(remove,4)
        }
        val credits=settingsSection(box,"Giới thiệu")
        credits.addBlock(mobileEcosystemCredits(),6)
        credits.addBlock(label("BOOM Control LAB  •  "+packageManager.getPackageInfo(packageName,0).versionName,16f,Color.WHITE,true),6)
        credits.addBlock(label("Phát triển bởi Nguyễn Trí Sang · trisanghy",12f,0xffb6c7ca.toInt()),4)
        credits.addBlock(label("Ứng dụng độc lập điều khiển loa Ultimate Ears. Không phải ứng dụng chính thức của Logitech.",11f,0xffb6c7ca.toInt()),4)
        settingAction(credits,"Kiểm tra và tải bản cập nhật",updateStatus+" · Kênh LAB"){checkRelease(true)}
        settingAction(credits,"Nhập ảnh chính hãng","Nhập từ APK 7.22.0.355"){labPickApk()}
        settingAction(credits,"Liên kết dự án","Website · GitHub · Đóng góp · Chia sẻ"){
            showChoices("Liên kết dự án",choices=listOf(
                Choice("Website","trisanghy.github.io"){openProjectLink("https://trisanghy.github.io/")},
                Choice("GitHub","Mã nguồn dự án"){openProjectLink("https://github.com/trisanghy/ue-boom-control")},
                Choice("Đóng góp / Pull request"){openProjectLink("https://github.com/trisanghy/ue-boom-control/pulls")},
                Choice("Chia sẻ ứng dụng"){
                    val intent=Intent(Intent.ACTION_SEND).apply{type="text/plain";putExtra(Intent.EXTRA_TEXT,"BOOM Control — https://github.com/trisanghy/ue-boom-control")}
                    startActivity(Intent.createChooser(intent,"Chia sẻ BOOM Control"))
                }
            ))
        }
        val dialog=AlertDialog.Builder(this).setTitle(ui("Cài đặt")).setView(scroll).setPositiveButton(ui("Xong"),null).create()
        settingsDialog=dialog;settingsScroll=scroll
        showThemedDialog(dialog){if(settingsDialog===dialog){settingsDialog=null;settingsScroll=null;settingsScheduleRow=null;settingsSoundLabel=null}}
        soundPollAt=0L
        scroll.post{scroll.scrollTo(0,scrollOffset);pollSoundSetting()}
    }
    private val themedDialogs=mutableSetOf<AlertDialog>()
    private val compactDialogs=mutableSetOf<AlertDialog>()
    private fun updateDialogBlur(){
        // Dialog background uses the baked artwork; avoid live full-window GPU blur.
        if(Build.VERSION.SDK_INT>=31 && ::backdropRoot.isInitialized)backdropRoot.setRenderEffect(null)
    }
    private fun showThemedDialog(dialog:AlertDialog,compact:Boolean=false,onDismiss:()->Unit={}){
        if(destroyed)return
        themedDialogs.add(dialog);if(compact)compactDialogs.add(dialog);updateDialogBlur()
        dialog.setOnDismissListener{themedDialogs.remove(dialog);compactDialogs.remove(dialog);updateDialogBlur();onDismiss()}
        dialog.show()
        val w=dialog.window ?: return
        labApplyScreenPolicy(w,labKeepScreenOn())
        w.setGravity(Gravity.CENTER)
        w.setLayout(minOf((resources.displayMetrics.widthPixels*(if(compact)0.86f else 0.92f)).toInt(),dp(if(compact)360 else 480)),-2)
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.setDimAmount(if(themedDialogs.size>1)0.08f else 0.18f)
        applyDialogTheme(dialog)
    }
    private fun refreshDialogTheme(){themedDialogs.toList().filter{it.isShowing}.forEach{applyDialogTheme(it)}}
    private fun applyDialogTheme(dialog:AlertDialog){
        val w=dialog.window ?: return
        val fabric=lastTrackTint?.let{mix(themeFabric,it,0.35f)} ?: themeFabric
        val cap=lastTrackTint?.let{mix(themeCap,it,0.20f)} ?: themeCap
        val shape=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(mix(fabric,0xff263139.toInt(),0.78f),mix(cap,0xff20272d.toInt(),0.84f))).apply{cornerRadius=dp(24).toFloat();setStroke(dp(1),translucent(accent,0.28f))}
        // Keep the dialog visually soft using only the pre-blurred speaker artwork; never stretch a sharp cover.
        val current=(backdropBitmap.takeIf{backdropKey==finish.id} ?: artworkCache.get(finish.id+"-backdrop"))?.takeUnless{it.isRecycled}
        val clipped=if(current==null || dialog in compactDialogs)shape else android.graphics.drawable.LayerDrawable(arrayOf(shape,android.graphics.drawable.BitmapDrawable(resources,current).apply{gravity=Gravity.FILL;alpha=26}))
        w.setBackgroundDrawable(clipped)
        w.decorView.outlineProvider=object:ViewOutlineProvider(){override fun getOutline(view:View,outline:Outline){outline.setRoundRect(0,0,view.width,view.height,dp(24).toFloat())}}
        w.decorView.clipToOutline=true
        if(dialog is android.app.DatePickerDialog || dialog is android.app.TimePickerDialog){dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.text=ui("Xong");dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.text=ui("Hủy")}
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(accent)
    }
    override fun onDestroy(){
        stopConnectionObservation()
        labControlStressStop()
        foreground=false;cancelWakeProbe();main.removeCallbacks(labBackgroundPoll);prefs.unregisterOnSharedPreferenceChangeListener(labModeListener);LabBackgroundService.end(this,classic?.address);labRefreshScreenPolicy()
        labProbeStop()
        stopMagic()
        updateCancellation?.cancel()
        destroyed=true;labVoiceStop?.invoke();labVoiceWorker.shutdownNow();ScheduleService.uiForeground=false;ScheduleService.uiBusy=busy || gattBusy || liveVolume;Handler(Looper.getMainLooper()).postDelayed({if(!ScheduleService.uiForeground)ScheduleService.uiBusy=false},1500);stopMusicMotion();themedDialogs.toList().forEach{it.dismiss()};themedDialogs.clear();micMonitor.stop();originalArtwork.close();main.removeCallbacks(batteryPoll);main.removeCallbacks(liveStart);runCatching{audio.unregisterAudioDeviceCallback(routeCallback)};if(a2dpReceiverRegistered)runCatching{unregisterReceiver(a2dpReceiver)};a2dpProfile?.let{runCatching{adapter?.closeProfileProxy(BluetoothProfile.A2DP,it)}};a2dpProfile=null;artworkWorker.shutdownNow();mediaWorker.shutdownNow();mediaCommands.shutdownNow();maintenanceWorker.shutdownNow();labUploadWorker.shutdownNow();batteryWorker.execute{batteryHistory.close()};batteryWorker.shutdown();artworkCache.evictAll();stopScan();closeGatt();try{socket?.close()}catch(_:Exception){};worker.shutdownNow();timer.shutdownNow();main.removeCallbacksAndMessages(null);super.onDestroy()
    }
    private fun appearance(){
        val scroll=ScrollView(this)
        val grid=column().apply{setPadding(dp(12),dp(8),dp(12),dp(12))}
        scroll.addView(grid)
        val dialog=AlertDialog.Builder(this).setTitle(ui("20 giao diện loa")).setView(scroll).setNegativeButton(ui("Xong"),null).create()
        val thumbnails=mutableListOf<Pair<String,ImageView>>()
        for(group in (finishes.drop(10)+finishes.take(10)).chunked(3)){
            val line=row()
            for(item in group){
                val chosen=item.id==finish.id
                val tile=column().apply{
                    setPadding(dp(6),dp(8),dp(6),dp(8))
                    background=GradientDrawable().apply{
                        setColor(mix(item.fabric,0xff17282d.toInt(),0.68f))
                        cornerRadius=dp(16).toFloat()
                        setStroke(dp(if(chosen)2 else 1),if(chosen)Color.WHITE else 0xff3c4548.toInt())
                    }
                    contentDescription=item.name+(if(chosen)" — Đã chọn" else "")
                    isClickable=true
                    setOnClickListener{
                        finishId=item.id
                        prefs.edit().putString("speakerFinishID",finishId).apply()
                        classic?.address?.let{address->prefs.edit().putString("lab.appearanceChoice."+address,"keep").putString("lab.finish."+address,finishId).apply()}
                        dialog.dismiss()
                        render();refreshDialogTheme()
                        val previous=settingsDialog
                        if(previous?.isShowing==true){val offset=settingsScroll?.scrollY ?: 0;previous.dismiss();settings(offset)}
                    }
                }
        val thumb=ImageView(this).apply{setImageBitmap(speakerBitmap(item.id,true));scaleType=ImageView.ScaleType.FIT_CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
                thumbnails.add(item.id to thumb);tile.addView(thumb,LinearLayout.LayoutParams(-1,dp(104)));installPressFeedback(tile)
                tile.addView(label((if(chosen)"✓ " else "")+item.name,12f,Color.WHITE,true).apply{gravity=Gravity.CENTER;minLines=2;maxLines=2})
                line.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(4),dp(4),dp(4),dp(4))})
            }
            repeat(3-group.size){line.addView(View(this),LinearLayout.LayoutParams(0,1,1f).apply{setMargins(dp(4),0,dp(4),0)})}
            grid.addView(line,LinearLayout.LayoutParams(-1,-2))
        }
        showThemedDialog(dialog)
        artworkWorker.execute{
            for((id,view) in thumbnails){
                if(Thread.currentThread().isInterrupted)break
                val bitmap=loadAsset(id,"-thumb");bitmap?.prepareToDraw()
                main.post{if(!destroyed && dialog.isShowing && view.isAttachedToWindow)view.setImageBitmap(bitmap)}
            }
        }
    }
}
