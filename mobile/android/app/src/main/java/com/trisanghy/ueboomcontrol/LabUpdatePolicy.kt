package com.trisanghy.ueboomcontrol

internal object LabUpdatePolicy {
    const val tagPrefix="lab-android-v"
    const val indexUrl="https://github.com/trisanghy/ue-boom-control/releases/download/android-update-index-lab/latest.json"
    fun indexVersion(schema:Int,channel:String,tag:String):String? = if(schema==1 && channel=="lab")versionFromTag(tag) else null
    fun validAsset(hash:String,bytes:Long)=hash.matches(Regex("[a-f0-9]{64}")) && bytes in 1L..(80L*1024*1024)
    private val pattern=Regex("""(\d+)\.(\d+)\.(\d+)-lab\.(\d+)""")
    private fun parts(version:String):List<Int>? {
        val match=pattern.matchEntire(version) ?: return null
        val values=match.groupValues.drop(1).map{it.toIntOrNull() ?: return null}
        return values
    }
    fun versionFromTag(tag:String):String? {
        if(!tag.startsWith(tagPrefix))return null
        return tag.removePrefix(tagPrefix).takeIf{parts(it)!=null}
    }
    fun newer(candidate:String,current:String):Boolean{
        val a=parts(candidate) ?: return false
        val b=parts(current) ?: return false
        for(i in a.indices)if(a[i]!=b[i])return a[i]>b[i]
        return false
    }
    fun apkName(version:String)="BOOM-Control-$version.apk"
    fun assetUrl(tag:String,name:String):String?{
        val version=versionFromTag(tag) ?: return null
        if(name!=apkName(version) && name!="SHA256SUMS.txt")return null
        return "https://github.com/trisanghy/ue-boom-control/releases/download/$tag/$name"
    }
}
