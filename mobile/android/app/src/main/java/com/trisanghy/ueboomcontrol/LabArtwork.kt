package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Imports only the exact user-supplied APK revision; never uploads its contents. */
internal class LabArtwork(private val context:Context) {
    private val directory=File(context.filesDir,"lab-official-7.22.0.355")
    private val paths="""03 v-1
04 yD
05 P3
06 uf
07 sx
08 v-
1b Ni
1d VM
1e 5b
1f gV
30 Ip
31 9F
32 OS
33 Bn
3f mJ
60 is
61 WR
62 9P
63 oZ
64 a3
65 mm
66 5_
82 e9
110 tJ
111 f4
112 dS
113 pK
114 _w
115 qk1
11c 2h
11d zB
116 DJ
117 -6
118 kh
119 vm
11a A8
11b 4L
11e 8K
11f UU
100 qt
101 A-
102 cD
103 7F
104 jI
105 6t
106 _0
107 UM
108 Ym
109 MW
10a FO
10b i3
425 9o
43c Al
43d Tm
43e V7
43f A5
440 ab
441 Bg
442 BN
443 ym
444 t_
455 An
456 An
457 iS
458 uI
459 bO
46a lG
46b lG
46c EW
46d Id
46e BO""".lines().associate{val parts=it.split(' ');parts[0].toInt(16) to ("res/"+parts[1]+".webp")}
    fun has(code:Int)=paths.containsKey(code) && File(directory,code.toString(16)+".webp").isFile
    fun load(code:Int):Bitmap?=if(has(code))BitmapFactory.decodeFile(File(directory,code.toString(16)+".webp").path) else null
    fun importApk(uri:Uri):Int {
        val temp=File.createTempFile("ue-lab-",".apk",context.cacheDir)
        val staging=File(context.filesDir,"lab-official-staging")
        try{
            val digest=MessageDigest.getInstance("SHA-256")
            var total=0L
            val input=context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được APK")
            input.use{source->temp.outputStream().use{out->
                val buffer=ByteArray(65536)
                while(true){
                    if(Thread.currentThread().isInterrupted)throw IOException("Đã hủy")
                    val count=source.read(buffer);if(count<0)break
                    total+=count
                    if(total>100L*1024*1024)throw IOException("APK vượt giới hạn")
                    digest.update(buffer,0,count);out.write(buffer,0,count)
                }
            }}
            val hash=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
            if(hash!="018e9d6159311034327780480ee3798a7cdf31c5e7d174b6c496bf2254410e76")
                throw IOException("Chỉ hỗ trợ đúng APK UE BOOM 7.22.0.355 đã phân tích")
            staging.deleteRecursively();check(staging.mkdirs())
            ZipFile(temp).use{zip->
                for((code,path) in paths){
                    if(Thread.currentThread().isInterrupted)throw IOException("Đã hủy")
                    val entry=zip.getEntry(path) ?: throw IOException("Thiếu tài nguyên "+path)
                    check(entry.size in 1..8L*1024*1024)
                    val target=File(staging,code.toString(16)+".webp")
                    zip.getInputStream(entry).use{source->target.outputStream().use{out->source.copyTo(out)}}
                    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    BitmapFactory.decodeFile(target.path,bounds)
                    check(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096 && bounds.outWidth.toLong()*bounds.outHeight<=12000000)
                }
            }
            if(directory.isDirectory && paths.keys.all{has(it)})return paths.size
            directory.deleteRecursively()
            check(staging.renameTo(directory))
            return paths.size
        }finally{temp.delete();staging.deleteRecursively()}
    }
}
