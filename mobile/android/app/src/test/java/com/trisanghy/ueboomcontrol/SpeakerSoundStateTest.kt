package com.trisanghy.ueboomcontrol
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
class SpeakerSoundStateTest {
    private fun b(vararg n:Int)=n.map{it.toByte()}.toByteArray()
    @Test fun readback(){
        fun r(vararg n:Int)=SpeakerSoundState.read(ByteArrayInputStream(b(*n)),ByteArrayOutputStream())
        check(r(3,1,0x64,1));check(!r(3,1,0x64,0));check(r(5,0,0,1,0x63,0,3,1,0x64,1))
        check(runCatching{r(3,1,0x64,2)}.isFailure);check(runCatching{r(4,1,0x64,1,0)}.isFailure);check(runCatching{r(5,0,0,1,0x63,1)}.isFailure)
    }
    @Test fun writeOnceAndVerify(){
        val o=ByteArrayOutputStream();check(SpeakerSoundState.set(ByteArrayInputStream(b(5,0,0,1,0x65,0,3,1,0x64,1)),o,true));check(o.toByteArray().contentEquals(b(3,1,0x65,1,2,1,0x63,5,0,0,1,0x64,0)))
        check(!SpeakerSoundState.set(ByteArrayInputStream(b(5,0,0,1,0x65,0,3,1,0x64,0)),ByteArrayOutputStream(),false))
        val wrong=ByteArrayOutputStream();check(runCatching{SpeakerSoundState.set(ByteArrayInputStream(b(5,0,0,1,0x65,0,3,1,0x64,0)),wrong,true)}.isFailure);check(wrong.size()==13)
        val rejected=ByteArrayOutputStream();check(runCatching{SpeakerSoundState.set(ByteArrayInputStream(b(5,0,0,1,0x65,9)),rejected,true)}.isFailure);check(rejected.size()==4)
        val missing=ByteArrayOutputStream();check(runCatching{SpeakerSoundState.set(ByteArrayInputStream(b()),missing,true)}.isFailure);check(missing.size()==4)
    }
}
