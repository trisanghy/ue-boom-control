package com.trisanghy.ueboomcontrol

import java.time.LocalDate
import java.time.temporal.WeekFields

/** BOOM 3 serial YYWW heuristic inherited from LAB; not an official date field.
 * The ISO week's Thursday determines the displayed month when a week spans months. */
internal object SpeakerProductionDate {
    fun monthYear(serial:String?,model:String?,today:LocalDate=LocalDate.now()):String? {
        if(model!="BOOM 3")return null
        val prefix=serial?.trim()?.take(4) ?: return null
        if(!prefix.matches(Regex("[0-9]{4}")))return null
        val year=2000+prefix.take(2).toInt()
        val week=prefix.takeLast(2).toInt()
        if(year !in 2018..today.year || week !in 1..53)return null
        val iso=WeekFields.ISO
        val firstThursday=LocalDate.of(year,1,4).with(iso.dayOfWeek(),4)
        val date=firstThursday.plusWeeks((week-1).toLong())
        if(date.get(iso.weekBasedYear())!=year || date.get(iso.weekOfWeekBasedYear())!=week || date.minusDays(3).isAfter(today))return null
        return "Tháng ${date.monthValue}/${date.year}"
    }
}
