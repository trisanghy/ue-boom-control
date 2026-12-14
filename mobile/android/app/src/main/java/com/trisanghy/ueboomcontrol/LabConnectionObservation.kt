package com.trisanghy.ueboomcontrol

/** A local A2DP negative is only meaningful when the profile is available.
 * The BOOM 3 payload is experimental telemetry, never a remote-link assertion. */
internal object LabConnectionObservation {
    enum class State { LOCAL, OTHER_LIKELY, AUDIO_UNCONFIRMED, AWAKE_NO_AUDIO, STANDBY_REPORTED, UNKNOWN }
    fun state(local:Boolean,localDisconnected:Boolean,proof:LabPassiveBeacon.Observation?):State = when {
        local -> State.LOCAL
        proof==null -> State.UNKNOWN
        proof.audioConnected && localDisconnected -> State.OTHER_LIKELY
        proof.audioConnected -> State.AUDIO_UNCONFIRMED
        proof.awake -> State.AWAKE_NO_AUDIO
        else -> State.STANDBY_REPORTED
    }
    fun boom3Flags(data:ByteArray?,fe61:Boolean,pairedAddress:String,model:String?):Int? {
        if(model!="BOOM 3" || !fe61 || data==null || data.size!=19)return null
        if(!pairedAddress.matches(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")))return null
        val mac=pairedAddress.split(":").map{it.toInt(16)}
        if(mac.all{it==0} || mac.all{it==255} || mac!=(12..17).map{data[it].toInt() and 255})return null
        return data[4].toInt() and 255
    }
}
