package com.trisanghy.ueboomcontrol
import org.junit.Assert.*
import org.junit.Test
class LabLogUploadTest {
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
            assertEquals(b.digest,retry.digest)
            assertFalse(LabLogUpload.receipt("ok",b.digest))
            assertFalse(LabLogUpload.receipt("BOOM_STORED_V1 "+"0".repeat(64),b.digest))
            assertTrue(LabLogUpload.receipt("BOOM_STORED_V1 "+b.digest,b.digest))
            LabBatteryLog.append(samples,"sample-13");LabBatteryLog.append(probes,"p3")
            LabLogUpload.acknowledge(pending,samples,probes,b)
            assertEquals(listOf("sample-11","sample-12","sample-13"),LabBatteryLog.read(samples))
            assertEquals(listOf("p3"),LabBatteryLog.read(probes))
            LabLogUpload.acknowledge(pending,samples,probes,b)
            assertEquals(3,LabBatteryLog.read(samples).size)
            assertFalse(pending.exists())
        }finally{dir.deleteRecursively()}
    }
    @Test fun validHttpsOnly(){
        val token="a".repeat(40)
        assertNotNull(LabLogUpload.config("https://relay.example/v1/batches",token))
        assertNull(LabLogUpload.config("http://relay.example/v1/batches",token))
        assertNull(LabLogUpload.config("https://user@relay.example/v1/batches",token))
        assertNull(LabLogUpload.config("https://relay.example/v1/batches?secret=x",token))
        assertNull(LabLogUpload.config("https://relay.example/v1/batches","bad"))
    }
    @Test fun fullOutboxDoesNotDiscard(){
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
