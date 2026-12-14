package com.trisanghy.ueboomcontrol

/** Evidence only: a media-session change is not a confirmed physical tap count. */
internal class LabMagicTapProbe(val target:Int,initialState:Int?,initialTrack:String?){
    init{require(target in 1..3)}
    private var state=initialState
    private var track=initialTrack
    var mediaChanges=0;private set
    var trackChanges=0;private set
    val frames=mutableListOf<String>()
    fun playback(value:Int?):Boolean{
        if(value==null)return false
        val previous=state;state=value
        if(previous==null || previous==value)return false
        mediaChanges++;return true
    }
    fun metadata(value:String?):Boolean{
        if(value.isNullOrBlank())return false
        val previous=track;track=value
        if(previous==null || previous==value)return false
        trackChanges++;return true
    }
    fun frame(value:ByteArray):Boolean{
        if(LabMagicButton.command(value) !in listOf(LabMagicButton.TAP_NOTIFICATION,LabMagicButton.NOTIFICATION))return false
        if(frames.size<20)frames.add(LabMagicButton.hex(value))
        return true
    }
    fun summary(mediaAvailable:Boolean):String=buildString{
        append("Test nhấn "+target+" lần: "+frames.size+" gói sự kiện SPP")
        if(mediaAvailable)append(" · "+mediaChanges+" đổi trạng thái phát · "+trackChanges+" đổi bài")
        else append(" · không có phiên nhạc để đối chiếu")
        append("\nChưa xác minh số lần nhấn bằng mã riêng.")
        if(frames.isNotEmpty())append("\n"+frames.joinToString("\n"))
    }
}
