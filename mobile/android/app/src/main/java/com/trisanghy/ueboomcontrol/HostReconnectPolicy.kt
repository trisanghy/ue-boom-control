package com.trisanghy.ueboomcontrol

internal object HostReconnectPolicy {
    enum class Action { READY, RECOVER_CONTROL, TARGETED_WAKE, SYSTEM_AUDIO }
    // An A2DP link does not prove selection as the active media output.
    fun choose(audioConnected:Boolean,activeHere:Boolean,controlVerified:Boolean,localHostKnown:Boolean):Action =
        when {
            audioConnected && activeHere && controlVerified -> Action.READY
            audioConnected && activeHere -> Action.RECOVER_CONTROL
            audioConnected -> Action.SYSTEM_AUDIO
            localHostKnown -> Action.TARGETED_WAKE
            else -> Action.SYSTEM_AUDIO
        }
}
