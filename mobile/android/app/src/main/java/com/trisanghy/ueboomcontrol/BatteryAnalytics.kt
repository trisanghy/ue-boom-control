package com.trisanghy.ueboomcontrol

internal data class BatterySample(val at:Long,val percent:Int,val mode:Int,val volume:Int)
internal data class VolumeSample(val at:Long,val level:Int)
internal object VolumeHistoryPolicy {
    fun percent(level:Int):Int?=level.takeIf{it in 0..31}?.let{(it*100+15)/31}
    fun merge(battery:List<BatterySample>,volume:List<VolumeSample>):List<VolumeSample>{
        val first=volume.minOfOrNull{it.at}
        return (battery.filter{first==null || it.at<first}.map{VolumeSample(it.at,it.volume)}+volume).sortedBy{it.at}.distinctBy{it.at}
    }
    fun link(a:VolumeSample,b:VolumeSample)=a.level in 0..31 && b.at-a.at in 1..BatteryAnalytics.MAX_GAP
}
internal data class BatteryCharge(val start:Long,val end:Long,val startPercent:Int,val endPercent:Int,val active:Boolean)
internal data class BatteryEstimate(val remainingHours:Double?,val chargeHours:Double?,val charging:Boolean)

internal data class BatteryForecast(val remainingHours:Double?,val chargeHours:Double?,val provisional:Boolean,val charging:Boolean=false)

internal data class BatteryGraphAxis(val start:Long,val end:Long){
    fun fraction(time:Long):Double=((time-start).toDouble()/(end-start).coerceAtLeast(1L)).coerceIn(0.0,1.0)
}

