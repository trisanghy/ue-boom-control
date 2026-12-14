package com.trisanghy.ueboomcontrol
import org.junit.Test
import org.junit.Assert.*

class LabConnectionObservationTest {
    @Test fun distinguishUnknownAndLocal(){
        val proof=LabPassiveBeacon.Observation(80,true,true)
        assertEquals(LabConnectionObservation.State.LOCAL,LabConnectionObservation.state(true,false,proof))
        assertEquals(LabConnectionObservation.State.OTHER_LIKELY,LabConnectionObservation.state(false,true,proof))
        assertEquals(LabConnectionObservation.State.AUDIO_UNCONFIRMED,LabConnectionObservation.state(false,false,proof))
        assertEquals(LabConnectionObservation.State.UNKNOWN,LabConnectionObservation.state(false,true,null))
        assertEquals(LabConnectionObservation.State.AWAKE_NO_AUDIO,LabConnectionObservation.state(false,true,LabPassiveBeacon.Observation(null,true,false)))
        assertEquals(LabConnectionObservation.State.STANDBY_REPORTED,LabConnectionObservation.state(false,true,LabPassiveBeacon.Observation(null,false,false)))
    }
    @Test fun boom3RawFlagsNotConnectionProof(){
        val data=ByteArray(19);data[4]=0x60
        for(i in 0..5)data[12+i]=(i+1).toByte()
        assertEquals(0x60,LabConnectionObservation.boom3Flags(data,true,"01:02:03:04:05:06","BOOM 3"))
        assertNull(LabConnectionObservation.boom3Flags(data,true,"01:02:03:04:05:07","BOOM 3"))
        assertNull(LabConnectionObservation.boom3Flags(data,false,"01:02:03:04:05:06","BOOM 3"))
        assertNull(LabConnectionObservation.boom3Flags(data,true,"01:02:03:04:05:06","MEGABOOM 3"))
    }
}
