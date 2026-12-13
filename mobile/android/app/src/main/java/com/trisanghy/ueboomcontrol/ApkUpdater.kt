package com.trisanghy.ueboomcontrol

import android.content.Context
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import java.util.zip.ZipInputStream

internal object ApkUpdater{
    private const val repo="https://github.com/trisanghy/ue-boom-control/releases/download/"
    private const val maxBytes=80L*1024*1024
    private const val api="https://api.github.com/repos/trisanghy/ue-boom-control"
    private const val branch="experiment/mobile-ios-android"
    private data class Artifact(val id:Long,val name:String,val version:String,val digest:String?)
    private fun newestArtifact(installed:String,cancellation:UpdateCancellation):Pair<Artifact?,Boolean>{
        val result=JSONObject(text("$api/actions/artifacts?per_page=100",4*1024*1024,cancellation)).getJSONArray("artifacts")
        var best:Artifact?=null
        var available=false
        for(i in 0 until result.length()){
            val item=result.getJSONObject(i)
            if(item.optBoolean("expired",true))continue
            val run=item.optJSONObject("workflow_run") ?: continue
            if(run.optString("head_branch")!=branch)continue
            val name=item.optString("name")
            val candidate=ComfortPolicy.apkVersion("BOOM-Control-"+name.removePrefix("BOOM-Control-Android-")+".apk") ?: continue
            if(name!="BOOM-Control-Android-"+candidate)continue
            val id=item.optLong("id");if(id<=0)continue
            available=true
            if(!ComfortPolicy.newer(candidate,installed))continue
            if(best==null || ComfortPolicy.newer(candidate,best.version))best=Artifact(id,name,candidate,item.optString("digest").removePrefix("sha256:").takeIf{it.matches(Regex("[a-fA-F0-9]{64}"))})
        }
        return best to available
    }
    private fun connection(url:String,cancellation:UpdateCancellation):HttpURLConnection {
        cancellation.check()
        require(url.startsWith("https://"))
        return cancellation.track((URL(url).openConnection() as HttpURLConnection).apply{connectTimeout=10000;readTimeout=20000;setRequestProperty("User-Agent","BOOM-Control-Android");setRequestProperty("Accept","application/vnd.github+json")})
    }
    private fun text(url:String,limit:Int,cancellation:UpdateCancellation):String{
        val c=connection(url,cancellation)
        try{
            cancellation.check();require(c.responseCode==200){"Máy chủ trả lỗi "+c.responseCode}
            val out=java.io.ByteArrayOutputStream()
            c.inputStream.use{input->val b=ByteArray(8192);while(true){cancellation.check();val n=input.read(b);cancellation.check();if(n<0)break;require(out.size()+n<=limit){"Phản hồi quá lớn"};out.write(b,0,n)}}
            return out.toString("UTF-8")
        }finally{cancellation.release(c);c.disconnect()}
    }
    private fun flags()=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    private fun signatures(info:PackageInfo)=if(Build.VERSION.SDK_INT>=28)info.signingInfo?.apkContentsSigners?.map{it.toCharsString()}?.toSet().orEmpty() else info.signatures?.map{it.toCharsString()}?.toSet().orEmpty()
    private fun version(info:PackageInfo)=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong()
    fun file(context:Context)=File(context.cacheDir,"verified-update.apk")
    private fun downloadArtifact(context:Context,installed:PackageInfo,artifact:Artifact,cancellation:UpdateCancellation,progress:(String)->Unit):File{
        val zip=File(context.cacheDir,"update-ci.zip")
        val temp=File(context.cacheDir,"update.part")
        val target=file(context)
        zip.delete();temp.delete()
        try{
            val connection=connection("https://nightly.link/trisanghy/ue-boom-control/actions/artifacts/"+artifact.id+".zip",cancellation)
            val digest=MessageDigest.getInstance("SHA-256")
            try{
                require(connection.responseCode==200){"APK CI chưa tải được (HTTP "+connection.responseCode+")."}
                val total=connection.contentLengthLong
                require(total<=maxBytes){"Tệp CI quá lớn"}
                var done=0L;var last=-1L
                connection.inputStream.use{input->zip.outputStream().use{out->
                    val buffer=ByteArray(65536)
                    while(true){
                        cancellation.check();val n=input.read(buffer);cancellation.check();if(n<0)break
                        done+=n;require(done<=maxBytes){"Tệp CI quá lớn"}
                        digest.update(buffer,0,n);out.write(buffer,0,n)
                        val pct=if(total>0)done*100/total else done/1048576
                        if(pct!=last){last=pct;progress(if(total>0)"Đang tải APK CI "+artifact.version+" · $pct%" else "Đã tải $pct MB")}
                    }
                }}
            }finally{cancellation.release(connection);connection.disconnect()}
            if(artifact.digest!=null)require(hex(digest.digest())==artifact.digest.lowercase()){"SHA-256 tệp CI không khớp"}
            val name="BOOM-Control-"+artifact.version+".apk"
            var sums:String?=null
            var found=false
            ZipInputStream(zip.inputStream()).use{input->
                var entry=input.nextEntry
                var count=0
                while(entry!=null){
                    cancellation.check()
                    require(++count<=32){"Gói CI không hợp lệ"}
                    // GitHub/proxy ZIPs can include a common directory prefix. Never extract to entry paths.
                    val parts=entry.name.split('/').filter{it.isNotEmpty()}
                    require(!entry.name.startsWith("/") && !entry.name.contains('\\\\') && parts.none{it==".." || it=="."}){"Đường dẫn gói CI không hợp lệ"}
                    val entryName=parts.lastOrNull().orEmpty()
                    if(!entry.isDirectory && entryName in listOf(name,"SHA256SUMS.txt")){
                        val limit=if(entryName==name)maxBytes else 65536L
                        var bytes=0L
                        val memory=java.io.ByteArrayOutputStream()
                        val output=if(entryName==name){require(!found);found=true;temp.outputStream()}else{require(sums==null);memory}
                        output.use{out->
                            val buffer=ByteArray(65536)
                            while(true){cancellation.check();val n=input.read(buffer);cancellation.check();if(n<0)break;bytes+=n;require(bytes<=limit){"Nội dung gói CI quá lớn"};out.write(buffer,0,n)}
                        }
                        if(entryName=="SHA256SUMS.txt")sums=memory.toString("UTF-8")
                    }else if(!entry.isDirectory){
                        var bytes=0L;val buffer=ByteArray(8192)
                        while(true){cancellation.check();val n=input.read(buffer);cancellation.check();if(n<0)break;bytes+=n;require(bytes<=65536){"Tệp không mong đợi trong gói CI"}}
                    }
                    input.closeEntry();entry=input.nextEntry
                }
            }
            require(found){"Không tìm thấy APK trong gói CI"}
            val expected=sums?.lineSequence()?.map{it.trim().split(Regex("\\s+"),limit=2)}?.firstOrNull{it.size==2 && it[1].removePrefix("*")==name}?.get(0)?.lowercase()
            require(expected?.matches(Regex("[a-f0-9]{64}"))==true){"Thiếu SHA-256 APK"}
            val sha=MessageDigest.getInstance("SHA-256")
            temp.inputStream().use{input->val b=ByteArray(65536);while(true){cancellation.check();val n=input.read(b);cancellation.check();if(n<0)break;sha.update(b,0,n)}}
            require(hex(sha.digest())==expected){"SHA-256 APK không khớp"}
            cancellation.check();val archive=context.packageManager.getPackageArchiveInfo(temp.absolutePath,flags()) ?: error("APK không hợp lệ")
            require(archive.packageName==context.packageName && archive.versionName==artifact.version && version(archive)>version(installed)){"Sai ứng dụng hoặc phiên bản"}
            require(signatures(installed).isNotEmpty() && signatures(installed)==signatures(archive)){"Chữ ký APK không trùng bản đang cài"}
            cancellation.check();target.delete();cancellation.check();require(temp.renameTo(target)){"Không lưu được APK"}
            return target
        }finally{zip.delete();temp.delete()}
    }
    private fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
    fun discard(context:Context){
        File(context.cacheDir,"update.part").delete()
        File(context.cacheDir,"update-ci.zip").delete()
        file(context).delete()
    }
    fun download(context:Context,cancellation:UpdateCancellation,progress:(String)->Unit):File?{
        try{
            cancellation.check()
            return downloadInternal(context,cancellation,progress).also{cancellation.check()}
        }finally{
            if(cancellation.cancelled)discard(context)
        }
    }
    private fun downloadInternal(context:Context,cancellation:UpdateCancellation,progress:(String)->Unit):File?{
        val pm=context.packageManager
        val installed=pm.getPackageInfo(context.packageName,flags())
        val releases=JSONArray(text("https://api.github.com/repos/trisanghy/ue-boom-control/releases?per_page=30",2*1024*1024,cancellation))
        var bestVersion=installed.versionName ?: "0.0.0"
        var apkUrl:String?=null
        var checksumUrl:String?=null
        var apkName:String?=null
        for(i in 0 until releases.length()){
            cancellation.check()
            val release=releases.getJSONObject(i)
            if(release.optBoolean("draft") || !release.optString("tag_name").startsWith("android-v"))continue
            val assets=release.optJSONArray("assets") ?: continue
            var hash:String?=null
            for(j in 0 until assets.length()){
                val asset=assets.getJSONObject(j)
                if(asset.optString("name")=="SHA256SUMS.txt")hash=asset.optString("browser_download_url").takeIf{it.startsWith(repo)}
            }
            if(hash==null)continue
            for(j in 0 until assets.length()){
                val asset=assets.getJSONObject(j)
                val name=asset.optString("name")
                val candidate=ComfortPolicy.apkVersion(name) ?: continue
                val url=asset.optString("browser_download_url")
                if(url.startsWith(repo) && ComfortPolicy.newer(candidate,bestVersion)){
                    bestVersion=candidate;apkUrl=url;apkName=name;checksumUrl=hash
                }
            }
        }
        val artifactResult=runCatching{newestArtifact(installed.versionName ?: "0.0.0",cancellation)}
        cancellation.check()
        val artifact=artifactResult.getOrNull()?.first
        // Prefer a verified published release over a CI artifact which may still be staging.
        if(artifact!=null && apkUrl==null)return downloadArtifact(context,installed,artifact,cancellation,progress)
        val url=apkUrl ?: run{
            if(artifactResult.isFailure)throw IllegalStateException("Không kiểm tra được APK từ CI.",artifactResult.exceptionOrNull())
            if(!artifactResult.getOrThrow().second && releases.length()==0)error("Chưa có APK được công bố; không thể xác nhận đây là bản mới nhất.")
            return null
        }
        val hashText=text(checksumUrl!!,65536,cancellation)
        val expected=hashText.lineSequence().map{it.trim().split(Regex("\\s+"),limit=2)}.firstOrNull{it.size==2 && it[1].removePrefix("*")==apkName}?.get(0)?.lowercase()
        require(expected?.matches(Regex("[a-f0-9]{64}"))==true){"Thiếu SHA-256 hợp lệ"}
        val target=file(context);val temp=File(context.cacheDir,"update.part")
        temp.delete();target.delete()
        try{
            val c=connection(url,cancellation);val digest=MessageDigest.getInstance("SHA-256")
            try{
                cancellation.check();require(c.responseCode==200){"Tải APK thất bại"}
                val total=c.contentLengthLong
                require(total<=maxBytes){"APK quá lớn"}
                var done=0L;var last=-1L
                c.inputStream.use{input->temp.outputStream().use{output->
                    val b=ByteArray(65536)
                    while(true){cancellation.check();val n=input.read(b);cancellation.check();if(n<0)break;done+=n;require(done<=maxBytes){"APK quá lớn"};digest.update(b,0,n);output.write(b,0,n)
                        val pct=if(total>0)done*100/total else done/1048576
                        if(pct!=last){last=pct;progress(if(total>0)"Đang tải $bestVersion · $pct%" else "Đã tải $pct MB")}
                    }
                }}
            }finally{cancellation.release(c);c.disconnect()}
            require(digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==expected){"SHA-256 không khớp"}
            cancellation.check();val archive=pm.getPackageArchiveInfo(temp.absolutePath,flags()) ?: error("APK không hợp lệ")
            require(archive.packageName==context.packageName && version(archive)>version(installed)){"Sai ứng dụng hoặc phiên bản"}
            require(signatures(installed).isNotEmpty() && signatures(installed)==signatures(archive)){"Chữ ký APK khác bản đang cài. Không thể cập nhật an toàn."}
            cancellation.check();require(temp.renameTo(target)){"Không lưu được APK"}
            return target
        }finally{temp.delete()}
    }
}

class UpdateProvider:ContentProvider(){
    override fun onCreate()=true
    private fun verified(uri:Uri):File{
        require(uri.path=="/update.apk")
        return ApkUpdater.file(requireNotNull(context))
    }
    override fun getType(uri:Uri)="application/vnd.android.package-archive"
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{
        require(mode=="r");return ParcelFileDescriptor.open(verified(uri),ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor{
        val file=verified(uri);val columns=projection?.toList() ?: listOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(columns.toTypedArray()).apply{addRow(columns.map{when(it){OpenableColumns.DISPLAY_NAME->"BOOM-Control.apk";OpenableColumns.SIZE->file.length();else->null}})}
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=0
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=0
}
