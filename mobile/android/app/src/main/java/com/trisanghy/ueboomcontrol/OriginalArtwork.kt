package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.Future
import org.json.JSONArray

/** Mac-style selected original, exact revision, verified bytes, one retained PNG. */
internal class OriginalArtwork(private val context:Context){
    private data class Entry(val id:String,val width:Int,val height:Int,val bytes:Int,val hash:String)
    private val entries by lazy{
        val data=JSONArray(context.assets.open("speakers/catalog.json").bufferedReader().use{it.readText()})
        (0 until data.length()).map{val o=data.getJSONObject(it);Entry(o.getString("id"),o.getInt("originalWidth"),o.getInt("originalHeight"),o.getInt("originalBytes"),o.getString("originalSha256"))}.associateBy{it.id}
    }
    private val revision by lazy{context.assets.open("speakers/artwork-revision.txt").bufferedReader().use{it.readText().trim()}}
    private val directory=File(context.filesDir,"selected-artwork")
    private val worker=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private var task:Future<*>?=null
    @Volatile private var connection:HttpURLConnection?=null
    @Volatile private var generation=0
    private var selected=""
    private var image:Bitmap?=null
    private var failure=false
    private var forceDownload=false
    private var retryAfter=0L
    private var closed=false
    fun current(id:String):Bitmap?=if(selected==id)image else null
    fun description(id:String):String=current(id)?.let{"${it.width} × ${it.height} px (PNG gốc)"} ?: if(selected==id && failure)"Dùng ảnh dự phòng; tải lại khi có mạng" else "Đang tải ảnh gốc nếu cần"
    fun retry(id:String){if(selected==id){generation++;task?.cancel(true);task=null;failure=false;forceDownload=true;retryAfter=0}}
    fun load(id:String,deliver:(Bitmap)->Unit){
        if(closed)return
        val entry=entries[id] ?: return
        if(selected==id && (task!=null || (image!=null && !forceDownload)))return
        if(selected!=id){generation++;task?.cancel(true);task=null;selected=id;image=null;failure=false;forceDownload=false;retryAfter=0}
        if(failure && android.os.SystemClock.elapsedRealtime()<retryAfter)return
        val bypass=forceDownload;forceDownload=false
        val token=++generation
        task=worker.submit{
            val result=runCatching{
                require(entry.bytes in 1..32*1024*1024 && entry.width in 100..8192 && entry.height in 250..8192 && entry.width.toLong()*entry.height<=33554432)
                directory.mkdirs()
                val file=File(directory,"$revision-$id.png")
                val atomic=AtomicFile(file)
                val existing=runCatching{if(!bypass)atomic.readFully() else null}.getOrNull()
                val original=if(existing!=null && valid(existing,entry))existing else download(entry,token)
                check(valid(original,entry)){"PNG hash mismatch"}
                val bitmap=BitmapFactory.decodeByteArray(original,0,original.size,BitmapFactory.Options().apply{inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888}) ?: throw IOException("PNG decode failed")
                bitmap.prepareToDraw()
                check(bitmap.width==entry.width && bitmap.height==entry.height)
                if(Thread.currentThread().isInterrupted || generation!=token)return@submit
                main.post{
                    if(closed || generation!=token || selected!=id)return@post
                    image=bitmap;task=null;failure=false;deliver(bitmap)
                    // File IO stays on the artwork executor, not the UI or Bluetooth worker.
                    worker.submit{
                        if(generation==token){
                            runCatching{
                                val stream=atomic.startWrite()
                                try{stream.write(original);atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}
                                if(generation==token)directory.listFiles()?.filter{it!=file && it.extension=="png"}?.forEach{it.delete()}
                            }
                        }
                    }
                }
            }
            if(result.isFailure)main.post{if(!closed && generation==token){task=null;failure=true;retryAfter=android.os.SystemClock.elapsedRealtime()+60000}}
        }
    }
    private fun valid(bytes:ByteArray,e:Entry):Boolean{
        if(bytes.size!=e.bytes || bytes.size<8 || !bytes.copyOfRange(0,8).contentEquals(byteArrayOf(-119,80,78,71,13,10,26,10)))return false
        val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
        return hash==e.hash
    }
    private fun download(e:Entry,token:Int):ByteArray{
        val url=URL("https://raw.githubusercontent.com/trisanghy/ue-boom-control/artwork-$revision/ue-boom-control/assets/approved/v1/full/${e.id}.png")
        val c=url.openConnection() as HttpURLConnection
        connection=c
        try{
            c.connectTimeout=15000;c.readTimeout=20000;c.useCaches=false
            c.setRequestProperty("User-Agent","UEBoomControl/approved-art-v1")
            c.setRequestProperty("Cache-Control","no-cache")
            if(c.responseCode !in 200..299)throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use{input->
                val out=java.io.ByteArrayOutputStream(e.bytes);val buffer=ByteArray(16384)
                while(true){if(generation!=token || Thread.currentThread().isInterrupted)throw IOException("Cancelled");val n=input.read(buffer);if(n<0)break;if(out.size()+n>e.bytes)throw IOException("Unexpected image size");out.write(buffer,0,n)}
                out.toByteArray()
            }
        }finally{if(connection===c)connection=null;c.disconnect()}
    }
    fun close(){closed=true;generation++;task?.cancel(true);connection?.disconnect();main.removeCallbacksAndMessages(null);worker.shutdownNow();image=null}
}
