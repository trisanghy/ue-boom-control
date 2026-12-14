package com.trisanghy.ueboomcontrol

/** Independent SPP telemetry schedule, not affected by BLE SOC or history dedup. */
internal class BatteryTelemetryPoll {
    private var attemptedAt:Long?=null
    private var retryAt=0L
    private var failures=0
    private var workingCompatibility:Boolean?=null
    private var inFlight=false
    var status:String?=null
        private set
    fun due(now:Long,visible:Boolean,force:Boolean=false):Boolean{
        if(inFlight)return false
        if(force)return true
        if(now<retryAt)return false
        return attemptedAt?.let{now-it>=BatteryAnalytics.pollInterval(visible)} ?: true
    }
    fun compatibility(preferred:Boolean):Boolean {
        val base=workingCompatibility ?: preferred
        return if(failures%2==0)base else !base
    }
    fun start(now:Long){attemptedAt=now;inFlight=true;status="Đang đọc SPP"}
    fun finish(now:Long,success:Boolean,error:String?,compatibility:Boolean?=null){
        inFlight=false;attemptedAt=now
        if(success){workingCompatibility=compatibility ?: workingCompatibility;failures=0;retryAt=0;status="Đã nhận dữ liệu mới"}
        else{failures=(failures+1).coerceAtMost(10);retryAt=now+15000L;status=error ?: "SPP chưa phản hồi · tự thử lại"}
    }
    fun cancel(){inFlight=false;status=null}
    companion object{
        fun fresh(now:Long,at:Long,maximum:Long)=at>0 && now-at in 0..maximum
        fun latestCurrent(samples:List<BatterySample>,now:Long):BatterySample?=
            samples.lastOrNull{it.currentRaw!=null}?.takeIf{fresh(now,it.at,90000L) && it.currentRaw!! in 0..10000}
        fun rescale(value:BatteryAnalytics.TrialSnapshot,percent:Int):BatteryAnalytics.TrialSnapshot?{
            if(percent !in 0..100 || value.average<=0)return null
            val remaining=value.capacityMah*percent/100.0
            val hours=remaining/value.average
            return if(hours.isFinite() && hours in 0.0..240.0)value.copy(percent=percent,remainingMah=remaining,hours=hours) else null
        }
    }
}
