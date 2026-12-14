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
    fun decode(value:String?):List<Int>?{
        val parts=value?.split(",") ?: return null
        if(parts.size!=5)return null
        return parts.map{it.toIntOrNull() ?: return null}.takeIf{it.all{v->v in -128..127}}
    }
    val labels=listOf("Signature","Podcast/Vocal","Cramped Spaces","Bass Boost")
    // Page order matches the official app; native opcode preset IDs stay unchanged.
    val pagePresets=listOf(0,3,2,1)
    const val pageCount=8
    fun presetPage(id:Int)=pagePresets.indexOf(id).takeIf{it>=0}
    fun nextPage(page:Int,direction:Int)=(page+direction+pageCount)%pageCount
    fun customPage(page:Int,lastSlot:Int)=if(page in 4..7)page else 3+lastSlot.coerceIn(1,4)
    enum class Gesture { WAIT, SWIPE, DRAG }
    fun gesture(dx:Float,dy:Float,slop:Float):Gesture{
        val x=kotlin.math.abs(dx);val y=kotlin.math.abs(dy)
        if(maxOf(x,y)<slop)return Gesture.WAIT
        return if(x>y*1.2f)Gesture.SWIPE else Gesture.DRAG
    }
    // Approximate shape previews from supplied official app screenshots.
    // Native presets are always selected by ID, never by these sample bands.
    val previews=listOf(listOf(0,0,0,0,0),listOf(-75,0,25,50,25),
        listOf(0,-25,-75,0,0),listOf(50,75,0,-75,-75))
}
