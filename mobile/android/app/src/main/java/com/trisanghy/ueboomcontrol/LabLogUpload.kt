package com.trisanghy.ueboomcontrol

import java.io.File
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

/** Durable snapshot; retries use the exact same bytes and ID. All disk calls use batteryWorker. */
internal object LabLogUpload {
    const val BATCH=10
    const val PROBES=40
    const val MAX_BYTES=160_000
    data class Config(val endpoint:String,val token:String)
    data class Batch(val samples:List<String>,val probes:List<String>,val text:String){
        val bytes:ByteArray get()=text.toByteArray(Charsets.UTF_8)
        val digest:String get()=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun config(endpoint:String,token:String):Config? {
        val url=runCatching{URI(endpoint.trim())}.getOrNull() ?: return null
        if(url.scheme!="https" || url.host.isNullOrBlank() || url.userInfo!=null ||
            url.rawQuery!=null || url.rawFragment!=null || url.path.isNullOrBlank() ||
            !token.matches(Regex("[A-Za-z0-9_-]{32,128}")))return null
        return Config(url.toASCIIString(),token)
    }
    private fun encode(s:String)=Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun decode(s:String)=String(Base64.getDecoder().decode(s),Charsets.UTF_8)
    fun prepare(pending:File,rows:List<String>,probes:List<String>,header:String,manual:Boolean):Batch? {
        if(pending.isFile){
            val parts=pending.readLines()
            require(parts.size in 4..54 && parts[0]=="BOOM_OUTBOX_1")
            val n=parts[1].toInt();val p=parts[2].toInt()
            require(n in 0..BATCH && p in 0..PROBES && n+p>0 && parts.size==4+n+p)
            val batch=Batch(parts.subList(4,4+n).map(::decode),parts.subList(4+n,parts.size).map(::decode),decode(parts[3]))
            require(batch.bytes.size in 1..MAX_BYTES)
            return batch
        }
        if(!manual && rows.size<BATCH)return null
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
        LabBatteryLog.atomicWrite(pending,listOf("BOOM_OUTBOX_1",selected.size.toString(),extra.size.toString(),encode(text))+selected.map(::encode)+extra.map(::encode))
        return batch
    }
    fun acknowledge(pending:File,samples:File,probes:File,batch:Batch){
        // Retrying after a crash is safe: remove only exact acknowledged rows, never newer samples.
        LabBatteryLog.removeExact(samples,batch.samples)
        LabBatteryLog.removeExact(probes,batch.probes)
        check(!pending.exists() || pending.delete()){"Không xóa được bản chờ gửi"}
    }
    fun receipt(body:String,digest:String):Boolean {
        // Receiver contract is a single canonical line; no generic 200/HTML success.
        return body.trim()=="BOOM_STORED_V1 "+digest
    }
    fun send(config:Config,batch:Batch):Boolean {
        val c=URL(config.endpoint).openConnection() as HttpsURLConnection
        c.instanceFollowRedirects=false
        c.connectTimeout=8000;c.readTimeout=10000
        c.requestMethod="POST";c.doOutput=true
        c.setRequestProperty("Authorization","Bearer "+config.token)
        c.setRequestProperty("Content-Type","text/plain; charset=utf-8")
        c.setRequestProperty("X-BOOM-Batch",batch.digest)
        c.setFixedLengthStreamingMode(batch.bytes.size)
        try{
            c.outputStream.use{it.write(batch.bytes)}
            if(c.responseCode !in listOf(200,201))return false
            val result=c.inputStream.use{input->
                val buffer=ByteArray(256);val out=java.io.ByteArrayOutputStream()
                while(true){val n=input.read(buffer);if(n<0)break;if(out.size()+n>256)return false;out.write(buffer,0,n)}
                out.toString("UTF-8")
            }
            return receipt(result,batch.digest)
        }finally{c.disconnect()}
    }
}
