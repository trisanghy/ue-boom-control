package com.trisanghy.ueboomcontrol

import java.net.URL
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

/** A fixed repository and branch. No arbitrary network host, downloaded code, or raw speaker writes. */
internal object LabGitExchange {
    const val REPO="trisanghy/ue-boom-control"
    const val BRANCH="experiment/ue-boom-lab-exchange"
    private const val MAX=512_000
    data class Response(val status:Int,val body:String)
    private fun request(config:LabLogUpload.Config,path:String,body:String?=null):Response {
        require(path.matches(Regex("[A-Za-z0-9/_\\-.]+")) && !path.contains(".."))
        val url="https://api.github.com/repos/"+REPO+"/contents/exchange/"+path+
            (if(body==null)"?ref=experiment%2Fue-boom-lab-exchange" else "")
        val c=URL(url).openConnection() as HttpsURLConnection
        c.instanceFollowRedirects=false;c.connectTimeout=8000;c.readTimeout=10000
        c.setRequestProperty("Authorization","Bearer "+config.token)
        c.setRequestProperty("Accept","application/vnd.github+json")
        c.setRequestProperty("X-GitHub-Api-Version","2022-11-28")
        if(body!=null){
            val bytes=body.toByteArray(Charsets.UTF_8)
            c.requestMethod="PUT";c.doOutput=true
            c.setRequestProperty("Content-Type","application/json")
            c.setFixedLengthStreamingMode(bytes.size)
        }
        try{
            if(body!=null)c.outputStream.use{it.write(body.toByteArray(Charsets.UTF_8))}
            val code=c.responseCode
            val input=if(code in 200..299)c.inputStream else c.errorStream
            val result=input?.use{
                val out=java.io.ByteArrayOutputStream();val buf=ByteArray(4096)
                while(true){val n=it.read(buf);if(n<0)break;require(out.size()+n<=MAX);out.write(buf,0,n)}
                out.toString("UTF-8")
            }.orEmpty()
            return Response(code,result)
        }finally{c.disconnect()}
    }
    fun get(config:LabLogUpload.Config,path:String):String? {
        val r=request(config,path)
        if(r.status==404)return null
        require(r.status==200){"GitHub HTTP "+r.status}
        val json=JSONObject(r.body)
        require(json.optString("encoding")=="base64")
        return String(Base64.getMimeDecoder().decode(json.getString("content")),Charsets.UTF_8)
    }
    fun put(config:LabLogUpload.Config,path:String,text:String):Boolean{
        require(text.toByteArray(Charsets.UTF_8).size<=LabLogUpload.MAX_BYTES)
        val existing=get(config,path)
        if(existing!=null)return existing==text
        val body=JSONObject().put("message","lab exchange: "+path.substringAfterLast('/'))
            .put("branch",BRANCH).put("content",Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))).toString()
        val r=request(config,path,body)
        // Creation response is the receipt. If ambiguous/conflict, read the same file on retry.
        if(r.status==201)return true
        if(r.status in listOf(409,422,200))return get(config,path)==text
        return false
    }
    data class Task(val id:String,val action:String,val expires:Long,val target:Int?,val gap:Long,val reverse:Boolean,val media:String?=null)
    fun task(text:String,now:Long):Task?=runCatching{
        require(text.length<=4096)
        parseTask(JSONObject(text),now)
    }.getOrNull()
    private fun parseTask(j:JSONObject,now:Long):Task{
        val id=j.getString("id")
        val action=j.getString("action")
        val expires=j.getLong("expires_epoch_ms")
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(action in setOf("battery_pair","read_volume","volume_step","volume_battery","probe_suite","media_test","read_identity","read_firmware","read_hardware","sound_test","announce_battery","volume_ab"))
        require(expires>now && expires-now<=3600000L)
        val target=if(action=="volume_step" || action=="volume_battery")j.getInt("target31").also{require(LabRemoteVolumePolicy.targetAllowed(it))} else null
        val gap=j.optLong("gap_ms",500)
        require(gap in listOf(0L,200L,500L,1000L))
        val media=if(action=="media_test")j.getString("media").also{require(it in setOf("play","pause","next","previous"))} else null
        return Task(id,action,expires,target,gap,j.optBoolean("reverse",false),media)
    }
    fun batch(text:String):LabBatchStatus? = runCatching{
        require(text.length<=LabTaskQueue.MAX_TEXT)
        val j=JSONObject(text).getJSONObject("batch")
        val a=j.optJSONArray("steps")
        val steps=if(a==null)emptyList() else {
            require(a.length()<=1000)
            (0 until a.length()).map{i->
                val v=a.getJSONObject(i)
                LabBatchStatus.Step(v.getString("id"),v.getString("name"),v.getString("status"),if(v.isNull("duration_ms"))null else v.getLong("duration_ms"))
            }
        }
        LabBatchStatus(j.getString("id"),j.getInt("total"),j.getInt("done"),j.getInt("ok"),j.getInt("failed"),j.getLong("started_epoch_ms"),j.getLong("deadline_epoch_ms"),steps,if(j.isNull("finished_epoch_ms"))null else j.getLong("finished_epoch_ms"))
    }.getOrNull()
    fun tasks(text:String,now:Long):List<Task> = runCatching{
        require(text.length<=LabTaskQueue.MAX_TEXT)
        val j=JSONObject(text)
        if(!j.has("tasks"))return@runCatching listOfNotNull(runCatching{parseTask(j,now)}.getOrNull())
        val arr=j.getJSONArray("tasks")
        require(arr.length() in 1..LabTaskQueue.MAX_TASKS)
        // Expired entries are skipped; invalid/duplicate IDs reject the whole queue.
        val ids=(0 until arr.length()).map{arr.getJSONObject(it).getString("id")}
        require(ids.distinct().size==ids.size && ids.all{it.matches(Regex("[A-Za-z0-9_-]{1,64}"))})
        (0 until arr.length()).mapNotNull{i->
            val entry=arr.getJSONObject(i)
            if(entry.getLong("expires_epoch_ms")<=now)null else parseTask(entry,now)
        }
    }.getOrDefault(emptyList())
}
