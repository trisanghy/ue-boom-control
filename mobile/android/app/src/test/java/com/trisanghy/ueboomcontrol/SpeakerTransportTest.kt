package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class SpeakerTransportTest {
    @Test fun linkedBleAlwaysWins(){
        for(model in SpeakerModels.official+SpeakerModels.legacy){
            assertEquals(SpeakerTransport.PowerRoute.LINKED_BLE,SpeakerTransport.powerRoute(model,true,true,false))
            assertEquals(SpeakerTransport.PowerRoute.LINKED_BLE,SpeakerTransport.powerRoute(model,false,true,true))
        }
    }
    @Test fun otherModelsUseDiscoveredBleRatherThanClassicOff(){
        for(model in (SpeakerModels.official+SpeakerModels.legacy).filter{it!="BOOM 3"}){
            assertEquals(SpeakerTransport.PowerRoute.PAIRED_BLE,SpeakerTransport.powerRoute(model,false,false,true))
            assertEquals(SpeakerTransport.PowerRoute.PAIRED_BLE,SpeakerTransport.powerRoute(model,false,false,false))
        }
    }
    @Test fun preserveBoom3Fallback(){
        assertEquals(SpeakerTransport.PowerRoute.CLASSIC_OFF,SpeakerTransport.powerRoute("BOOM 3",false,false,true))
        assertEquals(SpeakerTransport.PowerRoute.UNAVAILABLE,SpeakerTransport.powerRoute("BOOM 3",false,false,false))
        assertEquals(SpeakerTransport.PowerRoute.PAIRED_BLE,SpeakerTransport.powerRoute("BOOM 3",true,false,false))
        assertEquals(SpeakerTransport.PowerRoute.CLASSIC_OFF,SpeakerTransport.powerRoute(null,false,false,true))
    }
    @Test fun preferKnownServiceAndRejectAmbiguity(){
        val ue=SpeakerTransport.UE_SERVICE
        val bas=SpeakerTransport.BATTERY_SERVICE
        assertEquals(1,SpeakerTransport.characteristicIndex(listOf("other",ue),listOf(ue)))
        assertEquals(1,SpeakerTransport.characteristicIndex(listOf(ue,bas),listOf(bas,ue)))
        assertEquals(0,SpeakerTransport.characteristicIndex(listOf(ue),listOf(bas,ue)))
        assertEquals(0,SpeakerTransport.characteristicIndex(listOf("other"),listOf(ue)))
        assertNull(SpeakerTransport.characteristicIndex(listOf("a","b"),listOf(ue)))
        assertNull(SpeakerTransport.characteristicIndex(listOf(ue,ue),listOf(ue)))
        assertNull(SpeakerTransport.characteristicIndex(emptyList(),listOf(ue)))
    }
    @Test fun sharedPowerPacket(){
        assertArrayEquals(byteArrayOf(0,0,0,0,0,0,1),Protocol.automaticPower(true))
        assertArrayEquals(byteArrayOf(0,0,0,0,0,0,2),Protocol.automaticPower(false))
    }
}
