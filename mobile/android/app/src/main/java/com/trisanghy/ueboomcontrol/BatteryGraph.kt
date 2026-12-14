package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.DashPathEffect
import android.view.View
import android.view.MotionEvent
import android.view.GestureDetector
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import kotlin.math.abs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class BatteryGraph(context:Context,private val samples:List<BatterySample>,private val from:Long,private val to:Long,private val accent:Int,private val forecast:BatteryForecast,private val viewport:BatteryTimeViewport=BatteryTimeViewport()):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private fun dp(n:Float)=n*resources.displayMetrics.density
    private val ordered=samples.filter{it.at<=to && it.percent in 0..100}.sortedBy{it.at}.distinctBy{it.at}
    private val voltage=ordered.filter{it.voltageMv?.let{v->v in 2500..5000}==true}
    // Only smooth the visible area plus an overscan margin; avoid rebuilding the
    // entire retained history during every gesture.
    private var curveWindow:BatteryGraphAxis?=null
    private var percentCurves=emptyList<BatteryCurve.GraphSegment>()
    private var voltageCurves=emptyList<BatteryCurve.GraphSegment>()
    private fun windowSamples(points:List<BatterySample>,window:BatteryGraphAxis):List<BatterySample>{
        if(points.isEmpty())return points
        fun lowerBound(at:Long):Int{
            var lo=0;var hi=points.size
            while(lo<hi){val mid=(lo+hi)/2;if(points[mid].at<at)lo=mid+1 else hi=mid}
            return lo
        }
        val start=(lowerBound(window.start)-1).coerceAtLeast(0)
        val end=(lowerBound(window.end)+1).coerceAtMost(points.size)
        return points.subList(start,end.coerceAtLeast(start))
    }
    private fun prepareCurves(axis:BatteryGraphAxis,full:BatteryGraphAxis){
        val cached=curveWindow
        if(cached!=null && axis.start>=cached.start && axis.end<=cached.end)return
        val margin=(axis.end-axis.start)/2
        val window=BatteryGraphAxis(maxOf(full.start,axis.start-margin),minOf(full.end,axis.end+margin))
        percentCurves=BatteryCurve.displayGraph(windowSamples(ordered,window))
        voltageCurves=BatteryCurve.displayGraph(windowSamples(voltage,window),voltage=true)
        curveWindow=window
    }
    private var fullAxis:BatteryGraphAxis?=null
    private var homeAxis:BatteryGraphAxis?=null
    private var downX=0f
    private var downY=0f
    private var lastX=0f
    private var vertical=false
    private var horizontal=false
    private var multiTouch=false
    private val touchSlop=ViewConfiguration.get(context).scaledTouchSlop
    private fun plotWidth()=(width-dp(77f)).coerceAtLeast(1f)
    private val scale=ScaleGestureDetector(context,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScaleBegin(detector:ScaleGestureDetector):Boolean{
            parent?.requestDisallowInterceptTouchEvent(true)
            return fullAxis!=null
        }
        override fun onScale(detector:ScaleGestureDetector):Boolean{
            val full=fullAxis ?: return false
            viewport.zoom(full,detector.scaleFactor.toDouble(),((detector.focusX-dp(35f))/plotWidth()).toDouble(),homeAxis ?: full)
            invalidate()
            return true
        }
    }).apply{isQuickScaleEnabled=false}
    private val gestures=GestureDetector(context,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onDoubleTap(e:MotionEvent):Boolean{
            viewport.reset();invalidate();performClick();return true
        }
        override fun onScroll(e1:MotionEvent?,e2:MotionEvent,distanceX:Float,distanceY:Float)=horizontal
        override fun onSingleTapConfirmed(e:MotionEvent)=performClick()
    })
    override fun performClick():Boolean{super.performClick();return true}
    override fun onTouchEvent(event:MotionEvent):Boolean{
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{
                viewport.touching=true;downX=event.x;downY=event.y;lastX=event.x
                horizontal=false;vertical=false;multiTouch=false
                // Keep the initial gesture until horizontal/vertical intent is known.
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN->{multiTouch=true;parent?.requestDisallowInterceptTouchEvent(true)}
            MotionEvent.ACTION_MOVE->{
                if(!multiTouch && !horizontal && !vertical){
                    val dx=abs(event.x-downX);val dy=abs(event.y-downY)
                    if(maxOf(dx,dy)>touchSlop){
                        horizontal=dx>dy;vertical=!horizontal
                        if(vertical)parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                if(horizontal && !multiTouch && !scale.isInProgress){
                    fullAxis?.let{full->viewport.pan(full,((lastX-event.x)/plotWidth()).toDouble(),homeAxis ?: full)}
                    lastX=event.x;invalidate()
                }
            }
        }
        scale.onTouchEvent(event)
        gestures.onTouchEvent(event)
        if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL){
            viewport.touching=false;horizontal=false;vertical=false;multiTouch=false
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
    override fun onDetachedFromWindow(){
        viewport.touching=false
        super.onDetachedFromWindow()
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val left=dp(35f);val right=width-dp(42f);val top=dp(12f);val bottom=height-dp(35f)
        if(right<=left || bottom<=top)return
        paint.style=Paint.Style.FILL;paint.pathEffect=null;paint.textSize=dp(10f)
        val latest=ordered.lastOrNull()
        val (vMin,vMax)=BatteryAnalytics.voltageAxis(voltage.mapNotNull{it.voltageMv})
        val orange=0xffffa04d.toInt()
        val projections=if(latest!=null)listOfNotNull(
            forecast.remainingHours?.takeIf{!forecast.charging && it.isFinite() && it>0 && latest.percent>0}?.let{it to 0},
            forecast.chargeHours?.takeIf{forecast.charging && it.isFinite() && it>0 && latest.percent<100}?.let{it to 100}
        ) else emptyList()
        val futureEnd=projections.maxOfOrNull{(latest?.at ?: to)+(it.first*3600000.0).toLong()} ?: to
        val home=BatteryAnalytics.graphAxis(from,to,ordered.firstOrNull{it.at>=from}?.at,((futureEnd-to)/3600000.0).coerceAtLeast(0.0))
        val full=BatteryTimeViewport.historyBounds(home,ordered.firstOrNull()?.at)
        homeAxis=home;fullAxis=full
        val axis=viewport.visible(full,home)
        prepareCurves(axis,full)
        // Keep the real timestamp slope even when endpoints are outside the viewport.
        fun x(t:Long)=left+(right-left)*((t-axis.start).toDouble()/(axis.end-axis.start).coerceAtLeast(1L)).toFloat()
        fun yValue(p:Double)=bottom-(bottom-top)*(p/100.0).toFloat()
        fun y(p:Int)=yValue(p.toDouble())
        fun yVoltage(mv:Double)=yValue((mv-vMin)*100.0/(vMax-vMin))
        fun yVolt(mv:Int)=yVoltage(mv.toDouble())
        val nowX=x(to)
        if(projections.isNotEmpty() && nowX<right){
            paint.color=0x0cffffff;canvas.drawRect(nowX.coerceAtLeast(left),top,right,bottom,paint)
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
        val format=SimpleDateFormat(if(axis.end-axis.start>48*3600000L)"dd/MM" else if(axis.end-axis.start>12*3600000L)"dd/MM HH:mm" else "HH:mm",Locale.getDefault())
        paint.color=0xffb6c7ca.toInt()
        paint.textAlign=Paint.Align.LEFT;canvas.drawText(format.format(Date(axis.start)),left,height-dp(17f),paint)
        paint.textAlign=Paint.Align.RIGHT;canvas.drawText(format.format(Date(axis.end)),right,height-dp(17f),paint)
        if(projections.isNotEmpty() && to in axis.start..axis.end){
            paint.color=0x55ffffff;paint.strokeWidth=dp(1f);canvas.drawLine(nowX,top,nowX,bottom,paint)
            paint.color=0xffb6c7ca.toInt();paint.textAlign=Paint.Align.CENTER
            val labelX=nowX.coerceIn(left+dp(28f),right-dp(28f))
            canvas.drawText("Hiện tại",labelX,height-dp(3f),paint)
        }else{
            paint.textAlign=Paint.Align.CENTER
            val middle=format.format(Date(axis.start+(axis.end-axis.start)/2))
            val startLabel=format.format(Date(axis.start))
            val endLabel=format.format(Date(axis.end))
            if(paint.measureText(middle)+2*maxOf(paint.measureText(startLabel),paint.measureText(endLabel))+dp(8f)<right-left)
                canvas.drawText(middle,(left+right)/2,height-dp(17f),paint)
        }
        if(ordered.isEmpty()){
            paint.color=0xffb6c7ca.toInt();paint.textAlign=Paint.Align.CENTER;canvas.drawText("Chưa có mẫu pin trong khoảng này",(left+right)/2,(top+bottom)/2,paint);return
        }
        canvas.save();canvas.clipRect(left-dp(2f),top-dp(3f),right+dp(2f),bottom+dp(3f))
        // Render one continuous solid history trend through retained measured anchors.
        // Interpolation is display-only; never add synthetic readings to analytics.
        fun drawSeries(segments:List<BatteryCurve.GraphSegment>,color:Int,stroke:Float,ordinate:(Double)->Float){
            val path=Path()
            var previousEnd:Long?=null
            for(item in segments){
                val s=item.curve
                if(s.end<axis.start || s.start>axis.end){previousEnd=null;continue}
                val x0=x(s.start);val x1=x(s.end);val dx=(x1-x0)/3f
                if(previousEnd!=s.start)path.moveTo(x0,ordinate(s.p0))
                path.cubicTo(x0+dx,ordinate(s.c1),x1-dx,ordinate(s.c2),x1,ordinate(s.p1))
                previousEnd=s.end
            }
            paint.color=color;paint.alpha=255;paint.strokeWidth=dp(stroke)
            paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
            paint.style=Paint.Style.STROKE;paint.pathEffect=null
            canvas.drawPath(path,paint)
            paint.alpha=255;paint.pathEffect=null;paint.style=Paint.Style.FILL
        }
        drawSeries(percentCurves,accent,2f,::yValue)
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
        drawSeries(voltageCurves,orange,1.8f,::yVoltage)
        if(voltage.size==1)canvas.drawCircle(x(voltage[0].at),yVolt(voltage[0].voltageMv!!),dp(2f),paint)
        canvas.restore();paint.pathEffect=null;paint.alpha=255;paint.style=Paint.Style.FILL
    }
}
