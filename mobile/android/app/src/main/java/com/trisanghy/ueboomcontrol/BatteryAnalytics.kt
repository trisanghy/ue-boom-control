package com.trisanghy.ueboomcontrol

internal data class BatterySample(val at:Long,val percent:Int,val mode:Int,val volume:Int,val voltageMv:Int?=null,val currentRaw:Int?=null,val plugged:Boolean?=null)
internal data class BatteryCharge(val start:Long,val end:Long,val startPercent:Int,val endPercent:Int,val active:Boolean)
internal data class BatteryEstimate(val remainingHours:Double?,val chargeHours:Double?,val charging:Boolean)

internal data class BatteryForecast(val remainingHours:Double?,val chargeHours:Double?,val provisional:Boolean,val charging:Boolean=false,val plugged:Boolean?=null)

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
    // The UI requests 5 s only while visible. All other foreground reads retain 60 s.
    fun pollInterval(chartVisible:Boolean)=if(chartVisible)5000L else 60000L
    // Recent confirmed state overrides trend inference, including when SOC is unchanged.
    fun freshPlugState(samples:List<BatterySample>,now:Long):Boolean?=
        samples.lastOrNull{it.plugged!=null}?.takeIf{now-it.at in 0..120000L}?.plugged
    // Empirical Bayes: blend current evidence with previous actual charging sessions.
    // Prefer past segments near current SOC, because the final part of charging is slower.
    fun historyChargeHours(samples:List<BatterySample>,now:Long,percent:Int):Double?{
        if(percent==100)return 0.0
        val observed=charges(samples,now).filter{!it.active && it.end>=now-WEEK &&
            it.end-it.start>=60000L && it.endPercent-it.startPercent>=2}.take(10)
        val priorSegments=observed.filter{it.endPercent>=percent-10 && it.startPercent<=percent+10}.ifEmpty{observed}
        val priorHours=priorSegments.sumOf{(it.end-it.start)/HOUR}
        val priorGain=priorSegments.sumOf{it.endPercent-it.startPercent}
        val priorRate=if(priorHours>0 && priorGain>=2)(priorGain/priorHours).takeIf{it in 2.0..100.0} else null
        val recent=samples.filter{it.at>=now-60*60000L}
        var first=recent.lastOrNull() ?: return null
        val last=first
        for(i in recent.lastIndex-1 downTo 0){
            val a=recent[i];val b=recent[i+1]
            if(a.plugged!=true || b.plugged!=true || !contiguous(a,b) || a.percent>b.percent)break
            first=a
        }
        val h=(last.at-first.at)/HOUR
        val gain=last.percent-first.percent
        val rate=if(h>=1.0/60 && gain>=2 && gain/h in 2.0..100.0){
            if(priorRate!=null)(gain+priorRate*0.25)/(h+0.25) else gain/h
        }else priorRate
        return rate?.let{(100-percent)/it}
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
            if(a.plugged!=false && b.plugged!=false && delta>0 && delta/hours in 2.0..100.0){up+=delta;upHours+=hours}
            if(a.plugged!=true && b.plugged!=true && elapsed<=MAX_GAP && delta<0 && mode>=0 && a.mode==mode && b.mode==mode &&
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
        val plugged=freshPlugState(samples,now)
        val charging=plugged ?: (activeCharge || measured.charging)
        val charge=if(latest.percent==100)0.0 else if(plugged==true)
            historyChargeHours(samples,now,latest.percent) ?: currentCharge ?: measured.chargeHours ?: if(up>=2 && upHours>0)(100-latest.percent)*upHours/up else null
            else currentCharge ?: measured.chargeHours ?: if(up>=2 && upHours>0)(100-latest.percent)*upHours/up else null
        // Prior from completed discharge intervals, including less similar use only
        // when comparable history is insufficient. Never use charge-confirmed data.
        var priorDrop=0.0;var priorTime=0.0
        val historical=samples.filter{it.at>=now-WEEK}
        for((a,b) in historical.zipWithNext()){
            if(!contiguous(a,b) || a.plugged==true || b.plugged==true || a.mode<0 || a.mode!=b.mode || b.percent>a.percent)continue
            val t=(b.at-a.at)/HOUR
            val d=a.percent-b.percent
            if(d>20*t+1)continue
            if(a.plugged==null && b.plugged==null && (a.mode!=mode || (mode!=0 && (volume<0 || a.volume<0 || b.volume<0 || kotlin.math.abs(a.volume-volume)>5 || kotlin.math.abs(b.volume-volume)>5))))continue
            priorDrop+=d;priorTime+=t
        }
        val prior=if(priorTime>=0.1 && priorDrop>=2)(priorDrop/priorTime).takeIf{it in 0.2..30.0} else null
        val remaining=if(latest.percent==0)0.0 else measured.remainingHours ?: if(down>=2 && downHours>0){
            val rate=if(prior!=null)(down+prior*0.25)/(downHours+0.25) else down/downHours
            latest.percent/rate
        }else prior?.let{latest.percent/it}
        fun valid(v:Double?)=v?.takeIf{it.isFinite() && it in 0.0..240.0}
        return BatteryForecast(valid(remaining),valid(charge),(remaining!=null && measured.remainingHours==null)||(charge!=null && (measured.chargeHours==null || rises<3)),charging,plugged)
    }
    // Net energy stored in the battery, not the USB charger input.
    // The vendor load field is not a charging-current measurement.
    data class ChargePower(val milliamps:Double,val watts:Double?,val fromForecast:Boolean)
    fun chargePower(samples:List<BatterySample>,capacityMah:Int,now:Long,etaHours:Double?):ChargePower?{
        if(capacityMah !in 100..50000)return null
        val latest=samples.lastOrNull() ?: return null
        if(latest.percent !in 0..99 || now-latest.at !in 0..120000L)return null
        val confirmed=samples.filter{it.plugged!=null && it.at in (now-60*60000L)..now}
        val last=confirmed.lastOrNull() ?: return null
        if(last.plugged!=true || now-last.at !in 0..120000L || last.percent !in 0..99)return null
        var first=last
        for(i in confirmed.lastIndex-1 downTo 0){
            val a=confirmed[i];val b=confirmed[i+1]
            if(a.plugged!=true || b.plugged!=true || !contiguous(a,b) ||
                a.percent !in 0..100 || a.percent>b.percent)break
            first=a
        }
        val elapsed=(last.at-first.at)/HOUR
        val gain=last.percent-first.percent
        val observed=if(elapsed>=5.0/60 && gain>=2)(gain/elapsed).takeIf{it in 0.1..100.0} else null
        val rate=observed ?: etaHours?.takeIf{it.isFinite() && it>0}
            ?.let{(100-latest.percent)/it}?.takeIf{it in 0.1..100.0} ?: return null
        val ma=capacityMah*rate/100.0
        val mv=confirmed.lastOrNull{it.at>=first.at && it.plugged==true && it.voltageMv!=null}
            ?.takeIf{now-it.at in 0..120000L}?.voltageMv?.takeIf{it in 2500..4250}
        return ChargePower(ma,mv?.let{ma*it/1000000.0},observed==null)
    }

    // Experimental only: interpret the vendor raw load field as mAh consumed
    // per hour (equivalent to mA). Its physical unit is not independently verified.
    // Never replace the SOC/history forecast with this experimental estimate.
    data class TrialDischarge(val rawAverage:Double,val coverageMs:Long,val remainingMah:Double,val hours:Double?)
    fun trialDischarge(samples:List<BatterySample>,designMah:Int,percent:Int,now:Long):TrialDischarge?{
        if(designMah !in 100..50000 || percent !in 0..100)return null
        val from=now-300000L
        val ordered=samples.filter{it.at in (from-90000L)..now}.sortedBy{it.at}.distinctBy{it.at}
        val latest=ordered.lastOrNull{it.currentRaw!=null && it.plugged!=null} ?: return null
        if(now-latest.at>90000L || latest.plugged!=false || latest.currentRaw?.let{it in 1..10000}!=true)return null
        var weighted=0.0;var duration=0L
        for((a,b) in ordered.filter{it.currentRaw!=null && it.plugged!=null}.zipWithNext()){
            val dt=b.at-a.at
            val x=a.currentRaw;val y=b.currentRaw
            // Only explicit unplugged observations. Do not bridge missing data,
            // charging, invalid values, or a change of operating mode.
            if(dt !in 1..90000L || a.plugged!=false || b.plugged!=false ||
                x==null || y==null || x !in 1..10000 || y !in 1..10000 ||
                a.mode<0 || a.mode!=b.mode || b.mode!=latest.mode)continue
            val begin=maxOf(a.at,from)
            val end=minOf(b.at,now)
            if(end<=begin)continue
            val startValue=x+(y-x)*(begin-a.at).toDouble()/dt
            val endValue=x+(y-x)*(end-a.at).toDouble()/dt
            weighted+=(startValue+endValue)*0.5*(end-begin)
            duration+=end-begin
        }
        // Require at least 80% of the five-minute window; no extrapolation.
        if(duration<240000L)return null
        val raw=weighted/duration
        val remaining=designMah*percent/100.0
        val hours=if(percent==0)0.0 else if(raw>0)(remaining/raw).takeIf{it.isFinite() && it in 0.0..240.0} else null
        return TrialDischarge(raw,duration,remaining,hours)
    }
    // When the five-minute window is sparse or the speaker is charging,
    // use a recent actual unplugged reading, not the charging current.
    // This is explicitly provisional, not a five-minute average.
    fun recentDischarge(samples:List<BatterySample>,capacity:Int,percent:Int,now:Long):TrialSnapshot?{
        if(capacity !in 100..50000 || percent !in 0..100)return null
        val last=samples.lastOrNull{it.at in (now-WEEK)..now && it.plugged==false && it.currentRaw?.let{v->v in 1..10000}==true} ?: return null
        val raw=last.currentRaw!!.toDouble()
        val remaining=capacity*percent/100.0
        val hours=remaining/raw
        if(hours !in 0.0..240.0)return null
        return TrialSnapshot(raw,hours,remaining,last.at,percent,capacity)
    }
    data class TrialSnapshot(val average:Double,val hours:Double,val remainingMah:Double,val at:Long,val percent:Int,val capacityMah:Int)
    fun trialSnapshot(trial:TrialDischarge?,at:Long,percent:Int,capacityMah:Int):TrialSnapshot?{
        val hours=trial?.hours ?: return null
        if(!trial.rawAverage.isFinite() || trial.rawAverage<=0 || !hours.isFinite() || hours !in 0.0..240.0 ||
            !trial.remainingMah.isFinite() || at<=0 || percent !in 0..100 || capacityMah !in 100..50000)return null
        return TrialSnapshot(trial.rawAverage,hours,trial.remainingMah,at,percent,capacityMah)
    }
    fun validTrialSnapshot(value:TrialSnapshot?,now:Long,capacityMah:Int):TrialSnapshot?=
        value?.takeIf{it.at in 1..now && it.capacityMah==capacityMah && it.percent in 0..100 &&
            it.average.isFinite() && it.average in 1.0..10000.0 && it.hours.isFinite() && it.hours in 0.0..240.0 &&
            it.remainingMah.isFinite() && it.remainingMah in 0.0..capacityMah.toDouble()}
    // Single-cell reference scale, not a charger control limit.
    fun voltageAxis(samples:List<Int>):Pair<Int,Int>{
        val valid=samples.filter{it in 2000..5000}
        val low=minOf(2500,valid.minOrNull() ?: 2500)
        val high=maxOf(4250,((valid.maxOrNull() ?: 4250)+49)/50*50)
        return low to high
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
            if(old==null || !contiguous(old,p) || old.plugged==false || p.plugged==false){end(false);previous=p;continue}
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
            if(!contiguous(a,b) || a.plugged==true || b.plugged==true || mode<0 || a.mode!=mode || b.mode!=mode || b.percent>a.percent)continue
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
        val remaining=rate?.takeIf{it>0}?.let{latest.percent/it}
        val observed=sessions.filter{it.end-it.start>=10*60000L && it.endPercent-it.startPercent>=5}.take(5)
        val chargeHours=observed.sumOf{(it.end-it.start)/HOUR}
        val gain=observed.sumOf{it.endPercent-it.startPercent}
        val chargeRate=if(chargeHours>0 && gain>=5)gain/chargeHours else null
        val untilFull=chargeRate?.takeIf{it>0}?.let{(100-latest.percent)/it}
        return BatteryEstimate(remaining,untilFull,charging)
    }
}
