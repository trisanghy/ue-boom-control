package com.trisanghy.ueboomcontrol

import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class LabUniversalProtocolTest {
    private fun b(vararg a:Int)=a.map{it.toByte()}.toByteArray()
    private fun session(input:ByteArray,out:ByteArrayOutputStream)=LabUniversalProtocol.Session(ByteArrayInputStream(input),out)
    private val p=LabUniversalProtocol.Profile(8,"1.4.38")
    @Test fun legacyIdentity(){val o=ByteArrayOutputStream();check(session(b(6,1,0x71,8,0,0,0,5,0,4,1,4,38),o).identify()==p);check(o.toByteArray().contentEquals(b(2,1,0x70,2,0,3)))}
    @Test fun cppStops(){val o=ByteArrayOutputStream();check(session(b(6,1,0x71,11,0,0,0),o).identify().family=="CPP");check(o.size()==3)}
    @Test fun explicitUnsupportedFallback(){val o=ByteArrayOutputStream();check(session(b(5,0,0,1,0x8e,1,3,1,0x92,15),o).level(p)==LabUniversalProtocol.Level(15,15));check(o.toByteArray().contentEquals(b(2,1,0x8e,2,1,0x91)))}
    @Test fun busyDoesNotFallback(){val o=ByteArrayOutputStream();check(runCatching{session(b(5,0,0,1,0x8e,9),o).level(p)}.exceptionOrNull() is LabUniversalProtocol.Rejected);check(o.size()==3)}
    @Test fun eqSameValue(){val o=ByteArrayOutputStream();check(session(b(3,1,0x78,1),o).setPreset(p,1)==1);check(o.size()==3)}
    @Test fun eqAckAndReadback(){val o=ByteArrayOutputStream();check(session(b(3,1,0x78,0,5,0,0,1,0x79,0,3,1,0x78,1),o).setPreset(p,1)==1);check(o.toByteArray().contentEquals(b(2,1,0x77,3,1,0x79,1,2,1,0x77)))}
    @Test fun missingAckNeverReplays(){val o=ByteArrayOutputStream();check(runCatching{session(b(3,1,0x78,0),o).setPreset(p,1)}.exceptionOrNull() is IOException);check(o.size()==7)}
    @Test fun unverifiedNeverWrites(){val o=ByteArrayOutputStream();check(runCatching{session(b(),o).setPreset(LabUniversalProtocol.Profile(11,"1.4.38"),1)}.isFailure);check(o.size()==0)}
    @Test fun signedBands(){val o=ByteArrayOutputStream();check(session(b(7,1,0x89,128,255,0,1,127),o).bands(p)==listOf(-128,-1,0,1,127));check(o.size()==3)}
    @Test fun standbyExactProfile(){val o=ByteArrayOutputStream();check(runCatching{session(b(),o).setStandby(p,false)}.isFailure);check(o.size()==0);check(session(b(3,1,0xb8,1,5,0,0,1,0xb9,0,3,1,0xb8,0),o).setStandby(LabUniversalProtocol.Profile(4,"2.4.7"),false)==false)}
    @Test fun invalidFrameNoRetry(){val o=ByteArrayOutputStream();check(runCatching{session(b(1,0),o).level(p)}.isFailure);check(o.size()==3)}
    @Test fun eqMismatchNoReplay(){val o=ByteArrayOutputStream();check(runCatching{session(b(3,1,0x78,0,5,0,0,1,0x79,0,3,1,0x78,0),o).setPreset(p,1)}.isFailure);check(o.size()==10)}
    @Test fun invalidEqDraftNeverWrites(){val o=ByteArrayOutputStream();check(runCatching{session(b(),o).setBands(p,listOf(0,0,0,0,128))}.isFailure);check(o.size()==0)}
}
