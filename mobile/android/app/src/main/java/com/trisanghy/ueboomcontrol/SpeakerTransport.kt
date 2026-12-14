package com.trisanghy.ueboomcontrol

/** Shared, capability-based transport policy. Model names are route hints only.
 * No new model-specific wire commands are assumed.
 */
internal object SpeakerTransport {
    const val UE_SERVICE="000061fe-0000-1000-8000-00805f9b34fb"
    const val POWER="c6d6dc0d-07f5-47ef-9b59-630622b01fd3"
    const val BATTERY_SERVICE="0000180f-0000-1000-8000-00805f9b34fb"
    const val BATTERY="00002a19-0000-1000-8000-00805f9b34fb"

    enum class PowerRoute { LINKED_BLE, PAIRED_BLE, CLASSIC_OFF, UNAVAILABLE }

    fun powerRoute(model:String?,on:Boolean,linked:Boolean,connected:Boolean):PowerRoute {
        if(linked)return PowerRoute.LINKED_BLE
        if(on)return PowerRoute.PAIRED_BLE
        // BOOM 3 retains its established Classic fallback. Other catalogued
        // models must discover the UE BLE power characteristic before a write.
        if(model!=null && model!="BOOM 3" &&
            (model in SpeakerModels.official || model in SpeakerModels.legacy))
            return PowerRoute.PAIRED_BLE
        if((model==null || model=="BOOM 3") && connected)return PowerRoute.CLASSIC_OFF
        return PowerRoute.UNAVAILABLE
    }

    // Input consists only of characteristics with the exact UUID and required
    // read/write property. Prefer the documented service; never guess between duplicates.
    fun characteristicIndex(services:List<String>,preferred:List<String>):Int?{
        for(service in preferred){
            val matches=services.indices.filter{services[it].equals(service,true)}
            if(matches.isNotEmpty())return matches.singleOrNull()
        }
        return services.indices.singleOrNull()
    }
}
