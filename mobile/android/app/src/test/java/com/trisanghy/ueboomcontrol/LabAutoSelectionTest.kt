package com.trisanghy.ueboomcontrol
import org.junit.Test
class LabAutoSelectionTest {
    @Test fun selectionAndBindings(){
        val a="12:34:56:78:9A:BC";val b="12:34:56:78:9A:BD";val c="12:34:56:78:9A:BE"
        val one=LabAutoSelection.Speaker(a,"UE BOOM 3");val two=LabAutoSelection.Speaker(b,"MEGABOOM 3");val other=LabAutoSelection.Speaker(c,"Headphones")
        check(LabAutoSelection.pick(listOf(one,other),null,null)==a)
        check(LabAutoSelection.pick(listOf(one,two),null,null)==null)
        check(LabAutoSelection.pick(listOf(one,two),null,b)==b)
        check(LabAutoSelection.pick(listOf(one,two),a,b)==a)
        check(LabAutoSelection.pick(listOf(other),null,c)==null)
        check(LabAutoSelection.pick(listOf(other.copy(knownModel=true)),null,null)==c)
        check(LabAutoSelection.pick(listOf(one,one),null,null)==a)
        check(LabAutoSelection.trustedBinding(a,b,null)==null)
        check(LabAutoSelection.trustedBinding(a,b,c)==null)
        check(LabAutoSelection.trustedBinding(a,a,null)==a)
        check(LabAutoSelection.trustedBinding(a,b,b)==b)
        check(LabAutoSelection.trustedBinding(a,"00:00:00:00:00:00",null)==null)
    }
    @Test fun radios(){
        val a="12:34:56:78:9A:BC";val b="12:34:56:78:9A:BD";val c="12:34:56:78:9A:BE"
        val exact=LabAutoSelection.Radio(a,true,true,false,false);val proof=LabAutoSelection.Radio(b,true,false,false,true);val weak=LabAutoSelection.Radio(c,true,false,false,false)
        check(LabAutoSelection.immediateMatch(listOf(exact),a.lowercase()))
        check(!LabAutoSelection.immediateMatch(listOf(exact),b))
        check(!LabAutoSelection.immediateMatch(listOf(exact.copy(connectable=false)),a))
        check(!LabAutoSelection.immediateMatch(listOf(proof),a))
        check(!LabAutoSelection.immediateMatch(listOf(exact,proof),a))
        check(LabAutoSelection.pickRadio(listOf(exact,weak))==exact)
        check(LabAutoSelection.pickRadio(listOf(proof,weak))==proof)
        check(LabAutoSelection.pickRadio(listOf(exact,proof))==null)
        check(LabAutoSelection.pickRadio(listOf(exact,proof.copy(saved=true)))==proof.copy(saved=true))
        check(LabAutoSelection.pickRadio(listOf(weak))==null)
        check(LabAutoSelection.pickRadio(listOf(proof.copy(connectable=false)))==null)
    }
}
