package com.trisanghy.ueboomcontrol

import java.io.File
import java.util.Base64
import java.util.UUID

/** Durable snapshot; retries use the exact same bytes and ID. All disk calls use batteryWorker. */
internal object LabLogUpload {
    const val BATCH=10
    const val PROBES=40
    const val MAX_BYTES=160_000
    data class Config(val channel:String,val token:String)
    data class Batch(val samples:List<String>,val probes:List<String>,val text:String,val id:String=UUID.randomUUID().toString()){
        val bytes:ByteArray get()=text.toByteArray(Charsets.UTF_8)
    }
    fun config(channel:String,token:String):Config? {
        if(!channel.matches(Regex("[a-f0-9-]{36}")) || !token.matches(Regex("[A-Za-z0-9_-]{32,255}")))return null
        return Config(channel,token)
    }
    private fun encode(s:String)=Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun decode(s:String)=String(Base64.getDecoder().decode(s),Charsets.UTF_8)
    fun prepare(pending:File,rows:List<String>,probes:List<String>,header:String,manual:Boolean,flushProbes:Boolean=false):Batch? {
        if(pending.isFile){
            val parts=pending.readLines()
            val legacy=parts.firstOrNull()=="BOOM_OUTBOX_1"
            require(legacy || parts.firstOrNull()=="BOOM_OUTBOX_2")
            val n=parts[1].toInt();val p=parts[2].toInt()
            val start=if(legacy)4 else 5
            require(n in 0..BATCH && p in 0..PROBES && n+p>0 && parts.size==start+n+p)
            val id=if(legacy)UUID.randomUUID().toString() else parts[4]
            require(id.matches(Regex("[a-f0-9-]{36}")))
            val batch=Batch(parts.subList(start,start+n).map(::decode),parts.subList(start+n,parts.size).map(::decode),decode(parts[3]),id)
            require(batch.bytes.size in 1..MAX_BYTES)
            if(legacy)LabBatteryLog.atomicWrite(pending,parts.take(4).mapIndexed{i,v->if(i==0)"BOOM_OUTBOX_2" else v}+id+parts.drop(4))
            return batch
        }
        if(!manual && rows.size<BATCH && !(flushProbes && probes.isNotEmpty()))return null
        val selected=rows.take(BATCH);val extra=probes.take(PROBES)
        if(selected.isEmpty() && extra.isEmpty())return null
        val text=buildString{
            append("BOOM_BATTERY_LOG_V1\n"+header+"\n")
            append("mode: 1=playing,0=idle,2=mic,-1=unknown; volume=0..31; raw units unverified; plug_annotation=user observation; '-'=missing\n")
            append("rows="+selected.size+"/"+selected.size+"; interval_ms="+LabBatteryLog.INTERVAL_MS+"\n")
            append(LabBatteryLog.HEADER+"\n"+selected.joinToString("\n"))
            if(extra.isNotEmpty())append("\n\nBOOM_BATTERY_PROBE_V1\n"+LabBatteryProbe.HEADER+"\n"+extra.joinToString("\n"))
        }
        val batch=Batch(selected,extra,text)
        require(batch.bytes.size in 1..MAX_BYTES)
        LabBatteryLog.atomicWrite(pending,listOf("BOOM_OUTBOX_2",selected.size.toString(),extra.size.toString(),encode(text),batch.id)+selected.map(::encode)+extra.map(::encode))
        return batch
    }
    fun acknowledge(pending:File,samples:File,probes:File,batch:Batch){
        // Retrying after a crash is safe: remove only exact acknowledged rows, never newer samples.
        LabBatteryLog.removeExact(samples,batch.samples)
        LabBatteryLog.removeExact(probes,batch.probes)
        check(!pending.exists() || pending.delete()){"Không xóa được bản chờ gửi"}
    }
    fun send(config:Config,batch:Batch):Boolean =
        LabGitExchange.put(config,"logs/"+config.channel+"/"+batch.id+".txt",batch.text)
}
