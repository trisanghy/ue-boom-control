package com.trisanghy.ueboomcontrol

/** MEGABOOM 3 community capture only. Manufacturer payload excludes company ID.
 * Never use a matching name, arbitrary embedded MAC or FE61 alone as identity. */
internal object LabPassiveBeacon {
    data class Observation(val battery:Int?,val awake:Boolean,val audioConnected:Boolean)
    fun fresh(at:Long,now:Long)=at>=0 && now>=at && now-at<=45_000L
    fun decode(data:ByteArray?,fe61:Boolean,pairedAddress:String,model:String?):Observation? {
        if(model!="MEGABOOM 3" || !fe61 || data==null || data.size!=19)return null
        fun u(i:Int)=data[i].toInt() and 255
        if(u(18)!=0x22)return null
        val color=(u(0) shl 8) or u(1)
        if(color !in 0x116..0x11b && color !in listOf(0x11e,0x11f,0x431))return null
        if(!pairedAddress.matches(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")))return null
        val mac=pairedAddress.split(":").map{it.toInt(16)}
        if(mac.all{it==0} || mac.all{it==255} || mac!=(12..17).map{u(it)})return null
        val state=u(4)
        val awake=state and 0xe0!=0
        return Observation(u(2).takeIf{it in 0..100},awake,awake && state and 0x40!=0)
    }
}
