package com.trisanghy.ueboomcontrol

import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class LabUniversalProtocolTest {
    @Test fun musicLedStopWaitsForNativePulse(){
        val out=java.io.ByteArrayOutputStream()
        val ack=byteArrayOf(5,0,0,4,0x41,0)
        val s=LabUniversalProtocol.Session(java.io.ByteArrayInputStream(ack+ack),out)
        var active=true;var hold=0L
        check(!s.rhythmSlowLed(LabUniversalProtocol.Profile(8,"1.4.38"),{active},{ms->active=false;hold+=ms;check(out.size()==4)}))
        check(hold==3000L)
        check(out.toByteArray().contentEquals(byteArrayOf(3,4,0x41,2,3,4,0x41,0)))
    }
    private fun b(vararg a:Int)=a.map{it.toByte()}.toByteArray()
    private fun session(input:ByteArray,out:ByteArrayOutputStream)=LabUniversalProtocol.Session(ByteArrayInputStream(input),out)
    private val p=LabUniversalProtocol.Profile(8,"1.4.38")
    @Test fun eqMenuSurvivesColdStart(){
        check(LabUniversalProtocol.eqMenuAvailable("BOOM 3"))
        check(LabUniversalProtocol.eqMenuAvailable("MEGABOOM 3"))
        check(!LabUniversalProtocol.eqMenuAvailable("BOOM 4"))
        check(!LabUniversalProtocol.eqMenuAvailable(null))
        check(LabUniversalProtocol.menuHint("BOOM 3","1.4.38")==p)
        check(LabUniversalProtocol.menuHint("BOOM 3",null)?.eqWrite==false)
        check(LabUniversalProtocol.menuHint("BOOM 3","1.4.39")?.eqWrite==false)
        check(LabUniversalProtocol.menuHint("BOOM 3","unknown")?.firmware==null)
        check(LabUniversalProtocol.menuHint("BOOM 4","1.4.38")==null)
    }
    @Test fun capturedCustomSequence(){
        val o=ByteArrayOutputStream()
        val target=listOf(127,-128,-128,-128,-128)
        val input=b(3,1,0x78,1,8,1,0x89,128,128,128,128,128,1,
            5,0,0,1,0x8a,0,5,0,0,1,0x79,0,
            3,1,0x78,4,8,1,0x89,127,128,128,128,128,1)
        check(session(input,o).applyCustom(p,target)==target)
        check(o.toByteArray().contentEquals(b(2,1,0x77,5,0,0,1,0x78,0,
            2,1,0x88,5,0,0,1,0x89,0,7,1,0x8a,127,128,128,128,128,
            3,1,0x79,4,2,1,0x77,5,0,0,1,0x78,0,2,1,0x88,5,0,0,1,0x89,0)))
    }
    @Test fun failedCustomWriteDoesNotSelectOrReplay(){
        val o=ByteArrayOutputStream()
        val input=b(3,1,0x78,1,8,1,0x89,128,128,128,128,128,1,5,0,0,1,0x8a,9)
        check(runCatching{session(input,o).applyCustom(p,listOf(127,0,0,0,0))}.exceptionOrNull() is LabUniversalProtocol.Rejected)
        check(o.toByteArray().contentEquals(b(2,1,0x77,5,0,0,1,0x78,0,2,1,0x88,5,0,0,1,0x89,0,7,1,0x8a,127,0,0,0,0)))
    }
    @Test fun recoverFromNameOnlyCache(){
        val out=ByteArrayOutputStream()
        val speaker=session(b(4,1,0xbf,1,0x13,5,0,4,1,4,38,6,1,0x7d,65,66,67,0,4,1,0x6e,65,0),out)
        check(speaker.identify()==p)
        check(speaker.observedColor==0x113)
        check(speaker.readSerialNumber()=="ABC")
        check(speaker.readDeviceName()=="A")
        check(out.toByteArray().takeLast(18).toByteArray().contentEquals(
            b(2,1,0x7c,5,0,0,1,0x7d,0,2,1,0x6d,5,0,0,1,0x6e,0)))
    }
    @Test fun legacyIdentity(){val o=ByteArrayOutputStream();check(session(b(4,1,0xbf,1,0x13,5,0,4,1,4,38),o).identify("BOOM 3")==p);check(o.toByteArray().contentEquals(b(2,1,0xbe,5,0,0,1,0xbf,0,2,0,3,5,0,0,0,4,0)))}
    @Test fun actualHardwareRevisionIgnored(){val o=ByteArrayOutputStream();check(session(b(6,1,0x71,0,0x13,255,255,4,1,0xbf,1,0x13,5,0,4,1,4,38),o).identify("BOOM 3")==p)}
    @Test fun cppStops(){val o=ByteArrayOutputStream();check(runCatching{session(b(4,1,0xbf,4,0x6a),o).identify()}.isFailure);check(o.size()==9)}
    @Test fun wrongModelStops(){val o=ByteArrayOutputStream();check(runCatching{session(b(4,1,0xbf,1,0x16),o).identify("BOOM 3")}.isFailure);check(o.size()==9)}
    @Test fun malformedColorStops(){val o=ByteArrayOutputStream();check(runCatching{session(b(3,1,0xbf,0x13),o).identify()}.isFailure);check(o.size()==9)}
    @Test fun legacyFinishMapping(){
        for((code,id) in listOf(0x110 to 8,0x115 to 8,0x11c to 8,0x11d to 8,0x116 to 9,0x11f to 9,0x60 to 4,0x82 to 4,0x30 to 3,0x3f to 3)){
            val o=ByteArrayOutputStream();check(session(b(4,1,0xbf,code shr 8,code and 255,5,0,4,1,2,3),o).identify()==LabUniversalProtocol.Profile(id,"1.2.3"))
        }
    }
    @Test fun malformedFirmwareStops(){check(runCatching{session(b(4,1,0xbf,1,0x13,4,0,4,1,4),ByteArrayOutputStream()).identify()}.isFailure)}
    @Test fun screenshotProfileEnablesSupportedFunctions(){check(p.eqRead && p.eqWrite && p.family=="Legacy" && !p.standbyWrite && p.groupRead);check(session(b(3,1,0x8f,17),ByteArrayOutputStream()).level(p)==LabUniversalProtocol.Level(17,31));check(session(b(3,1,0x78,0,7,1,0x89,255,0,1,2,3),ByteArrayOutputStream()).eq(p)==LabUniversalProtocol.Eq(0,listOf(-1,0,1,2,3)));check(session(b(3,1,0x64,1),ByteArrayOutputStream()).sound(p))}
    @Test fun explicitUnsupportedFallback(){val o=ByteArrayOutputStream();check(session(b(5,0,0,1,0x8e,1,3,1,0x92,15),o).level(p)==LabUniversalProtocol.Level(15,15));check(o.toByteArray().contentEquals(b(2,1,0x8e,2,1,0x91,5,0,0,1,0x92,0)))}
    @Test fun busyDoesNotFallback(){val o=ByteArrayOutputStream();check(runCatching{session(b(5,0,0,1,0x8e,9),o).level(p)}.exceptionOrNull() is LabUniversalProtocol.Rejected);check(o.size()==3)}
    @Test fun eqSameValue(){val o=ByteArrayOutputStream();check(session(b(3,1,0x78,1),o).setPreset(p,1)==1);check(o.size()==9)}
    @Test fun eqAckAndReadback(){val o=ByteArrayOutputStream();check(session(b(3,1,0x78,0,5,0,0,1,0x79,0,3,1,0x78,1),o).setPreset(p,1)==1);check(o.toByteArray().contentEquals(b(2,1,0x77,5,0,0,1,0x78,0,3,1,0x79,1,2,1,0x77,5,0,0,1,0x78,0)))}
    @Test fun missingAckNeverReplays(){val o=ByteArrayOutputStream();check(runCatching{session(b(3,1,0x78,0),o).setPreset(p,1)}.exceptionOrNull() is IOException);check(o.size()==13)}
    @Test fun unverifiedNeverWrites(){val o=ByteArrayOutputStream();check(runCatching{session(b(),o).setPreset(LabUniversalProtocol.Profile(11,"1.4.38"),1)}.isFailure);check(o.size()==0)}
    @Test fun languageSelectionAutomaticallyAnnouncesBattery(){
        val o=ByteArrayOutputStream()
        val input=b(3,1,0x61,0,4,1,0x97,0,15,5,0,0,1,0x62,0,3,1,0x61,2,4,1,0x97,0,15,5,0,0,1,0x6b,0)
        val result=session(input,o).setLanguageAndAnnounce(p,2)
        check(result.first.selected==2 && result.second)
        check(o.toByteArray().takeLast(3)==b(2,1,0x6b).toList())
    }
    @Test fun sameLanguageAlsoAnnouncesBattery(){
        val o=ByteArrayOutputStream()
        val result=session(b(3,1,0x61,2,4,1,0x97,0,15,5,0,0,1,0x6b,0),o).setLanguageAndAnnounce(p,2)
        check(result.first.selected==2 && result.second)
        check(o.toByteArray().contentEquals(b(2,1,0x60,5,0,0,1,0x61,0,2,1,0x96,5,0,0,1,0x97,0,2,1,0x6b)))
    }
    @Test fun capturedLanguageMaskAndWrite(){
        val o=ByteArrayOutputStream()
        val input=b(3,1,0x61,0,4,1,0x97,0,15,5,0,0,1,0x62,0,3,1,0x61,2,4,1,0x97,0,15)
        val result=session(input,o).setLanguage(p,2)
        check(result==LabUniversalProtocol.Language(2,listOf(0,1,2,3)))
        check(o.toByteArray().contentEquals(b(2,1,0x60,5,0,0,1,0x61,0,2,1,0x96,5,0,0,1,0x97,0,3,1,0x62,2,2,1,0x60,5,0,0,1,0x61,0,2,1,0x96,5,0,0,1,0x97,0)))
    }
    @Test fun unsupportedLanguageNeverWrites(){
        val o=ByteArrayOutputStream()
        check(runCatching{session(b(3,1,0x61,0,4,1,0x97,0,1),o).setLanguage(p,2)}.isFailure)
        check(o.toByteArray().contentEquals(b(2,1,0x60,5,0,0,1,0x61,0,2,1,0x96,5,0,0,1,0x97,0)))
        check(runCatching{session(b(),ByteArrayOutputStream()).setLanguage(LabUniversalProtocol.Profile(9,"1.6.45"),0)}.isFailure)
    }
    @Test fun onceFadeHoldCompletesEvenWhenStopped(){
        val out=ByteArrayOutputStream()
        val ack=b(5,0,0,4,0x41,0)
        var active=true;var held=0L
        check(!session(ack+ack,out).feedbackMagicLed(p,{active},{ms->
            if(out.size()==4){active=false;held+=ms}
        }))
        check(held==1200L)
        check(out.toByteArray().contentEquals(b(3,4,0x41,2,3,4,0x41,0)))
    }
    @Test fun officialApkLedModes(){
        for((mode,code) in LabUniversalProtocol.LedMode.entries.zip(0..3)){
            val out=ByteArrayOutputStream()
            session(b(5,0,0,4,0x41,0),out).setMagicLed(p,mode)
            check(out.toByteArray().contentEquals(b(3,4,0x41,code)))
        }
    }
    @Test fun ledRejectAndWrongProfileNeverReplay(){
        val out=ByteArrayOutputStream()
        check(runCatching{session(b(5,0,0,4,0x41,9),out).setMagicLed(p,LabUniversalProtocol.LedMode.FAST)}.isFailure)
        check(out.toByteArray().contentEquals(b(3,4,0x41,3)))
        val wrong=ByteArrayOutputStream()
        check(runCatching{session(b(),wrong).setMagicLed(LabUniversalProtocol.Profile(9,"1.6.45"),LabUniversalProtocol.LedMode.SOLID)}.isFailure)
        check(wrong.size()==0)
    }
    @Test fun capturedMagicLedAndGroup(){
        val o=ByteArrayOutputStream()
        val s=session(b(5,0,0,4,0x41,0,4,4,0x15,0,0,3,4,0x2b,1),o)
        s.clearMagicLed(p)
        check(s.group(p)==LabUniversalProtocol.Group(0,0))
        check(s.xup(p))
        check(o.toByteArray().contentEquals(b(3,4,0x41,0,2,4,0x14,5,0,0,4,0x15,0,2,4,0x2a,5,0,0,4,0x2b,0)))
    }
    @Test fun boom3StandbyCannotDisable(){
        val o=ByteArrayOutputStream()
        check(runCatching{session(b(),o).setStandby(p,false)}.isFailure)
        check(o.size()==0)
        check(session(b(3,1,0xb8,0,5,0,0,1,0xb9,0,3,1,0xb8,1),o).setStandby(p,true))
    }
    @Test fun signedBands(){val o=ByteArrayOutputStream();check(session(b(7,1,0x89,128,255,0,1,127),o).bands(p)==listOf(-128,-1,0,1,127));check(o.size()==9)}
    @Test fun standbyExactProfile(){val o=ByteArrayOutputStream();check(runCatching{session(b(),o).setStandby(p,false)}.isFailure);check(o.size()==0);check(session(b(3,1,0xb8,1,5,0,0,1,0xb9,0,3,1,0xb8,0),o).setStandby(LabUniversalProtocol.Profile(4,"2.4.7"),false)==false)}
    @Test fun invalidFrameNoRetry(){val o=ByteArrayOutputStream();check(runCatching{session(b(1,0),o).level(p)}.isFailure);check(o.size()==3)}
    @Test fun eqMismatchNoReplay(){val o=ByteArrayOutputStream();check(runCatching{session(b(3,1,0x78,0,5,0,0,1,0x79,0,3,1,0x78,0),o).setPreset(p,1)}.isFailure);check(o.size()==22)}
    @Test fun invalidEqDraftNeverWrites(){val o=ByteArrayOutputStream();check(runCatching{session(b(),o).setBands(p,listOf(0,0,0,0,128))}.isFailure);check(o.size()==0)}
    @Test fun bandsWithTrailingData(){val o=ByteArrayOutputStream();check(session(b(9,1,0x89,255,0,1,2,3,99,100),o).bands(p)==listOf(-1,0,1,2,3))}
    @Test fun shortBandsRejected(){check(runCatching{session(b(6,1,0x89,0,1,2,3),ByteArrayOutputStream()).bands(p)}.isFailure)}
    @Test fun bandsWriteIndependentOfPreset(){val o=ByteArrayOutputStream();val target=listOf(0,1,2,3,4);check(session(b(7,1,0x89,0,0,0,0,0,5,0,0,1,0x8a,0,7,1,0x89,0,1,2,3,4),o).setBands(p,target)==target);check(o.toByteArray().contentEquals(b(2,1,0x88,5,0,0,1,0x89,0,7,1,0x8a,0,1,2,3,4,2,1,0x88,5,0,0,1,0x89,0)))}
    @Test fun bandsSameValueDoesNotWrite(){val o=ByteArrayOutputStream();check(session(b(7,1,0x89,0,1,2,3,4),o).setBands(p,listOf(0,1,2,3,4))==listOf(0,1,2,3,4));check(o.size()==9)}
}
