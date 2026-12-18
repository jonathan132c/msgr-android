package app.msgr.android.messaging

import android.content.Context
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.calls.CallRuntime
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.keys.PreKeySync
import app.msgr.android.keys.dbHopping
import app.msgr.android.keys.dbHoppingStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrBlobs
import app.msgr.android.net.MsgrHttp
import app.msgr.android.notify.LockedNotifications
import app.msgr.android.profile.EncryptedAvatarStore
import app.msgr.android.profile.ProfileRuntime
import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.Quote
import app.msgr.core.content.ReceiptType
import app.msgr.core.discovery.DefaultDiscoveryClient
import app.msgr.core.discovery.DiscoverabilitySync
import app.msgr.core.groups.AttachmentDelivery
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.EnvelopeProcessor
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessageReceiver
import app.msgr.core.messaging.MessageRequests
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageSender
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SelfSync
import app.msgr.core.messaging.SendResult
import app.msgr.core.messaging.TypingSender
import app.msgr.core.messaging.TypingState
import app.msgr.core.previews.PreviewDraft
import app.msgr.core.profile.DefaultProfileClient
import app.msgr.core.profile.NicknameStore
import app.msgr.core.profile.Nicknames
import app.msgr.core.profile.ProfileStore
import app.msgr.core.profile.ScreenshotFlagSync
import app.msgr.core.profile.StoreProfileKeyShare
import app.msgr.core.safety.SafetyNumbers
import app.msgr.core.screenshots.ScreenshotInbound
import app.msgr.core.screenshots.ScreenshotLockFeedback
import app.msgr.core.screenshots.ScreenshotPolicyStore
import app.msgr.core.store.IdentityVerificationStore
import app.msgr.core.stories.StoryListStore
import app.msgr.core.stories.StoryReplies
import app.msgr.core.stories.StoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.state.SignalProtocolStore
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * The process-wide messaging runtime (MSGR-3.6-ANDROID): :core's MessageSender, MessageReceiver, Outbox and typing
 * rules wired to msgr.db, MsgrHttp, this device's ACI and the privacy settings. Exists only once a device credential
 * does ([get] returns null before registration).
 *
 * Threading, the one rule that keeps it correct: every operation that touches the protocol store or the outbox runs
 * on Dispatchers.IO under [PreKeySync.mutex] — the SAME lock the pre-key refresh holds — so a session or a one-time
 * pre-key is never used by two operations at once; each store call then hops onto MsgrDb.dispatcher (dbHopping), and
 * nothing here ever runs ON that dispatcher, which would deadlock the hop. The one exception is enqueuing a typed
 * message ([storeWork], MSGR-11.18-ANDROID): it writes only a messages row and an outbox row, never the protocol
 * store, so it does not wait behind a network send that holds the lock — the bubble appears, and the text is on
 * disk, at once. Outbox runs and tap-to-retry stay under the lock.
 */
object Messaging {
    private const val TAG = "msgr.messaging"

    // detekt InjectDispatcher: a process-lifetime scope for fire-and-forget typing sends, like PreKeySync's.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val building = Mutex()

    @Volatile
    private var runtime: MessagingRuntime? = null

    private val visible = MutableStateFlow<String?>(null)
    private val typingChanges = MutableStateFlow(0L)

    /** The conversation on screen right now (null when none): its incoming messages are read on arrival. */
    val visibleConversation: StateFlow<String?> = visible.asStateFlow()

    /** Bumped on every typing change, so a screen re-reads [MessagingRuntime.isTyping]. */
    val typingVersion: StateFlow<Long> = typingChanges.asStateFlow()

    /** Marks [conversationId] as the one on screen, or none. */
    fun setVisibleConversation(conversationId: String?) {
        visible.value = conversationId
    }

