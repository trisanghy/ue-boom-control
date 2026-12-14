package com.trisanghy.ueboomcontrol

/** Selection is separate from control. Never rank speakers by RSSI or guess BLE identity. */
internal object LabAutoSelection {
    data class Speaker(val address:String,val name:String?,val knownModel:Boolean=false)
    private val addressPattern=Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")
    private val familyName=Regex("(?i)(?:^|[^a-z0-9])(?:ultimate ears|ue[ _-]+(?:boom|megaboom|roll|blast)|(?:mega|hyper|epic|ever|wonder|mini)[ _-]?boom|boom|miniroll|roll|megablast|blast)(?:$|[^a-z0-9]|[234])")
    fun valid(address:String?)=address!=null && addressPattern.matches(address) && !address.equals("00:00:00:00:00:00",true) && !address.equals("FF:FF:FF:FF:FF:FF",true)
    fun same(a:String?,b:String?)=valid(a) && valid(b) && a.equals(b,true)
    fun eligible(s:Speaker)=valid(s.address) && (s.knownModel || familyName.containsMatchIn(s.name.orEmpty()))
    fun pick(speakers:List<Speaker>,saved:String?,routed:String?):String? {
        val candidates=speakers.filter(::eligible).distinctBy{it.address.uppercase(java.util.Locale.ROOT)}
        return candidates.firstOrNull{same(it.address,saved)}?.address
            ?: candidates.firstOrNull{same(it.address,routed)}?.address
            ?: candidates.singleOrNull()?.address
    }
    fun trustedBinding(owner:String?,stored:String?,proof:String?):String? = stored?.takeIf{valid(owner) && valid(it) && (same(owner,it)||same(it,proof))}
    data class Radio(val address:String,val connectable:Boolean,val exact:Boolean,val saved:Boolean,val freshProof:Boolean)
    fun immediateMatch(radios:List<Radio>,paired:String?):Boolean {
        val match=pickRadio(radios) ?: return false
        return match.exact && same(match.address,paired)
    }
    fun pickRadio(radios:List<Radio>):Radio? {
        val live=radios.filter{valid(it.address) && it.connectable && (it.exact || it.saved || it.freshProof)}.distinctBy{it.address.uppercase(java.util.Locale.ROOT)}
        val saved=live.filter{it.saved}
        if(saved.isNotEmpty())return saved.singleOrNull()
        return live.singleOrNull()
    }
}
