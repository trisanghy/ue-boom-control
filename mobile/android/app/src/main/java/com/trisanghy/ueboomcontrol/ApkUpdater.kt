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
import org.json.JSONObject

internal object ApkUpdater{
    private const val maxBytes=80L*1024*1024
    private fun connection(url:String,cancellation:UpdateCancellation):HttpURLConnection {
        cancellation.check()
        require(url.startsWith("https://"))
        return cancellation.track((URL(url).openConnection() as HttpURLConnection).apply{connectTimeout=10000;readTimeout=20000;setRequestProperty("User-Agent","BOOM-Control-Android");setRequestProperty("Accept","*/*");useCaches=false})
    }
    private fun text(url:String,limit:Int,cancellation:UpdateCancellation):String{
        val c=connection(url,cancellation)
        try{
            cancellation.check();require(c.responseCode==200){"Nguồn cập nhật LAB trả lỗi HTTP "+c.responseCode+". Có thể tải APK trực tiếp từ trang phát hành."}
            val out=java.io.ByteArrayOutputStream()
            c.inputStream.use{input->val b=ByteArray(8192);while(true){cancellation.check();val n=input.read(b);cancellation.check();if(n<0)break;require(out.size()+n<=limit){"Phản hồi quá lớn"};out.write(b,0,n)}}
            return out.toString("UTF-8")
        }finally{cancellation.release(c);c.disconnect()}
    }
    private fun flags()=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    private fun signatures(info:PackageInfo)=if(Build.VERSION.SDK_INT>=28)info.signingInfo?.apkContentsSigners?.map{it.toCharsString()}?.toSet().orEmpty() else info.signatures?.map{it.toCharsString()}?.toSet().orEmpty()
    private fun version(info:PackageInfo)=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong()
    fun file(context:Context)=File(context.cacheDir,"verified-update.apk")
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
        val current=installed.versionName ?: error("Không xác định được phiên bản LAB")
        require(context.packageName=="com.trisanghy.ueboomcontrol.lab"){"Sai kênh cập nhật"}
        progress("Đang kiểm tra bản cập nhật LAB…")
        val index=JSONObject(text(LabUpdatePolicy.indexUrl,8192,cancellation))
        val bestVersion=LabUpdatePolicy.indexVersion(index.optInt("schema",-1),index.optString("channel"),index.optString("tag"))
            ?: error("Chỉ mục cập nhật LAB không hợp lệ")
        if(!LabUpdatePolicy.newer(bestVersion,current)){
            require(bestVersion==current){"Chỉ mục LAB cũ hơn bản đang cài"}
            return null
        }
        val tag=LabUpdatePolicy.tagPrefix+bestVersion
        val apkName=LabUpdatePolicy.apkName(bestVersion)
        val url=requireNotNull(LabUpdatePolicy.assetUrl(tag,apkName))
        val expected=index.optString("sha256").lowercase()
        val expectedBytes=index.optLong("bytes",-1L)
        require(LabUpdatePolicy.validAsset(expected,expectedBytes)){"Thiếu thông tin xác minh APK"}
        val target=file(context);val temp=File(context.cacheDir,"update.part")
        temp.delete();target.delete()
        try{
            val c=connection(url,cancellation);val digest=MessageDigest.getInstance("SHA-256")
            try{
                cancellation.check();require(c.responseCode==200){"Tải APK LAB thất bại: HTTP "+c.responseCode}
                val total=c.contentLengthLong
                require(total<=maxBytes && (total<0 || total==expectedBytes)){"Kích thước APK không khớp"}
                var done=0L;var last=-1L
                c.inputStream.use{input->temp.outputStream().use{output->
                    val b=ByteArray(65536)
                    while(true){cancellation.check();val n=input.read(b);cancellation.check();if(n<0)break;done+=n;require(done<=maxBytes){"APK quá lớn"};digest.update(b,0,n);output.write(b,0,n)
                        val pct=if(total>0)done*100/total else done/1048576
                        if(pct!=last){last=pct;progress(if(total>0)"Đang tải $bestVersion · $pct%" else "Đã tải $pct MB")}
                    }
                }}
            }finally{cancellation.release(c);c.disconnect()}
            require(temp.length()==expectedBytes){"APK tải chưa đủ"}
            require(hex(digest.digest())==expected){"SHA-256 không khớp"}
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
