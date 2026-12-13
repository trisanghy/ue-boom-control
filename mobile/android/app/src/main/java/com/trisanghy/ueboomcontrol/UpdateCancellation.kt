package com.trisanghy.ueboomcontrol

import java.io.InterruptedIOException
import java.net.HttpURLConnection

/** One update attempt. Mark cancellation synchronously; close the network off the UI thread. */
internal class UpdateCancellation {
    @Volatile var cancelled=false
        private set
    private var active:HttpURLConnection?=null

    fun check(){
        if(cancelled || Thread.currentThread().isInterrupted)throw InterruptedIOException("Đã hủy cập nhật")
    }
    @Synchronized fun track(connection:HttpURLConnection):HttpURLConnection{
        check()
        active=connection
        return connection
    }
    @Synchronized fun release(connection:HttpURLConnection){
        if(active===connection)active=null
    }
    fun cancel(){
        val connection=synchronized(this){
            if(cancelled)return
            cancelled=true
            active
        }
        if(connection!=null)Thread({runCatching{connection.disconnect()}},"BOOM-update-cancel").apply{isDaemon=true}.start()
    }
}
