package app.msgr.core.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The settings table's typed view: defaults, round-trips and fallbacks (MSGR-3.8-ANDROID). */
class SettingsTest {
    /** The settings table as an in-memory map, re-emitted on every write like the SQLCipher DAO. */
    private class MapStorage(
        initial: Map<String, String?> = emptyMap(),
    ) : SettingsStorage {
        val rows = MutableStateFlow(initial)
        override val values: Flow<Map<String, String?>> = rows

        override suspend fun put(
            key: String,
            value: String,
        ) = rows.update { it + (key to value) }
    }

    private fun <T> Flow<T>.now(): T = runBlocking { first() }

    /** MSGR-5.12-ANDROID: link_previews defaults on (an offer fetches nothing), round-trips, junk reads as on. */
    @Test
    fun `link_previews defaults on, round-trips, and an unparseable value reads as on`() {
        val storage = MapStorage()
        val settings = Settings(storage)

        assertEquals(true, settings.linkPreviews.now(), "link_previews default")
        runBlocking { settings.setLinkPreviews(false) }
        assertEquals("false", storage.rows.value[SettingKeys.LINK_PREVIEWS], "stored form")
        assertEquals(false, settings.linkPreviews.now(), "after turning it off")
        assertEquals(false, settings.privacy.now().linkPreviews, "privacy view")
        val junk = Settings(MapStorage(mapOf(SettingKeys.LINK_PREVIEWS to "maybe")))
        assertEquals(true, junk.linkPreviews.now(), "an unparseable value")
    }

    @Test
    fun `an empty table reads as the ticket's defaults`() {
        val settings = Settings(MapStorage())

        val privacy = settings.privacy.now()
        val expected =
            PrivacySettings(
                appLock = false,
                blockScreenshots = false,
                readReceipts = true,
                typingIndicators = true,
                defaultTimerSeconds = 0L,
                numberVisibility = NumberVisibility.Nobody,
                findByNumber = FindByNumber.Everyone,
                alwaysRelayCalls = false,
                registrationLock = false,
                username = null,
            )
        assertEquals(expected, privacy, "defaults $privacy")
        assertEquals(expected, PrivacySettings.DEFAULTS, "DEFAULTS ${PrivacySettings.DEFAULTS}")
        assertEquals(false, settings.appLock.now(), "app_lock default")
        assertEquals(false, settings.blockScreenshots.now(), "block_screenshots default")
        assertEquals(true, settings.readReceipts.now(), "read_receipts default")
        assertEquals(true, settings.typingIndicators.now(), "typing_indicators default")
        assertEquals(0L, settings.defaultTimerSeconds.now(), "default_timer_s default")
        assertEquals(NumberVisibility.Nobody, settings.numberVisibility.now(), "number_visibility default")
        assertEquals(FindByNumber.Everyone, settings.findByNumber.now(), "find_by_number default")
        assertEquals(false, settings.alwaysRelayCalls.now(), "always_relay_calls default")
        assertEquals(false, settings.registrationLock.now(), "registration_lock default")
        assertEquals(null, settings.username.now(), "username default")
    }

