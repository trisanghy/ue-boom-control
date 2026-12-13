package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.Future
import org.json.JSONArray

/** Exact verified bundled PNG; only the selected full-resolution bitmap is retained. */
internal class OriginalArtwork(private val context:Context){
    private data class Entry(val id:String,val width:Int,val height:Int,val bytes:Int,val hash:String)
    private val entries by lazy{
        val data=JSONArray(context.assets.open("speakers/catalog.json").bufferedReader().use{it.readText()})
        (0 until data.length()).map{val o=data.getJSONObject(it);Entry(o.getString("id"),o.getInt("originalWidth"),o.getInt("originalHeight"),o.getInt("originalBytes"),o.getString("originalSha256"))}.associateBy{it.id}
    }
    private val worker=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private var task:Future<*>?=null
    @Volatile private var generation=0
    private var selected=""
    private var image:Bitmap?=null
    private var failure=false
    private var closed=false
    fun current(id:String):Bitmap?=if(selected==id)image else null
    fun description(id:String):String=current(id)?.let{"${it.width} × ${it.height} px (PNG gốc trong app)"} ?: if(selected==id && failure)"Không đọc được PNG gốc trong app; đang dùng ảnh dự phòng" else "Đang đọc PNG gốc trong app"
    fun retry(id:String){if(selected==id){generation++;task?.cancel(true);task=null;image=null;failure=false}}
    fun load(id:String,deliver:(Bitmap)->Unit){
        if(closed)return
        val entry=entries[id] ?: return
        if(selected==id && (task!=null || image!=null))return
        if(selected!=id){generation++;task?.cancel(true);task=null;selected=id;image=null;failure=false}
        val token=++generation
        task=worker.submit{
            val result=runCatching{
                require(entry.bytes in 1..32*1024*1024 && entry.width in 100..8192 && entry.height in 250..8192 && entry.width.toLong()*entry.height<=33554432)
                val original=context.assets.open("speakers/original/"+entry.id+".png").use{input->
                    val out=java.io.ByteArrayOutputStream(entry.bytes);val buffer=ByteArray(16384)
                    while(true){
                        if(Thread.currentThread().isInterrupted || generation!=token)throw IOException("Cancelled")
                        val n=input.read(buffer);if(n<0)break
                        if(out.size()+n>entry.bytes)throw IOException("Unexpected PNG size")
                        out.write(buffer,0,n)
                    }
                    out.toByteArray()
                }
                check(valid(original,entry)){"PNG hash mismatch"}
                val bitmap=BitmapFactory.decodeByteArray(original,0,original.size,BitmapFactory.Options().apply{inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888}) ?: throw IOException("PNG decode failed")
                check(bitmap.width==entry.width && bitmap.height==entry.height)
                bitmap.prepareToDraw()
                if(Thread.currentThread().isInterrupted || generation!=token)return@submit
                main.post{
                    if(closed || generation!=token || selected!=id)return@post
                    image=bitmap;task=null;failure=false;deliver(bitmap)
                }
            }
            if(result.isFailure)main.post{if(!closed && generation==token){task=null;failure=true}}
        }
    }
    private fun valid(bytes:ByteArray,e:Entry):Boolean{
        if(bytes.size!=e.bytes || bytes.size<8 || !bytes.copyOfRange(0,8).contentEquals(byteArrayOf(-119,80,78,71,13,10,26,10)))return false
        val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
        return hash==e.hash
    }
    fun close(){closed=true;generation++;task?.cancel(true);main.removeCallbacksAndMessages(null);worker.shutdownNow();image=null}
}
