package com.trisanghy.ueboomcontrol

internal object WidgetPolicy{
    data class Layout(val names:Boolean,val status:Boolean,val speaker:Boolean,val battery:Boolean,val mediaRow:Boolean,val skip:Boolean,val inlinePlay:Boolean)
    fun layout(width:Int,height:Int):Layout{
        val names=width>=175
        val row=height>=102 && width>=145
        return Layout(names,names && height>=64,width>=112,width>=95,row,row && width>=175,!row && width>=235)
    }
}