    @Test
    fun `every setter writes its key and the typed flow reads it back`() {
        val storage = MapStorage()
        val settings = Settings(storage)

        runBlocking {
            settings.setAppLock(true)
            settings.setBlockScreenshots(true)
            settings.setReadReceipts(false)
            settings.setTypingIndicators(false)
            settings.setDefaultTimerSeconds(604_800)
            settings.setNumberVisibility(NumberVisibility.Everyone)
            settings.setFindByNumber(FindByNumber.Nobody)
            settings.setAlwaysRelayCalls(true)
            settings.setRegistrationLock(true)
            settings.setUsername("rowan.42")
        }

        val expectedRows =
            mapOf(
                "app_lock" to "true",
                "block_screenshots" to "true",
                "read_receipts" to "false",
                "typing_indicators" to "false",
                "default_timer_s" to "604800",
                "number_visibility" to "everyone",
                "find_by_number" to "nobody",
                "always_relay_calls" to "true",
                "registration_lock" to "true",
                "username" to "rowan.42",
            )
        assertEquals(expectedRows, storage.rows.value, "stored rows ${storage.rows.value}")
        val privacy = settings.privacy.now()
        assertEquals(
            PrivacySettings(
                appLock = true,
                blockScreenshots = true,
                readReceipts = false,
                typingIndicators = false,
                defaultTimerSeconds = 604_800,
                numberVisibility = NumberVisibility.Everyone,
                findByNumber = FindByNumber.Nobody,
                alwaysRelayCalls = true,
                registrationLock = true,
                username = "rowan.42",
            ),
            privacy,
            "read back $privacy",
        )
        assertEquals(true, settings.blockScreenshots.now(), "blockScreenshots flow")
        assertEquals(NumberVisibility.Everyone, settings.numberVisibility.now(), "numberVisibility flow")

        runBlocking { settings.setBlockScreenshots(false) }
        assertEquals("false", storage.rows.value["block_screenshots"], "after off: ${storage.rows.value}")
        assertEquals(false, settings.blockScreenshots.now(), "blockScreenshots flow after off")

        runBlocking { settings.setUsername(null) }
        assertEquals("", storage.rows.value["username"], "after delete: ${storage.rows.value}")
        assertEquals(null, settings.username.now(), "username flow after delete")
    }

    @Test
    fun `a blank or non-canonical stored username reads as none, and a bad one is refused on write`() {
        listOf("", "rowan", "Rowan.42", "rowan.4", " rowan.42").forEach { stored ->
            val username = Settings(MapStorage(mapOf("username" to stored))).username.now()
            assertEquals(null, username, "stored '$stored' read as $username")
        }
        val settings = Settings(MapStorage())
        assertThrows<IllegalArgumentException> { runBlocking { settings.setUsername("Rowan") } }
    }

    @Test
    fun `missing, null or unparseable values fall back to their defaults`() {
        val storage =
            MapStorage(
                mapOf(
                    "app_lock" to "yes",
                    "read_receipts" to null,
                    "typing_indicators" to "TRUE",
                    "default_timer_s" to "-5",
                    "number_visibility" to "Everyone",
                    "find_by_number" to "",
                    "username" to "",
                    "unknown_key" to "true",
                ),
            )

        val privacy = Settings(storage).privacy.now()

        assertEquals(PrivacySettings.DEFAULTS, privacy, "fallbacks $privacy")
    }

    @Test
    fun `backups on records the tier and the last backup time, and off clears both`() {
        val storage = MapStorage()
        val settings = Settings(storage)

        val before = settings.privacy.now()
        runBlocking {
            settings.setBackupTier("paid")
            settings.setLastBackupAt(1_760_000_000_000L)
            settings.setLastBackupAttemptAt(1_760_000_100_000L)
        }
        val on = settings.privacy.now()
        runBlocking { settings.setBackupTier(null) }
        val off = settings.privacy.now()

        assertEquals(false, before.backupsOn, "backups on by default")
        assertEquals("paid", on.backupTier, "tier ${on.backupTier}")
        assertEquals(1_760_000_000_000L, on.lastBackupAt, "last backup ${on.lastBackupAt}")
        assertEquals(true, on.backupsOn, "backupsOn after on")
        assertEquals(null, off.backupTier, "tier after off ${off.backupTier}")
        assertEquals(null, off.lastBackupAt, "last backup after off ${off.lastBackupAt}")
        assertEquals(1_760_000_100_000L, on.lastBackupAttemptAt, "last failed attempt ${on.lastBackupAttemptAt}")
        assertEquals(null, off.lastBackupAttemptAt, "last failed attempt after off ${off.lastBackupAttemptAt}")
        assertEquals("", storage.rows.value["backup_tier"], "stored tier after off: ${storage.rows.value}")
        assertThrows<IllegalArgumentException> { runBlocking { settings.setBackupTier("gold") } }
    }

