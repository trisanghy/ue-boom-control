package com.trisanghy.ueboomcontrol

import java.time.ZoneId
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class SchedulePolicyTest {
    private val zone=ZoneId.of("Asia/Ho_Chi_Minh")
    private fun at(value:String)=LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()
    @Test fun dailyKeepsWallClock(){
        assertEquals(at("2026-12-14T08:15"),SchedulePolicy.nextAfter(at("2026-12-01T08:15"),"daily",at("2026-12-13T09:00"),zone))
    }
    @Test fun weekdaysSkipWeekend(){
        assertEquals(at("2026-12-14T08:15"),SchedulePolicy.nextAfter(at("2026-12-11T08:15"),"weekdays",at("2026-12-11T09:00"),zone))
    }
    @Test fun weeklyKeepsDay(){
        assertEquals(at("2026-12-19T08:15"),SchedulePolicy.nextAfter(at("2026-12-12T08:15"),"weekly",at("2026-12-12T09:00"),zone))
    }
    @Test fun monthlyClampsShortMonth(){
        assertEquals(at("2027-02-28T08:15"),SchedulePolicy.nextAfter(at("2027-01-31T08:15"),"monthly",at("2027-02-01T00:00"),zone))
    }
    @Test fun customDaysIncludeSundayAndSkipUnselectedDays(){
        assertEquals(at("2026-12-13T08:15"),SchedulePolicy.nextAfter(at("2026-12-11T08:15"),"days:1,7",at("2026-12-11T09:00"),zone))
        assertEquals(at("2026-12-14T08:15"),SchedulePolicy.firstMatching(at("2026-12-12T08:15"),"days:1",zone))
    }
}
