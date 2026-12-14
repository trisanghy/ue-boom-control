package com.trisanghy.ueboomcontrol

/** User-owned, local shortcuts only. No official Spotify OAuth credentials or captured tokens.
 * Spotify itself decides whether opening a URI starts playback. */
internal object LabQuickAccess {
    private val uri=Regex("spotify:(track|album|playlist):([A-Za-z0-9]{22})")
    private val link=Regex("https://open[.]spotify[.]com/(track|album|playlist)/([A-Za-z0-9]{22})(?:[?][^#\\s]*)?")
    fun normalize(value:String):String?{
        val s=value.trim()
        val match=uri.matchEntire(s) ?: link.matchEntire(s) ?: return null
        return "spotify:"+match.groupValues[1]+":"+match.groupValues[2]
    }
    fun slot(value:Int)=value.coerceIn(1,4)
    fun isWake(type:Int,retry:Int,status:Boolean?)=type==3 && retry==0 && status==true
}