    /**
     * The runtime, built on first use; null while this device has no credential. Rebuilt when msgr.db was reopened
     * or the account changed, so it never holds a closed database. Opens msgr.db on its dispatcher; main-safe.
     */
    // detekt InjectDispatcher: the credential read is Keystore IPC plus disk, which belongs on IO.
    @Suppress("InjectDispatcher")
    suspend fun get(context: Context): MessagingRuntime? {
        val app = context.applicationContext
        val self = withContext(Dispatchers.IO) { DeviceCredentialStore.get(app).load() } ?: return null
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(app) }
        // On IO, like protocolWork's lock (MSGR-23.8-ANDROID): a composition caller whose dispatcher stops mid-build
        // must not leave the build lock held for every later get.
        return withContext(Dispatchers.IO) {
            building.withLock {
                runtime?.takeIf { it.db === db && it.selfAci == self.aci }
                    ?: build(app, db, self.aci, self.deviceId).also {
                        runtime?.close()
                        runtime = it
                        // MSGR-5.2-ANDROID: the expiry job runs while a runtime lives, however it was first asked for.
                        ExpiryRunner.start(app)
                    }
            }
        }
    }

    // detekt InjectDispatcher: the settings follower is a runtime-lifetime scope, like [scope]; its reads hop onto
    // MsgrDb.dispatcher inside SettingsDao. LongMethod: the runtime's one wiring point — each line is one collaborator
    // (MSGR-5.2's disappearing runtime, MSGR-5.6's actions runtime and MSGR-6.2's group runtime among them), already
    // built by its own helper.
    @Suppress("InjectDispatcher", "LongMethod")
    private suspend fun build(
        app: Context,
        db: MsgrDb,
        selfAci: String,
        selfDeviceId: Int,
    ): MessagingRuntime {
        val credentials = DeviceCredentialStore.get(app)
        MsgrHttp.setAuthHeaderSupplier { credentials.load()?.basicAuthHeader() }
        // withStore adopts the identity into key_meta first; the store stays valid past the block (it wraps the
        // process-wide database), and the hopping proxy runs each later call back on the dispatcher.
        val protocolStore = db.withStore { it }
        val protocol = dbHoppingStore(protocolStore, MsgrDb.dispatcher)
        // MSGR-2.6-ANDROID: the per-account verified/flagged view of the same store, hopped the same way.
        val identities = dbHopping(IdentityVerificationStore::class.java, protocolStore, MsgrDb.dispatcher)
        val messages = dbHopping(MessageStore::class.java, db.messages, MsgrDb.dispatcher)
        // MSGR-3.20-ANDROID: the account's pinned Note to Self row exists whenever a runtime does (idempotent),
        // until the user deletes it from the chat list, which this seed then respects (MSGR-11.88-ANDROID).
        // A failed seed is logged, and the next runtime build tries again; it never keeps messaging from starting.
        guarded("note_to_self_seed_failed") {
            withContext(MsgrDb.dispatcher) { db.conversations.seedSelfConversationNow(selfAci) }
        }
        // read_receipts / typing_indicators live in msgr.db's settings table (MSGR-3.8-ANDROID), written by the
        // Privacy screen; followed in a scope this runtime owns, so a replaced runtime stops following its database.
        // A failed re-query (msgr.db closed under the follower) is logged, never thrown at the process: the follower
        // stops and the last read values stay. A failed FIRST read still throws out of follow(), to the guarded caller.
        val settingsScope = settingsScope()
        // MSGR-20.4-ANDROID: Privacy's In-app sounds switch is followed in the same scope, read by every in-app tone;
        // MSGR-11.137-ANDROID: both followers share ONE subscription to the settings table.
        // MSGR-33.6-ANDROID: the primary device (selfDeviceId, from the stored credential — never relayed) publishes
        // its Block screenshots setting as the profile's screenshot flag at launch and on every change, from the SAME
        // shared follower; the profile runtime reads the last value that follower reported, and a linked device or
        // an unread setting reads null, which omits the key from every PUT.
        val clock: () -> Long = System::currentTimeMillis
        val lastBlockScreenshots = AtomicReference<Boolean?>(null)
        val profiles =
            profileRuntime(app, db, selfAci, clock) {
                ScreenshotFlagSync.flagFor(selfDeviceId, lastBlockScreenshots.get())
            }
        val settings =
            followMessagingSettings(db.privacy, settingsScope, selfDeviceId) { blocked ->
                lastBlockScreenshots.set(blocked)
                profiles.publishFlags()
            }
        // MSGR-7.2-ANDROID: own linked devices get a sentSync copy of each sent message (LinkedDevices' list); a
        // sibling serving no keys is asked again once per GET /devices, not on every send (MSGR-11.31).
        val linked = LinkedDevices.ownDevices
        val selfSync = SelfSync(selfAci, selfDeviceId, linked::deviceIds, linked::generation)
        val sender = MessageSender(protocol, MsgrHttp, MsgrLogger, blockedPeers(messages), selfSync)
        val typing = TypingState(clock).also { it.onChange = { typingChanges.update { v -> v + 1 } } }
        // MSGR-23.2-ANDROID: one story gate for the 1:1 and group paths, reading the Stories switch live.
        val stories = storyReceiver(db, messages, settings::stories)
        // MSGR-23.5-ANDROID: story replies are resolved against the same table, hopped like every store.
        val storyStore = dbHopping(StoryStore::class.java, db.stories, MsgrDb.dispatcher)
        // MSGR-6.17-ANDROID: the same sender builds sessions with own linked devices for group sends; MSGR-11.227:
        // one that served no session is asked again once per GET /devices, like the sentSync siblings.
        val groups =
            groupRuntime(
                app,
                db,
                protocol,
                messages,
                sender,
                sender,
                linked::generation,
                selfAci,
                clock,
                typing,
                stories,
            )
        // MSGR-18.4-ANDROID: private nicknames over msgr.db, hopped like every store; a change syncs to own devices.
        val nicknameStore = dbHopping(NicknameStore::class.java, db.nicknames, MsgrDb.dispatcher)
        // MSGR-33.9-ANDROID: screenshot privacy over msgr.db, hopped like every store; lock feedback and the receive
        // half share it, and the outbox below reads this account's requirement at every text attempt.
        val policies = dbHopping(ScreenshotPolicyStore::class.java, db.screenshots, MsgrDb.dispatcher)
        val feedback = ScreenshotLockFeedback(messages, policies, sender, clock, settings::blockScreenshots, MsgrLogger)
        val receiver =
            MessageReceiver(
                protocol,
                identities,
                messages,
                sender,
                typing,
                settings,
                selfAci,
                clock,
                { it == visible.value },
                MsgrLogger,
                profiles::onProfileKey,
                groups.inbound,
                nicknameStore,
                stories,
                ownStory = { author, timestamp -> storyStore.find(author, timestamp) },
                directDisbandCutoff = { peer ->
                    kotlinx.coroutines.runBlocking(MsgrDb.dispatcher) { db.conversationDeletion.cutoff(peer) }
                },
                screenshots = ScreenshotInbound(messages, policies, selfAci, feedback::evaluate, MsgrLogger),
            )
        // MSGR-3.7-ANDROID: the one idempotent door for socket and mailbox envelopes. Guids older than 30 days are
        // pruned once per runtime (each process start, or a reopened database); a failure is logged, never thrown.
        // Launched, not awaited: protocolWork waits for the protocol lock, which a foreground pre-key refresh can hold
        // across a network call, and the runtime (the conversation screen's selfAci) must not wait behind it.
        val processor = EnvelopeProcessor(receiver, messages, clock, MsgrLogger)
        scope.launch { guarded("envelope_prune_failed") { protocolWork { processor.pruneOnStart() } } }
        // MSGR-5.4-ANDROID: encrypted uploads are deleted only once their message is sent (the outbox's callback).
        val store = EncryptedAttachmentStore(app)
        // MSGR-2.8-ANDROID: the first message to each contact carries this account's profile key.
        val keyShare = StoreProfileKeyShare(profiles.store)
        val outbox = Outbox(messages, sender, selfAci, clock, policies, keyShare, store::deleteOutboxFile)
        // MSGR-6.14-ANDROID: a group's attachments go through the group send path, everything else the Outbox.
        val delivery = AttachmentDelivery(outbox, groups.attachments, store::deleteOutboxFile, store::deleteMessage)
        val attachments = attachmentRuntime(app, messages, delivery, store).also { it.downloadPending() }
        reconcileDiscoverability(db)
        return MessagingRuntime(
            db = db,
            selfAci = selfAci,
            settings = settings,
            settingsScope = settingsScope,
            protocol = protocol,
            identities = identities,
            messages = messages,
            sender = sender,
            receiver = receiver,
            processor = processor,
            outbox = outbox,
            disappearing = disappearingRuntime(app, messages, identities, outbox, store, selfAci, clock),
            attachments = attachments,
            previews = LinkPreviewRuntime(attachments, clock),
            profiles = profiles,
            groups = groups,
            screenshots =
            ScreenshotRuntime(db.screenshots, outbox, feedback, settings.blockScreenshotsChanges, scope).also {
                // A chat that becomes locked loses the notification text already in the shade.
                LockedNotifications.follow(app, db, settings.blockScreenshotsChanges, scope)
            },
            actions = ConversationActionsRuntime.build(messages, sender, selfAci, clock),
            // MSGR-8.2-ANDROID: signaling under the protocol lock, media off it; built here so an offer that wakes the
            // process (socket, mailbox drain or FCM) always has a runtime to ring.
            calls =
            CallRuntime(app, sender, messages, db.privacy, selfAci, clock, scope) {
                storeWork { profiles.store.selfProfile()?.name }
            },
            // MSGR-22.1-ANDROID: a group composer's typing goes out through the group send path, off the main thread.
            typingSender =
            TypingSender(settings, clock, sendGroup = { id, typed -> scope.launch { groups.sendTyping(id, typed) } }) {
                    peer,
                    content,
                ->
                // Never on the caller's (main) thread: a typing send is HTTP plus protocol-store work.
                scope.launch {
                    guarded("typing_send_failed") { protocolWork { sender.send(peer, content, content.timestamp) } }
                }
            },
            typing = typing,
            clock = clock,
            nicknames = Nicknames(nicknameStore, { sender.syncNickname(it) }, clock, MsgrLogger),
            storiesOn = settings::stories,
            awaitStories = settings::awaitStories,
            // MSGR-23.8-ANDROID: the one story send path: 1:1 through the sender, a group through GroupRuntime's one
            // sender-key send, a custom list's people from msgr.db (hopped like every store).
            storyPublishing =
            StoryPublishing(
                app,
                db,
                selfAci,
                sender,
                groups::sendStory,
                dbHopping(StoryListStore::class.java, db.storyLists, MsgrDb.dispatcher),
                settings::stories,
                clock,
            ),
            storyReplies =
            StoryReplyRuntime(
                StoryReplies(messages, outbox, sender, storyStore, selfAci, clock, MsgrLogger),
                identities::isFlagged,
            ),
        )
    }

    /** The attachment transfers, on MsgrHttp's one client; both run off the protocol lock (AttachmentRuntime). */
    private fun attachmentRuntime(
        app: Context,
        messages: MessageStore,
        delivery: AttachmentDelivery,
        store: EncryptedAttachmentStore,
    ): AttachmentRuntime {
        val blobs = MsgrBlobs()
        return AttachmentRuntime(
            app = app,
            messages = messages,
            delivery = delivery,
            uploader = AttachmentUploader(MsgrHttp, blobs, store.outboxDir, MsgrLogger),
            downloader =
            AttachmentDownloader(
                MsgrHttp,
                blobs,
                store.tempDir,
                store,
                { id, index, state -> messages.setAttachmentState(id, index, state) },
                MsgrLogger,
            ),
            store = store,
            scope = scope,
        )
    }

    /**
     * MSGR-2.8-ANDROID: a find_by_number the server never accepted (chosen before discoverability existed, or a change
     * that failed) is pushed once per runtime; a failure is logged and the next start retries.
     */
    private fun reconcileDiscoverability(db: MsgrDb) {
        scope.launch {
            guarded("discoverability_reconcile_failed") {
                DiscoverabilitySync(DefaultDiscoveryClient(MsgrHttp), db.privacy).reconcile()
            }
        }
    }

    /** The scope msgr.db's settings are followed in: IO, and a failure is logged rather than thrown at the process. */
    // detekt InjectDispatcher: following msgr.db's settings is blocking database work, which belongs on IO.
    @Suppress("InjectDispatcher")
    private fun settingsScope(): CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO +
            CoroutineExceptionHandler { _, e -> MsgrLogger.error(TAG, "settings_follow_failed", e) },
    )

    /** The profile runtime over ProfileDao behind the single-writer hop (MSGR-2.8-ANDROID). */
    private fun profileRuntime(
        app: Context,
        db: MsgrDb,
        selfAci: String,
        clock: () -> Long,
        flags: () -> Boolean?,
    ): ProfileRuntime {
        val store = dbHopping(ProfileStore::class.java, db.profiles, MsgrDb.dispatcher)
        val client = DefaultProfileClient(MsgrHttp, selfAci, MsgrLogger)
        return ProfileRuntime(store, client, MsgrBlobs(), EncryptedAvatarStore(app), selfAci, scope, clock, flags)
    }

    /**
     * Runs blocking protocol/outbox [block] on IO under the one protocol lock, taken and released on IO
     * (MSGR-23.8-ANDROID): never held across a resume onto the caller's dispatcher, so a UI-scoped caller whose
     * dispatcher stops cannot keep the process's sends waiting on it.
     */
    // detekt InjectDispatcher: the network + protocol leg always belongs on IO; the store hops are the proxies' job.
    @Suppress("InjectDispatcher")
    internal suspend fun <T> protocolWork(block: () -> T): T = withContext(Dispatchers.IO) {
        PreKeySync.mutex.withLock { block() }
    }

    /**
     * Runs blocking message-store-only [block] on IO WITHOUT the protocol lock (MSGR-11.18-ANDROID). Only for work
     * that never touches the protocol store: each store call is still serialized on MsgrDb.dispatcher by the
     * dbHopping proxy, which is why this is IO rather than that dispatcher (running on it would deadlock the hop).
     */
    // detekt InjectDispatcher: the blocking leg belongs on IO; the store hops are the proxy's job, as in protocolWork.
    @Suppress("InjectDispatcher")
    internal suspend fun <T> storeWork(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    /** Logs a background failure as an event; never rethrows anything but cancellation. */
    internal suspend fun <T> guarded(
        event: String,
        block: suspend () -> T,
    ): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (
        // detekt TooGenericExceptionCaught: any failure (SQLCipher, Keystore, libsignal) is reported the same way and
        // retried by the next trigger; it must never crash the app from a background path.
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        MsgrLogger.error(TAG, event, e)
        null
    }
}

