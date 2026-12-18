package app.msgr.core.db

/**
 * msgr.db's schema, one numbered [Migration] per change (MSGR-3.3-ANDROID). Append a new number to change the
 * schema; never edit a migration that has shipped — devices that already ran it will not run it again.
 */
object MsgrMigrations {
    /** 0001: the libsignal protocol stores (identities, sessions, pre-keys, sender keys) and key_meta. */
    val PROTOCOL_STORES =
        Migration(1) { db ->
            listOf(
                """CREATE TABLE identities (
                    address TEXT NOT NULL, device_id INTEGER NOT NULL, identity_key BLOB NOT NULL,
                    trusted INTEGER NOT NULL, first_seen_at INTEGER NOT NULL, PRIMARY KEY (address, device_id))""",
                """CREATE TABLE sessions (
                    address TEXT NOT NULL, device_id INTEGER NOT NULL, record BLOB NOT NULL,
                    PRIMARY KEY (address, device_id))""",
                "CREATE TABLE prekeys (key_id INTEGER PRIMARY KEY, record BLOB NOT NULL)",
                """CREATE TABLE signed_prekeys (
                    key_id INTEGER PRIMARY KEY, record BLOB NOT NULL, created_at INTEGER NOT NULL)""",
                """CREATE TABLE kyber_prekeys (
                    key_id INTEGER PRIMARY KEY, record BLOB NOT NULL, last_resort INTEGER NOT NULL DEFAULT 0,
                    used_at INTEGER)""",
                """CREATE TABLE sender_keys (
                    address TEXT NOT NULL, device_id INTEGER NOT NULL, distribution_id TEXT NOT NULL,
                    record BLOB NOT NULL, PRIMARY KEY (address, device_id, distribution_id))""",
                "CREATE TABLE key_meta (name TEXT PRIMARY KEY, value TEXT NOT NULL)",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0002 (MSGR-3.5-ANDROID): the chat list — one row per conversation with its denormalized preview, and the
     * user's folders, seeded with Work and Family so the chip row has something to show on a fresh install.
     */
    val CONVERSATIONS =
        Migration(2) { db ->
            listOf(
                """CREATE TABLE conversations (
                    id TEXT PRIMARY KEY, kind TEXT NOT NULL CHECK(kind IN ('direct','group','self')),
                    peer_aci TEXT, title TEXT, pinned INT NOT NULL DEFAULT 0, folder TEXT,
                    muted INT NOT NULL DEFAULT 0, request INT NOT NULL DEFAULT 0, unread_count INT NOT NULL DEFAULT 0,
                    preview_kind TEXT, preview_text TEXT, preview_meta TEXT, last_message_at INT, draft TEXT)""",
                "CREATE INDEX conversations_order ON conversations (pinned DESC, last_message_at DESC)",
                "CREATE TABLE folders (name TEXT PRIMARY KEY, position INT NOT NULL)",
                "INSERT INTO folders (name, position) VALUES ('Work', 0)",
                "INSERT INTO folders (name, position) VALUES ('Family', 1)",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0003 (MSGR-3.8-ANDROID): the user's settings as key/value rows (app_lock, block_screenshots, read_receipts, ...).
     * Seeds no rows: every default lives in code (app.msgr.core.settings.PrivacySettings), so an absent key means
     * its default and a later default change needs no migration.
     */
    val SETTINGS =
        Migration(3) { db ->
            db.execSQL("CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT)")
        }

    /**
     * 0004 (MSGR-3.6-ANDROID): messages and the outbox of messages still being sent. `kind` says how a row renders
     * (text, a timer change, an unsupported document, a placeholder); incoming rows are 'delivered' until read. The
     * conversation gains its disappearing-message timer (0 = off) as a NEW column, so 0002 stays as shipped. Numbered
     * after 0003 (settings), which shipped first.
     */
    val MESSAGES =
        Migration(4) { db ->
            listOf(
                """CREATE TABLE messages (
                    id TEXT PRIMARY KEY, conversation_id TEXT NOT NULL, sender_aci TEXT NOT NULL,
                    sent_at INT NOT NULL, received_at INT, body TEXT,
                    status TEXT CHECK(status IN ('sending','sent','delivered','read','failed')),
                    quote_author_aci TEXT, quote_sent_at INT, quote_text TEXT, edited_at INT, expire_at INT,
                    kind TEXT NOT NULL DEFAULT 'text')""",
                "CREATE INDEX messages_by_conversation ON messages (conversation_id, sent_at)",
                "CREATE INDEX messages_by_sender ON messages (sender_aci, sent_at)",
                """CREATE TABLE outbox (
                    message_id TEXT PRIMARY KEY, attempts INT NOT NULL DEFAULT 0, next_attempt_at INT NOT NULL)""",
                "ALTER TABLE conversations ADD COLUMN expire_timer_seconds INT NOT NULL DEFAULT 0",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0005 (MSGR-3.7-ANDROID): the guid of every envelope already processed, so a replay (the same envelope over the
     * socket and again from GET /messages, or redelivered after a lost ack) is acknowledged without a second decrypt.
     * `quarantined` marks an envelope that did not decrypt and was acked anyway (the server cannot help). The age
     * index serves the 30-day prune on start.
     */
    val PROCESSED_ENVELOPES =
        Migration(5) { db ->
            listOf(
                """CREATE TABLE processed_envelopes (
                    guid TEXT PRIMARY KEY, processed_at INT NOT NULL, quarantined INT NOT NULL DEFAULT 0)""",
                "CREATE INDEX processed_envelopes_age ON processed_envelopes (processed_at)",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0006 (MSGR-5.4-ANDROID): one row per attachment of a message, in pointer order (`idx`). The pointer's key, nonce
     * and digest sit here, inside SQLCipher's msgr.db, and nowhere else on the device; `state` is where the download
     * (or the sender's local copy) stands, and `outbox_file` names the encrypted upload still to delete once sent.
     */
    val ATTACHMENTS =
        Migration(6) { db ->
            db.execSQL(
                """CREATE TABLE attachments (
                    message_id TEXT NOT NULL, idx INT NOT NULL, attachment_id TEXT NOT NULL, key BLOB NOT NULL,
                    nonce BLOB NOT NULL, digest BLOB NOT NULL, size INT NOT NULL, content_type TEXT NOT NULL,
                    file_name TEXT, duration_ms INT, view_once INT NOT NULL, width INT, height INT,
                    state TEXT NOT NULL CHECK(state IN ('pending','ready','failed','viewed')), outbox_file TEXT,
                    PRIMARY KEY (message_id, idx))""",
            )
        }

    /**
     * 0007 (MSGR-2.6-ANDROID): whether the user marked a remote identity key as verified by comparing safety numbers.
     * Every row starts unverified. Any rewrite of the row for a new or changed key (INSERT OR REPLACE without this
     * column) resets it to 0, which is how a key change clears the flag; confirming the SAME key leaves it alone.
     * Numbered after 0006 (attachments), which shipped first.
     */
    val IDENTITY_VERIFIED =
        Migration(7) { db ->
            db.execSQL("ALTER TABLE identities ADD COLUMN verified INTEGER NOT NULL DEFAULT 0")
        }

    /**
     * 0008 (MSGR-2.8-ANDROID): profiles. `profile_self` is this account's one row — the 32-byte profile key (generated
     * in code at the first open, never seeded here) and the profile as last published. `contacts` is one row per known
     * account: the profile key they shared and the profile it opened, the username and the address-book number they
     * were found by (local only, never uploaded), and `key_shared` once this device's own key reached them. Numbered
     * after 0007 (identity verified), which shipped first.
     */
    val PROFILES =
        Migration(8) { db ->
            listOf(
                """CREATE TABLE profile_self (
                    id INTEGER PRIMARY KEY CHECK(id = 1), profile_key BLOB NOT NULL, name TEXT, about TEXT,
                    avatar_key TEXT, avatar_file TEXT, updated_at INT)""",
                """CREATE TABLE contacts (
                    aci TEXT PRIMARY KEY, profile_key BLOB, name TEXT, about TEXT, avatar_file TEXT, username TEXT,
                    e164 TEXT, discovered_at INT, fetched_at INT, key_shared INT NOT NULL DEFAULT 0)""",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0009 (MSGR-5.2-ANDROID): disappearing messages. Each message keeps the timer it was sent or received under
     * (`expire_timer_seconds`, 0 = never) so an incoming row's countdown can start when it is first read (`read_at`)
     * rather than when it arrived, whatever the chat's timer is by then; `backup_excluded` marks a row whose timer is
     * under one day, which MSGR-9.2-ANDROID's backups skip. The expiry index serves the deletion job's earliest-due
     * read.
     * Numbered after 0008 (profiles), which shipped first; 0004's messages table stays as shipped.
     */
    val MESSAGE_EXPIRY =
        Migration(9) { db ->
            listOf(
                "ALTER TABLE messages ADD COLUMN read_at INT",
                "ALTER TABLE messages ADD COLUMN expire_timer_seconds INT NOT NULL DEFAULT 0",
                "ALTER TABLE messages ADD COLUMN backup_excluded INT NOT NULL DEFAULT 0",
                "CREATE INDEX messages_by_expiry ON messages (expire_at)",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0010 (MSGR-5.6-ANDROID): reactions (one per author per message — the primary key is the replace rule),
     * message_edits (each body an edit replaced, with when), pins (per conversation; the 3-pin cap is enforced in code,
     * oldest `pinned_at` first out), reports (a local record that the user reported an aci: no server route exists)
     * and `conversations.blocked` as a NEW column, so 0002 stays as shipped. Delivery receipts held for a message
     * request need no table: they name the request's incoming messages, which are already stored. Numbered after
     * 0009 (message expiry), which shipped first.
     */
    val REACTIONS_EDITS_PINS_BLOCKS =
        Migration(10) { db ->
            listOf(
                """CREATE TABLE reactions (
                    message_id TEXT NOT NULL, author_aci TEXT NOT NULL, emoji TEXT NOT NULL,
                    PRIMARY KEY (message_id, author_aci))""",
                """CREATE TABLE message_edits (
                    message_id TEXT NOT NULL, body TEXT, replaced_at INT NOT NULL)""",
                "CREATE INDEX message_edits_by_message ON message_edits (message_id, replaced_at)",
                """CREATE TABLE pins (
                    conversation_id TEXT NOT NULL, message_id TEXT NOT NULL, pinned_at INT NOT NULL,
                    PRIMARY KEY (conversation_id, message_id))""",
                "CREATE TABLE reports (aci TEXT NOT NULL, reported_at INT NOT NULL)",
                "ALTER TABLE conversations ADD COLUMN blocked INTEGER NOT NULL DEFAULT 0",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0011 (MSGR-9.2-ANDROID): backup_media — one row per attachment id the paid backup tier already uploaded
     * re-encrypted under its media key, with when, so each attachment is uploaded once per attachmentId and a second
     * daily run uploads none. Numbered after 0010 (reactions, edits, pins, blocks), which shipped first; no older table
     * is touched.
     */
    val BACKUP_MEDIA =
        Migration(11) { db ->
            db.execSQL("CREATE TABLE backup_media (id TEXT PRIMARY KEY, uploaded_at INT NOT NULL)")
        }

    /**
     * 0012 (MSGR-6.2-ANDROID): groups. `groups` is one row per group this device knows: the relay's revision,
     * permissions (admins|members each) and invite-link approval; the decrypted state (name, description, avatar id,
     * timer — `has_state` 0 until the group key arrived); the 32-byte group key; this device's sender-key
     * `distribution_id` and the ACIs already sent it (`sender_key_sent_to`, newline-separated); `status`
     * active|pending|left; the last minted invite link id. `group_members` is the roster in relay order. The group's
     * conversation is the conversations row whose id is the group id (kind 'group', allowed since 0002), and sender
     * keys live in 0001's sender_keys. Numbered after 0011 (backup media), which shipped first.
     */
    val GROUPS =
        Migration(12) { db ->
            listOf(
                """CREATE TABLE groups (
                    id TEXT PRIMARY KEY, revision INT NOT NULL, add_members TEXT NOT NULL, send_messages TEXT NOT NULL,
                    edit_info TEXT NOT NULL, pin_messages TEXT NOT NULL, invite_link_approval INT NOT NULL DEFAULT 0,
                    has_state INT NOT NULL DEFAULT 0, name TEXT, description TEXT, avatar_attachment_id TEXT,
                    timer_seconds INT NOT NULL DEFAULT 0, group_key BLOB, distribution_id TEXT NOT NULL,
                    status TEXT NOT NULL CHECK(status IN ('active','pending','left')), sender_key_sent_to TEXT,
                    invite_link_id TEXT)""",
                """CREATE TABLE group_members (
                    group_id TEXT NOT NULL, aci TEXT NOT NULL, position INT NOT NULL,
                    role TEXT NOT NULL CHECK(role IN ('admin','member','pending')), PRIMARY KEY (group_id, aci))""",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0013 (MSGR-5.12-ANDROID): message_link_previews — at most one row per text message: the previewed `url` (one of
     * the body's links), the inert `title` and `description`, and `image_index`, the attachments row (0006) holding
     * its thumbnail (NULL without one), so the thumbnail downloads, expires and is deleted by the existing attachment
     * lifecycle. Deleted with its message. Numbered after 0012 (groups), which shipped first; no older table changes.
     */
    val LINK_PREVIEWS =
        Migration(13) { db ->
            db.execSQL(
                """CREATE TABLE message_link_previews (
                    message_id TEXT PRIMARY KEY, url TEXT NOT NULL, title TEXT, description TEXT, image_index INT)""",
            )
        }

    /**
     * 0014 (MSGR-2.14-ANDROID): which picture a contact's cached avatar is. `avatar_id` is the avatar object's identity
     * (its URL without the per-GET signature) and `avatar_at` when that file was last replaced, so a due refetch of an
     * unchanged picture skips the download and keeps the decoded-avatar cache's version. Both NULL on older rows, which
     * then download once more and fall back to `fetched_at` as their version. Numbered after 0013 (link previews),
     * which shipped first; 0008's contacts table stays as shipped.
     */
    val CONTACT_AVATAR_IDENTITY =
        Migration(14) { db ->
            listOf(
                "ALTER TABLE contacts ADD COLUMN avatar_id TEXT",
                "ALTER TABLE contacts ADD COLUMN avatar_at INT",
            ).forEach { db.execSQL(it) }
        }

    /**
     * 0015 (MSGR-2.11-ANDROID): `contacts.contact_name` — the name the device's address book gives the number
     * discovery matched, so a contact with no profile name and no username is titled by it instead of a number
     * ([app.msgr.core.profile.ContactTitle]). Kept only here, inside SQLCipher; never logged or uploaded. A NEW column,
     * so 0008 stays as shipped; numbered after 0014 (contact avatar identity, MSGR-2.14), which shipped first.
     */
    val CONTACT_NAME =
        Migration(15) { db ->
            db.execSQL("ALTER TABLE contacts ADD COLUMN contact_name TEXT")
        }

    /**
     * 0016 (MSGR-11.45-ANDROID): messages_by_kind serves MessageDao.callHistory's `WHERE kind = ? ORDER BY sent_at
     * DESC`, re-read on every write while the Calls tab is open; the 0004/0009 indexes (conversation, sender, expiry)
     * do not cover kind, so without it each re-read scans the whole messages table. Numbered after 0015 (contact
     * name, MSGR-2.11), which shipped first; no table changes.
     */
    val MESSAGE_KIND_INDEX =
        Migration(16) { db ->
            db.execSQL("CREATE INDEX messages_by_kind ON messages (kind, sent_at)")
        }

    /**
     * 0017 (MSGR-18.4-ANDROID): `nicknames` — the private nickname this account gave each peer, keyed by the peer's
     * aci (independent of `contacts`, so a nickname may name an account with no contacts row), with `updated_at`, the
     * timestamp of the last change: a removal keeps its row with nickname '' so an older synced change cannot bring it
     * back. Kept only here, inside SQLCipher; never logged or archived. Numbered after 0016 (MSGR-11.45), which shipped
     * first; no shipped table changes.
     */
    val NICKNAMES =
        Migration(17) { db ->
            db.execSQL(
                """CREATE TABLE nicknames (
                    peer_aci TEXT PRIMARY KEY, nickname TEXT NOT NULL, updated_at INTEGER NOT NULL)""",
            )
        }

    /**
     * 0018 (MSGR-23.2-ANDROID): `stories` — one row per received story, keyed by (author_aci, timestamp) so a repeated
     * story is refused, with a text story's body/background/font or an attachment story's pointer (attachment_json:
     * the pointer only, its key inside SQLCipher; the viewer downloads it), caption, link_url, the document's
     * group_id, received_at, expires_at = min(timestamp, received_at) + 24 h, and viewed. stories_by_expiry serves the
     * expiry job's earliest-due probe. Numbered after 0017 (MSGR-18.4), which shipped first; no shipped table changes.
     */
    val STORIES =
        Migration(18) { db ->
            db.execSQL(
                """CREATE TABLE stories (
                    author_aci TEXT NOT NULL, timestamp INTEGER NOT NULL, group_id TEXT, body TEXT, background TEXT,
                    font TEXT, attachment_json TEXT, caption TEXT, link_url TEXT, received_at INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL, viewed INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (author_aci, timestamp))""",
            )
            db.execSQL("CREATE INDEX stories_by_expiry ON stories (expires_at)")
        }

    /**
     * 0019 (MSGR-23.5-ANDROID): message_story_quotes — at most one row per text that replies to a story: the story's
     * `author_aci` and `story_timestamp` (what the wire's storyContext names, so every Outbox retry re-sends it), and
     * the `kind` (text/photo/video), a text story's first-line `excerpt` and `expires_at`, resolved once when the row
     * is written (NULL when this device did not hold the story), so the bubble's quote never needs a live story lookup.
     * Deleted with its message, like 0013's previews. Numbered after 0018 (MSGR-23.2), which shipped first.
     */
    val STORY_QUOTES =
        Migration(19) { db ->
            db.execSQL(
                """CREATE TABLE message_story_quotes (
                    message_id TEXT PRIMARY KEY, author_aci TEXT NOT NULL, story_timestamp INTEGER NOT NULL,
                    kind TEXT, excerpt TEXT, expires_at INTEGER)""",
            )
        }

    /**
     * 0020 (MSGR-11.187-ANDROID): message_story_quotes_by_expiry serves StoryQuoteRows.scrubExcerpts' `UPDATE
     * message_story_quotes ... WHERE expires_at <= ?`, run by every story expiry pass; 0019 keys the table by
     * message_id only, so without it each scrub scans the whole table. Like 0018's stories_by_expiry; no table changes.
     */
    val STORY_QUOTES_EXPIRY_INDEX =
        Migration(20) { db ->
            db.execSQL("CREATE INDEX message_story_quotes_by_expiry ON message_story_quotes (expires_at)")
        }

    /**
     * 0021 (MSGR-29.1-ANDROID): `conversation_backgrounds` — at most one row per conversation: the chat background the
     * user picked, as re-encoded `image` bytes (bounded by ChatBackgroundStore.MAX_IMAGE_BYTES), and `set_at`. Kept
     * only here, inside SQLCipher, so no photo the user chose for a chat sits on disk in plaintext; never sent or
     * archived. Deleted with its conversation. Numbered after 0020 (MSGR-11.187), which shipped first.
     */
    val CONVERSATION_BACKGROUNDS =
        Migration(21) { db ->
            db.execSQL(
                """CREATE TABLE conversation_backgrounds (
                    conversation_id TEXT PRIMARY KEY, image BLOB NOT NULL, set_at INTEGER NOT NULL)""",
            )
        }

    /**
     * 0022 (MSGR-33.13-ANDROID): what wiping a disbanded group needs. `group_distributions` names every sender-key
     * (address, device_id, distribution_id) an active member's SenderKeyDistributionMessage filed for a group (a member
     * rotates its id at random after a removal), so a wipe deletes exactly those sender_keys rows, never another
     * group's keys that happen to share a distribution id; `group_disbands_pending`
     * holds a group whose groupDisband could not be confirmed (GET /groups/{id} offline), re-checked on the next
     * connect — the 1:1 envelope itself cannot be redelivered once its ratchet key was spent. Both are deleted with the
     * group. Numbered after 0021 (MSGR-29.1), which shipped first; no shipped table changes. An install upgraded
     * from 21 already holds sender keys no SKDM filed (members rotated before this table existed), so
     * group_distributions is backfilled: each held group's roster member's every sender_keys row (sender_keys.address
     * is the member's aci, as SignalProtocolAddress names it). A key of a member two groups share is filed under both,
     * and the wipe keeps a key another group files (GroupDao's DELETE_SENDER_KEYS), so the backfill never makes a wipe
     * delete another group's key.
     */
    val GROUP_DISBAND =
        Migration(22) { db ->
            listOf(
                """CREATE TABLE group_distributions (
                    group_id TEXT NOT NULL, address TEXT NOT NULL, device_id INTEGER NOT NULL,
                    distribution_id TEXT NOT NULL, PRIMARY KEY (group_id, address, device_id, distribution_id))""",
                "CREATE TABLE group_disbands_pending (group_id TEXT PRIMARY KEY)",
                """INSERT OR IGNORE INTO group_distributions (group_id, address, device_id, distribution_id)
                    SELECT gm.group_id, sk.address, sk.device_id, sk.distribution_id
                    FROM group_members gm JOIN sender_keys sk ON sk.address = gm.aci""",
            ).forEach { db.execSQL(it) }
        }

    /** The 24-hour video lifetime, persisted for retries and for playback after a relaunch. */
    val ATTACHMENT_SEND_EXPIRY =
        Migration(23) { db ->
            db.execSQL("ALTER TABLE attachments ADD COLUMN expire_after_send_seconds INTEGER")
        }

    /**
     * MSGR-33.9-ANDROID: screenshot privacy. `screenshot_requirements` holds each direct chat's two requirements, one
     * row per (peer, direction `mine`|`theirs`) with the timestamp of the document that set it (newest wins);
     * `screenshot_lock_reports` the lock state each of the peer's devices last reported; `screenshot_lock_sent` the
     * state THIS device last sent the peer. Plain flags and timestamps, no message content. The group's flag is one
     * more column on `groups`, default off (a relay without MSGR-33.2 never sets it). No shipped table is edited.
     */
    val SCREENSHOT_PRIVACY =
        Migration(24) { db ->
            listOf(
                """CREATE TABLE screenshot_requirements (
                    peer_aci TEXT NOT NULL, direction TEXT NOT NULL CHECK (direction IN ('mine', 'theirs')),
                    required INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY (peer_aci, direction))""",
                """CREATE TABLE screenshot_lock_reports (
                    peer_aci TEXT NOT NULL, device_id INTEGER NOT NULL, locked INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL, PRIMARY KEY (peer_aci, device_id))""",
                "CREATE TABLE screenshot_lock_sent (peer_aci TEXT PRIMARY KEY, locked INTEGER NOT NULL)",
                "ALTER TABLE groups ADD COLUMN block_screenshotters INTEGER NOT NULL DEFAULT 0",
            ).forEach { db.execSQL(it) }
        }

    /**
     * Custom story lists (MSGR-23.8-ANDROID): a name and a JSON array of the accounts a list holds. Local only — inside
     * SQLCipher, never sent, synced, archived or logged. Recipients are re-derived at send time, so the array is never
     * trusted as an audience.
     */
    val STORY_LISTS =
        Migration(25) { db ->
            db.execSQL("CREATE TABLE story_lists (id TEXT PRIMARY KEY, name TEXT NOT NULL, acis_json TEXT NOT NULL)")
        }

    /**
     * MSGR-33.6-ANDROID: whether a contact's primary device allows screenshots, as ProfileSync opened it from the
     * contact's profile flag (1 only for a flag that opened to `screenshotsAllowed: true`). NOT NULL DEFAULT 0, so
     * every existing contact starts as "no dot" until its profile is fetched again. Numbered after 0025 (MSGR-23.8's
     * story lists, already shipped); no shipped migration is edited.
     */
    val CONTACT_SCREENSHOTS_ALLOWED =
        Migration(26) { db ->
            db.execSQL("ALTER TABLE contacts ADD COLUMN screenshots_allowed INTEGER NOT NULL DEFAULT 0")
        }

    /** Every migration, in order; what the app's database opens with. */
    val ALL: List<Migration> =
        listOf(
            PROTOCOL_STORES,
            CONVERSATIONS,
            SETTINGS,
            MESSAGES,
            PROCESSED_ENVELOPES,
            ATTACHMENTS,
            IDENTITY_VERIFIED,
            PROFILES,
            MESSAGE_EXPIRY,
            REACTIONS_EDITS_PINS_BLOCKS,
            BACKUP_MEDIA,
            GROUPS,
            LINK_PREVIEWS,
            CONTACT_AVATAR_IDENTITY,
            CONTACT_NAME,
            MESSAGE_KIND_INDEX,
            NICKNAMES,
            STORIES,
            STORY_QUOTES,
            STORY_QUOTES_EXPIRY_INDEX,
            CONVERSATION_BACKGROUNDS,
            GROUP_DISBAND,
            ATTACHMENT_SEND_EXPIRY,
            SCREENSHOT_PRIVACY,
            STORY_LISTS,
            CONTACT_SCREENSHOTS_ALLOWED,
        )
}
