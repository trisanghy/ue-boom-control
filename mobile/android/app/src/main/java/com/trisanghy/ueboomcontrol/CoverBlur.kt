package com.trisanghy.ueboomcontrol

import android.graphics.Bitmap

internal object CoverBlur {
    // Small three-pass box blur; processing stays on the media worker, not the UI thread.
    fun square(source:Bitmap):Bitmap{
        val bounds=CoverCropPolicy.square(source.width,source.height){x,y->
            val pixel=source.getPixel(x,y)
            (pixel ushr 24)<16 || (((pixel ushr 16) and 255)<=24 && ((pixel ushr 8) and 255)<=24 && (pixel and 255)<=24)
        }
        val size=bounds.size
        val crop=Bitmap.createBitmap(source,bounds.x,bounds.y,size,size)
        return if(size>384)Bitmap.createScaledBitmap(crop,384,384,true) else crop
    }
    fun create(source:Bitmap):Bitmap{
        val scale=96f/maxOf(source.width,source.height)
        val w=(source.width*scale).toInt().coerceAtLeast(1)
        val h=(source.height*scale).toInt().coerceAtLeast(1)
        val scaled=Bitmap.createScaledBitmap(source,w,h,true)
        var pixels=IntArray(w*h);scaled.getPixels(pixels,0,w,0,0,w,h)
        if(scaled!==source)scaled.recycle()
        fun pass(horizontal:Boolean){
            val dst=IntArray(w*h)
            val radius=12
            for(y in 0 until h)for(x in 0 until w){
                var r=0;var g=0;var b=0;var n=0
                for(k in -radius..radius){
                    val sx=if(horizontal)(x+k).coerceIn(0,w-1) else x
                    val sy=if(horizontal)y else (y+k).coerceIn(0,h-1)
                    val c=pixels[sy*w+sx];r+=(c ushr 16) and 255;g+=(c ushr 8) and 255;b+=c and 255;n++
                }
                dst[y*w+x]=(255 shl 24) or ((r/n) shl 16) or ((g/n) shl 8) or (b/n)
            }
            pixels=dst
        }
        repeat(3){pass(true);pass(false)}
        return Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
    }
}
