package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

/** Independent implementation of Centurion legacy SPP identity operations.
 * Source: UE BOOM APK 7.22.0.355 classes4.dex, CenturionCommand and DataPacker.
 * Do not send legacy writes to a device without a confirmed supported color code. */
internal object LabIdentity {
    data class Finish(val model:String,val color:String,val artwork:String?=null)
    private val catalog = buildMap<Int,Finish> {
        fun add(model:String,start:Int,vararg colors:String){colors.forEachIndexed{i,c->put(start+i,Finish(model,c))}}
        add("BOOM",0x03,"White","Pink","Red","Blue","Black","Moss")
        add("BOOM",0x1b,"Blue Steel")
        add("BOOM",0x1d,"Aqua","Citrus","Orchid")
        add("MEGABOOM",0x30,"Black Black Blue","Blue Blue Red","Red Red White","Purple Purple Blue")
        add("MEGABOOM",0x3f,"Peat Monster")
        add("BOOM 2",0x60,"Black Black White","White White Black","Teal Green Yellow","Violet Orange Yellow","Red Pink Blue","Blue Teal Red","Purple Black White")
        add("BOOM 2",0x82,"Peat Monster")
        val names=listOf("Night","Forest","Lagoon","Ultraviolet","Sunset","Seashell")
        val art=listOf("night","forest","lagoon","ultraviolet","sunset","peach")
        for(i in names.indices){put(0x110+i,Finish("BOOM 3",names[i],art[i]));put(0x116+i,Finish("MEGABOOM 3",names[i]))}
        add("BOOM 3",0x11c,"Denim","Cloud")
        add("MEGABOOM 3",0x11e,"Denim","Cloud")
        val blast=arrayOf("Pale Grey","Super Lemon","Deep Sea","Tibetan Red","True Blue","Graphite")
        add("MEGABLAST",0x100,*blast);add("BLAST",0x106,*blast)
        add("HYPERBOOM",0x425,"Black");add("HYPERBOOM",0x43c,"White")
        add("EPICBOOM",0x43d,"Charcoal Black","Cotton White","Deep Green")
        add("EVERBOOM",0x440,"Charcoal Black","Cobalt Blue","Raspberry","Lilac","White SKU")
        val newColors=arrayOf("Charcoal Black White","Cotton White Lipstick Red","Midnight Blue Turquoise","Raspberry Hot Red","Lilac Lime")
        add("MEGABOOM 4",0x455,*newColors);add("BOOM 4",0x46a,*newColors)
    }
    fun lookup(code:Int)=catalog[code]
    fun count()=catalog.size
    fun canRename(code:Int)=lookup(code)?.model in listOf("BOOM 3","MEGABOOM 3")
    fun frame(command:Int,payload:ByteArray=byteArrayOf()):ByteArray {
        require(command in 0..65535 && payload.size<=62)
        return byteArrayOf((payload.size+2).toByte(),(command shr 8).toByte(),command.toByte())+payload
    }
    fun renamePacket(name:String):ByteArray {
        require(name.isNotBlank() && name.none{it.isISOControl()}){"Tên không hợp lệ"}
        val bytes=name.toByteArray(Charsets.UTF_8)
        require(bytes.size<=40){"Tên tối đa 40 byte UTF-8 trong bản lab"}
        return frame(0x016f,bytes+byteArrayOf(0))
    }
    private fun response(input:InputStream,expected:Int):ByteArray {
        repeat(16){
            val f=Protocol.frame(input)
            if(f.size>=3 && ((f[1].toInt() and 255) shl 8 or (f[2].toInt() and 255))==expected)
                return f.copyOfRange(3,f.size)
        }
        throw IOException("Không có phản hồi nhận diện")
    }
    internal fun request(input:InputStream,out:OutputStream,command:Int,expected:Int):ByteArray{
        out.write(frame(command));out.flush()
        return response(input,expected)
    }
    fun parseColor(bytes:ByteArray):Int {
        if(bytes.size!=2)throw IOException("Phản hồi màu không hợp lệ")
        return ((bytes[0].toInt() and 255) shl 8) or (bytes[1].toInt() and 255)
    }
    // APK UtilsKt.twoBytesToInt shifts its first argument by 8.
    fun parseBleColor(bytes:ByteArray):Int? {
        val code=when(bytes.size){1->bytes[0].toInt() and 255;2->parseColor(bytes);else->return null}
        return code.takeIf{lookup(it)!=null}
    }
    fun parseBleName(bytes:ByteArray):String? {
        val end=bytes.indexOf(0).let{if(it<0)bytes.size else it}
        if(end<=0)return null
        return runCatching{Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes,0,end)).toString()}
            .getOrNull()?.takeIf{it.isNotBlank() && it.none{c->c.isISOControl()}}
    }
    fun parseName(bytes:ByteArray):String {
        val end=bytes.indexOf(0)
        if(end<=0)throw IOException("Phản hồi tên không hợp lệ")
        return Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes,0,end)).toString()
    }
    // UE 7.22.0.355 classes4.dex: LegacyBLEDevice FW_VERSION is 2A28,
    // three bytes; LegacySPPDevice uses QueryFirmwareVersion (3/4),
    // QuerySerialNumber (0x17c/0x17d). No name or setting write.
    fun parseFirmware(bytes:ByteArray):String? =
        bytes.takeIf{it.size==3}?.joinToString("."){(it.toInt() and 255).toString()}
    fun parseHardware(bytes:ByteArray):String? =
        bytes.singleOrNull()?.let{(it.toInt() and 255).toString()}
    // Read-only legacy revision request, supported BOOM 3 only at caller.
    fun readHardwareRevision(input:InputStream,out:OutputStream):String =
        parseFirmware(request(input,out,0x0185,0x0186)) ?: throw IOException("Revision SPP không hợp lệ")
    fun readFirmware(input:InputStream,out:OutputStream):String =
        parseFirmware(request(input,out,0x0003,0x0004)) ?: throw IOException("Firmware không hợp lệ")
    fun readSerial(input:InputStream,out:OutputStream):String =
        parseBleName(request(input,out,0x017c,0x017d))?.takeIf{it.length<=128} ?: throw IOException("Serial không hợp lệ")
    fun readColor(input:InputStream,out:OutputStream)=parseColor(request(input,out,0x01be,0x01bf))
    fun readName(input:InputStream,out:OutputStream)=parseName(request(input,out,0x016d,0x016e))
    fun rename(input:InputStream,out:OutputStream,name:String,verifiedCode:Int?=null):String{
        val packet=renamePacket(name)
        val code=verifiedCode ?: readColor(input,out)
        if(!canRename(code))throw IOException("Chưa hỗ trợ đổi tên model này trong lab")
        Protocol.ack(input,out,packet)
        val actual=readName(input,out)
        if(actual!=name)throw IOException("Tên đọc lại không khớp; không gửi lại lệnh")
        return actual
    }
}
