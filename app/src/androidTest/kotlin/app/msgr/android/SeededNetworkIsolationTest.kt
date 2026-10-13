package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.net.MsgrHttp
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URI

/** Fixture credentials must never reach the deployed relay, regardless of the production build URL. */
@RunWith(AndroidJUnit4::class)
class SeededNetworkIsolationTest {
    @get:Rule
    val seeded = SeededCredentialsRule()

    @Test
    fun seededCredentialsUseOnlyTheLocalTlsRelay() {
        assertEquals("localhost", URI(MsgrHttp.webSocketUrl()).host)
        val response = MsgrHttp.execute(HttpRequest(HttpMethod.GET, "/messages", null, false))
        assertEquals(404, response.status)
    }
}
