package com.trisanghy.ueboomcontrol

/** Official compatibility list and independent power-only evidence.
 * Model names are hints, not authorization for protocol writes.
 * https://support.logi.com/hc/en-sg/articles/23464799729943
 * https://github.com/Shingyx/BoomSwitch
 */
internal object SpeakerModels {
    val official=listOf("BOOM 2","BOOM 3","BOOM 4","MEGABOOM 3","MEGABOOM 4","EVERBOOM","EPICBOOM","HYPERBOOM")
    val legacy=listOf("BOOM","MEGABOOM")
    private val all=official+legacy
    private val outside=listOf("WONDERBOOM","BLAST","MEGABLAST","MINIROLL","ROLL")
    private fun normalized(value:String)=value.uppercase(java.util.Locale.ROOT).replace(Regex("[^A-Z0-9]"),"")
        .removePrefix("ULTIMATEEARS").removePrefix("UE")
    fun fromModelNumber(value:String?):String?{
        val key=value?.let{normalized(it)} ?: return null
        return all.firstOrNull{normalized(it)==key}
    }
    fun fromName(value:String?):String?{
        val key=value?.let{normalized(it)} ?: return null
        if(outside.any{key.startsWith(normalized(it))})return null
        // Match complete model names only. A custom suffix must not turn BOOM 4 into BOOM.
        return fromModelNumber(value)
    }
    fun status(model:String?):String=when(model){
        "BOOM 3"->"Đã có kiểm thử BOOM 3; tùy firmware"
        "BOOM 2","MEGABOOM 3"->"Có căn cứ BLE nguồn · chưa test bằng app này"
        in official->"App gốc hỗ trợ · giao thức cần kiểm chứng"
        in legacy->"Đời đầu · tương thích cần kiểm chứng"
        else->"Chưa xác định tương thích"
    }
}
