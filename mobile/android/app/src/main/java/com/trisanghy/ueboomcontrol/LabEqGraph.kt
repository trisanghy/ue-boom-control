package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

internal class LabEqGraph(context:Context,initial:List<Int>,private val tint:Int,
    private val editable:Boolean,private val changed:(List<Int>)->Unit={}):View(context){
    private val values=initial.toMutableList()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val path=Path()
    private var active=-1
    private val density=resources.displayMetrics.density
    init{require(values.size==5 && values.all{it in -128..127});isFocusable=editable
        contentDescription="EQ 5 dải: "+values.joinToString { LabEqScale.format(it) }}
    private fun left()=22*density
    private fun top()=40*density
    private fun bottom()=(height-36*density).coerceAtLeast(top()+1)
    private fun x(i:Int)=left()+(width-2*left()).coerceAtLeast(1f)*i/4f
    private fun y(i:Int)=top()+(15f-LabEqScale.db(values[i]))/30f*(bottom()-top())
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
            MotionEvent.ACTION_DOWN->{active=(0..4).minByOrNull{abs(x(it)-event.x)} ?: 0;parent?.requestDisallowInterceptTouchEvent(true)}
            MotionEvent.ACTION_MOVE->if(active<0)return false
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
                if(event.actionMasked==MotionEvent.ACTION_UP && active>=0){update(event.y);performClick()}
                active=-1;parent?.requestDisallowInterceptTouchEvent(false);invalidate();return true
            }
            else->return false
        }
        update(event.y);return true
    }
    private fun update(y:Float){
        if(active<0)return
        values[active]=LabEqScale.raw(15f-30f*((y-top())/(bottom()-top())).coerceIn(0f,1f))
        contentDescription="EQ 5 dải: "+values.joinToString { LabEqScale.format(it) }
        changed(values.toList());invalidate()
    }
    override fun performClick():Boolean{super.performClick();return true}
}