    @Test
    fun `notification previews default on, persist off through storage, and fall back to on when unparseable`() {
        val storage = MapStorage()
        val settings = Settings(storage)

        val fresh = settings.notificationPreviews.now()
        runBlocking { settings.setNotificationPreviews(false) }
        val stored = storage.rows.value["notification_previews"]
        val reopened = Settings(MapStorage(storage.rows.value))
        val garbage = Settings(MapStorage(mapOf("notification_previews" to "off"))).privacy.now()

        assertEquals(true, fresh, "notification_previews default (existing installs keep previews): $fresh")
        assertEquals(true, PrivacySettings.DEFAULTS.notificationPreviews, "DEFAULTS ${PrivacySettings.DEFAULTS}")
        assertEquals("false", stored, "stored rows ${storage.rows.value}")
        assertEquals(false, settings.notificationPreviews.now(), "flow after off")
        assertEquals(false, reopened.privacy.now().notificationPreviews, "a new Settings over the same rows")
        assertEquals(true, garbage.notificationPreviews, "unparseable 'off' reads as the default: $garbage")

        runBlocking { settings.setNotificationPreviews(true) }
        assertEquals("true", storage.rows.value["notification_previews"], "after on: ${storage.rows.value}")
    }

    /** MSGR-20.4-ANDROID: in_app_sounds defaults on (a fresh install), persists off, and junk or a gap reads as on. */
    @Test
    fun `in_app_sounds defaults on, persists off across a rebuilt Settings, and falls back to on when unparseable`() {
        val storage = MapStorage()
        val settings = Settings(storage)

        val fresh = settings.inAppSounds.now()
        runBlocking { settings.setInAppSounds(false) }
        val stored = storage.rows.value[SettingKeys.IN_APP_SOUNDS]
        val reopened = Settings(MapStorage(storage.rows.value))
        val garbage = Settings(MapStorage(mapOf(SettingKeys.IN_APP_SOUNDS to "off"))).privacy.now()
        val missing = Settings(MapStorage(mapOf(SettingKeys.IN_APP_SOUNDS to null))).privacy.now()

        assertEquals("in_app_sounds", SettingKeys.IN_APP_SOUNDS, "the stored key never changes once shipped")
        assertEquals(true, fresh, "in_app_sounds on a fresh install: $fresh")
        assertEquals(true, PrivacySettings.DEFAULTS.inAppSounds, "DEFAULTS ${PrivacySettings.DEFAULTS}")
        assertEquals("false", stored, "stored rows ${storage.rows.value}")
        assertEquals(false, settings.inAppSounds.now(), "flow after off")
        assertEquals(false, settings.privacy.now().inAppSounds, "privacy view after off")
        assertEquals(false, reopened.inAppSounds.now(), "a new Settings over the same rows (a relaunch)")
        assertEquals(true, garbage.inAppSounds, "unparseable 'off' reads as the default: $garbage")
        assertEquals(true, missing.inAppSounds, "a null row reads as the default: $missing")

        runBlocking { settings.setInAppSounds(true) }
        assertEquals("true", storage.rows.value[SettingKeys.IN_APP_SOUNDS], "after on: ${storage.rows.value}")
        assertEquals(true, settings.inAppSounds.now(), "flow after on")
    }

