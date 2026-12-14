package com.trisanghy.ueboomcontrol

import kotlin.math.roundToInt

/** Display normalization only, not calibrated acoustic dB. Official app screenshots
 * show +/-15; Legacy protocol stores five signed bytes. Exact vendor transfer
 * function remains unverified. Preserve raw values until a node is changed. */
internal object LabEqScale {
    fun db(raw:Int):Float {
        require(raw in -128..127)
        return raw*15f/(if(raw<0)128f else 127f)
    }
    fun raw(db:Float):Int {
        require(db.isFinite())
        val bounded=db.coerceIn(-15f,15f)
        return (bounded*(if(bounded<0)128f else 127f)/15f).roundToInt().coerceIn(-128,127)
    }
    fun format(raw:Int)=String.format(java.util.Locale.US,"%+.1f",db(raw))
    fun decode(value:String?):List<Int>?=value?.split(",")?.mapNotNull{it.toIntOrNull()}
        ?.takeIf{it.size==5 && it.all{v->v in -128..127}}
    val labels=listOf("Signature","Podcast/Vocal","Cramped Spaces","Bass Boost")
    // Approximate shape previews from supplied official app screenshots.
    // Native presets are always selected by ID, never by these sample bands.
    val previews=listOf(listOf(0,0,0,0,0),listOf(-75,0,25,50,25),
        listOf(0,-25,-75,0,0),listOf(50,75,0,-75,-75))
}
