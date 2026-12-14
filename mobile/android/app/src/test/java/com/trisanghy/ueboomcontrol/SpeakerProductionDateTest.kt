package com.trisanghy.ueboomcontrol

import java.time.LocalDate
import org.junit.Test

class SpeakerProductionDateTest {
    @Test fun monthAndYear() {
        val today=LocalDate.of(2026,12,14)
        fun d(s:String?)=SpeakerProductionDate.monthYear(s,today)
        check(d("1838LZ0FRWS8")=="Tháng 9/2018")
        check(d("2020AB")=="Tháng 5/2020")
        check(d("2001AB")=="Tháng 1/2020")
        check(d("2053AB")=="Tháng 12/2020")
        check(d("1320AB")=="Tháng 5/2013")
        check(d("1738AB")=="Tháng 9/2017")
        check(d("2450AB")=="Tháng 12/2024")
        check(d("2153AB")==null)
        check(d("1800AB")==null)
        check(d("1854AB")==null)
        check(d("2750AB")==null)
        check(d("2653AB")==null)
        check(d("AB38AB")==null)
        check(d("183")==null)
        check(d(null)==null)
        check(d(" 1838AB ")=="Tháng 9/2018")
        check(d("2601AB")=="Tháng 1/2026")
        check(d("2602AB")=="Tháng 1/2026")
        check(d("2600AB")==null)
        check(d("")==null)
    }
}
