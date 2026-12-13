package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabBatchStatusTest {
    @Test fun confirmedProgress(){
        val b=LabBatchStatus("batch-100",100,12,11,1,100,1000)
        assertEquals(12,b.percent)
        assertFalse(b.complete)
        assertTrue(b.expired(1000))
        assertTrue(b.copy(done=100,ok=99,failed=1).complete)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectInvalidCounts(){
        LabBatchStatus("batch",100,2,3,0,100,1000)
    }
}
