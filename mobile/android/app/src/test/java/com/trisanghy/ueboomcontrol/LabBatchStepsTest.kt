package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabBatchStepsTest{
    @Test fun detailedSteps(){
        val s=listOf(LabBatchStatus.Step("a","Đọc pin","ok",1234),LabBatchStatus.Step("b","Đọc âm lượng","waiting",null))
        val b=LabBatchStatus("batch",2,1,1,0,100,1000,s)
        assertEquals(50,b.percent)
        assertEquals(1234L,b.steps.first().durationMs)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectMismatchedStepCounts(){
        LabBatchStatus("batch",2,1,1,0,100,1000,listOf(LabBatchStatus.Step("a","Đọc pin","waiting",null)))
    }
}
