package com.trisanghy.ueboomcontrol

internal object LabFirstConnectionPolicy {
    const val PROMPT_DELAY_MS=10000L
    fun needsName(name:String?)=name.isNullOrBlank()
    fun needsModel(knownModel:Boolean)=!knownModel
    fun needsIdentity(name:String?,knownModel:Boolean)=needsName(name) || needsModel(knownModel)
    fun missingInfo(firmware:String?,serial:String?)=listOfNotNull(
        "firmware".takeIf{firmware.isNullOrBlank()}, "serial".takeIf{serial.isNullOrBlank()})
    fun retryIdentity(complete:Boolean,missingInfo:Boolean,attempts:Int)=
        (!complete || missingInfo) && attempts<3
    fun promptDue(complete:Boolean,decision:String?,readAt:Long,now:Long,canShow:Boolean):Boolean =
        complete && decision==null && readAt>0L && now>=readAt && now-readAt>=PROMPT_DELAY_MS && canShow
}
