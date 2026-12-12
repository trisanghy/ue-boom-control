package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.*

internal class SpectrumView(context:Context):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val displayed=FloatArray(24)
    private var tint=0xffa7d6cd.toInt()
    fun update(levels:FloatArray,color:Int){
        tint=color
        for(i in displayed.indices){val target=levels.getOrElse(i){0f};displayed[i]=if(target>displayed[i])displayed[i]*0.25f+target*0.75f else displayed[i]*0.72f+target*0.28f}
        invalidate()
    }
    fun clear(){displayed.fill(0f);invalidate()}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val step=width/displayed.size.toFloat()
        if(step<=0)return
        paint.color=tint
        for(i in displayed.indices){
            val value=displayed[i].coerceIn(0f,1f)
            val h=(height-4f)*value
            if(h<1f)continue
            paint.alpha=(90+value*165).toInt()
            val x=i*step+step*0.22f
            canvas.drawRoundRect(x,height-h,x+step*0.56f,height.toFloat(),step*0.22f,step*0.22f,paint)
        }
    }
    companion object{
        fun bands(fft:ByteArray,rateMilliHz:Int):FloatArray{
            val out=FloatArray(24)
            val bins=fft.size/2
            if(bins<2 || rateMilliHz<=0)return out
            val hzPerBin=rateMilliHz/1000.0/fft.size
            val low=maxOf(45.0,hzPerBin)
            val high=minOf(16000.0,hzPerBin*(bins-1))
            if(high<=low)return out
            for(i in out.indices){
                val from=(low*(high/low).pow(i/24.0)/hzPerBin).roundToInt().coerceIn(1,bins-1)
                val to=(low*(high/low).pow((i+1)/24.0)/hzPerBin).roundToInt().coerceIn(from,bins-1)
                var peak=0.0
                for(k in from..to){val re=fft[k*2].toDouble();val im=fft[k*2+1].toDouble();peak=maxOf(peak,sqrt(re*re+im*im))}
                out[i]=(ln(1+peak)/ln(129.0)).toFloat().coerceIn(0f,1f)
            }
            return out
        }
    }
}
