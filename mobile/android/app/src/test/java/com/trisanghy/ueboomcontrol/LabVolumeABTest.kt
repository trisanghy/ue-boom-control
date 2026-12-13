package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabVolumeABTest {
    @Test fun pairedBothDirectionsAndRestored(){
        for(reverse in listOf(false,true)){
            var level=2;var time=0L
            val result=LabVolumeAB.run(level,reverse,{level},{p->
                level=when(p[2].toInt() and 255){0xbb->level+if(p[4]==0.toByte())1 else -1;0x8d->p[3].toInt();else->error("unexpected")}
            },{time+=it},{time},{true})
            assertTrue(result.ok);assertEquals(2,level)
            assertEquals(4,result.steps.size)
            assertEquals(if(reverse)LabVolumeAB.Strategy.DIRECT32 else LabVolumeAB.Strategy.RELATIVE_FIRST,result.steps.first().strategy)
            assertEquals(listOf(2,4,2,4),result.steps.map{it.before})
            assertEquals(4,result.steps.filter{it.strategy==LabVolumeAB.Strategy.RELATIVE_FIRST}.sumOf{it.writes.size})
            assertEquals(2,result.steps.filter{it.strategy==LabVolumeAB.Strategy.DIRECT32}.sumOf{it.writes.size})
        }
    }
    @Test fun directMismatchDoesNotRetryOrPretendSuccess(){
        var writes=0
        val result=LabVolumeAB.run(2,true,{2},{writes++},{},{0L},{true})
        assertFalse(result.ok);assertFalse(result.restored);assertEquals(1,writes)
        assertEquals("readback_mismatch",result.steps.single().error)
    }
    @Test fun cancelledNeverWrites(){
        val result=LabVolumeAB.run(2,false,{2},{error("write")},{},{0L},{false})
        assertFalse(result.ok);assertTrue(result.steps.isEmpty())
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsUnsafeBaseline(){
        LabVolumeAB.run(10,false,{10},{error("write")},{},{0L},{true})
    }
}
