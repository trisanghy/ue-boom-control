package com.trisanghy.ueboomcontrol

import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.view.KeyEvent

/** Pause the currently routed media without changing hardware or stream volume. */
internal object PowerOffMedia {
    fun shouldPause(selected:String?,active:String?,connected:Boolean,playing:Boolean):Boolean =
        !selected.isNullOrBlank() && connected && playing && (active==null || selected.equals(active,true))

    fun pause(context:Context,address:String,preferred:MediaController?=null):Boolean = runCatching {
        val audio=context.getSystemService(AudioManager::class.java)
        val connected=QuickControls.connected(context,address)
        if(!connected)return@runCatching false
        val active=if(Build.VERSION.SDK_INT>=33){
            val attrs=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            runCatching{audio.getAudioDevicesForAttributes(attrs).singleOrNull()?.let{
                if(it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)it.address.takeIf{a->a.isNotBlank()} else "other-output"
            }}.getOrNull()
        }else null
        if(active!=null && !address.equals(active,true))return@runCatching false
        val sessions=runCatching{context.getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(context,BoomMediaListener::class.java))}.getOrDefault(emptyList())
        fun isPlaying(c:MediaController)=runCatching{c.playbackState?.state==PlaybackState.STATE_PLAYING}.getOrDefault(false)
        val controller=preferred?.takeIf{isPlaying(it)} ?: sessions.firstOrNull{isPlaying(it)}
        if(!shouldPause(address,active,connected,controller!=null || audio.isMusicActive))return@runCatching false
        val sent=controller?.let{runCatching{
            if((it.playbackState?.actions ?: 0L) and PlaybackState.ACTION_PAUSE==0L)false
            else{it.transportControls.pause();true}
        }.getOrDefault(false)} ?: false
        if(!sent){
            // Explicit PAUSE, never PLAY_PAUSE: a paused track must not start playing.
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PAUSE))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_MEDIA_PAUSE))
        }
        true
    }.getOrDefault(false)
}
