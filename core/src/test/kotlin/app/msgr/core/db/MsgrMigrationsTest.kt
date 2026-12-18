package app.msgr.core.db

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MsgrMigrationsTest {
    /** Records statements only; migrations 0002..0005 need no reads. */
    private class RecordingSql : SqlExecutor {
        val statements = mutableListOf<String>()

        override fun execSQL(
            sql: String,
            args: Array<out Any?>,
        ) {
            statements += sql
        }

        override fun queryLong(sql: String): Long? = null

        override fun <T> inTransaction(block: () -> T): T = block()
    }

    private fun run0002(): List<String> = RecordingSql().also { MsgrMigrations.CONVERSATIONS.apply(it) }.statements

    private fun run0004(): List<String> = RecordingSql().also { MsgrMigrations.MESSAGES.apply(it) }.statements

    /** Every statement of the migrations numbered below [version]: what a later one must not have edited. */
    private fun statementsBefore(version: Int): List<String> {
        val older = MsgrMigrations.ALL.filter { it.version < version }
        return older.flatMap { m -> RecordingSql().also { m.apply(it) }.statements }
    }

    @Test
    fun `0002 is the second migration`() {
        val second = MsgrMigrations.ALL[1]

        assertEquals(MsgrMigrations.CONVERSATIONS, second, "second migration $second")
        assertEquals(2, second.version, "0002's version")
    }

    @Test
    fun `0003 settings through 0022 the group disband tables, contiguous`() {
        val versions = MsgrMigrations.ALL.map { it.version }

        assertEquals((1..26).toList(), versions, "shipped versions $versions")
        assertEquals(MsgrMigrations.SETTINGS, MsgrMigrations.ALL[2], "third migration ${MsgrMigrations.ALL[2]}")
        assertEquals(MsgrMigrations.MESSAGES, MsgrMigrations.ALL[3], "fourth migration ${MsgrMigrations.ALL[3]}")
        val fifth = MsgrMigrations.ALL[4]
        assertEquals(MsgrMigrations.PROCESSED_ENVELOPES, fifth, "fifth migration $fifth")
        val sixth = MsgrMigrations.ALL[5]
        assertEquals(MsgrMigrations.ATTACHMENTS, sixth, "sixth migration $sixth")
        val seventh = MsgrMigrations.ALL[6]
        assertEquals(MsgrMigrations.IDENTITY_VERIFIED, seventh, "seventh migration $seventh")
        val eighth = MsgrMigrations.ALL[7]
        assertEquals(MsgrMigrations.PROFILES, eighth, "eighth migration $eighth")
        val ninth = MsgrMigrations.ALL[8]
        assertEquals(MsgrMigrations.MESSAGE_EXPIRY, ninth, "ninth migration $ninth")
        val last = MsgrMigrations.ALL.last()
        val tenth = MsgrMigrations.ALL[9]
        assertEquals(MsgrMigrations.REACTIONS_EDITS_PINS_BLOCKS, tenth, "tenth migration $tenth")
        assertEquals(10, MsgrMigrations.REACTIONS_EDITS_PINS_BLOCKS.version, "0010's version")
        val eleventh = MsgrMigrations.ALL[10]
        assertEquals(MsgrMigrations.BACKUP_MEDIA, eleventh, "eleventh migration $eleventh")
        assertEquals(11, MsgrMigrations.BACKUP_MEDIA.version, "0011's version")
        assertEquals(MsgrMigrations.GROUPS, MsgrMigrations.ALL[11], "twelfth migration ${MsgrMigrations.ALL[11]}")
        val thirteenth = MsgrMigrations.ALL[12]
        assertEquals(MsgrMigrations.LINK_PREVIEWS, thirteenth, "thirteenth migration $thirteenth")
        val fourteenth = MsgrMigrations.ALL[13]
        assertEquals(MsgrMigrations.CONTACT_AVATAR_IDENTITY, fourteenth, "fourteenth migration $fourteenth")
        val fifteenth = MsgrMigrations.ALL[14]
        assertEquals(MsgrMigrations.CONTACT_NAME, fifteenth, "fifteenth migration $fifteenth")
        val sixteenth = MsgrMigrations.ALL[15]
        assertEquals(MsgrMigrations.MESSAGE_KIND_INDEX, sixteenth, "sixteenth migration $sixteenth")
        val seventeenth = MsgrMigrations.ALL[16]
        assertEquals(MsgrMigrations.NICKNAMES, seventeenth, "seventeenth migration $seventeenth")
        assertEquals(MsgrMigrations.STORIES, MsgrMigrations.ALL[17], "eighteenth migration ${MsgrMigrations.ALL[17]}")
        val nineteenth = MsgrMigrations.ALL[18]
        assertEquals(MsgrMigrations.STORY_QUOTES, nineteenth, "nineteenth migration $nineteenth")
        val twentieth = MsgrMigrations.ALL[19]
        assertEquals(MsgrMigrations.STORY_QUOTES_EXPIRY_INDEX, twentieth, "twentieth migration $twentieth")
        val twentyFirst = MsgrMigrations.ALL[20]
        assertEquals(MsgrMigrations.CONVERSATION_BACKGROUNDS, twentyFirst, "twenty-first migration $twentyFirst")
        assertEquals(MsgrMigrations.ATTACHMENT_SEND_EXPIRY, MsgrMigrations.ALL[22], "0023 stays where it shipped")
        assertEquals(MsgrMigrations.SCREENSHOT_PRIVACY, MsgrMigrations.ALL[23], "0024 stays where it shipped")
        assertEquals(MsgrMigrations.STORY_LISTS, MsgrMigrations.ALL[24], "0025 stays where it shipped")
        assertEquals(MsgrMigrations.CONTACT_SCREENSHOTS_ALLOWED, last, "last migration $last")
        assertEquals(26, SchemaMigrator(MsgrMigrations.ALL).latestVersion, "latest version")
    }

    /**
     * MSGR-33.6-ANDROID: a contact's screenshot flag is ONE new NOT NULL column defaulting to 0, so an existing contact
     * shows no dot until its profile is fetched again; numbered after MSGR-23.8's shipped 0025, editing none.
     */
    @Test
    fun `0026 adds contacts screenshots_allowed defaulting to 0 without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.CONTACT_SCREENSHOTS_ALLOWED.apply(it) }.statements

        assertEquals(
            listOf("ALTER TABLE contacts ADD COLUMN screenshots_allowed INTEGER NOT NULL DEFAULT 0"),
            statements,
            "0026 ran $statements",
        )
        assertEquals(26, MsgrMigrations.CONTACT_SCREENSHOTS_ALLOWED.version, "0026's version")
        assertTrue(statementsBefore(26).none { "screenshots_allowed" in it }, "an older migration was edited")
    }

    /**
     * MSGR-23.8-ANDROID: custom story lists as a NEW table, the people only as a JSON array inside SQLCipher; one
     * CREATE TABLE that seeds nothing and edits no shipped migration.
     */
    @Test
    fun `0025 creates story_lists with a name and its acis as json without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.STORY_LISTS.apply(it) }.statements
        val ddl = statements.single().replace(Regex("\\s+"), " ")

        assertEquals(
            "CREATE TABLE story_lists (id TEXT PRIMARY KEY, name TEXT NOT NULL, acis_json TEXT NOT NULL)",
            ddl,
            "0025 ran $statements",
        )
        assertEquals(25, MsgrMigrations.STORY_LISTS.version, "0025's version")
        assertTrue(statementsBefore(25).none { "story_lists" in it }, "an older migration was edited")
    }

    /**
     * MSGR-33.9-ANDROID: screenshot privacy as three NEW tables plus one defaulted column on groups; nothing a shipped
     * migration created is edited.
     */
    @Test
    fun `0024 creates the screenshot tables and the groups flag without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.SCREENSHOT_PRIVACY.apply(it) }.statements
        val ddl = statements.map { it.replace(Regex("\\s+"), " ").trim() }

        assertEquals(4, ddl.size, "0024 ran $statements")
        assertEquals(24, MsgrMigrations.SCREENSHOT_PRIVACY.version, "0024's version")
        val requirements = ddl.single { it.startsWith("CREATE TABLE screenshot_requirements (") }
        listOf(
            "direction TEXT NOT NULL CHECK (direction IN ('mine', 'theirs'))",
            "required INTEGER NOT NULL",
            "PRIMARY KEY (peer_aci, direction)",
        ).forEach { assertTrue(it in requirements, "screenshot_requirements lacks '$it': $requirements") }
        val reports = ddl.single { it.startsWith("CREATE TABLE screenshot_lock_reports (") }
        assertTrue("PRIMARY KEY (peer_aci, device_id)" in reports, "lock reports are not keyed per peer device: $ddl")
        val sent = "CREATE TABLE screenshot_lock_sent (peer_aci TEXT PRIMARY KEY, locked INTEGER NOT NULL)"
        assertTrue(sent in ddl, "$ddl")
        assertTrue(
            "ALTER TABLE groups ADD COLUMN block_screenshotters INTEGER NOT NULL DEFAULT 0" in ddl,
            "no defaulted groups column in $ddl",
        )
        val older = statementsBefore(24).filter { "screenshot" in it || "block_screenshotters" in it }
        assertTrue(older.isEmpty(), "an older migration was edited: $older")
    }

    /**
     * MSGR-33.13-ANDROID: the two tables a disbanded group's wipe reads — every distribution id seen per group, and the
     * groups whose groupDisband waits for an online GET — as NEW tables, editing no shipped one; group_distributions is
     * backfilled from the roster's existing sender keys, so a wipe on an upgraded install finds keys rotated before it.
     */
    @Test
    fun `0022 creates group_distributions and group_disbands_pending without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.GROUP_DISBAND.apply(it) }.statements
        val ddl = statements.map { it.replace(Regex("\\s+"), " ").trim() }

        assertEquals(3, ddl.size, "0022 ran $statements")
        assertEquals(
            "INSERT OR IGNORE INTO group_distributions (group_id, address, device_id, distribution_id) " +
                "SELECT gm.group_id, sk.address, sk.device_id, sk.distribution_id " +
                "FROM group_members gm JOIN sender_keys sk ON sk.address = gm.aci",
            ddl.last(),
            "0022's backfill",
        )
        val distributions = ddl.single { it.startsWith("CREATE TABLE group_distributions (") }
        listOf(
            "group_id TEXT NOT NULL",
            "address TEXT NOT NULL",
            "device_id INTEGER NOT NULL",
            "distribution_id TEXT NOT NULL",
            "PRIMARY KEY (group_id, address, device_id, distribution_id)",
        ).forEach { assertTrue(it in distributions, "group_distributions lacks '$it': $distributions") }
        assertTrue(
            "CREATE TABLE group_disbands_pending (group_id TEXT PRIMARY KEY)" in ddl,
            "no pending table in $ddl",
        )
        assertEquals(22, MsgrMigrations.GROUP_DISBAND.version, "0022's version")
        val older = statementsBefore(22).filter { "group_distributions" in it || "group_disbands" in it }
        assertTrue(older.isEmpty(), "an older migration was edited: $older")
    }

    /**
     * MSGR-29.1-ANDROID: each conversation's chat background as a NEW table keyed by the conversation, the image bytes
     * inside SQLCipher; one CREATE TABLE that seeds nothing and edits no shipped migration.
     */
    @Test
    fun `0021 creates conversation_backgrounds keyed by conversation without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.CONVERSATION_BACKGROUNDS.apply(it) }.statements
        val ddl = statements.single().replace(Regex("\\s+"), " ")

        assertTrue(ddl.startsWith("CREATE TABLE conversation_backgrounds ("), "0021 ran $statements")
        listOf("conversation_id TEXT PRIMARY KEY", "image BLOB NOT NULL", "set_at INTEGER NOT NULL").forEach {
            assertTrue(it in ddl, "0021 lacks '$it': $ddl")
        }
        assertEquals(21, MsgrMigrations.CONVERSATION_BACKGROUNDS.version, "0021's version")
        assertTrue(statementsBefore(21).none { "conversation_backgrounds" in it }, "an older migration was edited")
    }

    /**
     * MSGR-23.5-ANDROID: a reply's story quote as a NEW table keyed by its message, like 0013's previews; nothing
     * seeded, no shipped migration edited.
     */
    @Test
    fun `0019 creates message_story_quotes keyed by message without touching an older one`() {
        val statements = RecordingSql().also { MsgrMigrations.STORY_QUOTES.apply(it) }.statements
        val ddl = statements.single().replace(Regex("\\s+"), " ")

        assertTrue(ddl.startsWith("CREATE TABLE message_story_quotes ("), "0019 ran $statements")
        listOf(
            "message_id TEXT PRIMARY KEY",
            "author_aci TEXT NOT NULL",
            "story_timestamp INTEGER NOT NULL",
            "kind TEXT",
            "excerpt TEXT",
            "expires_at INTEGER",
        ).forEach { assertTrue(it in ddl, "0019 lacks '$it': $ddl") }
        assertEquals(19, MsgrMigrations.STORY_QUOTES.version, "0019's version")
        assertTrue(statementsBefore(19).none { "message_story_quotes" in it }, "an older migration was edited")
    }

    /**
     * MSGR-11.187-ANDROID: StoryQuoteRows.scrubExcerpts' `WHERE expires_at <= ?` gets an index of its own, as a NEW
     * migration; 0019's shipped DDL stays the one CREATE TABLE, with no index.
     */
    @Test
    fun `0020 indexes message_story_quotes by expiry without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.STORY_QUOTES_EXPIRY_INDEX.apply(it) }.statements

        assertEquals(
            listOf("CREATE INDEX message_story_quotes_by_expiry ON message_story_quotes (expires_at)"),
            statements,
            "0020 ran",
        )
        assertEquals(20, MsgrMigrations.STORY_QUOTES_EXPIRY_INDEX.version, "0020's version")
        val older = statementsBefore(20)
        assertTrue(older.none { "message_story_quotes_by_expiry" in it }, "an older migration was edited")
        val shipped0019 = RecordingSql().also { MsgrMigrations.STORY_QUOTES.apply(it) }.statements
        assertTrue(
            shipped0019.single().trimStart().startsWith("CREATE TABLE message_story_quotes ("),
            "0019 was edited: $shipped0019",
        )
    }

    /**
     * MSGR-23.2-ANDROID: received stories as a NEW table keyed by (author_aci, timestamp) — the duplicate rule — with
     * the spec's columns and an expiry index; nothing seeded, no shipped migration edited.
     */
    @Test
    fun `0018 creates stories keyed by author and timestamp with an expiry index without touching an older one`() {
        val statements = RecordingSql().also { MsgrMigrations.STORIES.apply(it) }.statements
        val ddl = statements.first().replace(Regex("\\s+"), " ")

        assertTrue(ddl.startsWith("CREATE TABLE stories ("), "0018 ran $statements")
        listOf(
            "author_aci TEXT NOT NULL",
            "timestamp INTEGER NOT NULL",
            "group_id TEXT",
            "body TEXT",
            "background TEXT",
            "font TEXT",
            "attachment_json TEXT",
            "caption TEXT",
            "link_url TEXT",
            "received_at INTEGER NOT NULL",
            "expires_at INTEGER NOT NULL",
            "viewed INTEGER NOT NULL DEFAULT 0",
            "PRIMARY KEY (author_aci, timestamp)",
        ).forEach { assertTrue(it in ddl, "0018 lacks '$it': $ddl") }
        assertEquals(
            listOf("CREATE INDEX stories_by_expiry ON stories (expires_at)"),
            statements.drop(1),
            "0018's index",
        )
        assertTrue(statements.none { it.startsWith("INSERT") }, "0018 seeds rows: $statements")
        assertEquals(18, MsgrMigrations.STORIES.version, "0018's version")
        assertTrue(statementsBefore(18).none { "stories" in it }, "an older migration was edited")
    }

    /**
     * MSGR-18.4-ANDROID: private nicknames as a NEW table keyed by the peer's aci, with the last change's timestamp;
     * one CREATE TABLE that seeds nothing and edits no shipped migration (0008's contacts stays as shipped).
     */
    @Test
    fun `0017 creates nicknames keyed by peer aci with updated_at without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.NICKNAMES.apply(it) }.statements
        val ddl = statements.single().replace(Regex("\\s+"), " ")

        assertTrue(ddl.startsWith("CREATE TABLE nicknames ("), "0017 ran $statements")
        listOf("peer_aci TEXT PRIMARY KEY", "nickname TEXT NOT NULL", "updated_at INTEGER NOT NULL").forEach {
            assertTrue(it in ddl, "0017 lacks '$it': $ddl")
        }
        assertEquals(17, MsgrMigrations.NICKNAMES.version, "0017's version")
        val older = statementsBefore(17)
        assertTrue(older.none { "nicknames" in it }, "an older migration was edited")
    }

    /**
     * MSGR-11.45-ANDROID: the Calls tab's history query (WHERE kind = ? ORDER BY sent_at DESC) re-runs on every write;
     * 0016 gives it an index, as one CREATE INDEX that seeds nothing and edits no shipped migration.
     */
    @Test
    fun `0016 creates messages_by_kind without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.MESSAGE_KIND_INDEX.apply(it) }.statements

        assertEquals(
            listOf("CREATE INDEX messages_by_kind ON messages (kind, sent_at)"),
            statements,
            "0016 ran $statements",
        )
        assertEquals(16, MsgrMigrations.MESSAGE_KIND_INDEX.version, "0016's version")
        val older = statementsBefore(16)
        assertTrue(older.none { "messages_by_kind" in it }, "an older migration was edited")
    }

    /** MSGR-2.11-ANDROID: the address-book name as a NEW nullable contacts column; 0008 and 0014 stay as shipped. */
    @Test
    fun `0015 adds contacts contact_name without touching an older migration or seeding rows`() {
        val statements = RecordingSql().also { MsgrMigrations.CONTACT_NAME.apply(it) }.statements

        assertEquals(listOf("ALTER TABLE contacts ADD COLUMN contact_name TEXT"), statements, "0015 ran $statements")
        assertEquals(15, MsgrMigrations.CONTACT_NAME.version, "0015's version")
        val older = statementsBefore(15)
        assertTrue(older.none { "contact_name" in it }, "an older migration was edited")
    }

    /** MSGR-2.14-ANDROID: the cached avatar's identity and replacement time as NEW contacts columns; 0008 untouched. */
    @Test
    fun `0014 adds contacts avatar_id and avatar_at without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.CONTACT_AVATAR_IDENTITY.apply(it) }.statements

        assertEquals(
            listOf("ALTER TABLE contacts ADD COLUMN avatar_id TEXT", "ALTER TABLE contacts ADD COLUMN avatar_at INT"),
            statements,
            "0014 ran $statements",
        )
        assertEquals(14, MsgrMigrations.CONTACT_AVATAR_IDENTITY.version, "0014's version")
        val older = statementsBefore(14)
        // Whole words: 0012's groups.avatar_attachment_id is a different column.
        val column = Regex("""\bavatar_(id|at)\b""")
        assertTrue(older.none { column.containsMatchIn(it) }, "an older migration was edited")
    }

    /** MSGR-5.12-ANDROID: one preview row per message, its thumbnail an attachments row, nothing older edited. */
    @Test
    fun `0013 creates message_link_previews keyed by message id without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.LINK_PREVIEWS.apply(it) }.statements

        val create = statements.single()
        listOf(
            "CREATE TABLE message_link_previews",
            "message_id TEXT PRIMARY KEY",
            "url TEXT NOT NULL",
            "title TEXT",
            "description TEXT",
            "image_index INT",
        ).forEach { assertTrue(it in create, "message_link_previews lacks '$it': $create") }
        assertTrue(statements.none { it.startsWith("INSERT") }, "0013 seeds rows: $statements")
        assertEquals(13, MsgrMigrations.LINK_PREVIEWS.version, "0013's version")
        val older = statementsBefore(13)
        assertTrue(older.none { "message_link_previews" in it }, "an older migration was edited")
    }

    @Test
    fun `0011 creates backup_media keyed by attachment id, seeding no rows and editing nothing older`() {
        val statements = RecordingSql().also { MsgrMigrations.BACKUP_MEDIA.apply(it) }.statements

        assertEquals(
            listOf("CREATE TABLE backup_media (id TEXT PRIMARY KEY, uploaded_at INT NOT NULL)"),
            statements,
            "0011 ran $statements",
        )
        val older = statementsBefore(11)
        assertTrue(older.none { "backup_media" in it }, "an older migration was edited")
    }

    /** MSGR-6.2-ANDROID: the groups and roster tables, with the status and role checks, and no older edit. */
    @Test
    fun `0012 creates groups and group_members with their checks without touching an older migration`() {
        val statements = RecordingSql().also { MsgrMigrations.GROUPS.apply(it) }.statements

        assertEquals(2, statements.size, "0012 ran $statements")
        val groups = statements.single { it.startsWith("CREATE TABLE groups") }
        listOf(
            "id TEXT PRIMARY KEY",
            "revision INT NOT NULL",
            "group_key BLOB",
            "distribution_id TEXT NOT NULL",
            "CHECK(status IN ('active','pending','left'))",
            "sender_key_sent_to TEXT",
        ).forEach { assertTrue(it in groups, "groups lacks '$it': $groups") }
        val members = statements.single { it.startsWith("CREATE TABLE group_members") }
        assertTrue("CHECK(role IN ('admin','member','pending'))" in members, "role check: $members")
        assertTrue("PRIMARY KEY (group_id, aci)" in members, "roster key: $members")
        assertEquals(12, MsgrMigrations.GROUPS.version, "0012's version")
        val older = statementsBefore(12)
        assertTrue(older.none { "group_members" in it || "CREATE TABLE groups" in it }, "an older migration was edited")
    }

    /** MSGR-5.6-ANDROID: reactions, edits, pins, reports and conversations.blocked, editing no older migration. */
    @Test
    fun `0010 creates reactions, message_edits, pins, reports and conversations blocked, editing nothing older`() {
        val statements = RecordingSql().also { MsgrMigrations.REACTIONS_EDITS_PINS_BLOCKS.apply(it) }.statements
        fun table(name: String) = statements.single { it.startsWith("CREATE TABLE $name ") }
        val expected =
            mapOf(
                "reactions" to
                    listOf(
                        "message_id TEXT NOT NULL",
                        "author_aci TEXT NOT NULL",
                        "emoji TEXT NOT NULL",
                        "PRIMARY KEY (message_id, author_aci)",
                    ),
                "message_edits" to listOf("message_id TEXT NOT NULL", "body TEXT", "replaced_at INT NOT NULL"),
                "pins" to
                    listOf(
                        "conversation_id TEXT NOT NULL",
                        "message_id TEXT NOT NULL",
                        "pinned_at INT NOT NULL",
                        "PRIMARY KEY (conversation_id, message_id)",
                    ),
                "reports" to listOf("aci TEXT NOT NULL", "reported_at INT NOT NULL"),
            )

        expected.forEach { (name, columns) ->
            val created = table(name)
            columns.forEach { assertTrue(created.contains(it), "$name lacks '$it': $created") }
        }
        assertTrue(
            "ALTER TABLE conversations ADD COLUMN blocked INTEGER NOT NULL DEFAULT 0" in statements,
            "0010 ran $statements",
        )
        assertTrue(statements.none { it.startsWith("INSERT") }, "0010 seeds rows: $statements")
        val older = statementsBefore(10)
        val names = listOf("reactions", "message_edits", "pins", "reports", "blocked")
        assertTrue(older.none { statement -> names.any { it in statement } }, "an older migration was edited")
    }

    @Test
    fun `0007 adds identities verified defaulting to 0 without touching 0001`() {
        val statements = RecordingSql().also { MsgrMigrations.IDENTITY_VERIFIED.apply(it) }.statements

        assertEquals(
            listOf("ALTER TABLE identities ADD COLUMN verified INTEGER NOT NULL DEFAULT 0"),
            statements,
            "0007 ran $statements",
        )
        val shipped = RecordingSql().also { MsgrMigrations.PROTOCOL_STORES.apply(it) }.statements
        assertTrue(shipped.none { "verified" in it }, "0001 was edited: $shipped")
    }

    @Test
    fun `0008 creates profile_self with its one-row check and contacts, seeding no rows and editing nothing older`() {
        val statements = RecordingSql().also { MsgrMigrations.PROFILES.apply(it) }.statements
        val self = statements.single { it.startsWith("CREATE TABLE profile_self") }
        val contacts = statements.single { it.startsWith("CREATE TABLE contacts") }
        val selfColumns =
            listOf(
                "id INTEGER PRIMARY KEY CHECK(id = 1)",
                "profile_key BLOB NOT NULL",
                "name TEXT",
                "about TEXT",
                "avatar_key TEXT",
                "avatar_file TEXT",
                "updated_at INT",
            )
        val contactColumns =
            listOf(
                "aci TEXT PRIMARY KEY",
                "profile_key BLOB",
                "name TEXT",
                "about TEXT",
                "avatar_file TEXT",
                "username TEXT",
                "e164 TEXT",
                "discovered_at INT",
                "fetched_at INT",
                "key_shared INT NOT NULL DEFAULT 0",
            )

        assertEquals(2, statements.size, "0008 ran $statements")
        selfColumns.forEach { assertTrue(self.contains(it), "profile_self lacks '$it': $self") }
        contactColumns.forEach { assertTrue(contacts.contains(it), "contacts lacks '$it': $contacts") }
        assertTrue(statements.none { it.startsWith("INSERT") }, "0008 seeds rows: $statements")
        val older =
            MsgrMigrations.ALL.takeWhile { it != MsgrMigrations.PROFILES }.flatMap { m ->
                RecordingSql().also { m.apply(it) }.statements
            }
        assertTrue(older.none { "profile" in it || "contacts" in it }, "an older migration was edited")
    }

    /** MSGR-5.2-ANDROID: the per-row timer, read time and backup flag, added without editing 0004. */
    @Test
    fun `0009 adds read_at, the per-row timer, backup_excluded and the expiry index without touching 0004`() {
        val statements = RecordingSql().also { MsgrMigrations.MESSAGE_EXPIRY.apply(it) }.statements

        assertEquals(
            listOf(
                "ALTER TABLE messages ADD COLUMN read_at INT",
                "ALTER TABLE messages ADD COLUMN expire_timer_seconds INT NOT NULL DEFAULT 0",
                "ALTER TABLE messages ADD COLUMN backup_excluded INT NOT NULL DEFAULT 0",
                "CREATE INDEX messages_by_expiry ON messages (expire_at)",
            ),
            statements,
            "0009 ran $statements",
        )
        assertEquals(9, MsgrMigrations.MESSAGE_EXPIRY.version, "0009's version")
        val messages = run0004().single { it.startsWith("CREATE TABLE messages") }
        assertTrue(listOf("read_at", "backup_excluded").none { it in messages }, "0004 was edited: $messages")
    }

    @Test
    fun `0006 creates attachments keyed by message and index with the pointer columns and the state check`() {
        val statements = RecordingSql().also { MsgrMigrations.ATTACHMENTS.apply(it) }.statements
        val create = statements.single()
        val columns =
            listOf(
                "message_id TEXT NOT NULL",
                "idx INT NOT NULL",
                "attachment_id TEXT NOT NULL",
                "key BLOB NOT NULL",
                "nonce BLOB NOT NULL",
                "digest BLOB NOT NULL",
                "size INT NOT NULL",
                "content_type TEXT NOT NULL",
                "file_name TEXT",
                "duration_ms INT",
                "view_once INT NOT NULL",
                "width INT",
                "height INT",
                "state TEXT NOT NULL CHECK(state IN ('pending','ready','failed','viewed'))",
                "outbox_file TEXT",
                "PRIMARY KEY (message_id, idx)",
            )

        assertTrue(create.startsWith("CREATE TABLE attachments"), "0006 ran $statements")
        columns.forEach { column -> assertTrue(create.contains(column), "attachments lacks '$column': $create") }
        assertTrue(run0004().none { "attachments" in it }, "0004 was edited")
    }

    @Test
    fun `0005 creates processed_envelopes keyed by guid with its quarantine flag and the age index`() {
        val statements = RecordingSql().also { MsgrMigrations.PROCESSED_ENVELOPES.apply(it) }.statements
        val create = statements.single { it.startsWith("CREATE TABLE processed_envelopes") }

        listOf("guid TEXT PRIMARY KEY", "processed_at INT NOT NULL", "quarantined INT NOT NULL DEFAULT 0")
            .forEach { column -> assertTrue(create.contains(column), "processed_envelopes lacks '$column': $create") }
        assertTrue(
            "CREATE INDEX processed_envelopes_age ON processed_envelopes (processed_at)" in statements,
            "no age index in $statements",
        )
        assertEquals(2, statements.size, "0005 ran $statements")
    }

    @Test
    fun `0003 creates settings(key TEXT PRIMARY KEY, value TEXT) and seeds no rows`() {
        val statements = RecordingSql().also { MsgrMigrations.SETTINGS.apply(it) }.statements

        assertEquals(
            listOf("CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT)"),
            statements,
            "0003 ran $statements",
        )
    }

    @Test
    fun `0004 creates messages with every column, the status check and both indexes`() {
        val statements = run0004()
        val create = statements.single { it.startsWith("CREATE TABLE messages") }
        val columns =
            listOf(
                "id TEXT PRIMARY KEY",
                "conversation_id TEXT NOT NULL",
                "sender_aci TEXT NOT NULL",
                "sent_at INT NOT NULL",
                "received_at INT",
                "body TEXT",
                "status TEXT CHECK(status IN ('sending','sent','delivered','read','failed'))",
                "quote_author_aci TEXT",
                "quote_sent_at INT",
                "quote_text TEXT",
                "edited_at INT",
                "expire_at INT",
                "kind TEXT NOT NULL DEFAULT 'text'",
            )
        columns.forEach { column -> assertTrue(create.contains(column), "messages lacks '$column': $create") }
        listOf(
            "CREATE INDEX messages_by_conversation ON messages (conversation_id, sent_at)",
            "CREATE INDEX messages_by_sender ON messages (sender_aci, sent_at)",
        ).forEach { index -> assertTrue(index in statements, "missing '$index' in $statements") }
    }

    @Test
    fun `0004 creates the outbox and adds the conversation timer without touching 0002`() {
        val statements = run0004()
        val outbox = statements.single { it.startsWith("CREATE TABLE outbox") }

        listOf("message_id TEXT PRIMARY KEY", "attempts INT NOT NULL DEFAULT 0", "next_attempt_at INT NOT NULL")
            .forEach { column -> assertTrue(outbox.contains(column), "outbox lacks '$column': $outbox") }
        assertTrue(
            "ALTER TABLE conversations ADD COLUMN expire_timer_seconds INT NOT NULL DEFAULT 0" in statements,
            "no timer column in $statements",
        )
        assertTrue(run0002().none { "expire_timer_seconds" in it }, "0002 was edited")
    }

    @Test
    fun `0002 creates conversations with every chat-list column and the kind check`() {
        val create = run0002().single { it.startsWith("CREATE TABLE conversations") }
        val columns =
            listOf(
                "id TEXT PRIMARY KEY",
                "kind TEXT NOT NULL CHECK(kind IN ('direct','group','self'))",
                "peer_aci TEXT",
                "title TEXT",
                "pinned INT",
                "folder TEXT",
                "muted INT",
                "request INT",
                "unread_count INT",
                "preview_kind TEXT",
                "preview_text TEXT",
                "preview_meta TEXT",
                "last_message_at INT",
                "draft TEXT",
            )

        columns.forEach { column -> assertTrue(create.contains(column), "conversations lacks '$column': $create") }
    }

    @Test
    fun `0002 creates folders seeded with Work then Family`() {
        val statements = run0002()

        assertTrue(
            statements.any { it == "CREATE TABLE folders (name TEXT PRIMARY KEY, position INT NOT NULL)" },
            "no folders table in $statements",
        )
        val seeds = statements.filter { it.startsWith("INSERT INTO folders") }
        assertEquals(
            listOf(
                "INSERT INTO folders (name, position) VALUES ('Work', 0)",
                "INSERT INTO folders (name, position) VALUES ('Family', 1)",
            ),
            seeds,
            "folder seeds $seeds",
        )
    }
}
