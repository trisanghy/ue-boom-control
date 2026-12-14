package com.trisanghy.ueboomcontrol

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import java.util.UUID

/** Same discovery logic for foreground, widget and scheduled commands. */
internal object SpeakerGatt {
    private fun find(gatt:BluetoothGatt,id:String,properties:Int,preferred:List<String>):BluetoothGattCharacteristic?{
        val uuid=UUID.fromString(id)
        val candidates=gatt.services.flatMap{service->
            service.characteristics.filter{it.uuid==uuid && it.properties and properties!=0}
                .map{service.uuid.toString() to it}
        }
        return SpeakerTransport.characteristicIndex(candidates.map{it.first},preferred)?.let{candidates[it].second}
    }
    fun power(gatt:BluetoothGatt)=find(gatt,SpeakerTransport.POWER,
        BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
        listOf(SpeakerTransport.UE_SERVICE))
    fun battery(gatt:BluetoothGatt)=find(gatt,SpeakerTransport.BATTERY,
        BluetoothGattCharacteristic.PROPERTY_READ,
        listOf(SpeakerTransport.BATTERY_SERVICE,SpeakerTransport.UE_SERVICE))
}
