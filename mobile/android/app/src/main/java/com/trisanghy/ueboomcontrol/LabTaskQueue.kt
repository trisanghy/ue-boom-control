package com.trisanghy.ueboomcontrol

/** Select one task only. An unexpired, unconsumed task keeps its declared order. */
internal object LabTaskQueue {
    const val MAX_TASKS=32
    const val MAX_TEXT=32768
    fun <T> pending(tasks:List<T>,done:Set<String>,id:(T)->String):List<T>{
        if(tasks.size>MAX_TASKS || tasks.map(id).distinct().size!=tasks.size)return emptyList()
        return tasks.filter{ id(it) !in done }
    }
}
