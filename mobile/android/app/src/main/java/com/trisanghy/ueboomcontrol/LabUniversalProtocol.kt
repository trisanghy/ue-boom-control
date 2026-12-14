package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

/** LAB-only, independent Legacy codec. Caller owns a bonded-device socket and deadline.
 * Evidence: research/ue-universal-protocol.json (V4), operation-specific scopes.
 * No generic raw-write API, CPP writes, flash or charger-register commands. */
internal object LabUniversalProtocol {
    data class Profile(val id:Int,val firmware:String?) {
        val model:String get()=when(id){3->"MEGABOOM";4->"BOOM 2";8->"BOOM 3";9->"MEGABOOM 3";10,49->"HYPERBOOM";11->"BOOM 3 (CPP)";12->"MEGABOOM 4";13->"EPICBOOM";41->"EVERBOOM";48->"BOOM 4";else->"Chưa xác định"}
        val family:String get()=when(id){3,4,8,9->"Legacy";10,11,12,13,41,48,49->"CPP";else->"Chưa xác định"}
        val eqRead:Boolean get()=id in listOf(8,9) && firmware!=null
        // Experimental writes require an exact documented model/firmware and a live baseline.
        val eqWrite:Boolean get()=(id==8 && firmware=="1.4.38") || (id==9 && firmware=="1.6.45")
        val standbyWrite:Boolean get()=id==4 && firmware=="2.4.7"
        val capturedBoom3:Boolean get()=id==8 && firmware=="1.4.38"
        val languageRead:Boolean get()=capturedBoom3
        val groupRead:Boolean get()=capturedBoom3 || (id==9 && firmware=="1.6.45")
    }
    data class Level(val raw:Int,val maximum:Int)
    data class Eq(val preset:Int,val bands:List<Int>)
    enum class LedMode(val code:Int,val title:String){
        OFF(0,"Tắt đèn"), SOLID(1,"Sáng liên tục"), SLOW(2,"Nháy chậm"), FAST(3,"Nháy nhanh")
    }
    data class Group(val state:Int,val audioOption:Int)
    data class Language(val selected:Int,val supported:List<Int>)
    // Label mapping inferred from the official menu order and the 00/01/02/03 capture.
    val languages=listOf("English · Tiếng Anh","Français · Tiếng Pháp","Español · Tiếng Tây Ban Nha","Deutsch · Tiếng Đức")
    class Rejected(val status:Int):IOException("Loa từ chối lệnh: $status")
    val presets=listOf("Out Loud","Vocal","Intimate","Bass Boost","Custom")
    fun candidate(model:String?)=model in listOf("BOOM","BOOM 2","BOOM 3","MEGABOOM","MEGABOOM 3")
    fun eqMenuAvailable(model:String?)=model in listOf("BOOM 3","MEGABOOM 3")
    // Only a UI hint. Session.identify remains mandatory before every command.
    fun menuHint(model:String?,firmware:String?):Profile?{
        val id=when(model){"MEGABOOM"->3;"BOOM 2"->4;"BOOM 3"->8;"MEGABOOM 3"->9;else->return null}
        return Profile(id,firmware?.takeIf{it.matches(Regex("[0-9]+[.][0-9]+[.][0-9]+"))})
    }
    private fun u(b:Byte)=b.toInt() and 255
    internal fun packet(code:Int,body:ByteArray=byteArrayOf()):ByteArray {
        require(code in 0..65535 && body.size<=253)
        return byteArrayOf((body.size+2).toByte(),(code ushr 8).toByte(),code.toByte())+body
    }
    class Session(private val input:InputStream,private val out:OutputStream) {
        private fun next():Int=input.read().also{if(it<0)throw IOException("Mất kết nối hoặc thiếu phản hồi")}
        private fun receive():ByteArray {
            val n=next();if(n<2)throw IOException("Khung Legacy sai độ dài")
            return ByteArray(n){next().toByte()}
        }
        private fun exchange(code:Int,expected:Int?,body:ByteArray=byteArrayOf()):ByteArray {
            val name=String.format(java.util.Locale.US,"%04X",code)
            try{
            fun send(){out.write(packet(code,body));out.flush()}
            fun accept(f:ByteArray):ByteArray?{
                val cmd=(u(f[0]) shl 8) or u(f[1])
                if(cmd==0 && f.size==5 && ((u(f[2]) shl 8) or u(f[3]))==code){
                    val status=u(f[4]);if(status!=0)throw Rejected(status)
                    if(expected==null)return byteArrayOf()
                }else if(expected!=null && cmd==expected){
                    val payload=f.copyOfRange(2,f.size)
                    LegacyQueryRetry.acknowledge(out,cmd)
                    return payload
                }
                return null
            }
            if(expected!=null)return LegacyQueryRetry.query(input,::send,::accept)
            send()
            repeat(32){accept(receive())?.let{return it}}
            throw IOException("Không có phản hồi đúng mã; không gửi lại")
            }catch(e:Rejected){throw e}
            catch(e:IOException){throw IOException("Lệnh "+name+": "+(e.message ?: "mất phản hồi"),e)}
        }
        private fun query(code:Int,expected:Int)=exchange(code,expected)
        private fun write(code:Int,body:ByteArray){exchange(code,null,body)}
        private fun one(code:Int,expected:Int,range:IntRange):Int {
            val b=query(code,expected);if(b.size!=1 || u(b[0]) !in range)throw IOException("Giá trị phản hồi không hợp lệ")
            return u(b[0])
        }
        fun identify(expectedModel:String?=null):Profile {
            // 0171 is hardware revision/color bytes, NOT the retail model enum.
            // 01BF is the live 16-bit finish code used by the existing identity path.
            val color=query(0x01be,0x01bf)
            if(color.size!=2)throw IOException("Mã nhận diện loa không hợp lệ")
            val code=(u(color[0]) shl 8) or u(color[1])
            val id=when(code){
                in 0x110..0x115,0x11c,0x11d->8
                in 0x116..0x11b,0x11e,0x11f->9
                in 0x60..0x66,0x82->4
                in 0x30..0x33,0x3f->3
                else->throw IOException("Chưa hỗ trợ mã loa 0x"+code.toString(16))
            }
            val initial=Profile(id,null)
            if(expectedModel!=null && initial.model!=expectedModel)throw IOException("Model đọc trực tiếp không khớp loa đã nhận diện")
            val fw=query(0x0003,0x0004);if(fw.size!=3)throw IOException("Firmware chưa xác minh")
            return Profile(id,fw.joinToString("."){u(it).toString()})
        }
        fun level(p:Profile):Level {
            require(p.family=="Legacy" && p.firmware!=null)
            return try{Level(one(0x018e,0x018f,0..31),31)}catch(e:Rejected){if(e.status!=1)throw e;Level(one(0x0191,0x0192,0..15),15)}
        }
        fun preset(p:Profile):Int {require(p.eqRead);return one(0x0177,0x0178,0..4)}
        fun bands(p:Profile):List<Int> {
            require(p.eqRead);val b=query(0x0188,0x0189)
            if(b.size<5)throw IOException("EQ 5 dải trả về "+b.size+" byte, cần ít nhất 5")
            return b.take(5).map{it.toInt()}
        }
        fun eq(p:Profile)=Eq(preset(p),bands(p))
        fun setPreset(p:Profile,target:Int):Int {
            require(p.eqWrite && target in 0..4)
            if(preset(p)==target)return target
            write(0x0179,byteArrayOf(target.toByte()))
            val actual=preset(p);if(actual!=target)throw IOException("EQ đọc lại không khớp; không gửi lại")
            return actual
        }
        fun setBands(p:Profile,target:List<Int>):List<Int> {
            require(p.eqWrite && target.size==5 && target.all{it in -128..127})
            val current=bands(p)
            if(current==target)return current
            write(0x018a,target.map{it.toByte()}.toByteArray())
            val actual=bands(p);if(actual!=target)throw IOException("Dải EQ đọc lại không khớp; không gửi lại")
            return actual
        }
        fun applyCustom(p:Profile,target:List<Int>):List<Int> {
            require(p.eqWrite && target.size==5 && target.all{it in -128..127})
            // Physical capture: SetEQTable ACK, immediately SetEQSetting(4)
            // ACK, then readback. Do not insert a query between the two writes.
            val before=eq(p)
            if(before.preset!=4 || before.bands!=target){
                write(0x018a,target.map{it.toByte()}.toByteArray())
                write(0x0179,byteArrayOf(4))
            }
            val actual=eq(p)
            if(actual.bands!=target || actual.preset!=4)throw IOException("Custom đọc lại không khớp; không gửi lại")
            return actual.bands
        }
        fun batteryForVoice(p:Profile):Int{
            require(p.capturedBoom3)
            val data=query(0x0175,0x0176)
            val charge=LabDiagnostics.charging(data)?.chargeRaw ?: throw IOException("Dữ liệu pin không hợp lệ")
            if(charge !in 0..100)throw IOException("Phần trăm pin không hợp lệ")
            return charge
        }
        fun language(p:Profile):Language {
            require(p.languageRead)
            val current=one(0x0160,0x0161,0..255)
            val b=query(0x0196,0x0197)
            if(b.size!=2)throw IOException("Danh sách ngôn ngữ chưa xác minh")
            val mask=(u(b[0]) shl 8) or u(b[1])
            val supported=languages.indices.filter{mask and (1 shl it)!=0}
            if(current !in supported)throw IOException("Ngôn ngữ hiện tại chưa có trong bảng mã xác minh")
            return Language(current,supported)
        }
        fun setLanguage(p:Profile,target:Int):Language {
            require(p.languageRead && target in languages.indices)
            val before=language(p)
            require(target in before.supported){"Loa không báo hỗ trợ ngôn ngữ này"}
            if(before.selected==target)return before
            write(0x0162,byteArrayOf(target.toByte()))
            // Original app follows language write with 016B. Voice preview is a
            // separate existing action; verify stored language before preview.
            val actual=language(p)
            if(actual.selected!=target)throw IOException("Đọc lại ngôn ngữ không khớp; không gửi lại")
            return actual
        }
        fun setLanguageAndAnnounce(p:Profile,target:Int):Pair<Language,Boolean>{
            val actual=setLanguage(p,target)
            val spoken=try{write(0x016b,byteArrayOf());true}catch(_:IOException){false}
            return actual to spoken
        }
        fun xup(p:Profile):Boolean {require(p.capturedBoom3);return one(0x042a,0x042b,0..1)==1}
        // Official APK 7.22.0.355 classes4.dex: LEDState OFF=0, SOLID=1,
        // SLOW=2, FAST=3; LegacySPPDevice.setLEDState packs code as one byte.
        fun setMagicLed(p:Profile,mode:LedMode){
            require(p.capturedBoom3)
            write(0x0441,byteArrayOf(mode.code.toByte()))
        }
        fun clearMagicLed(p:Profile)=setMagicLed(p,LedMode.OFF)
        // APK App.showMBFeedbackBlinking: delay 500 ms, SLOW,
        // delay 1000 ms after completion, OFF. Both modes worked physically.
        // App-specific fade calibration extends the hold to 1200 ms (video trial).
        fun feedbackMagicLed(p:Profile,keepGoing:()->Boolean,
                             pause:(Long)->Unit={Thread.sleep(it)}):Boolean{
            require(p.capturedBoom3)
            repeat((LabLedRhythm.onsetLeadMs/100L).toInt()){if(!keepGoing())return false;pause(100L)}
            if(!keepGoing())return false
            setMagicLed(p,LedMode.SLOW)
            // Once SLOW is acknowledged, finish the full native pulse even
            // if stop is requested. OFF must never truncate this hold.
            repeat((LabLedRhythm.onceHoldMs/100L).toInt()){pause(100L)}
            clearMagicLed(p)
            return keepGoing()
        }
        // Bounded slow burst: the two physically observed commands only.
        // Always turn off on this same socket, including normal cancellation.
        fun rhythmSlowLed(p:Profile,keepGoing:()->Boolean,
                          pause:(Long)->Unit={Thread.sleep(it)}):Boolean{
            require(p.capturedBoom3)
            if(!keepGoing())return false
            setMagicLed(p,LedMode.SLOW)
            // Whole multiples of the observed one-second feedback window.
            // Do not shorten the firmware fade on cancellation.
            try{repeat(30){pause(100L)}}finally{clearMagicLed(p)}
            return keepGoing()
        }
        // Isolate a possible socket-lifetime / previous-mode dependency.
        // OFF and SLOW are device-tested; SOLID/FAST ACK but no visible effect.
        // Explicit bounded diagnostic only; no unknown mode bytes or retries.
        fun probeMagicLed(p:Profile,mode:LedMode,keepGoing:()->Boolean,
                          pause:(Long)->Unit={Thread.sleep(it)}):Boolean{
            require(p.capturedBoom3 && mode in listOf(LedMode.SOLID,LedMode.SLOW,LedMode.FAST))
            if(!keepGoing())return false
            clearMagicLed(p)
            pause(250L)
            if(!keepGoing())return false
            setMagicLed(p,mode)
            // A manual diagnostic also finishes its current hold before OFF.
            repeat(16){pause(250L)}
            // Cleanup on this same live socket, never reconnect/replay if it failed.
            clearMagicLed(p)
            return keepGoing()
        }
        fun standby(p:Profile):Boolean {require(p.standbyWrite || p.capturedBoom3);return one(0x01b7,0x01b8,0..1)==1}
        fun setStandby(p:Profile,on:Boolean):Boolean {
            require(p.standbyWrite || (p.capturedBoom3 && on))
            if(standby(p)==on)return on
            write(0x01b9,byteArrayOf(if(on)1 else 0))
            val actual=standby(p);if(actual!=on)throw IOException("Standby đọc lại không khớp; không gửi lại")
            return actual
        }
        fun sound(p:Profile):Boolean {require(p.eqRead);return one(0x0163,0x0164,0..1)==1}
        fun group(p:Profile):Group {
            require(p.groupRead);val b=query(0x0414,0x0415)
            if(b.size!=2 || u(b[0]) !in 0..3)throw IOException("Chưa xác minh cấu trúc nhóm")
            return Group(u(b[0]),u(b[1]))
        }
    }
}
