package com.trisanghy.ueboomcontrol
import org.junit.Assert.assertEquals
import org.junit.Test

class HostReconnectPolicyTest {
    @Test fun doesNotConfuseA2dpLinkWithActiveOutput() {
        assertEquals(HostReconnectPolicy.Action.SYSTEM_AUDIO,HostReconnectPolicy.choose(true,false,true,true))
    }
    @Test fun requiresBothLocalOutputAndControlForReady() {
        assertEquals(HostReconnectPolicy.Action.RECOVER_CONTROL,HostReconnectPolicy.choose(true,true,false,true))
        assertEquals(HostReconnectPolicy.Action.READY,HostReconnectPolicy.choose(true,true,true,true))
    }
    @Test fun targetsOnlyKnownLocalHost() {
        assertEquals(HostReconnectPolicy.Action.TARGETED_WAKE,HostReconnectPolicy.choose(false,false,false,true))
        assertEquals(HostReconnectPolicy.Action.SYSTEM_AUDIO,HostReconnectPolicy.choose(false,false,false,false))
    }
}
