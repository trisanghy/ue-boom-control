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
    private val prefix="voice-vi-female-v"
    private fun version(name:String)=Regex("^voice-vi-female-v([1-9][0-9]*)$").matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()
    private fun folders()=root.listFiles()?.filter{it.isDirectory && version(it.name)!=null}?.sortedByDescending{version(it.name)} ?: emptyList()
    private data class Release(val tag:String,val asset:String,val bytes:Long,val version:Int)
    private val stage=File(root,"voice-vi-female-staging")
    private val temp=File(root,"voice-vi-female-download.zip")
    private val names=(0..100).map{filename(it)!!}.toSet()
    private fun complete(dir:File)=dir.isDirectory && names.all{File(dir,it).let{f->f.isFile && f.length() in 44..maxClip}}
    private fun installed()=folders().firstOrNull{complete(it)}
    fun ready()=installed()!=null
    fun clip(percent:Int):File?=filename(percent)?.let{name->installed()?.let{File(it,name)}}?.takeIf{it.isFile && it.length() in 44..maxClip}
    private fun removeOld(folder:File)=folders().filter{it!=folder}.map{it.deleteRecursively()}.all{it}
    @Synchronized fun remove():Boolean=(listOf(stage,temp)+folders()).map{it.deleteRecursively()}.all{it}
    private fun latest():Release{
        val candidates=mutableListOf<Release>()
        for(page in 1..10){
            val data=java.io.ByteArrayOutputStream()
            fetchUrl("https://api.github.com/repos/trisanghy/ue-boom-control/releases?per_page=100&page="+page,8L*1024*1024){input,_->copyLimited(input,data,8L*1024*1024)}
            val releases=org.json.JSONArray(data.toString("UTF-8"))
            for(i in 0 until releases.length()){
                val item=releases.getJSONObject(i)
                val tag=item.optString("tag_name")
                val v=version(tag) ?: continue
                if(item.optBoolean("draft"))continue
                val asset="boom-"+tag+".zip"
                val assets=item.optJSONArray("assets") ?: continue
                var bytes=0L;var checksum=false
                for(j in 0 until assets.length()){
                    val a=assets.getJSONObject(j)
                    if(a.optString("name")==asset)bytes=a.optLong("size")
                    if(a.optString("name")==asset+".sha256")checksum=true
                }
                if(checksum && bytes in 1..maxZip)candidates.add(Release(tag,asset,bytes,v))
            }
            if(releases.length()<100 || candidates.isNotEmpty())break
        }
        return candidates.maxByOrNull{it.version} ?: throw IOException("Chưa tìm thấy gói giọng hoàn chỉnh")
    }
    private fun fetch(release:Release,name:String,max:Long,sink:(java.io.InputStream,Long)->Unit)=
        fetchUrl("https://github.com/trisanghy/ue-boom-control/releases/download/"+release.tag+"/"+name,max,sink)
    private fun fetchUrl(url:String,max:Long,sink:(java.io.InputStream,Long)->Unit){
        var address=URL(url)
        repeat(6){
            require(address.protocol=="https")
            val host=address.host.lowercase(Locale.US)
            require(host=="github.com" || host=="api.github.com" || host.endsWith(".githubusercontent.com")){"Máy chủ tải không hợp lệ"}
            val connection=address.openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects=false
            connection.setRequestProperty("User-Agent","UE-BOOM-Control")
            connection.useCaches=false
            connection.connectTimeout=15000;connection.readTimeout=25000
            try{
                val code=connection.responseCode
                if(code in 300..399){
                    address=URL(address,connection.getHeaderField("Location") ?: throw IOException("Thiếu địa chỉ tải"))
                }else{
                    if(code!=200)throw IOException("GitHub HTTP "+code)
                    if(connection.contentLengthLong>max)throw IOException("Gói tải quá lớn")
                    connection.inputStream.use{sink(it,connection.contentLengthLong)}
                    return
                }
            }finally{connection.disconnect()}
        }
        throw IOException("Quá nhiều chuyển hướng")
    }
    private fun copyLimited(input:java.io.InputStream,out:java.io.OutputStream,max:Long,progress:(Long)->Unit={}){
        val buf=ByteArray(8192);var total=0L
        while(true){
            val count=input.read(buf)
            if(count<0)break
            total+=count
            if(total>max)throw IOException("Gói tải vượt giới hạn")
            out.write(buf,0,count);progress(total)
        }
    }
    @Synchronized fun install(progress:(Int)->Unit={}){
        progress(0)
        val release=latest()
        val folder=File(root,release.tag)
        val current=installed()
        if(current!=null && (version(current.name) ?: 0)>release.version){progress(100);return}
        stage.deleteRecursively();temp.delete()
        try{
            val digest=java.io.ByteArrayOutputStream()
            fetch(release,release.asset+".sha256",256){input,_->copyLimited(input,digest,256)}
            val expected=digest.toString("UTF-8").trim().split(Regex("\\s+")).first().lowercase(Locale.US)
            require(expected.matches(Regex("[0-9a-f]{64}"))){"Mã kiểm tra gói không hợp lệ"}
            val stamp=File(folder,".sha256")
            if(complete(folder) && stamp.isFile && stamp.readText().trim()==expected){check(removeOld(folder));progress(100);return}
            fetch(release,release.asset,maxZip){input,_->temp.outputStream().use{out->copyLimited(input,out,maxZip){n->progress((n*95/release.bytes).toInt().coerceIn(0,95))}}}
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
            File(stage,".sha256").writeText(expected)
            val backup=File(root,"voice-vi-female-backup")
            backup.deleteRecursively()
            if(folder.exists())check(folder.renameTo(backup)){"Không sao lưu được gói cũ"}
            if(!stage.renameTo(folder)){
                backup.renameTo(folder)
                throw IOException("Không lưu được gói giọng nói")
            }
            check(complete(folder)){"Gói giọng mới không hoàn chỉnh"}
            backup.deleteRecursively()
            check(removeOld(folder)){"Không xóa được gói giọng cũ"}
            progress(100)
        }finally{stage.deleteRecursively();temp.delete()}
    }
}
