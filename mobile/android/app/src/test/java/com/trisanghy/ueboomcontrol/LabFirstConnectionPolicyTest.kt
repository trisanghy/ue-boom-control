package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabFirstConnectionPolicyTest {
    @Test fun retryIncompleteFieldsOnlyWithinBudget(){
        val policy=LabFirstConnectionPolicy
        assertEquals(listOf("firmware","serial"),policy.missingInfo(null,""))
        assertEquals(listOf("serial"),policy.missingInfo("1.4.38",null))
        assertTrue(policy.missingInfo("1.4.38","ABC").isEmpty())
        assertTrue(policy.retryIdentity(false,false,1))
        assertTrue(policy.retryIdentity(true,true,2))
        assertFalse(policy.retryIdentity(false,true,3))
        assertFalse(policy.retryIdentity(true,false,0))
    }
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
