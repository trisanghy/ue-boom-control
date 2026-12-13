package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.DashPathEffect
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class BatteryGraph(context:Context,private val samples:List<BatterySample>,private val from:Long,private val to:Long,private val accent:Int,private val forecast:BatteryForecast):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private fun dp(n:Float)=n*resources.displayMetrics.density
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val left=dp(35f);val right=width-dp(42f);val top=dp(12f);val bottom=height-dp(35f)
        if(right<=left || bottom<=top)return
        paint.style=Paint.Style.FILL;paint.pathEffect=null;paint.textSize=dp(10f)
        val ordered=samples.filter{it.at in from..to && it.percent in 0..100}.sortedBy{it.at}.distinctBy{it.at}
        val latest=ordered.lastOrNull()
        val voltage=ordered.filter{it.voltageMv?.let{v->v in 2500..5000}==true}
        val (vMin,vMax)=BatteryAnalytics.voltageAxis(voltage.mapNotNull{it.voltageMv})
        val orange=0xffffa04d.toInt()
        val projections=if(latest!=null)listOfNotNull(
            forecast.remainingHours?.takeIf{!forecast.charging && it.isFinite() && it>0 && latest.percent>0}?.let{it to 0},
            forecast.chargeHours?.takeIf{forecast.charging && it.isFinite() && it>0 && latest.percent<100}?.let{it to 100}
        ) else emptyList()
        val futureEnd=projections.maxOfOrNull{(latest?.at ?: to)+(it.first*3600000.0).toLong()} ?: to
        val axis=BatteryAnalytics.graphAxis(from,to,ordered.firstOrNull()?.at,((futureEnd-to)/3600000.0).coerceAtLeast(0.0))
        fun x(t:Long)=left+(right-left)*axis.fraction(t).toFloat()
        fun yValue(p:Double)=bottom-(bottom-top)*(p/100.0).toFloat()
        fun y(p:Int)=yValue(p.toDouble())
        fun yVoltage(mv:Double)=yValue((mv-vMin)*100.0/(vMax-vMin))
        fun yVolt(mv:Int)=yVoltage(mv.toDouble())
        val nowX=x(to)
        if(projections.isNotEmpty()){
            paint.color=0x0cffffff;canvas.drawRect(nowX,top,right,bottom,paint)
        }
        for(p in listOf(100,75,50,25,0)){
            val yy=y(p)
            paint.color=0x25ffffff;paint.strokeWidth=dp(1f);canvas.drawLine(left,yy,right,yy,paint)
            paint.color=0xffb6c7ca.toInt();paint.textAlign=Paint.Align.RIGHT;canvas.drawText("$p%",left-dp(4f),yy+dp(3f),paint)
        }
        paint.color=orange;paint.textAlign=Paint.Align.LEFT
        val ticks=(listOf(vMin,3000,3500,4000,vMax).filter{it in vMin..vMax}.distinct()).sorted()
        for(mv in ticks){
            if(mv!=vMax && vMax-mv<180)continue
            canvas.drawText(String.format(Locale.US,"%.2f",mv/1000.0),right+dp(4f),yVolt(mv)+dp(3f),paint)
        }
        // 4.20 V reference only; preserve measured values even above 4.25 V.
        paint.color=0x80ffa04d.toInt();paint.strokeWidth=dp(1f)
        paint.pathEffect=DashPathEffect(floatArrayOf(dp(4f),dp(3f)),0f)
        canvas.drawLine(left,yVolt(4200),right,yVolt(4200),paint)
        paint.pathEffect=null
        val format=SimpleDateFormat(if(axis.end-axis.start>48*3600000L)"dd/MM" else "HH:mm",Locale.getDefault())
        paint.color=0xffb6c7ca.toInt()
        paint.textAlign=Paint.Align.LEFT;canvas.drawText(format.format(Date(axis.start)),left,height-dp(17f),paint)
        paint.textAlign=Paint.Align.RIGHT;canvas.drawText(format.format(Date(axis.end)),right,height-dp(17f),paint)
        if(projections.isNotEmpty()){
            paint.color=0x55ffffff;paint.strokeWidth=dp(1f);canvas.drawLine(nowX,top,nowX,bottom,paint)
            paint.color=0xffb6c7ca.toInt();paint.textAlign=Paint.Align.CENTER
            val labelX=nowX.coerceIn(left+dp(28f),right-dp(28f))
            canvas.drawText("Hiện tại",labelX,height-dp(3f),paint)
        }else{
            paint.textAlign=Paint.Align.CENTER;canvas.drawText(format.format(Date(axis.start+(axis.end-axis.start)/2)),(left+right)/2,height-dp(17f),paint)
        }
        if(ordered.isEmpty()){
            paint.color=0xffb6c7ca.toInt();paint.textAlign=Paint.Align.CENTER;canvas.drawText("Chưa có mẫu pin trong khoảng này",(left+right)/2,(top+bottom)/2,paint);return
        }
        canvas.save();canvas.clipRect(left-dp(2f),top-dp(3f),right+dp(2f),bottom+dp(3f))
        // Shared tangents across measured and missing intervals: same smooth curve,
        // different stroke styles. No synthetic samples enter history or analytics.
        fun drawSeries(segments:List<BatteryCurve.GraphSegment>,color:Int,stroke:Float,ordinate:(Double)->Float){
            val observed=Path();val inferred=Path()
            var previousLink=0
            for(item in segments){
                val s=item.curve
                val link=if(item.inferred)2 else 1
                val path=if(item.inferred)inferred else observed
                val x0=x(s.start);val x1=x(s.end);val dx=(x1-x0)/3f
                if(previousLink!=link)path.moveTo(x0,ordinate(s.p0))
                path.cubicTo(x0+dx,ordinate(s.c1),x1-dx,ordinate(s.c2),x1,ordinate(s.p1))
                previousLink=link
            }
            paint.color=color;paint.alpha=255;paint.strokeWidth=dp(stroke)
            paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
            paint.style=Paint.Style.STROKE;paint.pathEffect=null
            canvas.drawPath(observed,paint)
            paint.alpha=190;paint.pathEffect=DashPathEffect(floatArrayOf(dp(3f),dp(2f)),0f)
            canvas.drawPath(inferred,paint)
            paint.alpha=255;paint.pathEffect=null;paint.style=Paint.Style.FILL
        }
        drawSeries(BatteryCurve.graph(ordered),accent,2f,::yValue)
        if(ordered.size==1)canvas.drawCircle(x(ordered[0].at),y(ordered[0].percent),dp(1.5f),paint)
        if(latest!=null){
            paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(1.8f);paint.alpha=110
            paint.pathEffect=DashPathEffect(floatArrayOf(dp(4f),dp(3f)),0f)
            for((hours,target) in projections){
                // Constant estimated rate means a straight line on the same real-time axis.
                canvas.drawLine(x(latest.at),y(latest.percent),x(latest.at+(hours*3600000.0).toLong()),y(target),paint)
            }
        }
        // Voltage is independently interpolated between actual voltage endpoints.
        // No voltage forecast or extrapolation beyond the last recorded reading.
        drawSeries(BatteryCurve.graph(voltage,voltage=true),orange,1.8f,::yVoltage)
        if(voltage.size==1)canvas.drawCircle(x(voltage[0].at),yVolt(voltage[0].voltageMv!!),dp(2f),paint)
        canvas.restore();paint.pathEffect=null;paint.alpha=255;paint.style=Paint.Style.FILL
    }
}
