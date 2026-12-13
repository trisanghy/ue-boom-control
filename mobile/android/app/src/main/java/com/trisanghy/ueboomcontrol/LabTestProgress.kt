package com.trisanghy.ueboomcontrol

/** Main-thread progress model. All durations use elapsedRealtime, never wall clock. */
internal class LabTestProgress(val title:String,val source:String,val address:String,val names:List<String>,val started:Long){
    enum class Status { WAITING, RUNNING, OK, FAILED, STOPPED, SKIPPED }
    data class Step(val name:String,var status:Status=Status.WAITING,var started:Long?=null,var ended:Long?=null){
        fun duration(now:Long):Long?=started?.let{((ended ?: now)-it).coerceAtLeast(0)}
    }
    val steps=names.map{Step(it)}
    var ended:Long?=null
        private set
    var stopping=false
        private set
    var stopped=false
        private set
    val active:Int get()=steps.indexOfFirst{it.status==Status.RUNNING}
    val completed:Int get()=steps.count{it.status in listOf(Status.OK,Status.FAILED,Status.STOPPED)}
    val percent:Int get()=if(steps.isEmpty())0 else completed*100/steps.size
    fun total(now:Long)=((ended ?: now)-started).coerceAtLeast(0)
    fun start(index:Int,now:Long){
        if(ended!=null || stopping || index !in steps.indices || active>=0)return
        val s=steps[index]
        if(s.status!=Status.WAITING)return
        s.started=now;s.status=Status.RUNNING
    }
    fun finish(index:Int,now:Long,ok:Boolean){
        val s=steps.getOrNull(index) ?: return
        if(s.status!=Status.RUNNING)return
        s.ended=now;s.status=if(stopping)Status.STOPPED else if(ok)Status.OK else Status.FAILED
        if(stopping || completed==steps.size)ended=now
    }
    fun stop(now:Long){
        if(ended!=null)return
        stopping=true;stopped=true
        steps.filter{it.status==Status.WAITING}.forEach{it.status=Status.SKIPPED}
        if(active<0)ended=now
    }
    companion object{
        fun clock(ms:Long):String{
            val s=ms.coerceAtLeast(0)/1000
            return if(s>=3600)String.format(java.util.Locale.US,"%d:%02d:%02d",s/3600,(s/60)%60,s%60)
                else String.format(java.util.Locale.US,"%02d:%02d",s/60,s%60)
        }
        fun probeName(case:LabBatteryProbe.Case):String {
            fun name(q:LabBatteryProbe.Query)=if(q==LabBatteryProbe.Query.CHARGING)"ChargingInfo" else "SoC"
            return if(case.second==null)"Đọc riêng "+name(case.first)
                else name(case.first)+" → "+name(case.second)+" · "+case.gapMs+" ms"
        }
    }
}
