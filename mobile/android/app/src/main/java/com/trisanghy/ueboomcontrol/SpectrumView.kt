package com.trisanghy.ueboomcontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.*

/** A display-refresh-driven renderer. FFT packets only change targets, never move the view. */
internal class SpectrumView(context:Context):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
    private val path=Path()
    private val displayed=FloatArray(BAND_COUNT)
    private val targets=FloatArray(BAND_COUNT)
    private val peaks=FloatArray(BAND_COUNT)
    private var tint=0xffa7d6cd.toInt()
    private var lastFrame=0L
    private var lastInput=0L
    private var staticPreview=false
    fun showPreview(color:Int){
        staticPreview=true;tint=color;lastFrame=0L
        for(i in displayed.indices){
            val x=i.toFloat()/(BAND_COUNT-1)
            val value=(0.12f+0.68f*abs(sin(i*0.19f+0.4f)*cos(i*0.073f))+0.13f*(1f-x)).coerceIn(0f,1f)
            displayed[i]=value;targets[i]=value;peaks[i]=(value+0.13f).coerceAtMost(1f)
        }
        invalidate()
    }
    private val hsv=FloatArray(3)
    private var palettePhase=0f
    private fun hue(index:Int,offset:Float=0f):Int{
        hsv[0]=(index*360f/BAND_COUNT+palettePhase+offset)%360f
        hsv[1]=0.82f;hsv[2]=1f
        return Color.HSVToColor(hsv)
    }
    var effect:Int=0
        set(value){field=value.coerceIn(0,styles.lastIndex);invalidate()}

    fun update(levels:FloatArray,color:Int){
        staticPreview=false;tint=color
        val now=SystemClock.elapsedRealtimeNanos()
        val inputDt=if(lastInput==0L)1f/30f else ((now-lastInput)/1e9).toFloat().coerceIn(0.001f,0.2f)
        for(i in targets.indices){
            val center=levels.getOrElse(i){0f}
            val left=levels.getOrElse(i-1){center}
            val right=levels.getOrElse(i+1){center}
            val value=(center*0.66f+left*0.17f+right*0.17f).takeIf{it.isFinite()}?.coerceIn(0f,1f) ?: 0f
            targets[i]=filterTarget(targets[i],value,inputDt)
        }
        lastInput=now
        postInvalidateOnAnimation()
    }
    fun clear(){
        staticPreview=false;displayed.fill(0f);targets.fill(0f);peaks.fill(0f)
        lastFrame=0L;lastInput=0L;invalidate()
    }
    override fun onDetachedFromWindow(){if(!staticPreview)clear();super.onDetachedFromWindow()}

    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val w=width.toFloat();val h=height.toFloat()
        if(w<=0f || h<=0f)return
        val now=SystemClock.elapsedRealtimeNanos()
        val dt=if(lastFrame==0L)1f/60f else ((now-lastFrame)/1e9).toFloat().coerceIn(0.001f,0.05f)
        lastFrame=now
        val fresh=staticPreview || (lastInput!=0L && now-lastInput<350_000_000L)
        var moving=false
        if(!staticPreview)for(i in displayed.indices){
            val target=if(fresh)targets[i] else 0f
            val old=displayed[i]
            val next=smooth(old,target,dt)
            displayed[i]=if(abs(next-target)<0.0015f)target else next
            peaks[i]=max(displayed[i],peaks[i]-dt*0.38f)
            if(abs(displayed[i]-target)>0.002f || (effect==4 && peaks[i]>displayed[i]+0.002f))moving=true
        }
        if(!staticPreview)palettePhase=(palettePhase+dt*22f)%360f
        val step=w/BAND_COUNT
        val cy=h/2f
        val scale=(h-4f).coerceAtLeast(1f)
        fun v(i:Int)=displayed[i].coerceIn(0f,1f)
        fun x(i:Int)=(i+0.5f)*step
        fun color(alpha:Int=255,stroke:Float=1.5f,fill:Boolean=true){
            paint.color=tint;paint.alpha=alpha.coerceIn(0,255);paint.strokeWidth=stroke;paint.style=if(fill)Paint.Style.FILL else Paint.Style.STROKE
        }
        fun rect(cx:Float,top:Float,bottom:Float,wide:Float,r:Float){
            if(bottom-top>0.5f)canvas.drawRoundRect(cx-wide/2,top,cx+wide/2,bottom,r,r,paint)
        }
        fun trace(center:Float,amplitude:Float,sign:Float,fill:Boolean=false){
            path.reset()
            path.moveTo(x(0),center+sign*v(0)*amplitude)
            for(i in 1 until BAND_COUNT){
                val mid=(x(i-1)+x(i))/2
                val y0=center+sign*v(i-1)*amplitude;val y1=center+sign*v(i)*amplitude
                path.cubicTo(mid,y0,mid,y1,x(i),y1)
            }
            if(fill){path.lineTo(x(BAND_COUNT-1),center);path.lineTo(x(0),center);path.close()}
            canvas.drawPath(path,paint)
        }
        val style=rendererEffect(effect)
        when(style){
            0 -> for(i in displayed.indices){color(90+(v(i)*165).toInt());rect(x(i),h-v(i)*scale,h,step*0.56f,step*0.26f)}
            1 -> for(i in displayed.indices){color(200);val a=v(i)*scale/2;rect(x(i),cy-a,cy+a,step*0.58f,step*0.25f)}
            2 -> for(i in displayed.indices){val n=(v(i)*9).roundToInt();for(j in 0 until n){color(90+j*18);val y=h-(j+1)*h/9;rect(x(i),y+1f,y+h/9-1f,step*0.66f,1f)}}
            3 -> for(i in displayed.indices){val a=v(i);if(a>0.015f){color(110+(a*145).toInt());canvas.drawCircle(x(i),h-a*scale,step*0.23f,paint)}}
            4 -> for(i in displayed.indices){color(155);rect(x(i),h-v(i)*scale,h,step*0.55f,1f);if(peaks[i]>0.015f){color();val y=h-peaks[i]*scale;canvas.drawLine(x(i)-step*0.3f,y,x(i)+step*0.3f,y,paint)}}
            5 -> {color(235,2f,false);trace(h-2,scale,-1f)}
            6 -> {color(70);trace(h-2,scale,-1f,true);color(230,1.8f,false);trace(h-2,scale,-1f)}
            7 -> {color(220,1.7f,false);trace(cy,scale/2,-1f);color(145,1.7f,false);trace(cy,scale/2,1f)}
            8 -> for(i in displayed.indices){color(190,1.5f,false);val y=h-v(i)*scale;canvas.drawLine(x(i),h,x(i),y,paint);if(v(i)>0.015f){color();canvas.drawCircle(x(i),y,step*0.19f,paint)}}
            9 -> for(i in displayed.indices){val a=v(i);color(230);rect(x(i),cy-a*scale/2,cy+a*scale/2,step*0.29f,step*0.15f)}
            10 -> for(i in displayed.indices){val a=v(i);if(a>0.015f){color(220);val y=h-a*scale;canvas.drawCircle(x(i),y,step*0.16f,paint);color(75);canvas.drawCircle(x(i),h-a*scale*0.5f,step*0.12f,paint)}}
            11 -> for(i in displayed.indices){val a=v(i);if(a>0.015f){color(200,1.3f,false);val y=h-a*scale;canvas.drawLine(x(i)-step*0.25f,y,x(i)+step*0.25f,y,paint);canvas.drawLine(x(i),y,x(i),h,paint)}}
            16 -> for(i in displayed.indices){val a=v(i)*scale/2;val mid=if(i%2==0)cy-a else cy;color(175+(v(i)*80).toInt());rect(x(i),mid,mid+a,step*0.66f,1.5f)}
            17 -> {path.reset();path.moveTo(0f,h-v(0)*scale);for(i in displayed.indices){val y=h-v(i)*scale;path.lineTo(i*step,y);path.lineTo((i+1)*step,y)};color(220,1.7f,false);canvas.drawPath(path,paint)}
            18 -> {color(50);trace(cy,scale*0.45f,-1f,true);trace(cy,scale*0.45f,1f,true);color(125,1.4f,false);trace(cy,scale*0.27f,-1f);color(240,2f,false);trace(cy,scale*0.45f,-1f)}
            20,21,22,23,24,25 -> {
                when(style){
                    20,21,22 -> for(i in displayed.indices){
                        val a=v(i)
                        paint.color=when(style){21->hue(i,160f);22->hue(i,280f);else->hue(i)}
                        paint.alpha=(85+a*170).toInt();paint.style=Paint.Style.FILL
                        val height=a*scale
                        if(style==21)rect(x(i),cy-height/2,cy+height/2,step*0.65f,step*0.3f)
                        else if(style==22){if(a>0.015f)canvas.drawCircle(x(i),h-height,step*0.34f,paint)}
                        else rect(x(i),h-height,h,step*0.65f,step*0.3f)
                    }
                    23,24,25 -> {
                        val colors=when(style){
                            23->intArrayOf(0xff00e5ff.toInt(),0xff9177ff.toInt(),0xffff40b6.toInt())
                            24->intArrayOf(0xff24ff9c.toInt(),0xff33c8ff.toInt(),0xff9d55ff.toInt())
                            else->intArrayOf(0xffff5b55.toInt(),0xffffd64d.toInt(),0xfff94ddb.toInt())
                        }
                        color(90,1f);paint.shader=LinearGradient(0f,0f,w,0f,colors,null,Shader.TileMode.CLAMP)
                        trace(if(style==24)cy else h-2,if(style==24)scale/2 else scale,-1f,true)
                        paint.style=Paint.Style.STROKE;paint.alpha=245;paint.strokeWidth=2f
                        trace(if(style==24)cy else h-2,if(style==24)scale/2 else scale,-1f)
                        if(style==24)trace(cy,scale/2,1f)
                        paint.shader=null
                    }
                }
            }
            19 -> {val lines=8;for(i in 0 until lines){var total=0f;for(j in 0 until BAND_COUNT/lines)total+=v(i*(BAND_COUNT/lines)+j);val a=total/(BAND_COUNT/lines);val y=(i+0.5f)*h/lines;color(90+(a*165).toInt(),max(1f,h/lines*0.52f),false);if(a>0.015f)canvas.drawLine(w/2-a*w*0.47f,y,w/2+a*w*0.47f,y,paint)}}
        }
        if(!staticPreview && (fresh || moving) && isShown && isAttachedToWindow)postInvalidateOnAnimation()
    }

    companion object{
        const val BAND_COUNT=48
        val styles=listOf("Cột bo tròn","Cột đối xứng","LED phân đoạn","Chấm nhảy","Cột giữ đỉnh","Sóng cong","Sóng phủ màu","Sóng đôi","Cột đầu chấm","Vạch viên nang","Chấm kép","Kim phổ","Cột xen kẽ","Bậc thang","Sóng nhiều lớp","Dải ngang","Cột cầu vồng RGB","Cột neon đối xứng","Chấm cầu vồng","Sóng tím hồng neon","Sóng cực quang","Sóng hoàng hôn")
        fun rendererEffect(index:Int)=index.coerceIn(0,styles.lastIndex).let{if(it>=12)it+4 else it}
        fun migrateEffect(old:Int)=when(old){in 0..11->old;in 16..25->old-4;else->0}
        fun smooth(old:Float,target:Float,dt:Float):Float{
            val tau=if(target>old)0.12f else 0.30f
            return old+(target-old)*(1f-exp(-dt.coerceIn(0f,0.1f)/tau))
        }
        fun filterTarget(old:Float,target:Float,dt:Float):Float{
            val bounded=dt.coerceIn(0f,0.2f)
            val alpha=1f-exp(-bounded/0.065f)
            val delta=((target-old)*alpha).coerceIn(-2.4f*bounded,3.5f*bounded)
            return (old+delta).coerceIn(0f,1f)
        }
        fun bands(fft:ByteArray,rateMilliHz:Int):FloatArray{
            val out=FloatArray(BAND_COUNT)
            val bins=fft.size/2
            if(bins<2 || rateMilliHz<=0)return out
            val hzPerBin=rateMilliHz/1000.0/fft.size
            val low=maxOf(45.0,hzPerBin)
            val high=minOf(16000.0,hzPerBin*(bins-1))
            if(high<=low)return out
            for(i in out.indices){
                val from=(low*(high/low).pow(i/BAND_COUNT.toDouble())/hzPerBin).roundToInt().coerceIn(1,bins-1)
                val to=(low*(high/low).pow((i+1)/BAND_COUNT.toDouble())/hzPerBin).roundToInt().coerceIn(from,bins-1)
                var energy=0.0;var peak=0.0
                for(k in from..to){val re=fft[k*2].toDouble();val im=fft[k*2+1].toDouble();val magnitude=re*re+im*im;energy+=magnitude;peak=max(peak,magnitude)}
                val amplitude=sqrt(0.6*energy/(to-from+1)+0.4*peak)
                out[i]=(ln(1+amplitude)/ln(129.0)).toFloat().coerceIn(0f,1f)
            }
            return out
        }
    }
}
