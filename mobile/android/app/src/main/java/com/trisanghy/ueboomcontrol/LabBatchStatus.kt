package com.trisanghy.ueboomcontrol

/** Confirmed server results, not a count of locally claimed tasks. */
internal data class LabBatchStatus(val id:String,val total:Int,val done:Int,val ok:Int,val failed:Int,
    val started:Long,val deadline:Long){
    init{
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(total in 1..1000 && done in 0..total && ok in 0..done && failed==done-ok)
        require(started>0 && deadline>started)
    }
    val percent:Int get()=done*100/total
    val complete:Boolean get()=done==total
    fun expired(now:Long)=!complete && now>=deadline
}
