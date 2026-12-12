package com.trisanghy.ueboomcontrol

internal object SeekPolicy{
    const val HOLD_MS=3500L
    fun identity(id:String?,title:String?,artist:String?):String?=
        id?.takeIf{it.isNotBlank()}?.let{"id:"+it}
            ?: title?.takeIf{it.isNotBlank()}?.let{"title:"+it+"\u001f"+artist.orEmpty()}
    fun fraction(x:Float,width:Int,left:Int,right:Int,rtl:Boolean):Float{
        val value=((x-left)/(width-left-right).coerceAtLeast(1)).coerceIn(0f,1f)
        return if(rtl)1f-value else value
    }
    fun acknowledged(updatedAt:Long,requestedAt:Long,actual:Long,expected:Long):Boolean=
        updatedAt>=requestedAt && updatedAt>0 && kotlin.math.abs(actual-expected)<=1800L
}
