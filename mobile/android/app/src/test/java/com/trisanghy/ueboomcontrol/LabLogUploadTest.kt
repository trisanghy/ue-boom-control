package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabLogUploadTest {
    @Test fun autoFlushOnlyWhenProbeRowsExist(){
        val dir=kotlin.io.path.createTempDirectory("boom-probes").toFile()
        try{
            val pending=java.io.File(dir,"pending")
            assertNull(LabLogUpload.prepare(pending,listOf("sample"),emptyList(),"model=BOOM 3",false,true))
            val b=LabLogUpload.prepare(pending,listOf("sample"),listOf("probe"),"model=BOOM 3",false,true)!!
            assertEquals(listOf("sample"),b.samples);assertEquals(listOf("probe"),b.probes)
            assertEquals(b.id,LabLogUpload.prepare(pending,emptyList(),emptyList(),"model=BOOM 3",false,true)!!.id)
        }finally{dir.deleteRecursively()}
    }
    @Test fun exactTenAndCrashSafeRetry(){
        val dir=kotlin.io.path.createTempDirectory("boom-upload").toFile()
        try{
            val pending=java.io.File(dir,"pending");val samples=java.io.File(dir,"samples");val probes=java.io.File(dir,"probes")
            val rows=(1..12).map{"sample-$it"}
            LabBatteryLog.atomicWrite(samples,rows);LabBatteryLog.atomicWrite(probes,listOf("p1","p2"))
            assertNull(LabLogUpload.prepare(pending,rows.take(9),listOf("p1"),"model=BOOM 3",false))
            val b=LabLogUpload.prepare(pending,rows,listOf("p1","p2"),"model=BOOM 3",false)!!
            assertEquals(10,b.samples.size)
            val retry=LabLogUpload.prepare(pending,rows+listOf("sample-13"),listOf("p1","p2","p3"),"changed",false)!!
            assertEquals(b.id,retry.id);assertEquals(b.text,retry.text)
            LabBatteryLog.append(samples,"sample-13");LabBatteryLog.append(probes,"p3")
            LabLogUpload.acknowledge(pending,samples,probes,b)
            assertEquals(listOf("sample-11","sample-12","sample-13"),LabBatteryLog.read(samples))
            assertEquals(listOf("p3"),LabBatteryLog.read(probes))
            assertFalse(pending.exists())
        }finally{dir.deleteRecursively()}
    }
    @Test fun configurationAndFullQueue(){
        assertNotNull(LabLogUpload.config("12345678-1234-1234-1234-123456789abc","a".repeat(40)))
        assertNull(LabLogUpload.config("https://other.example","a".repeat(40)))
        val dir=kotlin.io.path.createTempDirectory("boom-full").toFile()
        try{
            val file=java.io.File(dir,"samples")
            val rows=(1..LabBatteryLog.MAX_ROWS).map{"sample-$it"}
            LabBatteryLog.atomicWrite(file,rows)
            assertTrue(runCatching{LabBatteryLog.append(file,"new",true)}.isFailure)
            assertEquals(rows,LabBatteryLog.read(file))
        }finally{dir.deleteRecursively()}
    }
}
