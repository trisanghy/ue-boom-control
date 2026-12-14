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

internal object ApkUpdater{
    private const val maxBytes=80L*1024*1024
    private const val api="https://api.github.com/repos/trisanghy/ue-boom-control"
    private fun connection(url:String,cancellation:UpdateCancellation):HttpURLConnection {
        cancellation.check()
        require(url.startsWith("https://"))
        return cancellation.track((URL(url).openConnection() as HttpURLConnection).apply{connectTimeout=10000;readTimeout=20000;useCaches=false;setRequestProperty("Cache-Control","no-cache");setRequestProperty("User-Agent","BOOM-Control-Android");setRequestProperty("Accept",if(url.startsWith(api))"application/vnd.github+json" else "*/*")})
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
    fun discard(context:Context){
        File(context.cacheDir,"update.part").delete()
        File(context.cacheDir,"update-ci.zip").delete()
        file(context).delete()
    }
    fun download(context:Context,cancellation:UpdateCancellation,channel:MobileUpdatePolicy.Channel,progress:(String)->Unit):File?{
        try{
            cancellation.check()
            return downloadInternal(context,cancellation,channel,progress).also{cancellation.check()}
        }finally{
            if(cancellation.cancelled)discard(context)
        }
    }
    private fun downloadInternal(context:Context,cancellation:UpdateCancellation,channel:MobileUpdatePolicy.Channel,progress:(String)->Unit):File?{
        val pm=context.packageManager
        val installed=pm.getPackageInfo(context.packageName,flags())
        val current=installed.versionName ?: error("Không xác định được phiên bản Mobile")
        require(context.packageName=="com.trisanghy.ueboomcontrol"){"Sai kênh cập nhật"}
        var bestVersion=current
        var apkUrl:String?=null
        var checksumUrl:String?=null
        var apkName:String?=null
        var foundMobile=false
        var newestIncomplete:String?=null
        var completeIndex=false
        // Fixed public asset, not subject to the GitHub REST API's anonymous quota.
        // The publisher updates it only after verifying the versioned APK and checksum.
        val index=runCatching {
            cancellation.check()
            val data=JSONObject(text(MobileUpdatePolicy.freshIndexUrl(channel,System.currentTimeMillis()),65536,cancellation))
            require(data.getInt("schema")==1 && data.getString("channel")==channel.name.lowercase())
            val tag=data.getString("tag")
            require(MobileUpdatePolicy.indexTag(channel,tag))
            tag
        }.getOrNull()
        cancellation.check()
        // An old but valid index must never short-circuit a manual update check.
        if(!MobileUpdatePolicy.needsReleaseCheck(index,current)){
            val tag=requireNotNull(index)
            bestVersion=requireNotNull(MobileUpdatePolicy.versionFromTag(tag))
            val name=MobileUpdatePolicy.apkName(bestVersion)
            apkName=name
            apkUrl=MobileUpdatePolicy.assetUrl(tag,name)
            checksumUrl=MobileUpdatePolicy.assetUrl(tag,"SHA256SUMS.txt")
        }else{
            progress("Đang kiểm tra qua nguồn dự phòng…")
        // Public immutable release assets: no GitHub login or temporary Actions URLs.
        val requestId=System.currentTimeMillis()
        for(page in 1..5){
            val releases=JSONArray(text("$api/releases?per_page=100&page=$page&check=$requestId",8*1024*1024,cancellation))
            for(i in 0 until releases.length()){
            cancellation.check()
                val release=releases.getJSONObject(i)
                if(release.optBoolean("draft"))continue
                val tag=release.optString("tag_name")
                if(!release.has("prerelease") || MobileUpdatePolicy.channel(tag,release.optBoolean("prerelease"))!=channel)continue
                val candidate=MobileUpdatePolicy.versionFromTag(tag) ?: continue
                val name=MobileUpdatePolicy.apkName(candidate)
                val expectedApk=MobileUpdatePolicy.assetUrl(tag,name)
                val expectedHash=MobileUpdatePolicy.assetUrl(tag,"SHA256SUMS.txt")
                val assets=release.optJSONArray("assets") ?: JSONArray()
                var hasApk=false;var hasHash=false
                for(j in 0 until assets.length()){
                    val asset=assets.getJSONObject(j)
                    if(asset.optString("state")!="uploaded")continue
                    val url=asset.optString("browser_download_url")
                    if(asset.optString("name")==name && url==expectedApk)hasApk=true
                    if(asset.optString("name")=="SHA256SUMS.txt" && url==expectedHash)hasHash=true
                }
                if(!hasApk || !hasHash){
                    if(MobileUpdatePolicy.newer(candidate,newestIncomplete ?: current))newestIncomplete=candidate
                    continue
                }
                foundMobile=true
                if(MobileUpdatePolicy.newer(candidate,bestVersion)){
                    bestVersion=candidate;apkName=name;apkUrl=expectedApk;checksumUrl=expectedHash
                }
            }
            // With a valid pointer, cross-check the latest published batch only.
            // If it is missing, retain the full paginated recovery path.
            if(releases.length()<100 || (index!=null && foundMobile)){completeIndex=true;break}
        }
        require(completeIndex){"Chưa kiểm tra hết danh sách bản cập nhật. Thử lại sau."}
        require(!MobileUpdatePolicy.hasNewerIncomplete(newestIncomplete,bestVersion)){"Có phiên bản mới nhưng chưa phát hành đủ APK. Thử lại sau."}
        }
        val url=apkUrl ?: run{
            if(!foundMobile)error("Chưa xác nhận được bản phát hành công khai của kênh đã chọn.")
            require(bestVersion==current){"Chưa xác nhận được phiên bản mới nhất."}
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
            require(archive.packageName==context.packageName && archive.versionName==bestVersion && version(archive)>version(installed)){"Sai ứng dụng hoặc phiên bản"}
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
