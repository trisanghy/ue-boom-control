package com.trisanghy.ueboomcontrol

import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class UpdateCancellationTest {
    private class FakeConnection:HttpURLConnection(URL("https://example.invalid")){
        val disconnected=CountDownLatch(1)
        override fun connect(){}
        override fun usingProxy()=false
        override fun disconnect(){disconnected.countDown()}
    }
    @Test fun cancelDisconnectsActiveConnection(){
        val token=UpdateCancellation()
        val connection=FakeConnection()
        assertSame(connection,token.track(connection))
        token.cancel()
        assertTrue(token.cancelled)
        assertTrue(connection.disconnected.await(2,TimeUnit.SECONDS))
        try{token.check();fail("Cancelled operation must stop")}catch(_:InterruptedIOException){}
        token.cancel()
    }
    @Test fun cancelBeforeConnectionPreventsNewRequest(){
        val token=UpdateCancellation()
        token.cancel()
        try{token.track(FakeConnection());fail("No request after cancel")}catch(_:InterruptedIOException){}
    }
    @Test fun releasedConnectionIsNotDisconnectedByLaterCancel(){
        val token=UpdateCancellation()
        val connection=FakeConnection()
        token.track(connection)
        token.release(connection)
        token.cancel()
        assertEquals(1L,connection.disconnected.count)
        assertFalse(UpdateCancellation().cancelled)
    }
}
