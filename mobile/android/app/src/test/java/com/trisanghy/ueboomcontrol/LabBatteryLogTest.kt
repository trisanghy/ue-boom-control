package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabBatteryLogTest {
    @Test fun boundedAndIsolated(){
        val dir=kotlin.io.path.createTempDirectory("boom-log").toFile()
        try{
            val a=LabBatteryLog.file(dir,"00:11:22:33:44:55")
            val b=LabBatteryLog.file(dir,"00:11:22:33:44:56")
            for(i in 0..250)LabBatteryLog.append(a,LabBatteryLog.row(listOf(i,"ok")))
            LabBatteryLog.append(b,"other")
            assertEquals(240,LabBatteryLog.read(a).size)
            assertEquals("11\tok",LabBatteryLog.read(a).first())
            assertEquals("250\tok",LabBatteryLog.read(a).last())
            assertEquals(listOf("other"),LabBatteryLog.read(b))
        }finally{dir.deleteRecursively()}
    }
    @Test fun rowSanitizesFields(){
        assertEquals("1\t-\ta b c",LabBatteryLog.row(listOf(1,null,"a\tb\nc")))
        assertEquals(28,LabBatteryLog.HEADER.split('\t').size)
    }
}
