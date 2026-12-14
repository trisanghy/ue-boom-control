package com.trisanghy.ueboomcontrol

import java.time.LocalDate
import java.time.temporal.WeekFields

/** User-confirmed YYWW serial convention, shared across speaker models.
 * Use the ISO week's Thursday to choose the month for weeks spanning two months.
 * This is a serial-derived date, not a separate manufacturer-reported field. */
internal object SpeakerProductionDate {
    fun monthYear(serial:String?,today:LocalDate=LocalDate.now()):String? {
        val prefix=serial?.trim()?.take(4) ?: return null
        if(!prefix.matches(Regex("[0-9]{4}")))return null
        val year=2000+prefix.take(2).toInt()
        val week=prefix.takeLast(2).toInt()
        if(year>today.year || week !in 1..53)return null
        val iso=WeekFields.ISO
        val firstThursday=LocalDate.of(year,1,4).with(iso.dayOfWeek(),4)
        val date=firstThursday.plusWeeks((week-1).toLong())
        if(date.get(iso.weekBasedYear())!=year || date.get(iso.weekOfWeekBasedYear())!=week || date.minusDays(3).isAfter(today))return null
        return "Tháng ${date.monthValue}/${date.year}"
    }
}
