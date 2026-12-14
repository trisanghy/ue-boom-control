package com.trisanghy.ueboomcontrol

import org.junit.Test
class LabVoicePackTest{
    @Test fun exactPercentFiles(){
        check(LabVoicePack.filename(0)=="000.wav")
        check(LabVoicePack.filename(85)=="085.wav")
        check(LabVoicePack.filename(100)=="100.wav")
        check(LabVoicePack.filename(-1)==null && LabVoicePack.filename(101)==null)
        check((0..100).map{LabVoicePack.filename(it)}.toSet().size==101)
    }
}
