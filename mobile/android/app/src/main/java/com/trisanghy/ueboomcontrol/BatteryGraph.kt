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
        paint.color=accent;paint.strokeWidth=dp(2.2f);paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
        val ordered=samples.sortedBy{it.at}
        for((old,sample) in ordered.zipWithNext()){
            val kind=BatteryAnalytics.graphLink(old,sample)
            if(kind==0)continue
            val x0=x(old.at);val x1=x(sample.at);val y0=y(old.percent);val y1=y(sample.percent)
            val mid=(x0+x1)/2f
            val path=Path().apply{moveTo(x0,y0);cubicTo(mid,y0,mid,y1,x1,y1)}
            paint.style=Paint.Style.STROKE
            paint.pathEffect=if(kind==2)android.graphics.DashPathEffect(floatArrayOf(dp(4f),dp(4f)),0f) else null
            paint.alpha=if(kind==2)155 else 255
            canvas.drawPath(path,paint)
        }
        paint.pathEffect=null;paint.style=Paint.Style.FILL;paint.alpha=255
        for(sample in ordered)canvas.drawCircle(x(sample.at),y(sample.percent),dp(2f),paint)
    }
}
