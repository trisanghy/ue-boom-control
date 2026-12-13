package com.trisanghy.ueboomcontrol

import kotlin.math.abs

/** Display-only monotone cubic Hermite interpolation on actual timestamps.
 *  Measured points, flat sections, and extrema are preserved exactly.
 *  Nonuniform sample spacing is accounted for in the tangent calculation.
 */
internal object BatteryCurve {
    data class Segment(val start:Long,val end:Long,val p0:Double,val c1:Double,val c2:Double,val p1:Double){
        fun value(t:Double):Double {
            val u=1-t
            return u*u*u*p0+3*u*u*t*c1+3*u*t*t*c2+t*t*t*p1
        }
    }
    data class GraphSegment(val curve:Segment,val inferred:Boolean)
    /** Display-only: connect every pair of valid recorded endpoints with shared
     *  monotone tangents. Long gaps remain visibly estimated, never new readings. */
    fun graph(samples:List<BatterySample>,voltage:Boolean=false):List<GraphSegment>{
        val ordered=samples.filter{if(voltage)it.voltageMv?.let{v->v in 2500..5000}==true else it.percent in 0..100}
            .sortedBy{it.at}.distinctBy{it.at}
        val values=if(voltage)ordered.map{it.copy(percent=it.voltageMv!!)} else ordered
        return smooth(values).mapIndexed{i,s->
            val a=ordered[i];val b=ordered[i+1]
            val inferred=if(voltage)b.at-a.at>BatteryAnalytics.MAX_GAP else BatteryAnalytics.graphLink(a,b)!=1
            GraphSegment(s,inferred)
        }
    }
    /**
     * Presentation only: suppress small zigzags by retaining time-aware trend
     * anchors, then soften shared tangents. The first/last readings remain exact.
     * Raw readings, charge detection and forecasts never use this path.
     */
    fun displayGraph(samples:List<BatterySample>,voltage:Boolean=false):List<GraphSegment>{
        val ordered=samples.filter{if(voltage)it.voltageMv?.let{v->v in 2500..5000}==true else it.percent in 0..100}
            .sortedBy{it.at}.distinctBy{it.at}
        val values=if(voltage)ordered.map{it.copy(percent=it.voltageMv!!)} else ordered
        val anchors=trendAnchors(values,if(voltage)15.0 else 1.2)
        return smooth(anchors,if(voltage)0.30 else 0.38).map{GraphSegment(it,false)}
    }
    // Iterative time-domain simplification; no recursion for long histories.
    private fun trendAnchors(samples:List<BatterySample>,tolerance:Double):List<BatterySample>{
        if(samples.size<=2)return samples
        val keep=BooleanArray(samples.size)
        keep[0]=true;keep[samples.lastIndex]=true
        val pending=java.util.ArrayDeque<Pair<Int,Int>>()
        pending.addLast(0 to samples.lastIndex)
        while(pending.isNotEmpty()){
            val (first,last)=pending.removeLast()
            if(last-first<2)continue
            val a=samples[first];val b=samples[last]
            val span=(b.at-a.at).toDouble()
            var maxError=tolerance
            var split=-1
            for(i in first+1 until last){
                val s=samples[i]
                val expected=a.percent+(b.percent-a.percent)*((s.at-a.at)/span)
                val error=abs(s.percent-expected)
                if(error>maxError){maxError=error;split=i}
            }
            if(split>=0){
                keep[split]=true
                pending.addLast(first to split);pending.addLast(split to last)
            }
        }
        return samples.filterIndexed{i,_->keep[i]}
    }
    fun smooth(samples:List<BatterySample>,tension:Double=1.0):List<Segment>{
        if(samples.size<2)return emptyList()
        val n=samples.size
        val h=DoubleArray(n-1){(samples[it+1].at-samples[it].at)/60000.0}
        require(h.all{it>0})
        val d=DoubleArray(n-1){(samples[it+1].percent-samples[it].percent)/h[it]}
        val m=DoubleArray(n)
        fun endpoint(h0:Double,h1:Double,d0:Double,d1:Double):Double{
            val slope=((2*h0+h1)*d0-h0*d1)/(h0+h1)
            return when{
                slope*d0<=0->0.0
                d0*d1<=0 && abs(slope)>3*abs(d0)->3*d0
                else->slope
            }
        }
        if(n==2){m[0]=d[0];m[1]=d[0]}
        else{
            m[0]=endpoint(h[0],h[1],d[0],d[1])
            m[n-1]=endpoint(h[n-2],h[n-3],d[n-2],d[n-3])
            for(i in 1 until n-1){
                val a=d[i-1];val b=d[i]
                if(a*b>0){
                    val w1=2*h[i]+h[i-1];val w2=h[i]+2*h[i-1]
                    m[i]=(w1+w2)/(w1/a+w2/b)
                }
            }
        }
        // Limit shared tangents, not individual control points, to maintain C1
        // continuity even at sharp changes in rate or at uneven intervals.
        for(i in d.indices){
            if(d[i]==0.0){m[i]=0.0;m[i+1]=0.0;continue}
            val a=m[i]/d[i];val b=m[i+1]/d[i]
            if(a<0)m[i]=0.0
            if(b<0)m[i+1]=0.0
            val total=m[i]/d[i]+m[i+1]/d[i]
            if(total>3.0){val scale=3.0/total;m[i]*=scale;m[i+1]*=scale}
        }
        if(n>2){
            val softness=tension.coerceIn(0.0,1.0)
            for(i in m.indices)m[i]*=softness
        }
        return d.indices.map{i->
            val a=samples[i];val b=samples[i+1]
            Segment(a.at,b.at,a.percent.toDouble(),a.percent+h[i]*m[i]/3,
                b.percent-h[i]*m[i+1]/3,b.percent.toDouble())
        }
    }
}
