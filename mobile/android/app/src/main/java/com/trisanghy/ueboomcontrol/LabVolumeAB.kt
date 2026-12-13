package com.trisanghy.ueboomcontrol

/** Paired physical-volume experiment: unchanged production path, direct32 candidate.
 * Both strategies use the same connected socket and verified start/end levels.
 * No fallback on candidate failure, no repeat write after uncertain response. */
internal object LabVolumeAB {
    enum class Strategy { RELATIVE_FIRST, DIRECT32 }
    data class Step(val strategy:Strategy,val before:Int,val target:Int,val actual:Int?,val elapsed:Long,
        val reads:Int,val writes:List<String>,val error:String?)
    data class Result(val steps:List<Step>,val restored:Boolean){
        val ok:Boolean get()=steps.size==4 && restored && steps.all{it.actual==it.target && it.error==null}
        fun log():String=buildString{
            append("ab_schema=1\nab_complete="+ok+"\nab_restored="+restored+"\nab_steps="+steps.size)
            for((i,s) in steps.withIndex()){
                append("\nab_step_"+i+"="+s.strategy+","+s.before+","+s.target+","+s.actual+","+s.elapsed+","+s.reads+","+s.writes.size+","+s.writes.joinToString(";")+","+(s.error ?: "ok"))
            }
        }
    }
    fun run(initial:Int,reverse:Boolean,read:()->Int,write:(ByteArray)->Unit,pause:(Long)->Unit,
        clock:()->Long,allowed:()->Boolean):Result{
        require(LabRemoteVolumePolicy.targetAllowed(initial))
        val target=if(initial<=LabRemoteVolumePolicy.MAX-2)initial+2 else initial-2
        val a=Strategy.RELATIVE_FIRST;val b=Strategy.DIRECT32
        val order=if(reverse)listOf(b,a,a,b) else listOf(a,b,b,a)
        val steps=mutableListOf<Step>()
        var current=initial
        for((i,strategy) in order.withIndex()){
            if(!allowed())break
            val dest=if(i%2==0)target else initial
            require(LabRemoteVolumePolicy.changeAllowed(current,dest))
            val before=current
            val started=clock();var reads=0;val writes=mutableListOf<String>();var observed:Int?=null
            fun check(){if(!allowed())throw java.io.InterruptedIOException("cancelled")}
            fun r():Int{check();reads++;return read().also{observed=it}}
            fun w(packet:ByteArray){check();writes.add(LabDiagnostics.hex(packet));write(packet)}
            var error:String?=null
            try{
                if(r()!=before)throw java.io.IOException("baseline_changed")
                if(strategy==a){
                    Protocol.trackVolume(before,{if(allowed())dest else -1},{r()},{w(it)},{pause(it)})
                }else{
                    w(Protocol.writeVolume(dest));pause(15)
                    if(r()==before){pause(150);if(r()==before){pause(350);r()}}
                }
                if(observed!=dest)error="readback_mismatch"
                else if(!allowed())error="cancelled"
            }catch(e:Exception){
                error=if(!allowed())"cancelled" else if(e.message=="baseline_changed")"baseline_changed" else e.javaClass.simpleName
            }
            steps.add(Step(strategy,before,dest,observed,(clock()-started).coerceAtLeast(0),reads,writes.toList(),error))
            if(error!=null || observed!=dest)break
            current=dest
        }
        // A failed or cancelled sequence never attempts an unverified restoration write.
        return Result(steps,steps.lastOrNull()?.let{it.error==null && it.actual==initial}==true)
    }
}
