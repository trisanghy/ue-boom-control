package com.trisanghy.ueboomcontrol
internal object LabBatteryHealth {
    data class Design(val mah:Int,val voltage:Double,val wh:Double,val source:String)
    fun design(model:String?):Design?=when(model){
        "BOOM 3"->Design(3200,3.6,11.52,"Hồ sơ S-00170 (2018) · 533-000104")
        "MEGABOOM 3"->Design(3130,7.2,22.5,"Nhãn pin mẫu iFixit · tham khảo theo revision")
        "BOOM 4"->Design(3200,3.6,11.52,"Pin OEM S-00176 · tham khảo theo revision")
        else->null
    }
    fun wear(design:Int,measured:Int):Double? {
        if(design !in 100..50000 || measured !in 1..50000)return null
        return (100.0*(1.0-measured.toDouble()/design)).coerceAtLeast(0.0)
    }
    fun rate(samples:List<BatterySample>,volume:Int,from:Long,to:Long):Double? {
        if(volume !in 1..31 || from>=to)return null
        var hours=0.0;var drop=0
        for((a,b) in samples.filter{it.at in from..to}.zipWithNext()){
            val elapsed=b.at-a.at;val delta=a.percent-b.percent
            if(elapsed !in 1..BatteryAnalytics.MAX_GAP || a.mode!=1 || b.mode!=1 ||
                a.volume !in 1..31 || b.volume !in 1..31 || kotlin.math.abs(a.volume-volume)>2 ||
                kotlin.math.abs(b.volume-volume)>2 || a.percent !in 10..95 || b.percent !in 10..95 || delta<0)continue
            val h=elapsed/3600000.0
            if(delta>20*h+1)continue
            hours+=h;drop+=delta
        }
        return if(hours>=2 && drop>=15)drop/hours else null
    }
    fun runtimeChange(baseline:Double,current:Double):Double? =
        if(baseline.isFinite() && current.isFinite() && baseline>0 && current>0)100.0*(1.0-baseline/current) else null
}
