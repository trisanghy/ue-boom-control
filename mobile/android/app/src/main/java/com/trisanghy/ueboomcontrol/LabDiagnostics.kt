package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

/** Read-only Legacy SPP diagnostics. UE 7.22.0.355 classes4.dex
 * HardwareInfo, ChargingInfo, CenturionCommand, LegacySPPDevice.
 * Preserve undecoded payloads; do not equate counters with cycles or SOH. */
internal object LabDiagnostics {
    data class Hardware(val color:Int,val hardwareId:Int,val secondaryColor:Int,val secondaryId:Int)
    data class Charging(val chargeRaw:Int,val temperatureRaw:Int,val vendorTemperatureC:Double,val voltageRaw:Int,
        val flags:Int,val currentRaw:Int,val timeRaw:Int,val vendorTimeRaw:Int,val counterRaw:Int){
        val usbFlagKnown:Boolean get()=false // constructor reads only one flag byte; USB is mask 0x400.
        val fastChargerAttached:Boolean get()=flags and 1!=0
        val auxPlaying:Boolean get()=flags and 0x80!=0
    }
    private fun b(data:ByteArray,i:Int)=data[i].toInt() and 255
    private fun be(data:ByteArray,i:Int)=(b(data,i) shl 8) or b(data,i+1)
    fun hex(data:ByteArray)=data.joinToString(""){String.format(Locale.US,"%02X",it.toInt() and 255)}
    fun unhex(value:String):ByteArray? {
        if(value.length !in 2..124 || value.length%2!=0 || !value.matches(Regex("[0-9A-Fa-f]+")))return null
        return value.chunked(2).map{it.toInt(16).toByte()}.toByteArray()
    }
    fun hardware(data:ByteArray):Hardware? {
        if(data.size!=4)return null
        // Constructor takes color, hardware ID, secondary color, secondary ID.
        return Hardware(b(data,1),b(data,0),b(data,3),b(data,2))
    }
    fun charging(data:ByteArray):Charging? {
        if(data.size!=12)return null
        // APK ChargingInfo: byte 4 charge, byte 5 flags,
        // big-endian voltage/current/counter. Vendor time decoder uses byte 0
        // as high byte rather than byte 8; retain both instead of inventing minutes.
        // getTemperatureC bytecode subtracts 273.15 before multiplying by 0.1.
        // Preserve the raw number; the sensor scale remains unverified physically.
        return Charging(b(data,4),be(data,0),(be(data,0)-273.15)*0.1,be(data,2),b(data,5),be(data,6),be(data,8),(b(data,0) shl 8) or b(data,9),be(data,10))
    }
    fun read(input:InputStream,out:OutputStream,field:String):String {
        val pair=when(field){
            "hardwareIdRaw"->0x0170 to 0x0171
            "hardwareRevision"->0x0185 to 0x0186
            "chargingRaw"->0x0175 to 0x0176
            "socRaw"->0x0183 to 0x0184
            else->error("Trường chẩn đoán không hỗ trợ")
        }
        val data=LabIdentity.request(input,out,pair.first,pair.second)
        require(data.isNotEmpty() && data.size<=62){"Phản hồi trống hoặc không hợp lệ"}
        return if(field=="hardwareRevision" && data.size==3)LabIdentity.parseFirmware(data)!! else hex(data)
    }
    fun productionEstimate(serial:String?):String? {
        // Hypothesis only, not an official BOOM 3 serial specification.
        val prefix=serial?.take(4) ?: return null
        if(!prefix.matches(Regex("[0-9]{4}")))return null
        val year=2000+prefix.take(2).toInt()
        val week=prefix.takeLast(2).toInt()
        if(year !in 2018..java.time.Year.now().value || week !in 1..53)return null
        return "Tuần $week/$year (ước tính, chưa được hãng xác nhận)"
    }
}
