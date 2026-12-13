package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabFirstConnectionPolicyTest {
    @Test fun cachedIdentityDoesNotReadAgain(){
        assertFalse(LabFirstConnectionPolicy.needsIdentity("NTS UE BOOM 5",true))
        assertTrue(LabFirstConnectionPolicy.needsIdentity(null,true))
        assertTrue(LabFirstConnectionPolicy.needsIdentity("NTS UE BOOM 5",false))
        assertFalse(LabFirstConnectionPolicy.needsName("NTS UE BOOM 5"))
    }
    @Test fun promptWaitsAndNeverRepeatsAfterDecision(){
        val at=1000L
        assertFalse(LabFirstConnectionPolicy.promptDue(true,null,at,10999L,true))
        assertTrue(LabFirstConnectionPolicy.promptDue(true,null,at,11000L,true))
        assertFalse(LabFirstConnectionPolicy.promptDue(true,"keep",at,11000L,true))
        assertFalse(LabFirstConnectionPolicy.promptDue(true,"auto",at,11000L,true))
        assertFalse(LabFirstConnectionPolicy.promptDue(true,null,at,11000L,false))
        assertFalse(LabFirstConnectionPolicy.promptDue(false,null,at,11000L,true))
        assertFalse(LabFirstConnectionPolicy.promptDue(true,null,at,999L,true))
    }
}
