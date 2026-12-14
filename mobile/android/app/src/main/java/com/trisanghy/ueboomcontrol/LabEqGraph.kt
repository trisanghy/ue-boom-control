package com.trisanghy.ueboomcontrol

import android.animation.ValueAnimator
import android.content.Context
import android.view.animation.DecelerateInterpolator
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

internal class LabEqGraph(context:Context,initial:List<Int>,private val tint:Int,
    private val editable:Boolean,private val changed:(List<Int>)->Unit={},
    private val swiped:(Int)->Unit={}):View(context){
    // Integer raw values remain the source of truth for gestures and writes.
    // Only the drawing coordinates interpolate; no animation callback sends commands.
    private val values=initial.toMutableList()
    private val displayDb=FloatArray(5){LabEqScale.db(initial[it])}
    private var curveAnimator:ValueAnimator?=null
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val path=Path()
    private var active=-1
    private var startX=0f
    private var startY=0f
    private var original=initial.toList()
    private var gesture=LabEqScale.Gesture.WAIT
    private val slop=android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val density=resources.displayMetrics.density
    fun bands()=values.toList()
    fun setBands(bands:List<Int>,animate:Boolean=false){
        require(bands.size==5 && bands.all{it in -128..127})
        if(values==bands)return
        val from=displayDb.copyOf()
        cancelCurve()
        for(i in 0..4)values[i]=bands[i]
        val to=FloatArray(5){LabEqScale.db(bands[it])}
        updateDescription()
        if(animate && active<0 && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()){
            curveAnimator=ValueAnimator.ofFloat(0f,1f).apply{
                duration=240L
                interpolator=DecelerateInterpolator()
                addUpdateListener{animation->
                    val f=animation.animatedValue as Float
                    for(i in 0..4)displayDb[i]=from[i]+(to[i]-from[i])*f
                    invalidate()
                }
                start()
            }
        }else{
            for(i in 0..4)displayDb[i]=to[i]
            invalidate()
        }
    }
    private fun cancelCurve(){
        curveAnimator?.removeAllUpdateListeners()
        curveAnimator?.cancel()
        curveAnimator=null
    }
    private fun snapCurve(){
        cancelCurve()
        for(i in 0..4)displayDb[i]=LabEqScale.db(values[i])
        invalidate()
    }
    override fun onDetachedFromWindow(){
        snapCurve()
        super.onDetachedFromWindow()
    }
    private fun updateDescription(){contentDescription="EQ 5 dải: "+values.joinToString { LabEqScale.format(it) }}
    init{require(values.size==5 && values.all{it in -128..127});isFocusable=editable
        contentDescription="EQ 5 dải: "+values.joinToString { LabEqScale.format(it) }}
    private fun left()=22*density
    private fun top()=40*density
    private fun bottom()=(height-36*density).coerceAtLeast(top()+1)
    private fun x(i:Int)=left()+(width-2*left()).coerceAtLeast(1f)*i/4f
    private fun y(i:Int)=top()+(15f-displayDb[i])/30f*(bottom()-top())
    override fun onDraw(c:Canvas){
        super.onDraw(c)
        paint.style=Paint.Style.FILL;paint.textAlign=Paint.Align.CENTER;paint.textSize=11*density
        paint.color=Color.WHITE
        for((i,title) in listOf(0 to "BASS",2 to "MID",4 to "TREBLE"))c.drawText(title,x(i),15*density,paint)
        paint.strokeWidth=density;paint.color=0x35ffffff
        for(i in 0..4)c.drawLine(x(i),top(),x(i),bottom(),paint)
        val zero=(top()+bottom())/2
        c.drawLine(left(),zero,x(4),zero,paint)
        path.reset();path.moveTo(x(0),y(0))
        for(i in 1..4){val mid=(x(i-1)+x(i))/2;path.cubicTo(mid,y(i-1),mid,y(i),x(i),y(i))}
        paint.style=Paint.Style.STROKE;paint.strokeWidth=2.5f*density;paint.strokeCap=Paint.Cap.ROUND;paint.color=tint
        c.drawPath(path,paint)
        paint.style=Paint.Style.FILL
        for(i in 0..4){
            paint.color=if(i==active)tint else Color.WHITE
            c.drawCircle(x(i),y(i),if(i==active)7*density else 5*density,paint)
            paint.color=Color.WHITE;paint.textSize=10*density
            c.drawText(LabEqScale.format(values[i]),x(i),height-10*density,paint)
        }
    }
    override fun onTouchEvent(event:MotionEvent):Boolean{
        if(!editable)return false
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{
                snapCurve()
                startX=event.x;startY=event.y;original=values.toList()
                gesture=LabEqScale.Gesture.WAIT
                active=(0..4).minByOrNull{abs(x(it)-event.x)} ?: 0
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE->{
                if(active<0)return false
                if(gesture==LabEqScale.Gesture.WAIT)
                    gesture=LabEqScale.gesture(event.x-startX,event.y-startY,slop)
                if(gesture==LabEqScale.Gesture.DRAG)update(event.y)
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
                val valid=event.actionMasked==MotionEvent.ACTION_UP
                val dx=event.x-startX
                val dy=event.y-startY
                if(valid && gesture==LabEqScale.Gesture.WAIT)gesture=LabEqScale.gesture(dx,dy,slop)
                val mode=gesture
                if(valid && mode==LabEqScale.Gesture.DRAG)update(event.y)
                if(!valid)setBands(original)
                active=-1;gesture=LabEqScale.Gesture.WAIT
                parent?.requestDisallowInterceptTouchEvent(false);invalidate()
                if(valid){
                    if(mode==LabEqScale.Gesture.SWIPE && abs(dx)>=maxOf(40*density,slop*2))
                        swiped(if(dx<0)1 else -1)
                    else if(mode==LabEqScale.Gesture.DRAG && values!=original)changed(values.toList())
                    else if(mode==LabEqScale.Gesture.WAIT)performClick()
                }
                return true
            }
            else->return true
        }
        return true
    }
    private fun update(y:Float){
        if(active<0)return
        values[active]=LabEqScale.raw(15f-30f*((y-top())/(bottom()-top())).coerceIn(0f,1f))
        displayDb[active]=LabEqScale.db(values[active])
        updateDescription();invalidate()
    }
    override fun performClick():Boolean{super.performClick();return true}
}
