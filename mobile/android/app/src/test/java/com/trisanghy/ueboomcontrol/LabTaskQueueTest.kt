package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class LabTaskQueueTest{
    @Test fun orderedPendingAndNoReplay(){
        val tasks=listOf("a","b","c")
        assertEquals(listOf("a","b","c"),LabTaskQueue.pending(tasks,emptySet()){it})
        assertEquals(listOf("b","c"),LabTaskQueue.pending(tasks,setOf("a")){it})
        assertEquals(listOf("c"),LabTaskQueue.pending(tasks,setOf("a","b")){it})
        assertTrue(LabTaskQueue.pending(tasks,tasks.toSet()){it}.isEmpty())
    }
    @Test fun rejectDuplicateAndOversize(){
        assertTrue(LabTaskQueue.pending(listOf("a","a"),emptySet()){it}.isEmpty())
        assertTrue(LabTaskQueue.pending((0..32).map{it.toString()},emptySet()){it}.isEmpty())
    }
}
