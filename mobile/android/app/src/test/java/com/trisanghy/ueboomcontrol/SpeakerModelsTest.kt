package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test

class SpeakerModelsTest {
    @Test fun officialModels(){
        assertEquals(8,SpeakerModels.official.distinct().size)
        for(model in SpeakerModels.official)assertEquals(model,SpeakerModels.fromModelNumber("Ultimate Ears "+model))
    }
    @Test fun legacyAndUnknown(){
        assertEquals("BOOM",SpeakerModels.fromName("UE BOOM"))
        assertEquals("MEGABOOM",SpeakerModels.fromName("MEGABOOM"))
        for(name in listOf("WONDERBOOM 4","MINIROLL","BLAST","MEGABLAST","BOOM 40","BOOM 4 fake","BOOM 3 custom",""))assertNull(SpeakerModels.fromName(name))
    }
    @Test fun knownColorCatalog(){
        val codes=listOf(0x60,0x110,0x46a,0x116,0x455,0x440,0x43d,0x425)
        assertEquals(SpeakerModels.official.toSet(),codes.mapNotNull{LabIdentity.lookup(it)?.model}.toSet())
    }
}
