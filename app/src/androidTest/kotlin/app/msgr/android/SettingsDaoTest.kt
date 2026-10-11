package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SettingsDao
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** msgr.db's settings table through SettingsDao (MSGR-3.8-ANDROID): writes re-emit, and survive a reopen. */
@RunWith(AndroidJUnit4::class)
class SettingsDaoTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(SeededCredentialsRule()).around(FreshMsgrDbRule())

    private fun dao(): SettingsDao = runBlocking {
        withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).settings }
    }

    @Test
    fun aFreshTableIsEmptyAndReadsAsTheDefaults() = runBlocking {
        val rows = dao().values.first()
        assertEquals("fresh settings rows", emptyMap<String, String?>(), rows)
        val blocked = privacySettings().blockScreenshots.first()
        assertEquals("block_screenshots on a fresh install", false, blocked)
    }

    @Test
    fun aWriteReEmitsOnValues() = runBlocking {
        val dao = dao()
        val emissions = Channel<Map<String, String?>>(Channel.UNLIMITED)
        // UNDISPATCHED: the collector is subscribed before this test goes on, so no emission can be missed.
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { dao.values.collect { emissions.send(it) } }
        try {
            withTimeout(ASYNC_TIMEOUT_MS) {
                assertEquals("first emission", emptyMap<String, String?>(), emissions.receive())
                dao.put("block_screenshots", "true")
                assertEquals("emission after put", mapOf("block_screenshots" to "true"), emissions.receive())
            }
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun valuesSurviveClosingAndReopeningTheDatabase() = runBlocking {
        privacySettings().setBlockScreenshots(true)
        privacySettings().setAppLock(true)

        closeMsgrDb()

        val rows = dao().values.first()
        assertEquals("rows after reopen", mapOf("block_screenshots" to "true", "app_lock" to "true"), rows)
        assertEquals("typed read after reopen", true, privacySettings().blockScreenshots.first())
    }
}
