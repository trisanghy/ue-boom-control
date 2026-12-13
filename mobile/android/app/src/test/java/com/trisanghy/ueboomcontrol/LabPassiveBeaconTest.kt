package com.trisanghy.ueboomcontrol

import org.junit.Test

class LabPassiveBeaconTest {
    @Test fun documentedLayoutAndRejections(){
        val mac="12:34:56:78:9A:BC"
        fun sample()=byteArrayOf(1,0x16,73,8,0x60,0,0,0,0,0,0,0,0x12,0x34,0x56,0x78,0x9a.toByte(),0xbc.toByte(),0x22)
        fun decode(b:ByteArray?=sample(),f:Boolean=true,m:String=mac,model:String?="MEGABOOM 3")=LabPassiveBeacon.decode(b,f,m,model)
        check(decode()==LabPassiveBeacon.Observation(73,true,true))
        check(decode(sample().also{it[4]=0})==LabPassiveBeacon.Observation(73,false,false))
        check(decode(sample().also{it[4]=0x20})==LabPassiveBeacon.Observation(73,true,false))
        check(decode(sample().also{it[2]=0xff.toByte()})?.battery==null)
        check(decode(f=false)==null)
        check(decode(model="BOOM 3")==null)
        check(decode(model=null)==null)
        check(decode(sample().copyOf(18))==null)
        check(decode(sample().also{it[18]=0})==null)
        check(decode(sample().also{it[1]=0x13})==null)
        check(decode(m="BC:9A:78:56:34:12")==null)
        check(decode(sample().also{b->b.copyInto(b,6,12,18);b[12]=0})==null)
        check(decode(m="invalid")==null)
    }
    @Test fun freshness(){
        check(LabPassiveBeacon.fresh(0,45000))
        check(!LabPassiveBeacon.fresh(0,45001))
        check(!LabPassiveBeacon.fresh(10,9))
    }
}
