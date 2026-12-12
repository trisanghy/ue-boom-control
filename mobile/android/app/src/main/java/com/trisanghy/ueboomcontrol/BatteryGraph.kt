package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class BatteryGraph(context:Context,private val samples:List<BatterySample>,private val from:Long,private val to:Long,private val accent:Int):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private fun dp(n:Float)=n*resources.displayMetrics.density
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val left=dp(35f);val right=width-dp(12f);val top=dp(10f);val bottom=height-dp(28f)
        if(right<=left || bottom<=top)return
        paint.textSize=dp(10f)
        for(p in listOf(100,75,50,25,0)){
            val y=bottom-(bottom-top)*p/100f
            paint.color=0x25ffffff;paint.strokeWidth=dp(1f);canvas.drawLine(left,y,right,y,paint)
            paint.color=0xffb6c7ca.toInt();paint.textAlign=Paint.Align.RIGHT;canvas.drawText("$p%",left-dp(4f),y+dp(3f),paint)
        }
        val span=(to-from).coerceAtLeast(1)
        fun x(t:Long)=left+(right-left)*((t-from).toDouble()/span).toFloat().coerceIn(0f,1f)
        fun y(p:Int)=bottom-(bottom-top)*p/100f
        val format=SimpleDateFormat(if(span>48*3600000L)"dd/MM" else "HH:mm",Locale.getDefault())
        paint.textAlign=Paint.Align.CENTER
        for(i in 0..2){
            val t=from+span*i/2
            canvas.drawText(format.format(Date(t)),x(t).coerceIn(left,right-dp(12f)),height-dp(6f),paint)
        }
        if(samples.isEmpty()){
            paint.color=0xffb6c7ca.toInt();canvas.drawText("Chưa có mẫu pin trong khoảng này",(left+right)/2,(top+bottom)/2,paint);return
        }
        paint.color=accent;paint.strokeWidth=dp(2f);paint.strokeCap=Paint.Cap.ROUND
        var previous:BatterySample?=null
        for(sample in samples){
            val old=previous
            if(old!=null && sample.at-old.at in 1..BatteryAnalytics.MAX_GAP)canvas.drawLine(x(old.at),y(old.percent),x(sample.at),y(sample.percent),paint)
            canvas.drawCircle(x(sample.at),y(sample.percent),dp(1.7f),paint);previous=sample
        }
    }
}
