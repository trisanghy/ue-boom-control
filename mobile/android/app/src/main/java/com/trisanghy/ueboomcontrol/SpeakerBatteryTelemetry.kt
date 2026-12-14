package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream

/** Use the exact LAB ChargingInfo reader and decoder, not a separate packet parser.
 * Current unit remains an estimation assumption; no charging control. */
internal object SpeakerBatteryTelemetry {
    fun supports(model:String?,firmware:String?)=model=="BOOM 3" && firmware=="1.4.38"
    data class Reading(val percent:Int,val voltageMv:Int,val plugged:Boolean?,val currentRaw:Int,val rawHex:String="")
    fun decode(data:ByteArray):Reading?{
        val packet=LabDiagnostics.charging(data) ?: return null
        val voltage=LabBatteryPresentation.voltageMv(packet.voltageRaw) ?: return null
        if(packet.chargeRaw !in 0..100)return null
        return Reading(packet.chargeRaw,voltage,LabBatteryPresentation.observedState(packet.flags)?.plugged,packet.currentRaw,LabDiagnostics.hex(data))
    }
    fun read(input:InputStream,out:OutputStream):Reading? =
        LabDiagnostics.unhex(LabDiagnostics.read(input,out,"chargingRaw"))?.let(::decode)
}
