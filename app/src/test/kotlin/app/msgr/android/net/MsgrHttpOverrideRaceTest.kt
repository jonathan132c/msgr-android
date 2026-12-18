package app.msgr.android.net

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.security.KeyStore
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * A test's [MsgrHttp.overrideForTest] must win over a background request that, finding no endpoint between two tests,
 * is lazily building the production one at the same moment. Pre-fix the unlocked override was overwritten by that
 * build, so the next instrumented test ran against the real server (CameraCaptureTest's front-flash pair: a 401 on the
 * live socket sent the shell to the re-register screen).
 */
class MsgrHttpOverrideRaceTest {
    private val trust =
        TrustManagerFactory
            .getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers
            .single() as X509TrustManager
    private val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory

    @AfterEach
    fun reset() = MsgrHttp.resetForTest()

    @Test
    fun `an override racing the lazy production endpoint is never lost`() {
        val lost =
            (1..ROUNDS).count {
                MsgrHttp.resetForTest()
                val start = CyclicBarrier(2)
                val background =
                    thread {
                        start.await(BOUND_SECONDS, TimeUnit.SECONDS)
                        MsgrHttp.client()
                    }
                start.await(BOUND_SECONDS, TimeUnit.SECONDS)
                MsgrHttp.overrideForTest(RELAY, tls, trust)
                background.join(TimeUnit.SECONDS.toMillis(BOUND_SECONDS))
                MsgrHttp.webSocketUrl() != RELAY_SOCKET
            }
        assertEquals(0, lost, "rounds of $ROUNDS where the production endpoint replaced the test's override: $lost")
    }

    private companion object {
        const val ROUNDS = 200
        const val BOUND_SECONDS = 10L
        const val RELAY = "https://localhost:8443/v1"
        const val RELAY_SOCKET = "wss://localhost:8443/v1/websocket"
    }
}