    /** MSGR-23.2-ANDROID: stories defaults on (a fresh install), persists off, and junk or a gap reads as on. */
    @Test
    fun `stories defaults on, persists off across a rebuilt Settings, and falls back to on when unparseable`() {
        val storage = MapStorage()
        val settings = Settings(storage)

        val fresh = settings.stories.now()
        runBlocking { settings.setStories(false) }
        val reopened = Settings(MapStorage(storage.rows.value))
        val garbage = Settings(MapStorage(mapOf(SettingKeys.STORIES to "no"))).privacy.now()

        assertEquals("stories", SettingKeys.STORIES, "the stored key never changes once shipped")
        assertEquals(true, fresh, "stories on a fresh install: $fresh")
        assertEquals(true, PrivacySettings.DEFAULTS.stories, "DEFAULTS ${PrivacySettings.DEFAULTS}")
        assertEquals("false", storage.rows.value[SettingKeys.STORIES], "stored rows ${storage.rows.value}")
        assertEquals(false, settings.privacy.now().stories, "privacy view after off")
        assertEquals(false, reopened.stories.now(), "a new Settings over the same rows (a relaunch)")
        assertEquals(true, garbage.stories, "unparseable 'no' reads as the default: $garbage")

        runBlocking { settings.setStories(true) }
        assertEquals(true, settings.stories.now(), "flow after on")
    }

    /**
     * MSGR-25.2-ANDROID: appearance reads System with no row (a fresh install, and an install upgraded from a build
     * that never wrote the key — no migration), round-trips all three choices across a rebuilt Settings, and junk reads
     * as System.
     */
    @Test
    fun `appearance defaults to System, persists each choice across a rebuilt Settings, and junk reads as System`() {
        val storage = MapStorage()
        val settings = Settings(storage)
        val upgraded = Settings(MapStorage(mapOf(SettingKeys.IN_APP_SOUNDS to "false", SettingKeys.STORIES to "true")))

        assertEquals("appearance", SettingKeys.APPEARANCE, "the stored key never changes once shipped")
        assertEquals(AppearanceSetting.System, settings.appearance.now(), "fresh install")
        assertEquals(AppearanceSetting.System, upgraded.appearance.now(), "upgraded install with other rows only")
        assertEquals(AppearanceSetting.System, PrivacySettings.DEFAULTS.appearance, "DEFAULTS")
        AppearanceSetting.entries.forEach { choice ->
            runBlocking { settings.setAppearance(choice) }
            val stored = storage.rows.value[SettingKeys.APPEARANCE]
            assertEquals(choice.name.lowercase(), stored, "stored form for $choice: ${storage.rows.value}")
            assertEquals(choice, settings.appearance.now(), "flow after $choice")
            assertEquals(choice, Settings(MapStorage(storage.rows.value)).appearance.now(), "relaunch after $choice")
        }
        val garbage = Settings(MapStorage(mapOf(SettingKeys.APPEARANCE to "Dark"))).privacy.now()
        val missing = Settings(MapStorage(mapOf(SettingKeys.APPEARANCE to null))).privacy.now()
        assertEquals(AppearanceSetting.System, garbage.appearance, "unparseable 'Dark' reads as System: $garbage")
        assertEquals(AppearanceSetting.System, missing.appearance, "a null row reads as System: $missing")
    }

    @Test
    fun `a negative default timer is refused`() {
        val settings = Settings(MapStorage())
        assertThrows<IllegalArgumentException> { runBlocking { settings.setDefaultTimerSeconds(-1) } }
    }

    @Test
    fun `only Everyone puts the number into shares`() {
        val nobody = NumberVisibility.Nobody.includeNumberInShares()
        val everyone = NumberVisibility.Everyone.includeNumberInShares()
        assertEquals(false, nobody, "Nobody includes the number: $nobody")
        assertEquals(true, everyone, "Everyone includes the number: $everyone")
    }

    @Test
    fun `the default timer row reads Off, then the largest exact unit`() {
        val labels =
            listOf(0L, 30L, 60L, 300L, 3_600L, 28_800L, 86_400L, 172_800L, 604_800L, 1_209_600L, 90L)
                .map(::defaultTimerLabel)

        assertEquals(
            listOf(
                "Off",
                "30 seconds",
                "1 minute",
                "5 minutes",
                "1 hour",
                "8 hours",
                "1 day",
                "2 days",
                "1 week",
                "2 weeks",
                "90 seconds",
            ),
            labels,
            "labels $labels",
        )
    }
}
