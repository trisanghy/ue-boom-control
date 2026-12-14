package com.trisanghy.ueboomcontrol
import org.junit.Test
class LabMagicTapProbeTest {
    @Test fun countsObservedChangesNotRepeatedSamples(){
        val p=LabMagicTapProbe(2,3,"a")
        check(!p.playback(3));check(p.playback(2));check(!p.playback(2))
        check(!p.metadata(null));check(p.metadata("b"));check(!p.metadata("b"))
        check(p.mediaChanges==1 && p.trackChanges==1)
    }
    @Test fun logsTapAndHoldWithoutGuessingCount(){
        val p=LabMagicTapProbe(3,null,null)
        check(!p.frame(byteArrayOf(3,4,0x45,0)))
        check(p.frame(byteArrayOf(3,4,0x37,1)))
        check(p.frame(byteArrayOf(3,4,0x40,1)))
        check(p.frames.size==2)
        check(p.summary(false).contains("Chưa xác minh số lần nhấn"))
    }
    @Test fun initialUnknownDoesNotBecomeEvidence(){
        val p=LabMagicTapProbe(1,null,null)
        check(!p.playback(3));check(!p.metadata("a"))
        check(p.mediaChanges==0 && p.trackChanges==0)
    }
}
