package com.trisanghy.ueboomcontrol

import java.io.File
import java.util.Locale

/** Local, bounded, per-speaker research log. No device identifiers in exported rows. */
internal object LabBatteryLog {
    const val INTERVAL_MS=60_000L
    const val MAX_ROWS=720
    const val COPY_ROWS=100
    fun file(directory:File,address:String):File {
        require(address.matches(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")))
        return File(directory,"battery-research-"+address.replace(":","").uppercase(Locale.US)+".tsv")
    }
    const val HEADER="epoch_ms\telapsed_ms\tread_duration_ms\tvolume31_start\tvolume31_end\tvolume_verified\tmedia_mode_start\tmedia_mode_end\tphone_music_active\tselected_audio_route\tble_percent_cached\tble_age_ms\tplug_annotation\tcharging_response_ms\tsoc_response_ms\tbattery_raw\tsoc_raw\tsoc_charging\tsoc_variables_first_byte\tvoltage_raw\ttemperature_raw\tload_raw\tflags_hex\ttime_raw\tvendor_time_raw\tcounter_raw\tsoc_matches\tstatus"
    fun row(fields:List<Any?>)=fields.joinToString("\t"){it?.toString()?.replace('\t',' ')?.replace('\r',' ')?.replace('\n',' ') ?: "-"}
    fun append(file:File,line:String,preservePending:Boolean=false):Int {
        require(line.length<=2048 && !line.contains('\n') && !line.contains('\r'))
        val existing=read(file)
        if(preservePending)check(existing.size<MAX_ROWS){"Hàng đợi đầy; chờ gửi thành công"}
        val lines=existing.takeLast(MAX_ROWS-1)+line
        atomicWrite(file,lines)
        return lines.size
    }
    fun removeExact(file:File,acknowledged:List<String>){
        if(acknowledged.isEmpty())return
        val counts=acknowledged.groupingBy{it}.eachCount().toMutableMap()
        val existing=read(file)
        val remaining=existing.filter{line->
            val n=counts[line] ?: 0
            if(n>0){counts[line]=n-1;false}else true
        }
        if(remaining!=existing)atomicWrite(file,remaining)
    }
    internal fun atomicWrite(file:File,lines:List<String>){
        val temp=File(file.parentFile,file.name+".tmp")
        try{
            temp.writeText(lines.joinToString("\n",postfix="\n"),Charsets.UTF_8)
            // Android's same-filesystem rename is atomic; preserve old log on failure.
            check(temp.renameTo(file)){"Không lưu được nhật ký"}
        }finally{temp.delete()}
    }
    fun read(file:File):List<String> =
        if(file.isFile)file.useLines{lines->lines.filter{it.length in 1..2048}.take(MAX_ROWS+1).toList().takeLast(MAX_ROWS)} else emptyList()
}
