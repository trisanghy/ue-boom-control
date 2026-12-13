package com.trisanghy.ueboomcontrol

/** Confirmed server results, not a count of locally claimed tasks. */
internal data class LabBatchStatus(val id:String,val total:Int,val done:Int,val ok:Int,val failed:Int,
    val started:Long,val deadline:Long,val steps:List<Step> = emptyList(),val finished:Long?=null){
    data class Step(val id:String,val name:String,val status:String,val durationMs:Long?){
        init{require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")) && name.length in 1..120 && status in setOf("waiting","ok","failed","stopped") && (durationMs==null || durationMs>=0))}
    }
    init{
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(total in 1..1000 && done in 0..total && ok in 0..done && failed==done-ok)
        require(started>0 && deadline>started)
        require(steps.isEmpty() || (steps.size==total && steps.map{it.id}.distinct().size==total && steps.count{it.status!="waiting"}==done && steps.count{it.status=="ok"}==ok))
        require(finished==null || (finished>=started && done==total))
    }
    val percent:Int get()=done*100/total
    val complete:Boolean get()=done==total
    fun expired(now:Long)=!complete && now>=deadline
}
