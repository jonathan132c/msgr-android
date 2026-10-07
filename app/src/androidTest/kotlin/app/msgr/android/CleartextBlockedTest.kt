package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownServiceException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pins network_security_config.xml's cleartextTrafficPermitted="false": a debug build pointed at a local
 * http:// server (the emulator's host loopback) must be refused by policy before any socket opens.
 */
@RunWith(AndroidJUnit4::class)
class CleartextBlockedTest {
    @Test
    fun cleartextRequestIsRefusedBeforeAnySocketOpens() {
        val baseUrl = "http://10.0.2.2:8080" // MSGR_BASE_URL rewritten to cleartext at test time
        val connectAttempts = CopyOnWriteArrayList<InetSocketAddress>()
        val client =
            OkHttpClient
                .Builder()
                .eventListener(
                    object : EventListener() {
                        override fun connectStart(
                            call: Call,
                            inetSocketAddress: InetSocketAddress,
                            proxy: Proxy,
                        ) {
                            connectAttempts += inetSocketAddress
                        }
                    },
                ).build()

        val failure =
            assertThrows(UnknownServiceException::class.java) {
                client.newCall(Request.Builder().url("$baseUrl/v1/ping").build()).execute()
            }

        assertTrue("message was: ${failure.message}", failure.message.orEmpty().contains("CLEARTEXT"))
        // execute() is synchronous, so by the time it has thrown every connect attempt has been reported.
        assertEquals("connect attempts: $connectAttempts", emptyList<InetSocketAddress>(), connectAttempts.toList())
    }
}
