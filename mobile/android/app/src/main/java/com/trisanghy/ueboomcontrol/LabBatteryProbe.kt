package com.trisanghy.ueboomcontrol

import java.io.InputStream
import java.io.OutputStream
import java.io.IOException

/** Read-only protocol experiments. One fresh socket per case, no writes to settings. */
internal object LabBatteryProbe {
    enum class Query(val command:Int,val reply:Int,val payloadSize:Int) {
        CHARGING(0x0175,0x0176,12), SOC(0x0183,0x0184,10)
    }
    data class Case(val first:Query,val second:Query?=null,val gapMs:Long=0) {
        val label:String get()=first.name+(second?.let{"_"+it.name+"_"+gapMs} ?: "_alone")
    }
    val cases=listOf(Case(Query.CHARGING),Case(Query.SOC))+
        listOf(0L,200L,500L,1000L).flatMap{gap->
            listOf(Case(Query.CHARGING,Query.SOC,gap),Case(Query.SOC,Query.CHARGING,gap))
        }
    data class Trace(val query:Query,var txAt:Long?=null,var rxAt:Long?=null,
        var frame:ByteArray?=null,val ignored:MutableList<String> = mutableListOf()){
        val payload:ByteArray? get()=frame?.takeIf{it.size==query.payloadSize+3}?.copyOfRange(3,query.payloadSize+3)
        val tx:String get()=LabDiagnostics.hex(LabIdentity.frame(query.command))
        val rx:String? get()=frame?.let{LabDiagnostics.hex(it)}
        val latency:Long? get()=rxAt?.let{end->txAt?.let{end-it}}
    }
    data class Result(val first:Trace,val second:Trace?,val status:String) {
        private fun trace(q:Query)=listOfNotNull(first,second).firstOrNull{it.query==q}
        val charging:ByteArray? get()=trace(Query.CHARGING)?.payload
        val soc:ByteArray? get()=trace(Query.SOC)?.payload
        val overlap9:Boolean? get()=charging?.let{c->soc?.let{s->c.copyOfRange(1,10).contentEquals(s.copyOfRange(1,10))}}
        val sameSoc:Boolean? get()=charging?.let{c->soc?.let{s->c[4]==s[0]}}
        val actualGap:Long? get()=second?.txAt?.let{tx->first.rxAt?.let{tx-it}}
    }
    fun run(case:Case,input:InputStream,out:OutputStream,clock:()->Long,
            pause:(Long)->Unit,cancelled:()->Boolean):Result {
        val first=Trace(case.first)
        val second=case.second?.let{Trace(it)}
        fun query(t:Trace){
            if(cancelled())throw java.io.InterruptedIOException("cancelled")
            t.txAt=clock()
            out.write(LabIdentity.frame(t.query.command));out.flush()
            repeat(16){
                if(cancelled())throw java.io.InterruptedIOException("cancelled")
                val frame=Protocol.frame(input)
                val id=if(frame.size>=3)((frame[1].toInt() and 255) shl 8) or (frame[2].toInt() and 255) else -1
                if(id==t.query.reply){
                    t.rxAt=clock();t.frame=frame
                    if(t.payload==null)throw IOException("unexpected_length")
                    return
                }
                // Unknown notifications may carry identifying data: keep only ID and size.
                t.ignored.add(id.toString(16)+":"+frame.size)
            }
            throw IOException("missing_reply")
        }
        val status=try{
            query(first)
            if(second!=null){
                if(case.gapMs>0)pause(case.gapMs)
                query(second)
            }
            "ok"
        }catch(e:Exception){
            if(cancelled())"cancelled" else e.javaClass.simpleName+":"+
                (if(e.message in listOf("unexpected_length","missing_reply"))e.message else "read_failed")
        }
        return Result(first,second,status)
    }
    const val HEADER="run_epoch_ms\tcase\trequested_gap_ms\tactual_gap_ms\tcase_epoch_ms\tvolume31_start\tvolume31_end\tmode_start\tmode_end\tphone_music_active\tselected_route\tplug_annotation\tplug_annotation_epoch_ms\tble_cached\tble_age_ms\tfirst_tx\tfirst_tx_at_ms\tfirst_rx\tfirst_rx_at_ms\tfirst_latency_ms\tfirst_ignored_ids\tsecond_tx\tsecond_tx_at_ms\tsecond_rx\tsecond_rx_at_ms\tsecond_latency_ms\tsecond_ignored_ids\toverlap9\tsame_soc\tstatus"
}
