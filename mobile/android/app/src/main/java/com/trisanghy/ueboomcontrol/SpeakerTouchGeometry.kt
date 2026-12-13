package com.trisanghy.ueboomcontrol

import kotlin.math.roundToInt

/** Calibrated rubber-button centers in the actual FIT_CENTER PNG, including transparent margins.
 *  Keep two non-overlapping press regions large enough to cover the complete glyph. */
internal object SpeakerTouchGeometry {
    data class Bounds(val left:Int,val top:Int,val right:Int,val bottom:Int){
        val width get()=right-left
        val height get()=bottom-top
    }
    fun bounds(canvasW:Int,canvasH:Int,imageW:Int,imageH:Int,up:Boolean):Bounds?{
        if(minOf(canvasW,canvasH,imageW,imageH)<=0)return null
        val scale=minOf(canvasW.toDouble()/imageW,canvasH.toDouble()/imageH)
        val w=imageW*scale;val h=imageH*scale
        val x=(canvasW-w)/2;val y=(canvasH-h)/2
        val halfW=w*(if(up)0.23 else 0.14)
        val centerY=y+h*(if(up)0.25 else 0.49)
        val cx=x+w/2
        val left=(cx-halfW).roundToInt().coerceIn(0,canvasW-1)
        val right=(cx+halfW).roundToInt().coerceIn(left+1,canvasW)
        val top=(centerY-h*0.115).roundToInt().coerceIn(0,canvasH-1)
        val bottom=(centerY+h*0.115).roundToInt().coerceIn(top+1,canvasH)
        return Bounds(left,top,right,bottom)
    }
}