/**
 * One device's messaging, built by [Messaging.get]. The suspend functions are safe to call from the main thread:
 * each moves its work to IO under the protocol lock ([Messaging.protocolWork]), except [send]'s store-only enqueue.
 */
// detekt LongParameterList: the runtime IS the wiring of these parts; [Messaging.get] is the only constructor call.
// detekt TooManyFunctions: it is the UI's one door to messaging (send, receive, typing, safety numbers); splitting it
// would hand screens several objects that must share the same store, lock and lifetime. Attachments live in
// AttachmentRuntime.
@Suppress("LongParameterList", "TooManyFunctions")
class MessagingRuntime internal constructor(
    internal val db: MsgrDb,
    /** This device's account. */
    val selfAci: String,
    private val settings: MessagingPrefs,
    private val settingsScope: CoroutineScope,
    private val protocol: SignalProtocolStore,
    private val identities: IdentityVerificationStore,
    private val messages: MessageStore,
    private val sender: MessageSender,
    private val receiver: MessageReceiver,
    private val processor: EnvelopeProcessor,
    private val outbox: Outbox,
    /** Disappearing messages: the timer change and the expiry job's step (MSGR-5.2-ANDROID). */
    val disappearing: DisappearingRuntime,
    /** Photos, files, voice notes and view-once (MSGR-5.4-ANDROID). */
    val attachments: AttachmentRuntime,
    /** "Generate preview" for a draft's link, off the protocol lock (MSGR-5.12-ANDROID). */
    val previews: LinkPreviewRuntime,
    /** This account's profile and contacts' profiles (MSGR-2.8-ANDROID). */
    val profiles: ProfileRuntime,
    /** Groups: create, Group info actions, invite links and group sends (MSGR-6.2-ANDROID). */
    val groups: GroupRuntime,
    /** Screenshot privacy: the 1:1 switch, the live reads and this phone's lock feedback (MSGR-33.9-ANDROID). */
    val screenshots: ScreenshotRuntime,
    /** Reactions, edits, pins, message requests and blocking (MSGR-5.6-ANDROID). */
    val actions: ConversationActionsRuntime,
    /** 1:1 voice and video calls (MSGR-8.2-ANDROID). */
    val calls: CallRuntime,
    private val typingSender: TypingSender,
    /** Who is typing where (MSGR-22.1-ANDROID): the ONE map the chat list and the conversation screen both read. */
    val typing: TypingState,
    private val clock: () -> Long,
    private val nicknames: Nicknames,
    /** MSGR-23.2-ANDROID: the Stories switch exactly as the story gate reads it (live), for a test to await. */
    internal val storiesOn: () -> Boolean = { true },
    /** MSGR-11.156-ANDROID: suspends until [storiesOn] reads the given value (Privacy's second clear waits on it). */
    internal val awaitStories: suspend (Boolean) -> Unit = {},
    /** MSGR-23.5-ANDROID: the story viewer's private reply and reaction, each one 1:1 envelope to the author. */
    val storyReplies: StoryReplyRuntime? = null,
    val storyPublishing: StoryPublishing? = null,
) {
    /** The messages table's Flow side, for the conversation screen. */
    val dao: MessageDao get() = db.messages

    /** The conversations table's Flow side, for the conversation header. */
    val conversations: ConversationDao get() = db.conversations

    /**
     * Stores [body] as an outgoing message of [conversation] (status sending) and wakes the outbox to schedule it.
     * The store write does not take the protocol lock ([Messaging.storeWork], MSGR-11.18-ANDROID), so it never waits
     * behind a typing, receipt or outbox send that is still on the network.
     *
     * Returns null, enqueuing nothing, while the peer's safety number changed and the user has not accepted it
     * (MSGR-2.6-ANDROID): the conversation screen hides the composer then, and this is the second gate behind it.
     *
     * A [preview] generated for the draft (MSGR-5.12-ANDROID) is stored with the row, so every attempt and retry
     * sends it; its thumbnail, already uploaded, is kept as the row's local copy first.
     */
    suspend fun send(
        context: Context,
        conversation: ConversationRow,
        body: String,
        quote: Quote?,
        preview: PreviewDraft.Loaded? = null,
    ): MessageRow? {
        val peer = conversation.peerAci
        if (peer != null && isSafetyNumberChanged(peer)) {
            MsgrLogger.warn(TAG, "send_refused_identity_changed")
            preview?.thumbnail?.let(previews::discard)
            return null
        }
        val id = UUID.randomUUID().toString()
        val thumbnail = preview?.thumbnail
        val row =
            Messaging.storeWork {
                // A text row holds no other attachment, so its preview thumbnail is attachment 0 (LinkPreviewRows).
                thumbnail?.let { attachments.keepPreviewCopy(id, PREVIEW_IMAGE_INDEX, it.bytes) }
                outbox.enqueue(conversation.id, body, quote, preview?.preview, thumbnail?.outboxFile, id)
            }
        typingSender.onSent(conversation)
        OutboxRunner.start(context)
        ExpiryRunner.wake()
        return row
    }

    /**
     * Tap to retry: a failed message goes back into the outbox with its original sent_at. Stays under the protocol
     * lock: run concurrently with an outbox attempt that is failing the same row, its fresh outbox row could be
     * deleted by that attempt, stranding the message as sending.
     */
    suspend fun retry(
        context: Context,
        messageId: String,
    ) {
        if (Messaging.protocolWork { outbox.retry(messageId) }) OutboxRunner.start(context)
    }

    /** The composer of [conversation] now holds [text]: typing started/stopped per :core's TypingSender rules. */
    fun onComposerChanged(
        conversation: ConversationRow,
        text: String,
    ) = typingSender.onTextChanged(conversation, text)

    /** MSGR-22.1-ANDROID: a group composer sent (outside [send]): its `stopped` goes out, as a 1:1 send's does. */
    fun onGroupComposerSent(conversation: ConversationRow) = typingSender.onSent(conversation)

    /**
     * [conversation] is on screen: its unread messages become read and, when read_receipts allows, the peer gets one
     * read receipt naming them.
     */
    suspend fun markDisplayed(conversation: ConversationRow) {
        // MSGR-5.6-ANDROID: a request or blocked conversation hears nothing back, read state included.
        if (MessageRequests.isSilenced(conversation)) return
        val peer = conversation.peerAci ?: return
        Messaging.protocolWork {
            // MSGR-5.2-ANDROID: first display starts each timed row's countdown (read_at + its timer).
            val read = messages.markIncomingRead(conversation.id, peer, clock())
            if (read.isNotEmpty() && settings.readReceipts()) {
                val result = sender.send(peer, Content.Receipt(ReceiptType.Read, read), clock())
                if (result != SendResult.Sent) MsgrLogger.warn(TAG, "read_receipt_send_failed")
            }
        }
        ExpiryRunner.wake()
    }

    /**
     * Group [conversation] is on screen (MSGR-6.2-ANDROID): every member's unread message becomes read, each timed one
     * starting its countdown, and the unread count clears. Groups send no read receipts, so this is store-only work
     * off the protocol lock ([Messaging.storeWork]).
     */
    suspend fun markGroupDisplayed(conversation: ConversationRow) {
        Messaging.storeWork { messages.markConversationRead(conversation.id, selfAci, clock()) }
        ExpiryRunner.wake()
    }

    /** Decrypts and applies one envelope without the guid bookkeeping (tests; live delivery uses [processEnvelope]). */
    suspend fun receive(envelope: IncomingEnvelope): ReceiveResult = Messaging
        .protocolWork { receiver.process(envelope) }
        .also(::fetchAttachments)

    /**
     * One envelope from the WebSocket or GET /messages (MSGR-3.7-ANDROID): the guid check, the decrypt and the guid
     * record run as ONE protocolWork block under the protocol lock, so the socket, a foreground drain and an FCM wake
     * delivering the same guid at once still decrypt it once. Ack means the envelope may be acknowledged. Never call it
     * from inside protocolWork (the lock is not reentrant) or on MsgrDb.dispatcher.
     */
    suspend fun processEnvelope(envelope: IncomingEnvelope): EnvelopeOutcome = Messaging
        .protocolWork { processor.process(envelope) }
        .also { outcome -> (outcome as? EnvelopeOutcome.Ack)?.result?.let(::fetchAttachments) }

    /**
     * A stored message may carry attachments: their download starts in the background, OFF the protocol lock. Only a
     * store that started a countdown (read on arrival, or a synced send) wakes the expiry job (MSGR-11.26-ANDROID).
     * Call signaling (MSGR-8.2-ANDROID) goes to the call runtime, also after the lock is released.
     */
    private fun fetchAttachments(result: ReceiveResult) {
        if (result is ReceiveResult.CallSignal) calls.onSignal(result)
        // MSGR-23.2-ANDROID: a stored story may expire before the runner's current wait ends.
        if (result is ReceiveResult.StoryStored) StoryExpiryRunner.wake()
        if (result is ReceiveResult.Stored) {
            attachments.download(result.messageId)
            if (result.startedCountdown) ExpiryRunner.wake()
        }
    }

    /** Sends every due outbox row; returns when the next one is due (epoch ms), or null when the outbox is empty. */
    suspend fun runDue(): Long? = Messaging.protocolWork { outbox.runDue() }

    /** Stops following the settings table; called when [Messaging.get] replaces this runtime. */
    internal fun close() = settingsScope.cancel()

    /**
     * The safety number between this device and [peerAci] (MSGR-2.6-ANDROID), computed from this device's identity
     * key and the peer's primary-device key on record; null when there is no key on record (never messaged) or the
     * aci is not a UUID. 5200 SHA-512 iterations, so it runs on IO, never the caller's thread.
     */
    suspend fun safetyNumber(peerAci: String): PeerSafetyNumber? = Messaging.storeWork {
        val peerKey = protocol.getIdentity(SignalProtocolAddress(peerAci, PRIMARY_DEVICE_ID)) ?: return@storeWork null
        val number =
            try {
                SafetyNumbers.compute(selfAci, protocol.identityKeyPair.publicKey, peerAci, peerKey)
            } catch (_: IllegalArgumentException) {
                MsgrLogger.warn(TAG, "safety_number_unavailable")
                return@storeWork null
            }
        PeerSafetyNumber(number, peerKey.serialize(), identities.isVerified(peerAci))
    }

    /**
     * The unaccepted key change of [peerAci], or null when no row of [peerAci] is flagged (MSGR-11.23-ANDROID): the
     * flag and the primary-device key Accept names, read in ONE block on msgr.db's single-writer dispatcher, so a
     * decrypt that rewrites the identity row cannot land between them and hand Accept a key the gate was not raised
     * for. Read without [safetyNumber]'s 5200 SHA-512 iterations — Accept needs the key, not the number.
     */
    suspend fun pendingKeyChange(peerAci: String): PeerKeyChange? = db.withStore { store ->
        if (store.isFlagged(peerAci)) {
            PeerKeyChange(store.getIdentity(SignalProtocolAddress(peerAci, PRIMARY_DEVICE_ID))?.serialize())
        } else {
            null
        }
    }

    /** True when the user marked [peerAci]'s safety number as verified. */
    suspend fun isVerified(peerAci: String): Boolean = Messaging.storeWork { identities.isVerified(peerAci) }

    /** True while [peerAci]'s key changed and the user has not accepted it: sending is blocked. */
    suspend fun isSafetyNumberChanged(peerAci: String): Boolean = Messaging.storeWork { identities.isFlagged(peerAci) }

    /**
     * Marks [peerAci] verified (or not) for [identityKey] — the key the safety-number screen computed from; refused
     * (false) when the key on record is no longer that one. The chat list and header re-read either way.
     */
    suspend fun setVerified(
        peerAci: String,
        identityKey: ByteArray,
        verified: Boolean,
    ): Boolean = Messaging.storeWork { identities.setVerified(peerAci, identityKey, verified) }
        .also { conversations.notifyChanged() }

    /** "Accept new safety number": [peerAci]'s changed key [identityKey] becomes trusted, and sending works again. */
    suspend fun acceptNewSafetyNumber(
        peerAci: String,
        identityKey: ByteArray,
    ): Boolean = Messaging.storeWork { identities.acceptIdentity(peerAci, identityKey) }
        .also { conversations.notifyChanged() }

    /**
     * MSGR-18.4-ANDROID: saves [input] (trimmed) as [peerAci]'s private nickname — stored in msgr.db, which retitles
     * their chat, then synced to this account's own other devices, never to [peerAci] — under the protocol lock, as
     * the sync is a send. False when nothing changed (blank, too long, or the nickname already set).
     */
    suspend fun saveNickname(
        peerAci: String,
        input: String,
    ): Boolean = Messaging.protocolWork { nicknames.save(peerAci, input) }

    /** MSGR-18.4-ANDROID: removes [peerAci]'s nickname like [saveNickname] saves one; false if none was set. */
    suspend fun removeNickname(peerAci: String): Boolean = Messaging.protocolWork { nicknames.remove(peerAci) }

    private companion object {
        const val TAG = "msgr.messaging"
        const val PRIMARY_DEVICE_ID = 1
        const val PREVIEW_IMAGE_INDEX = 0
    }
}

/** MSGR-5.6-ANDROID: whether the user blocked a peer, so MessageSender encrypts and posts nothing to them. */
private fun blockedPeers(messages: MessageStore): (String) -> Boolean = { peer ->
    messages.findDirectConversation(peer)?.blocked == true
}
