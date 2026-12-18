package com.trisanghy.ueboomcontrol
internal object LowBatteryAlertPolicy {
    private val thresholds = listOf(20,15,10,5,2,1)
    data class Decision(val mask:Int, val announce:Boolean)
    fun evaluate(percent:Int,mask:Int,plugged:Boolean?,discharging:Boolean,enabled:Boolean):Decision {
        if(percent !in 0..100)return Decision(mask,false)
        val reached=thresholds.foldIndexed(0){i,bits,level -> if(percent<=level) bits or (1 shl i) else bits}
        if(plugged==true)return Decision(mask and reached,false)
        if(percent>20)return Decision(0,false)
        if(!enabled || (plugged==null && !discharging))return Decision(mask,false)
        return Decision(mask or reached,(reached and mask.inv())!=0)
    }
}
