package com.trisanghy.ueboomcontrol

internal object MobileUpdatePolicy {
    const val tagPrefix="mobile-preview-android-v"
    private const val stablePrefix="android-v"
    private val pattern=Regex("""(\d+)\.(\d+)\.(\d+)""")
    private fun parts(version:String):List<Int>? {
        val match=pattern.matchEntire(version) ?: return null
        val values=match.groupValues.drop(1).map{it.toIntOrNull() ?: return null}
        return values
    }
    fun versionFromTag(tag:String):String? {
        val prefix=when{tag.startsWith(tagPrefix)->tagPrefix;tag.startsWith(stablePrefix)->stablePrefix;else->return null}
        return tag.removePrefix(prefix).takeIf{parts(it)!=null}
    }
    enum class Channel { STABLE, MOBILE }
    // android-v prereleases are compatibility aliases for old clients, not Stable.
    // A real Stable release must use android-v and not be marked prerelease.
    fun channel(tag:String,prerelease:Boolean):Channel?{
        if(versionFromTag(tag)==null)return null
        return if(tag.startsWith(stablePrefix) && !prerelease)Channel.STABLE else Channel.MOBILE
    }
    fun newer(candidate:String,current:String):Boolean{
        val a=parts(candidate) ?: return false
        val b=parts(current) ?: return false
        for(i in a.indices)if(a[i]!=b[i])return a[i]>b[i]
        return false
    }
    fun hasNewerIncomplete(incomplete:String?,best:String):Boolean =
        incomplete!=null && newer(incomplete,best)
    fun indexTag(channel:Channel,tag:String):Boolean =
        versionFromTag(tag)!=null && tag.startsWith(if(channel==Channel.STABLE)stablePrefix else tagPrefix)
    fun indexUrl(channel:Channel):String =
        "https://github.com/trisanghy/ue-boom-control/releases/download/android-update-index-"+channel.name.lowercase()+"/latest.json"
    fun freshIndexUrl(channel:Channel,requestId:Long)=indexUrl(channel)+"?check="+requestId
    fun needsReleaseCheck(index:String?,current:String):Boolean =
        index?.let{versionFromTag(it)}?.let{newer(it,current)}!=true
    fun apkName(version:String)="BOOM-Control-$version.apk"
    fun assetUrl(tag:String,name:String):String?{
        val version=versionFromTag(tag) ?: return null
        if(name!=apkName(version) && name!="SHA256SUMS.txt")return null
        return "https://github.com/trisanghy/ue-boom-control/releases/download/$tag/$name"
    }
}
