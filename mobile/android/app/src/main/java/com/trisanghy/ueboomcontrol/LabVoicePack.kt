package com.trisanghy.ueboomcontrol

import java.io.File
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

/** One optional offline voice pack, separate from APK and speaker firmware. */
internal class LabVoicePack(private val root:File){
    companion object{
        const val tag="voice-vi-female-v3"
        const val asset="boom-voice-vi-female-v3.zip"
        private const val maxZip=32L*1024*1024
        private const val maxClip=512L*1024
        fun filename(percent:Int):String?=if(percent in 0..100)String.format(Locale.US,"%03d.wav",percent) else null
    }
    private val folder=File(root,"voice-vi-female-v3")
    private val previousFolders=listOf(File(root,"voice-vi-female-v2"),File(root,"voice-vi-female-v1"))
    private val stage=File(root,"voice-vi-female-staging")
    private val temp=File(root,"voice-vi-female-download.zip")
    private val names=(0..100).map{filename(it)!!}.toSet()
    private fun complete(dir:File)=dir.isDirectory && names.all{File(dir,it).let{f->f.isFile && f.length() in 44..maxClip}}
    private fun installed()=(listOf(folder)+previousFolders).firstOrNull{complete(it)}
    fun ready()=installed()!=null
    fun clip(percent:Int):File?=filename(percent)?.let{name->installed()?.let{File(it,name)}}?.takeIf{it.isFile && it.length() in 44..maxClip}
    private fun removeOld()=previousFolders.map{it.deleteRecursively()}.all{it}
    @Synchronized fun remove():Boolean=(listOf(folder,stage,temp)+previousFolders).map{it.deleteRecursively()}.all{it}
    private fun fetch(name:String,max:Long,sink:(java.io.InputStream)->Unit){
        var address=URL("https://github.com/trisanghy/ue-boom-control/releases/download/"+tag+"/"+name)
        repeat(6){
            require(address.protocol=="https")
            val host=address.host.lowercase(Locale.US)
            require(host=="github.com" || host.endsWith(".githubusercontent.com")){"Máy chủ tải không hợp lệ"}
            val connection=address.openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects=false
            connection.connectTimeout=15000;connection.readTimeout=25000
            try{
                val code=connection.responseCode
                if(code in 300..399){
                    address=URL(address,connection.getHeaderField("Location") ?: throw IOException("Thiếu địa chỉ tải"))
                }else{
                    if(code!=200)throw IOException("GitHub HTTP "+code)
                    if(connection.contentLengthLong>max)throw IOException("Gói tải quá lớn")
                    connection.inputStream.use(sink)
                    return
                }
            }finally{connection.disconnect()}
        }
        throw IOException("Quá nhiều chuyển hướng")
    }
    private fun copyLimited(input:java.io.InputStream,out:java.io.OutputStream,max:Long){
        val buf=ByteArray(8192);var total=0L
        while(true){
            val count=input.read(buf)
            if(count<0)break
            total+=count
            if(total>max)throw IOException("Gói tải vượt giới hạn")
            out.write(buf,0,count)
        }
    }
    @Synchronized fun install(){
        if(complete(folder)){check(removeOld());return}
        stage.deleteRecursively();temp.delete()
        try{
            val digest=java.io.ByteArrayOutputStream()
            fetch(asset+".sha256",256){copyLimited(it,digest,256)}
            val expected=digest.toString("UTF-8").trim().split(Regex("\\s+")).first().lowercase(Locale.US)
            require(expected.matches(Regex("[0-9a-f]{64}"))){"Mã kiểm tra gói không hợp lệ"}
            fetch(asset,maxZip){input->temp.outputStream().use{copyLimited(input,it,maxZip)}}
            val sha=MessageDigest.getInstance("SHA-256")
            temp.inputStream().use{input->val buf=ByteArray(8192);while(true){val n=input.read(buf);if(n<0)break;sha.update(buf,0,n)}}
            require(sha.digest().joinToString(""){String.format(Locale.US,"%02x",it.toInt() and 255)}==expected){"Gói giọng nói sai SHA-256"}
            check(stage.mkdirs()){"Không tạo được thư mục giọng nói"}
            ZipFile(temp).use{zip->
                val entries=zip.entries().toList()
                require(entries.size==names.size && entries.map{it.name}.toSet()==names && entries.none{it.isDirectory}){"Gói cần đúng 101 đoạn đọc"}
                for(entry in entries){
                    require(entry.size in 44..maxClip)
                    val dest=File(stage,entry.name)
                    zip.getInputStream(entry).use{input->dest.outputStream().use{copyLimited(input,it,maxClip)}}
                    dest.inputStream().use{input->
                        val header=ByteArray(12)
                        require(input.read(header)==12 && String(header,0,4,Charsets.US_ASCII)=="RIFF" &&
                            String(header,8,4,Charsets.US_ASCII)=="WAVE"){"Định dạng WAV không hợp lệ"}
                    }
                }
            }
            if(folder.exists() && !folder.deleteRecursively())throw IOException("Không xóa được gói lỗi")
            check(stage.renameTo(folder) && complete(folder)){"Không lưu được gói giọng nói"}
            check(removeOld()){"Không xóa được gói giọng cũ"}
        }finally{stage.deleteRecursively();temp.delete()}
    }
}
