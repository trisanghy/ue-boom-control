package com.trisanghy.ueboomcontrol

internal object ComfortPolicy {
    fun remainingSeconds(deadline:Long,now:Long):Long =
        if(deadline<=now)0 else (deadline-now+999)/1000
    private val apkPattern=Regex("""(?i)^BOOM[-_ ]Control[-_ ](?:Android[-_ ])?v?(\d+\.\d+\.\d+)\.apk$""")
    fun apkVersion(name:String):String?=apkPattern.matchEntire(name)?.groupValues?.get(1)
    fun newer(candidate:String,current:String):Boolean {
        val a=candidate.split('.').mapNotNull{it.toIntOrNull()}
        val b=current.split('.').mapNotNull{it.toIntOrNull()}
        if(a.size!=3 || b.size!=3)return false
        for(i in 0..2)if(a[i]!=b[i])return a[i]>b[i]
        return false
    }
}
