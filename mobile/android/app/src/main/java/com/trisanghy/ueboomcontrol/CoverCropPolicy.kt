package com.trisanghy.ueboomcontrol

internal object CoverCropPolicy {
    data class Crop(val x:Int,val y:Int,val size:Int)

    // Only remove paired, nearly symmetric dark borders, not arbitrary dark subject areas.
    fun square(width:Int,height:Int,isDark:(Int,Int)->Boolean):Crop {
        require(width>0 && height>0)
        fun border(length:Int,cross:Int,dark:(Int,Int)->Boolean):Int {
            val limit=length/3
            if(limit==0)return 0
            fun darkLine(pos:Int):Boolean {
                val count=minOf(32,cross)
                return (0 until count).all { i -> dark(pos, if(count==1)0 else i*(cross-1)/(count-1)) }
            }
            var start=0
            while(start<limit && darkLine(start))start++
            var end=0
            while(end<limit && darkLine(length-1-end))end++
            if(start==0 || end==0 || start==limit || end==limit)return 0
            if(kotlin.math.abs(start-end)>maxOf(2,length/100))return 0
            return minOf(start,end)
        }
        val top=border(height,width){y,x->isDark(x,y)}
        val left=border(width,height){x,y->isDark(x,y)}
        val w=width-2*left
        val h=height-2*top
        val size=minOf(w,h)
        return Crop(left+(w-size)/2,top+(h-size)/2,size)
    }
}