internal object BatteryAnalytics{
    // Keep one real time scale on both sides of now. Auto-fit only unused history
    // within the selected range, never discard recorded samples.
    fun graphAxis(from:Long,now:Long,firstSampleAt:Long?,futureHours:Double):BatteryGraphAxis{
        val start=if(firstSampleAt!=null && firstSampleAt in from..now)
            maxOf(from,minOf(firstSampleAt-5*60000L,now-60*60000L)) else from
        val future=futureHours.takeIf{it.isFinite() && it in 0.0..240.0} ?: 0.0
        return BatteryGraphAxis(start,now+(future*3600000.0).toLong())
    }
    // Forecast is deliberately separate from measured history and charge detection.
    fun forecast(samples:List<BatterySample>,mode:Int,volume:Int,now:Long):BatteryForecast{
        val latest=samples.lastOrNull() ?: return BatteryForecast(null,null,false)
        if(now-latest.at !in 0..MAX_GAP)return BatteryForecast(null,null,false)
        val measured=estimate(samples,mode,volume,now)
        val recent=samples.filter{it.at>=now-24*HOUR.toLong()}
        var up=0.0;var upHours=0.0;var down=0.0;var downHours=0.0
        for((a,b) in recent.zipWithNext()){
            val delta=b.percent-a.percent
            val elapsed=b.at-a.at
            // Sparse but plausible readings can support a provisional projection, not a recorded charge session.
            if(elapsed !in 60000L..60*60000L || graphLink(a,b)==0)continue
            val hours=elapsed/HOUR
            if(delta>0 && delta/hours in 2.0..100.0){up+=delta;upHours+=hours}
            if(elapsed<=MAX_GAP && delta<0 && mode>=0 && a.mode==mode && b.mode==mode &&
                (mode==0 || (volume>=0 && a.volume>=0 && b.volume>=0 && kotlin.math.abs(a.volume-volume)<=5 && kotlin.math.abs(b.volume-volume)<=5)) &&
                -delta/hours in 0.5..20.0){down-=delta;downHours+=hours}
        }
        // Fit the current contiguous charging trend, including unchanged readings.
        // Do not average old sessions into the slope of an active charge.
        var first=latest
        var rises=0
        for(i in samples.lastIndex-1 downTo 0){
            val a=samples[i]
            val b=samples[i+1]
            if(latest.at-a.at>60*60000L || graphLink(a,b)==0 || b.percent<a.percent)break
            if(b.percent>a.percent)rises++
            first=a
        }
        val gain=latest.percent-first.percent
        val elapsed=(latest.at-first.at)/HOUR
        val activeCharge=latest.percent<100 && rises>=1 && gain>=2 && elapsed>0 && gain/elapsed in 2.0..100.0
        val currentCharge=if(activeCharge)(100-latest.percent)*elapsed/gain else null
        val charge=if(latest.percent==100)0.0 else currentCharge ?: measured.chargeHours ?: if(up>=2 && upHours>0)(100-latest.percent)*upHours/up else null
        val remaining=if(activeCharge || measured.charging)null else measured.remainingHours ?: if(latest.percent==0)0.0 else if(down>=2 && downHours>0)latest.percent*downHours/down else null
        fun valid(v:Double?)=v?.takeIf{it.isFinite() && it in 0.0..240.0}
        return BatteryForecast(valid(remaining),valid(charge),(remaining!=null && measured.remainingHours==null)||(charge!=null && (measured.chargeHours==null || rises<3)),activeCharge || measured.charging)
    }
    const val MAX_GAP=15*60000L
    // Visualization only: 0 = gap, 1 = observed close segment, 2 = short uncertain gap.
    // Never use this interpolation to estimate charge sessions or runtime.
    fun graphLink(a:BatterySample,b:BatterySample):Int{
        val elapsed=b.at-a.at
        if(elapsed !in 1..60*60000L || a.percent !in 0..100 || b.percent !in 0..100)return 0
        val delta=b.percent-a.percent
        val hours=elapsed/3600000.0
        if(delta>100*hours+3 || -delta>15*hours+3)return 0
        return if(elapsed<=MAX_GAP)1 else 2
    }
    private const val HOUR=3600000.0
    private const val WEEK=7*24*3600000L
    private fun contiguous(a:BatterySample,b:BatterySample)=b.at>a.at && b.at-a.at<=MAX_GAP
    fun charges(samples:List<BatterySample>,now:Long):List<BatteryCharge>{
        val result=mutableListOf<BatteryCharge>()
        var start:BatterySample?=null
        var peak:BatterySample?=null
        var previous:BatterySample?=null
        fun end(active:Boolean){
            val a=start;val b=peak
            if(a!=null && b!=null && b.percent-a.percent>=2 && b.at-a.at>=60000L)
                result.add(BatteryCharge(a.at,b.at,a.percent,b.percent,active && b.percent<100))
            start=null;peak=null
        }
        for(p in samples){
            val old=previous
            if(old==null || !contiguous(old,p)){end(false);previous=p;continue}
            val high=peak
            if(high!=null && p.percent<high.percent-1){end(false)}
            if(p.percent>old.percent){
                if(start==null)start=old
                if(peak==null || p.percent>=peak!!.percent)peak=p
            }else if(peak!=null && p.percent==peak!!.percent && p.at-peak!!.at>MAX_GAP){end(false)}
            if(p.percent==100 && peak!=null)end(false)
            previous=p
        }
        end(previous?.let{now-it.at<=MAX_GAP && peak?.let{q->now-q.at<=MAX_GAP}==true}==true)
        return result.asReversed()
    }
    fun estimate(samples:List<BatterySample>,mode:Int,volume:Int,now:Long):BatteryEstimate{
        val latest=samples.lastOrNull() ?: return BatteryEstimate(null,null,false)
        if(now-latest.at !in 0..MAX_GAP)return BatteryEstimate(null,null,false)
        val sessions=charges(samples,now)
        val charging=sessions.firstOrNull()?.active==true
        var hours=0.0;var drop=0.0;var priorHours=0.0;var priorDrop=0.0
        // Exclude observed charging windows from the discharge fit.
        val recent=samples.filter{it.at>=now-WEEK}
        val windows=sessions.filter{it.end>=now-WEEK}
        var windowIndex=windows.lastIndex
        for((a,b) in recent.zipWithNext()){
            if(!contiguous(a,b) || mode<0 || a.mode!=mode || b.mode!=mode || b.percent>a.percent)continue
            while(windowIndex>=0 && windows[windowIndex].end<a.at)windowIndex--
            if(windowIndex>=0 && windows[windowIndex].start<=b.at && windows[windowIndex].end>=a.at)continue
            val duration=(b.at-a.at)/HOUR
            val delta=(a.percent-b.percent).toDouble()
            if(delta>10*duration+3)continue
            priorHours+=duration;priorDrop+=delta
            if(mode==0 || (volume>=0 && a.volume>=0 && b.volume>=0 && kotlin.math.abs(a.volume-volume)<=5 && kotlin.math.abs(b.volume-volume)<=5)){
                hours+=duration;drop+=delta
            }
        }
        // Empirical Bayes: a weak prior from the same mode; never invent a factory runtime.
        val prior=if(priorHours>0 && priorDrop>0)priorDrop/priorHours else 0.0
        val rate=if(hours>=0.5 && drop>=3) (drop+prior*0.25)/(hours+0.25) else null
        val remaining=rate?.takeIf{it>0 && !charging}?.let{latest.percent/it}
        val observed=sessions.filter{it.end-it.start>=10*60000L && it.endPercent-it.startPercent>=5}.take(5)
        val chargeHours=observed.sumOf{(it.end-it.start)/HOUR}
        val gain=observed.sumOf{it.endPercent-it.startPercent}
        val chargeRate=if(chargeHours>0 && gain>=5)gain/chargeHours else null
        val untilFull=chargeRate?.takeIf{it>0}?.let{(100-latest.percent)/it}
        return BatteryEstimate(remaining,untilFull,charging)
    }
}
