package com.trisanghy.ueboomcontrol

import java.time.Instant
import java.time.ZoneId

internal data class BoomSchedule(
    val id:String,val address:String,val name:String,val action:String,val level:Int,
    val at:Long,val repeat:String,val enabled:Boolean
)

internal object SchedulePolicy {
    const val GRACE_MS=300000L
    val actions=listOf("on","off","volume","mute","unmute","play","pause","toggle","next","previous")
    val repeats=listOf("once","daily","weekdays","weekly","monthly")
    fun days(repeat:String):Set<Int> = if(!repeat.startsWith("days:"))emptySet() else repeat.removePrefix("days:").split(",").mapNotNull{it.toIntOrNull()?.takeIf{n->n in 1..7}}.toSet()
    fun firstMatching(at:Long,repeat:String,zone:ZoneId=ZoneId.systemDefault()):Long {
        val selected=days(repeat);if(selected.isEmpty())return at
        var time=Instant.ofEpochMilli(at).atZone(zone)
        while(time.dayOfWeek.value !in selected)time=time.plusDays(1)
        return time.toInstant().toEpochMilli()
    }
    fun valid(item:BoomSchedule)=item.id.isNotBlank() && item.address.matches(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")) &&
        item.action in actions && (item.repeat in repeats || days(item.repeat).isNotEmpty()) && item.level in 0..100 && item.at>0
    fun nextAfter(at:Long,repeat:String,now:Long,zone:ZoneId=ZoneId.systemDefault()):Long {
        if(repeat=="once")return at
        val original=Instant.ofEpochMilli(at).atZone(zone)
        val reference=Instant.ofEpochMilli(now).atZone(zone)
        if(at>now)return at
        val date=reference.toLocalDate()
        val time=original.toLocalTime()
        fun occurrence(d:java.time.LocalDate)=d.atTime(time).atZone(zone).toInstant().toEpochMilli()
        val selected=days(repeat)
        if(selected.isNotEmpty()){
            var day=date
            while(occurrence(day)<=now || day.dayOfWeek.value !in selected)day=day.plusDays(1)
            return occurrence(day)
        }
        return when(repeat){
            "daily","weekdays"->{
                var day=date
                while(occurrence(day)<=now || (repeat=="weekdays" && day.dayOfWeek.value>5))day=day.plusDays(1)
                occurrence(day)
            }
            "weekly"->{
                var day=date.plusDays(((original.dayOfWeek.value-date.dayOfWeek.value+7)%7).toLong())
                if(occurrence(day)<=now)day=day.plusWeeks(1)
                occurrence(day)
            }
            "monthly"->{
                var month=java.time.YearMonth.from(date)
                fun day()=month.atDay(minOf(original.dayOfMonth,month.lengthOfMonth()))
                if(occurrence(day())<=now)month=month.plusMonths(1)
                occurrence(day())
            }
            else->at
        }
    }
}
