# Content document schema (v1)

The content document is what two msgr clients put INSIDE the libsignal ciphertext (MSGR-3.6-ANDROID; the wire
contract's "Content document" section). Android and iOS must produce the SAME bytes for the same content, so this
file is the byte-level contract: every vector below is checked by `core/src/test/kotlin/app/msgr/core/content/
ContentSchemaVectorsTest.kt`, which reads THIS file, and iOS (MSGR-4.6-IOS) checks the same vectors in its repo.

Implementation: `core/src/main/kotlin/app/msgr/core/content/` (`Content`, `ContentCodec`, `AttachmentJson`,
`CallJson`, `LinkPreviewJson`, `StoryReplyJson`).

## Canonical form

1. UTF-8 JSON, one object, **no whitespace** anywhere (no spaces after `:` or `,`, no newline).
2. Key order: `"v"` first, then `"kind"`, then the kind's fields in the order of the table below. A nested
   `quote` object is `timestamp`, `authorAci`, `text`.
3. Absent optional fields are **omitted** — never written as `null`.
4. Strings: non-ASCII characters are written as **raw UTF-8** (never `\uXXXX`), and `/` is **not escaped**. The
   only escapes are `\"`, `\\`, and the control characters U+0000–U+001F: `\b \t \n \f \r` for those five, and
   `\u00xx` with **lowercase** hex for the rest. (Swift's `JSONEncoder` escapes `/` unless told
   `.withoutEscapingSlashes`.)
5. Numbers are integers in plain decimal: timestamps in epoch milliseconds, timers in seconds.
6. `"v"` is `1`.

| kind | fields, in order |
| --- | --- |
| `text` | `timestamp`, `body`, optional `quote: {timestamp, authorAci, text}`, optional `expireTimerSeconds`, optional `mentions`, optional `linkPreview: {url, title?, description?, image?}`, optional `profileKey`, optional `storyContext: {authorAci, timestamp}` (a sorted-key document — "Story replies and reactions" below) |
| `receipt` | `type` (`"delivery"` or `"read"`), `timestamps` (array of ms) |
| `typing` | `action` (`"started"` or `"stopped"`), `timestamp`, optional `groupId` (as for `groupKey`) |
| `timerUpdate` | `timestamp`, `expireTimerSeconds` (0 = off) |
| `sentSync` | `destinationAci`, `timestamp`, `content` (the original document, verbatim, as a nested object); for a GROUP copy `groupId` (as for `groupKey`) in place of `destinationAci` (MSGR-3.22-ANDROID, "Group sent sync" below) |
| `groupSentSync` | msgr-desktop's name for the same group copy: `groupId`, `timestamp`, `content` (read only; Android never writes it) |
| `attachment` | `timestamp`, `attachments` (non-empty array of pointers, below), optional `body` (a caption, MSGR-6.14-ANDROID), optional `expireTimerSeconds`, optional `groupId` (as for `groupKey`; a sorted-key document when present — "Group attachments" below), optional `profileKey` |
| `groupKey` | `groupId` (1–128 of `A-Z a-z 0-9 _ -`, one path segment), `key` (32 bytes, standard padded base64), `revision` (integer ≥ 0) |
| `senderKeyDistribution` | `groupId` (as for `groupKey`), `distributionMessage` (libsignal `SenderKeyDistributionMessage.serialize()`, standard padded base64, non-empty) |
| `reaction` | `targetTimestamp`, `targetAuthorAci`, `emoji`, `remove` (always written, `true` or `false`), optional `story` (written only when `true`, then with the reaction's own `timestamp`, as a sorted-key document — "Story replies and reactions" below) |
| `edit` | `targetTimestamp`, `body` |
| `pin` | `targetTimestamp`, `targetAuthorAci`, `unpin` (always written, `true` or `false`) |
| `call` | `callId`, `type` (`"offer"`, `"answer"`, `"ice"`, `"hangup"` or `"busy"`), optional `sdp`, optional `candidates: [{sdpMid, sdpMLineIndex, candidate}]`, `video` (always written), optional `reason` (`"normal"`, `"timeout"`, `"declined"` or `"failed"`) |
| `nicknameSync` | `timestamp`, `peerAci` (lowercase UUID), `nickname` (`""` = removed) — all three required, none nullable |
| `story` | `timestamp`, exactly one of `text: {body, background, font}` or `attachment` (one pointer, below), optional `caption`, optional `link: {url}` (https only), optional `groupId` (as for `groupKey`) |
| `groupDisband` | `groupId` (as for `groupKey`), `timestamp` — both required; a sorted-key document (`groupId`, `kind`, `timestamp`, `v`), "Group state" below |
| `screenshotPolicy` | `blockScreenshotters` (boolean), `timestamp` — both required; a sorted-key document (`blockScreenshotters`, `kind`, `timestamp`, `v`), "Screenshot privacy" below |
| `screenshotLock` | `locked` (boolean), `timestamp` — both required; a sorted-key document (`kind`, `locked`, `timestamp`, `v`), "Screenshot privacy" below |

A `text` document also carries the optional boolean `blockScreenshotters` (MSGR-33.9-ANDROID), written **after** every
other optional field of the text and **only when `true`** ("Screenshot privacy" below). A present value that is not a
boolean reads as absent — it never makes the text Unsupported.

`story` (MSGR-23.2-ANDROID; iOS MSGR-23.3-IOS and desktop MSGR-23.4-DESKTOP read the same bytes) is sent under envelope
type **`story`** whatever libsignal's message type (a receiver reads either form by its bytes, as for `call`).
`timestamp` with the author's aci identifies the story. `text.background` is one of `#3E6B14`, `#1F5F8B`, `#6B3FA0`,
`#B4532A`, `#1C2226`, `#A8325E` (exactly these strings) and `text.font` one of `display`, `body`, `mono`; `attachment` is
ONE pointer object shaped like an `attachment` kind's list entry, kept as the pointer only (the viewer downloads it).
A document with both `text` and `attachment`, neither, a background or font outside its set, a non-https `link.url`, an
unsafe `groupId` or a mistyped present field is rejected as a whole — and, unlike other kinds, a receiver stores
NOTHING for it (no "Unsupported message" row): the envelope is acknowledged and dropped. A receiver keeps a story only
from an account with an accepted, unblocked direct conversation, or, when `groupId` is present, from an active member
of that group on record; it deletes it at `min(timestamp, received) + 24 h`. Nothing about a story is ever logged.

`profileKey` (MSGR-2.8-ANDROID; iOS MSGR-2.9-IOS reads and writes the same) is the sender's 32-byte profile key as
**standard padded base64** (44 characters), written **last**. A sender puts it in the first `text` or `attachment`
document it sends to each peer (and again on every retry until one is delivered). A reader ignores unknown keys, so an
older client still renders the message; a `profileKey` that is not valid base64 of exactly 32 bytes is **dropped** and
the message still reads normally (it never makes the document Unsupported).

`mentions` (MSGR-6.2-ANDROID; iOS MSGR-6.3-IOS reads and writes the same) is the array of ACIs a group text mentions,
in the order they were picked, written after `expireTimerSeconds` and before `profileKey`, and omitted when empty. The
body carries the display text (`@Ines …`); `mentions` is what a reader matches against its own ACI to show the chat
list's "@" badge and the `@you: ` preview. A `mentions` that is not an array of strings is dropped and the message still
reads.

`linkPreview` (MSGR-5.12-ANDROID; iOS MSGR-5.13-IOS reads and writes the same, and commits the identical shared
fixture `docs/link-preview-fixture.json`) is the preview the SENDER generated for one https link of the body, written
after `mentions` and before `profileKey` (so `profileKey` stays last), and omitted when there is none. It is an
object with, in order: `url` (required), optional `title`, optional `description`, optional `image` — an attachment
pointer exactly as below (same field order, base64 and lengths), the re-encoded JPEG thumbnail uploaded like any
attachment. Absent fields are omitted, never `null`.

- `url` starts with `https://` (any case) and is at most 2 048 characters; `title` is at most 200 and `description`
  at most 500 characters (UTF-16 units); both are plain text — a sender strips tags, decodes entities and collapses
  whitespace, and a reader renders them as text, never markup. `image` is a non-view-once `image/…` pointer whose
  `size` is at most 5 MiB (5 242 880).
- A reader keeps the preview only when `url` is **exactly** (same characters, same case) one of the links the body
  has by the MSGR-5.10 link rule; otherwise the preview is dropped and the text is stored as plain text.
- A preview that is not this shape — not an object, `url` missing, not https or too long, a mistyped or over-long
  optional field, an unreadable or non-image or view-once or oversized `image` — is **dropped** as a whole and the
  message still reads normally (it never makes the document Unsupported). Unknown keys inside it are ignored.
- The receiver NEVER fetches the linked site or any third-party image host: the card is drawn only from these fields,
  and the thumbnail is downloaded from the relay like any attachment (digest checked before decrypting). The sender
  fetches only after the user explicitly asked for a preview of that draft: https only, at most 3 redirects each
  re-checked (https, and no loopback, private, link-local or unspecified address), 10 s for the whole fetch, at most
  1 MiB of HTML and 5 MiB of image.
- `edit` carries no preview. Secure backups (below) do not archive previews: a restored text shows no card.

`reaction`, `edit` and `pin` (MSGR-5.6-ANDROID) name the message they act on by **`targetTimestamp`** — the target's
content timestamp, never a `timestamp` field of their own — plus, for `reaction` and `pin`, the target's author
`targetAuthorAci`. The actor is the envelope's sender. `edit` names no author: only the target's author may edit it,
within 24 h of its `sent_at`; a receiver drops any other edit, and drops a reaction or pin whose target it does not
hold. A reaction replaces the reactor's previous one on that message; `remove: true` deletes it (its `emoji` is the
one being removed). `emoji` is a non-empty string; `remove` and `unpin` are JSON booleans (a string or a number makes
the document Unsupported).

### Group attachments (MSGR-6.14-ANDROID; iOS MSGR-6.12-IOS owns the contract and the vector)

An `attachment` document that also carries `groupId` — the group's lowercase UUID — is a valid group fan-out document,
quoting msgr-ios's docs/content-schema.md "Group messages": "The sender uploads the sealed file ONCE, then
group-encrypts the document ONCE and sends it in ONE `PUT /groups/{id}/messages` with envelope type `ciphertext`,
exactly like a group text; every member gets the same pointer. A receiver group-decrypts it and stores it in that
group's conversation, its files pending and downloaded after the ack like a 1:1 attachment, only when the document's
`groupId` names the same group as the envelope's tag (one naming another group, or none, is ignored: only the guid is
recorded) and the sender is an active member (`admin` / `member`) of a group it holds — the same roster rule as a group
text, so a stranger, a pending joiner or a removed member writes nothing. Like a group text, it earns no 1:1 delivery
receipt." `groupId` is optional: a 1:1 attachment omits it and keeps its bytes (the attachment vectors below are
unchanged). One that is present but not one safe id string makes the document Unsupported, and an attachment WITH
`groupId` arriving 1:1 is Unsupported — it is never filed in a 1:1 conversation.

iOS writes this document with its keys **sorted** (`groupId` between `expireTimerSeconds` and `kind`, the pointer's keys
sorted too), so this codec writes an `attachment` carrying `groupId` in that sorted-key form, like the story reply
(below): the `attachment-group` vector is copied byte for byte from msgr-ios's "Group photo attachment" vector. The
optional caption `body` is read and written (iOS sends one); this build does not yet draw it under the photo. Group
sends carry no `profileKey`. (MSGR-31.19-ANDROID: the camera's review sends the typed caption as this `body`, to a 1:1
chat and to a group alike, for an ordinary attachment; MSGR-31.20-ANDROID: also for a camera view-once photo (one
image pointer with `viewOnce: true` plus the caption `body`; the receiver stores no body for it and draws none, so
nothing of the caption outlives the open on this client). A voice note's row body is its duration and is never
written as a caption, and an attachment with no caption writes no `body` key, so the vectors are unchanged.)

### Group sent sync (MSGR-3.22-ANDROID; iOS MSGR-6.19-IOS owns the contract, desktop MSGR-6.20-DESKTOP its own form)

A linked iOS or desktop device sends its own account's other devices a copy of every group text it sent, because those
devices never hold the group's sender key. Two producers, one meaning; Android READS both and never writes either to a
peer (it has no group sync of its own to send):

- **iOS**: a `sentSync` whose `groupId` (one safe id string, the group's lowercase UUID) replaces `destinationAci`,
  which is ABSENT; keys sorted. A reader that finds a valid `groupId` routes on it and ignores any `destinationAci`.
- **desktop**: kind `groupSentSync` with `groupId`, `timestamp` and `content`.
- Either one with a `groupId` that is present but not one safe id string, a missing `timestamp` or a `content` that is
  not an object is Unsupported as a whole — never re-read as a 1:1 copy. A nested `content` that this build cannot read
  is not read here at all: the copy is applied only when it is a `text`.

A receiver applies it ONLY from the own aci (a `sync` envelope): a copy of a `text` naming a group the receiver holds,
not left, with the own account an active member, is stored as ONE outgoing row, status sent, in THAT group's
conversation, never unread. A copy naming a group the receiver does not hold, or carrying any other document (an
attachment, a reaction), is acknowledged and stores NOTHING — no row, no placeholder group, no conversation. From any
other aci it is ignored. See the `sent-sync-group*` vectors.

More generally (a rule, not a kind): a document from the OWN aci that this build cannot read — another client's
account-state or linked-state kinds such as `readSync`, `deleteSync`, `blockSync`, `folderSync`, `privacySync`,
`snapshotRequest` — is acknowledged and stores nothing; it never becomes an "Unsupported message" row in Note to Self.
An unreadable document from any OTHER account is unchanged: one body-less Unsupported row in that account's conversation.

### Story replies and reactions (MSGR-23.5-ANDROID; iOS MSGR-23.6-IOS owns the send-side bytes)

Two optional fields on existing kinds, so an older client still reads the text / reaction. iOS is their single
send-side owner: the `story-reply` and `story-reaction` vectors below are copied byte for byte from msgr-ios's
docs/content-schema.md, and like every iOS document they are written with their keys **sorted** (ascending, at every
level). This codec therefore writes a document carrying either field in that sorted-key form — the one exception to
the field order above, the mirror of iOS adopting this file's order for `typing.groupId` and `story`; every other
document keeps its bytes. Readers are key-order tolerant.

- `text.storyContext` = `{"authorAci":"…","timestamp":<ms>}`, absent unless the text replies to a story: the story's
  author (a lowercase UUID) and its content timestamp. A present `storyContext` that is not that object, or whose
  `authorAci` is not a lowercase UUID or whose `timestamp` is not an integer, makes the text Unsupported.
- `reaction.story` = `true`, written only when true (every message reaction keeps its bytes; absent reads `false`):
  `targetTimestamp` / `targetAuthorAci` name a story instead of a message, and the document also carries the
  reaction's own send time `timestamp` (as iOS writes on every reaction). A mistyped `story` (or a story reaction's
  mistyped `timestamp`) makes the reaction Unsupported.

A reply or reaction is private to the author: the viewer sends exactly ONE 1:1 envelope to the author's aci — for a
group story too, never the group's sender-key path — and only on an explicit Send or React; viewing sends nothing. A
receiver keeps `storyContext` / `story` only when they name the receiver itself as the author: the reply shows
"Your story · <first line | Photo | Video>" ("Story no longer available" once the story is gone or expired) and the
reaction a "<Name> reacted <emoji> to your story" row, never a reactions-table entry; the sender's own copies read
"Story · <excerpt>" and "You reacted <emoji> to <Name>'s story". A reply naming another author is kept as a plain text;
a story reaction naming another author is dropped (no message row is its target).

`call` (MSGR-8.2-ANDROID) is 1:1 call signaling, sent under envelope type **`call`** whatever libsignal's message
type (a receiver decrypts a `call` envelope as a PreKeySignalMessage when its bytes parse as one, else as a
SignalMessage). `callId` is a non-empty string of at most 128 characters minted by the caller and repeated by every
message of that call. `offer` and `answer` carry the WebRTC session description in `sdp` (required and non-empty for
them) — including its DTLS fingerprint, which is why it only ever travels inside this Signal-encrypted document and
the relay cannot swap the media keys. `ice` carries one or more trickled `candidates` (required and non-empty for it;
each `sdpMid` string, `sdpMLineIndex` non-negative integer, `candidate` line), batched every 100 ms. `hangup` may say
why in `reason` (`timeout` after 60 s unanswered); `busy` answers an offer that arrives while a call is in progress.
`video` is a JSON boolean on every message. A call document is never stored: a receiver hands it to its call state
machine, and ignores it from an account it has no accepted conversation with.

`typing`'s optional `groupId` (MSGR-22.1-ANDROID; iOS MSGR-22.2-IOS and desktop MSGR-22.3-DESKTOP read and write
the same) names the group conversation the sender is typing in; a `typing` without it is a 1:1 signal, byte for byte
the document it always was. A group typing document is sent through the group send path (sender-key encrypted, PUT
/groups/{id}/messages) on the 1:1 composer's cadence: `started` at most once per 10 s while typing, `stopped` on send
or when the field empties. A receiver applies it to that group's entry only when it holds the group and the sender is
an active member — an unknown `groupId` changes nothing — and clears an entry on that member's `stopped`, on a message
from that member in that conversation, or 15 s after the member's last `started`. A `groupId` that is present but not
one safe id (the `groupKey` rule) makes the document Unsupported as a whole; it is never re-read as a 1:1 signal.

`nicknameSync` (MSGR-18.4-ANDROID; iOS MSGR-18.5-IOS reads and writes the same) is ACCOUNT STATE: the private
nickname this account gave the contact `peerAci`, changed at `timestamp`. Keys in exactly the order `v`, `kind`,
`timestamp`, `peerAci`, `nickname`; every field is required and none may be `null`. `peerAci` is a lowercase canonical
UUID. `nickname` is `""` when the nickname was removed, otherwise 1–32 user-perceived characters (extended grapheme
clusters, UAX #29) after trimming leading and trailing whitespace — a writer trims before writing, so a stored or synced
value never starts or ends with whitespace. A document missing a field, with a field of the wrong type or out of these
rules, is **Unsupported** as a whole. It travels ONLY as the top-level document (never inside a `sentSync`) of
envelopes of type **`sync`**, in one batch addressed to the account's own aci for every own device except the sender's
(a receiver decrypts a `sync` envelope as a PreKeySignalMessage when its bytes parse as one, else as a SignalMessage);
it is never sent to the peer. A receiver applies it only when the envelope's source is its own aci, and keeps the change
with the newest `timestamp` per `peerAci` — an equal or older one is ignored. A client that predates the kind reads it
as Unsupported, like any unknown kind. Nothing about it is ever logged.

An attachment pointer (MSGR-5.4-ANDROID; iOS MSGR-5.5-IOS reads and writes the same) is an object with, in order:
`attachmentId` (the server-minted id), `key`, `nonce`, `digest`, `size`, `contentType`, optional `fileName`, optional
`duration`, `viewOnce`, optional `width`, optional `height`.

- `key` (32 bytes), `nonce` (the 12-byte base nonce) and `digest` (the SHA-256 of the WHOLE ciphertext) are
  **standard base64 with `=` padding** (RFC 4648 §4, not URL-safe). A pointer whose decoded lengths are not exactly
  32 / 12 / 32, or that is not valid base64, makes the whole document Unsupported.
- `size` is the **plaintext** byte count (the ciphertext is `size + 16 × max(1, ceil(size / 1 048 576))` bytes).
- `duration` is in **milliseconds**. A voice note is `contentType` `audio/mp4` (AAC in MPEG-4) with a `duration`;
  there is no separate `voice` flag.
- `viewOnce` is always written (`true` or `false`); a view-once photo is ONE image pointer with `viewOnce: true`.
- `width` / `height` are pixels of an image, both positive integers.
- A GIF (MSGR-5.14-ANDROID) is an ordinary image pointer with `contentType` `image/gif`: its bytes are sent unchanged
  (not re-encoded), encrypted like every attachment, so the type exists only here, inside the encrypted document — no
  field or relay schema is GIF-specific. A receiver plays one of at most 16 MiB animated and shows a larger one, or
  one whose decrypted bytes do not decode as a GIF, the way it shows any other image or file.
- The key only ever travels inside this Signal-encrypted document.

### Attachment encryption (chunked AEAD)

The same contract in MSGR-5.4-ANDROID, MSGR-5.5-IOS, MSGR-9.2-ANDROID and MSGR-9.3-IOS
(`core/src/main/kotlin/app/msgr/core/attachments/AttachmentCipher.kt`):

1. AES-256-GCM with a 16-byte tag over **1 MiB (1 048 576-byte)** plaintext chunks, the last possibly shorter.
2. An **empty** input is ONE empty final chunk (16 bytes of output: just its tag).
3. A plaintext that is an **exact multiple of 1 MiB** ends on a full final chunk: there is **no** trailing empty
   chunk.
4. Chunk `i` (from 0) uses the 12-byte base nonce with its **last 4 bytes XORed with `i` as a big-endian uint32**.
5. AAD for chunk `i` is `i` as a big-endian uint32 followed by one byte: `0x01` on the final chunk, `0x00` otherwise.
   Reordering, dropping or truncating chunks therefore fails to open.
6. The output is each chunk's ciphertext followed by its tag, concatenated. The pointer's `digest` is the SHA-256 of
   that output; a reader checks it BEFORE decrypting anything.

Test vector: key = 32 bytes of `0x44`, base nonce = 12 bytes of `0x55`, plaintext = 1 048 676 bytes where byte `n` =
`n mod 251` → an output of **1 048 708** bytes whose SHA-256 is
`2692b291c6c5b0079c360ea89925b29d1f16a6d56a636b93fd013b72dc0ddefa` (AttachmentCipherTest checks it).

### Profile encryption

The profile contract (MSGR-2.8-ANDROID, reproduced by MSGR-2.9-IOS;
`core/src/main/kotlin/app/msgr/core/profile/ProfileCipher.kt`). The server stores and serves only these ciphertexts
(`PUT /v1/profile`, `GET /v1/profile/{aci}`, base64 on the wire); the profile key travels only in `profileKey` above.
The profile never contains a phone number.

1. The **profile key** is 32 random bytes, generated once per account at registration and kept in msgr.db.
2. Each field has its own key: `HKDF-SHA256(ikm = profile key, salt = none, info = UTF-8 "msgr-profile-v1:" + field,
   length 32)` — libsignal's `HKDF.deriveSecrets(profileKey, info, 32)` — with field = `name`, `about` or `avatar`.
3. A field's ciphertext is `0x01` (version) ‖ 12-byte random nonce ‖ AES-256-GCM ciphertext ‖ 16-byte tag.
4. AAD = UTF-8 field name ‖ `0x00` ‖ the owner's ACI in **lower case**, so a field cannot be replayed as another field
   or as another account's profile.
5. `name` and `about` are UTF-8 **zero-padded** to fixed buckets — **128** bytes for `name`, **512** for `about` — so
   the ciphertext length (157 / 541 bytes) never reveals the text length. Longer text, or text containing U+0000, is
   refused before any request. A reader strips trailing `0x00` bytes and requires valid UTF-8.
6. The avatar is the re-encoded JPEG (no location metadata), unpadded, in one GCM message; its ciphertext is at most
   **1 048 576** bytes (msgr-server `AVATAR_MAX_BYTES`), uploaded through `POST /v1/profile/avatar/upload-url`.
7. A wrong key, another owner, another field or a changed byte fails the tag: the reader shows the username or number
   fallback and stores nothing.

Test vector (ProfileCipherTest checks it): profile key = bytes `0x00 0x01 … 0x1f`, owner ACI
`2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f`, nonce = 12 bytes of `0x77`.

- Field keys: `name` `88f4861d8207fd4d28c0c89f615d7e43b22b8aa3beb91bac9a7626be8ee5ca73`, `about`
  `7e5e25e0b452abde6b51fe74d787392c05fd213d75e8c8abc9a54d5eb67e8504`, `avatar`
  `157b25146a807ffb75d67f3e66aa9b9b3728f2563cd42cc30ebdfc7bc69e7013`.
- `name` = "Rowan" → 157 bytes, SHA-256 `28ff3f4004c862703c8204e9e2152c577a7da3fc56a532417ca48c785039b69c`.
- `about` = "Coffee first." → 541 bytes, SHA-256 `6b6a2b193179f3d4666e66b3b4d0b5a65f8d677c06a8bc756a402accf55cf5b0`.
- `avatar` = bytes `ff d8 ff d9` → `01777777777777777777777777967274a5b7a97a9012c8132c22c75cb40e9615a7` (33 bytes).

#### Flags (MSGR-33.6-ANDROID; identical in MSGR-33.2-SERVER, MSGR-33.7-IOS and MSGR-33.8-DESKTOP)

One more profile field, `flagsCiphertext`, carries whether the account's **primary device** (deviceId 1) allows
screenshots (its Block screenshots setting off). `core/.../profile/ProfileFlags.kt` implements it; it is **not** a
`ProfileField` and does **not** follow the name/about/avatar derivation above.

1. Key: `HKDF-SHA256(ikm = profile key, salt = empty, info = UTF-8 "msgr-profile-v1/flags", length 32)` — note the
   `/`, not the `:` of the three fields above.
2. Plaintext: canonical JSON `{"screenshotsAllowed":true}` or `{"screenshotsAllowed":false}`, UTF-8, zero-padded to
   exactly **32** bytes.
3. Ciphertext: `0x01` ‖ 12-byte nonce ‖ AES-256-GCM ‖ 16-byte tag = **61** bytes, with **no AAD** (unlike the fields
   above), sent as standard padded base64 in `PUT /v1/profile`'s optional `flagsCiphertext`.
4. Only the primary device writes it — at launch and whenever its Block screenshots setting changes. A linked device
   never sends the key. The relay keeps the stored value when a `PUT /v1/profile` omits it, and `GET /v1/profile/{aci}`
   returns it only when stored.
5. A reader shows the warning dot only when the value opens (right key, right length, a canonical document) to
   `screenshotsAllowed: true`; absent, unreadable, tampered or `false` shows none.

Test vector (ProfileFlagsTest checks it): profile key = 32 bytes of `0x11`, nonce = 12 bytes of `0x22`.

- Field key: `b3e30dadc8f72c5589a137d39a1d243ad60abee4257c5179bdb19f353f787ee7`.
- `true`: `ASIiIiIiIiIiIiIiIvq9mvSpXiHLI6Efj/Mgg0XHAxicJJqc/FlBVBTpQKZfvZWg2BTkpVjr5jqzrQWpqw==`.
- `false`: `ASIiIiIiIiIiIiIiIvq9mvSpXiHLI6Efj/Mgg0XHAxicJJqO70BXTGnpQKZfCnFCtSrUh5mGHTmNTkTEtA==`.

### Group state (MSGR-6.2-ANDROID; iOS MSGR-6.3-IOS)

A group's name, description, avatar pointer and disappearing-message timer are never readable by the relay. They are
the **state JSON** — `{"name","description","avatarAttachmentId"?,"timerSeconds"}` in that order, canonical form as
above, `avatarAttachmentId` omitted when absent, `timerSeconds` 0 = off — sealed with **AES-256-GCM** under the
group's random 32-byte **group key** with a random 12-byte nonce, no AAD, as `nonce (12) ‖ ciphertext ‖ tag (16)`
(CryptoKit's `AES.GCM.SealedBox.combined`). The relay stores the result as `stateCiphertext`; a client refuses to send
one over **64 KiB** (65 536 bytes) before any request. Implementation: `core/.../groups/GroupStateCipher.kt`.

- The group key and the revision it was issued at travel only 1:1, inside a `groupKey` document, to each member.
  Removing a member replaces the key (the state is resealed) and the remaining members get the new one.
- Sender keys: each member device's libsignal sender key travels 1:1 in a `senderKeyDistribution` document. A group's
  first **distributionId** is its group id (the relay mints a UUID; both clients use `UUID(groupId)`); removing a member
  moves the remover — and each remaining member once it sees the roster without that member — to a fresh random UUID,
  so the removed member's sender keys open nothing new. The id travels inside every distribution and sender-key
  message, so a reader never derives it.
- Group messages are the padded content document `GroupCipher.encrypt`-ed once and posted with
  `PUT /groups/{id}/messages` as one envelope per member device, envelope type `ciphertext`; the relay tags each
  delivered copy with `groupId`.
- Disband (MSGR-33.13-ANDROID; the contract MSGR-33.1-SERVER, MSGR-33.3-ANDROID, MSGR-33.4-IOS and MSGR-33.5-DESKTOP
  share): an admin's `DELETE /v1/groups/{id}` → 204 deletes the group, roster and invite link, and from then on every
  group route answers 404 for that id. The admin's client then sends `groupDisband` 1:1 (envelope type `ciphertext`,
  `PUT /v1/messages/{aci}`) to every device of every member on its last-known roster but the sending device. It is
  written with its keys in ascending order — `{"groupId":…,"kind":"groupDisband","timestamp":…,"v":1}` — unlike the
  kinds above. A receiver never acts on the document alone: it calls `GET /v1/groups/{id}` and wipes the group only
  on **404**; on 200 or 403 it drops the document; with no answer (a network error) it asks again on the next connect.
  Any 404 from a route naming a group the client holds (`GET`/`PATCH /groups/{id}`, `POST /groups/{id}/invite-link`,
  `PUT /groups/{id}/messages`) wipes it the same way. A wipe deletes, in one database transaction, the conversation
  (its draft with it), every message, reaction, pin, edit and attachment row, the group key and the group's sender
  keys, then the attachment files and the conversation's notifications — leaving no system row. A `groupDisband`
  never creates or touches a 1:1 conversation, message request or notification; for a group the receiver does not
  hold it is ignored with no request. Nor is a request made (MSGR-11.230-ANDROID) when the sender is not an active
  member on the held group's roster, or while a disband for that group already waits for the next connect.

Vector (checked by `GroupStateCipherTest`): the state `{"name":"Tenants Union","description":"Building updates and
meeting notes","timerSeconds":2419200}` (98 bytes) under the key 32 × `0x55` with the nonce 12 × `0x66` seals to

```
666666666666666666666666449fd03318790b73e23d756bc6c68a110f61053b521a836445effa1743bd1664416d12fedb1d
b8e5658809a9dd8f3c5f3d99b53b959f8ba1cf796c9646a13ef7cad6f4cfaecff617d315fba63590233c0f1199dbf60a
189e17cf20b3335249af5d5b0afff32c61b6281ba14cedd537270643
```

### Screenshot privacy (MSGR-33.9-ANDROID; the contract MSGR-33.10-IOS, MSGR-33.11-DESKTOP and MSGR-33.16-IOS share)

Parts 1, 3, 5 and 6 of the screenshot-privacy contract, normative and identical in every client (part 4, the relay's
group flag, is MSGR-33.2-SERVER's `blockScreenshotters` on `GET`/`POST`/`PATCH /v1/groups`, admin only, 403 otherwise).

1. A device allows screenshots when its Block screenshots setting is off; a desktop allows them when the OS gives it no
   content protection (MSGR-33.12-DESKTOP).
3. Direct chat: the content document `{"blockScreenshotters":true,"kind":"screenshotPolicy","timestamp":<ms>,"v":1}`
   (or false) states the SENDER's requirement of the other person; it goes 1:1 to the peer's devices and as a sentSync
   to the sender's own other devices. A receiver keeps the newest by timestamp per chat and per direction; each person
   controls only their own requirement and can never clear the other's. While the requirement is on, every outgoing
   text in that chat also carries `"blockScreenshotters":true`, so a peer that lost its state relearns it; a text
   without the field never clears it. A screenshotPolicy never shows a notification; the only row it shows is part 6's
   system row. Vector: `{"blockScreenshotters":true,"kind":"screenshotPolicy","timestamp":1800000000000,"v":1}`.
5. Lock: a device that allows screenshots shows a locked chat when the peer's requirement is on (direct) or the group's
   flag is on, and renders no message content, preview or notification text for it until the device stops allowing
   screenshots.
6. Telling both people: (a) Direct chat: a screenshotPolicy that changes the stored requirement inserts one centred
   system row, styled like the disappearing-messages row: on the sender's own devices (including through sentSync) You
   required screenshot blocking or You stopped requiring screenshot blocking; on the peer's devices `<Name>` requires
   screenshot blocking or `<Name>` stopped requiring screenshot blocking. A stale or unchanged document, and a text
   that relearns the requirement, insert no row. (b) Group: when a fetched group's blockScreenshotters changes, insert
   Screenshot blocking is now required in this group or Screenshot blocking is no longer required in this group; the
   admin who changed it sees the You ... rows of (a) instead. (c) Lock feedback, direct chats only: whenever a device's
   lock state for a direct chat (part 5) differs from the last state it sent for that chat, including the first
   evaluation after install, it sends the content document
   `{"kind":"screenshotLock","locked":true,"timestamp":<ms>,"v":1}` (or false) 1:1 to the peer's devices, never as a
   sentSync and never in a group. A receiver keeps the newest by timestamp per sending device. While any of the peer's
   devices last reported locked: true, the chat shows a banner above the composer `<Name>` can't read this chat until
   they turn on Block screenshots. and sending still works. A screenshotLock never shows a message row or
   notification. Vector: `{"kind":"screenshotLock","locked":true,"timestamp":1800000000000,"v":1}`.

Byte rules: both documents are written with their keys in ascending order, like `groupDisband`; every field is required
and must be a JSON boolean (`blockScreenshotters`, `locked`) or integer (`timestamp`) — a missing or mistyped field makes
the document Unsupported, so nothing half-read is applied. A text's `blockScreenshotters` is written only when `true`,
after the text's other optional fields; a non-boolean value is read as absent. Both new kinds go under envelope type
`ciphertext`.

### Secure backups

The secure-backup contract (MSGR-9.2-ANDROID; identical in MSGR-9.1-SERVER and MSGR-9.3-IOS, so a backup made on
either client restores on the other; `core/src/main/kotlin/app/msgr/core/backup/`). The server never sees the key, an
archiveKey or any plaintext.

1. **Recovery key**: 40 random bytes written as 64 characters, 5 bits per character most-significant first, over the
   alphabet `abcdefghijkmnpqrstuvwxyz23456789` (index = value), displayed in 16 groups of 4. Input is
   case-insensitive and ignores spaces; anything else outside the alphabet is refused. The key material is the 40
   decoded bytes (`RecoveryKey`).
2. **Derivation** (`BackupKeys`): HKDF-SHA256 with an EMPTY salt over the 40 bytes (libsignal `HKDF.deriveSecrets`):
   `backupId` = 16 bytes, info `msgr-backup-id`; the auth private key = 32 bytes, info `msgr-backup-auth`, used as a
   libsignal private key (XEdDSA signatures; its public key is `0x05` ‖ the X25519 key, 33 bytes); `archiveKey` = 32
   bytes, info `msgr-backup-archive`. An attachment's media key = HKDF-SHA256 over `archiveKey`, info
   `msgr-backup-media:<attachmentId>`, 32 bytes.
3. **Signing** (`BackupAuth`): every request after `PUT /v1/backups/auth {publicKey}` carries `X-Backup-Id` (standard
   padded base64 of `backupId`), `X-Backup-Timestamp` (epoch ms) and `X-Backup-Signature` = base64 of the signature
   over UTF-8 `<METHOD>\n<path and query>\n<timestamp>\n<lowercase hex SHA-256 of the body bytes>`. The path is the one
   the server sees, **`/v1` included**; no body hashes the empty string. The server answers 401 to a bad signature or
   a timestamp more than 5 minutes off, and 404 to a fresh request naming no live backup. No device credential is
   ever sent to a backup route.
4. **Archive**: gzip of UTF-8 JSON lines, each ending in `\n`: first the header `{"v":1,"createdAt":<epoch ms>,
   "tier":"free|paid"}`, then the records below, fields in this order, optional fields OMITTED when absent (never
   `null`). Excluded: a message whose timer is under one day, every view-once message, system rows (timer changes,
   safety-number notices, unreadable documents); settings, sessions and pre-keys are never archived.
   - `{"t":"conversation","id","kind":"direct|group|self","peerAci"?,"groupId"?,"title","pinned","muted","timerSeconds"}`
     — a writer archives a **direct** conversation's `title` derived WITHOUT the device address-book name
     (MSGR-2.11-ANDROID: profile name, then username, then number, then `peerAci` — the address-book name never
     leaves the device); the restoring device prefers its own title for a contact it knows and otherwise keeps the
     archived one. A group or Note to Self `title` is archived as is. A reader accepts any string here.
   - `{"t":"message","conversationId","senderAci","timestamp","body"?,"quote"?,"status","expireTimerSeconds"?,
     "attachments"?}` — `quote` is the content document's `{timestamp, authorAci, text}`, `attachments` its pointer
     array; a quote whose original (same conversation, `timestamp` + `authorAci`) is not itself an archived message
     — excluded above, deleted or expired — keeps `timestamp` and `authorAci` with `"text":""`; a voice note carries no `body` (its pointer's `duration` is the length); `status` is
     `sending|sent|delivered|read|failed`.
   - `{"t":"reaction","conversationId","targetTimestamp","targetAuthorAci","authorAci","emoji"}`
   - `{"t":"pin","conversationId","targetTimestamp","targetAuthorAci"}` — pins in pin order, oldest first.
5. **Sealed object** (archive and media alike): the 12-byte random base nonce, then the chunked-AEAD ciphertext above
   under `archiveKey` (the archive) or the media key (a media copy). There is no separate digest: every chunk's tag is
   the check, so a flipped bit, a dropped chunk or another key fails before anything is imported.
6. **Tiers**: free = the archive only, at most **104 857 600** bytes of sealed object (refused on the device above
   that, before any request); its attachment pointers restore while the relay still holds the object (45 days). Paid =
   the archive plus each attachment's plaintext re-encrypted under its media key, uploaded once per attachmentId
   (`POST /v1/backups/media/upload-url {mediaId = attachmentId, contentLength}`).
7. **Restore**: signed `GET /v1/backups/info` → `archiveDownloadUrl` → open → parse → import every row in one
   transaction, into an empty store only, before the chat list is shown. Conversations keep their `id`; messages get
   fresh ids, their attachments `Pending` (downloaded on first open).

The vectors below are checked by `BackupSchemaVectorsTest`, which reads this file.

```text backup-vector=keys
key: aaas ea2e awda qcaj bifs 2diq b6ib cesv cskt nf22 depb yha7 d2ru aijc enuc kjth
material: 000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f2021222324252627
backupId: 1d35735be65c4f316e4f126dfde2c761
authPublicKey: 05c08c48368553212556fefa28c5fbf52b47d7c2a6f90fe80c55a1dd1699a5d206
archiveKey: 3e052c884616801865e10b43e26b18f2c32d3c4ee3fa1ef2b6a5b36de2089d7d
```

The canonical string of `GET /v1/backups/info` at 1760000000000 with no body (the MSGR-9.1-SERVER vector), one line
per `\n`:

```text backup-vector=canonical
GET
/v1/backups/info
1760000000000
e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
```

The archive lines (before gzip) of a header, a direct and a group conversation, a quoting message under a 1-week
timer, a photo message, a reaction and a pin:

```jsonl backup-vector=archive-lines
{"v":1,"createdAt":1760000000000,"tier":"free"}
{"t":"conversation","id":"c1","kind":"direct","peerAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","title":"Ana","pinned":true,"muted":false,"timerSeconds":604800}
{"t":"conversation","id":"g1","kind":"group","groupId":"g1","title":"Team","pinned":false,"muted":true,"timerSeconds":0}
{"t":"message","conversationId":"c1","senderAci":"7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d","timestamp":1700000120000,"body":"Yes, reading it now.","quote":{"timestamp":1700000000000,"authorAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","text":"Did the draft agreement come through?"},"status":"read","expireTimerSeconds":604800}
{"t":"message","conversationId":"g1","senderAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","timestamp":1700000000000,"status":"delivered","attachments":[{"attachmentId":"5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c","key":"ERERERERERERERERERERERERERERERERERERERERERE=","nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":48213,"contentType":"image/jpeg","viewOnce":false,"width":1600,"height":1200}]}
{"t":"reaction","conversationId":"c1","targetTimestamp":1700000120000,"targetAuthorAci":"7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d","authorAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","emoji":"👍"}
{"t":"pin","conversationId":"c1","targetTimestamp":1700000120000,"targetAuthorAci":"7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"}
```

## Padding

Before `SessionCipher.encrypt`, the UTF-8 bytes are padded with `0x00` up to the next multiple of **160** bytes:
`padded = ceil(len / 160) * 160`. A document whose length is already a multiple of 160 gets **no** padding. After
decryption, every trailing `0x00` byte is stripped before parsing (JSON text never ends in one). The padded hex form
of a vector is simply its UTF-8 bytes followed by the zero bytes, so its length is twice the padded length.

## Reading

A reader ignores keys it does not know. A document it cannot read — an unknown `kind`, a `v` other than 1,
malformed JSON, or a missing or mistyped required field — becomes an **"Unsupported message"** row; the envelope is
never dropped and reading never fails. The one exception is `story` (above): an unreadable story stores nothing.

## Vectors

Each fenced block is one vector: `bytes` is the length of the JSON in UTF-8, `padded` the length after padding.

### `text-quote`

A text that quotes an earlier message (`quote` after `body`). 211 bytes of JSON, padded to 320 bytes (109 zero bytes; 640 hex characters).

```json vector=text-quote bytes=211 padded=320
{"v":1,"kind":"text","timestamp":1700000120000,"body":"Yes, reading it now.","quote":{"timestamp":1700000000000,"authorAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","text":"Did the draft agreement come through?"}}
```

### `text-unicode-slash`

Raw UTF-8 for non-ASCII (é, an em dash, an emoji outside the BMP) and an unescaped `/`. 92 bytes of JSON, padded to 160 bytes (68 zero bytes; 320 hex characters).

```json vector=text-unicode-slash bytes=92 padded=160
{"v":1,"kind":"text","timestamp":1700000000000,"body":"Meet 6/7 at the café — 6 pm 🙂"}
```

### `text-escapes`

The only escapes: `\"`, `\\` and control characters (`\n` here). 89 bytes of JSON, padded to 160 bytes (71 zero bytes; 320 hex characters).

```json vector=text-escapes bytes=89 padded=160
{"v":1,"kind":"text","timestamp":1700000000000,"body":"She said \"ok\"\nthen left \\ é"}
```

### `text-timer`

A text sent in a chat with a 1-week timer (`expireTimerSeconds` last). 87 bytes of JSON, padded to 160 bytes (73 zero bytes; 320 hex characters).

```json vector=text-timer bytes=87 padded=160
{"v":1,"kind":"text","timestamp":1700000000000,"body":"hi","expireTimerSeconds":604800}
```

### `receipt-delivery`

A delivery receipt naming two messages. 85 bytes of JSON, padded to 160 bytes (75 zero bytes; 320 hex characters).

```json vector=receipt-delivery bytes=85 padded=160
{"v":1,"kind":"receipt","type":"delivery","timestamps":[1700000000000,1700000001000]}
```

### `receipt-read`

A read receipt naming one message. 67 bytes of JSON, padded to 160 bytes (93 zero bytes; 320 hex characters).

```json vector=receipt-read bytes=67 padded=160
{"v":1,"kind":"receipt","type":"read","timestamps":[1700000000000]}
```

### `typing-started`

Typing started. 68 bytes of JSON, padded to 160 bytes (92 zero bytes; 320 hex characters).

```json vector=typing-started bytes=68 padded=160
{"v":1,"kind":"typing","action":"started","timestamp":1700000000000}
```

### `typing-stopped`

Typing stopped. 68 bytes of JSON, padded to 160 bytes (92 zero bytes; 320 hex characters).

```json vector=typing-stopped bytes=68 padded=160
{"v":1,"kind":"typing","action":"stopped","timestamp":1700000002000}
```

### `typing-started-group`

Typing started in a group (MSGR-22.1-ANDROID): the optional `groupId` follows `timestamp`. 117 bytes of JSON, padded to 160 bytes (43 zero bytes; 320 hex characters).

```json vector=typing-started-group bytes=117 padded=160
{"v":1,"kind":"typing","action":"started","timestamp":1700000000000,"groupId":"5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"}
```

### `typing-stopped-group`

Typing stopped in the same group. 117 bytes of JSON, padded to 160 bytes (43 zero bytes; 320 hex characters).

```json vector=typing-stopped-group bytes=117 padded=160
{"v":1,"kind":"typing","action":"stopped","timestamp":1700000002000,"groupId":"5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"}
```

### `timer-update`

The chat's timer set to 1 week (0 would turn it off). 82 bytes of JSON, padded to 160 bytes (78 zero bytes; 320 hex characters).

```json vector=timer-update bytes=82 padded=160
{"v":1,"kind":"timerUpdate","timestamp":1700000000000,"expireTimerSeconds":604800}
```

### `sent-sync`

The sender's own copy of a text for its other devices: `content` is the original document, verbatim. 180 bytes of JSON, padded to 320 bytes (140 zero bytes; 640 hex characters).

```json vector=sent-sync bytes=180 padded=320
{"v":1,"kind":"sentSync","destinationAci":"7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d","timestamp":1700000000000,"content":{"v":1,"kind":"text","timestamp":1700000000000,"body":"there"}}
```

### `sent-sync-group`

The own copy of a text sent to a GROUP (MSGR-3.22-ANDROID; msgr-ios MSGR-6.19-IOS "Group sent sync"): `groupId` in place of `destinationAci`, which is ABSENT. This is the field order Android writes; 173 bytes of JSON, padded to 320 bytes (147 zero bytes; 640 hex characters).

```json vector=sent-sync-group bytes=173 padded=320
{"v":1,"kind":"sentSync","groupId":"5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e","timestamp":1700000000000,"content":{"v":1,"kind":"text","timestamp":1700000000000,"body":"there"}}
```

### `sent-sync-group-ios`

The same document as msgr-ios writes it (keys sorted). Read-only here: Android reads it as the `sent-sync-group` vector.

```json vector=sent-sync-group-ios decode=group-sent-sync
{"content":{"body":"there","kind":"text","timestamp":1700000000000,"v":1},"groupId":"5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e","kind":"sentSync","timestamp":1700000000000,"v":1}
```

### `sent-sync-group-desktop`

The same copy as msgr-desktop writes it (MSGR-6.20-DESKTOP): the kind is `groupSentSync`. Read-only here: Android reads it as the `sent-sync-group` vector.

```json vector=sent-sync-group-desktop decode=group-sent-sync
{"content":{"body":"there","kind":"text","timestamp":1700000000000,"v":1},"groupId":"5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e","kind":"groupSentSync","timestamp":1700000000000,"v":1}
```

### `text-exactly-160`

A document of exactly 160 bytes: it gets NO padding. 160 bytes of JSON, padded to 160 bytes (0 zero bytes; 320 hex characters).

```json vector=text-exactly-160 bytes=160 padded=160
{"v":1,"kind":"text","timestamp":1700000000000,"body":"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"}
```

### `attachment-photo`

One photo (re-encoded JPEG, so `contentType` is `image/jpeg`) with its dimensions; not view-once, no `fileName`. The
key, nonce and digest are fixed filler (`0x11`, `0x22`, `0x33` bytes), not real secrets. 345 bytes of JSON, padded to
480 bytes (135 zero bytes; 960 hex characters).

```json vector=attachment-photo bytes=345 padded=480
{"v":1,"kind":"attachment","timestamp":1700000000000,"attachments":[{"attachmentId":"5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c","key":"ERERERERERERERERERERERERERERERERERERERERERE=","nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":48213,"contentType":"image/jpeg","viewOnce":false,"width":1600,"height":1200}]}
```

### `attachment-voice`

A 3-second voice note (`audio/mp4` with `duration` in ms) in a chat with a 1-week timer (`expireTimerSeconds` after
`attachments`). 361 bytes of JSON, padded to 480 bytes (119 zero bytes; 960 hex characters).

```json vector=attachment-voice bytes=361 padded=480
{"v":1,"kind":"attachment","timestamp":1700000000000,"attachments":[{"attachmentId":"9d3c2b1a-0f4e-4d5c-8b7a-6e5f4d3c2b1a","key":"ERERERERERERERERERERERERERERERERERERERERERE=","nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":12288,"contentType":"audio/mp4","duration":3000,"viewOnce":false}],"expireTimerSeconds":604800}
```

### `text-profile-key`

A first message carrying the sender's profile key (MSGR-2.8-ANDROID; the key is fixed filler, 32 bytes of `0x44`), as
the last field. 119 bytes of JSON, padded to 160 bytes.

```json vector=text-profile-key bytes=119 padded=160
{"v":1,"kind":"text","timestamp":1700000000000,"body":"hi","profileKey":"REREREREREREREREREREREREREREREREREREREREREQ="}
```

### `attachment-profile-key`

The `attachment-photo` pointer as a first message in a chat with a 1-week timer: `profileKey` comes after
`expireTimerSeconds`. 433 bytes of JSON, padded to 480 bytes.

```json vector=attachment-profile-key bytes=433 padded=480
{"v":1,"kind":"attachment","timestamp":1700000000000,"attachments":[{"attachmentId":"5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c","key":"ERERERERERERERERERERERERERERERERERERERERERE=","nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":48213,"contentType":"image/jpeg","viewOnce":false,"width":1600,"height":1200}],"expireTimerSeconds":604800,"profileKey":"REREREREREREREREREREREREREREREREREREREREREQ="}
```

### `attachment-group`

MSGR-6.12-IOS's "Group photo attachment", copied byte for byte from msgr-ios's docs/content-schema.md (MSGR-6.14-ANDROID):
a 2048x1536 JPEG with the caption "Meeting notes" for the `group-key`-style group `0f7a2b8e-…-5d4c3b2a1f00`, in the
sorted-key form ("Group attachments" above; key 0x11, nonce 0x33, digest 0x22 filler). 418 bytes of JSON, padded to
480 bytes. Sent through the group send path only.

```json vector=attachment-group bytes=418 padded=480
{"attachments":[{"attachmentId":"0f8e2a64-5b3c-4d1e-9a7f-2c6b8d4e1a35","contentType":"image/jpeg","digest":"IiIiIiIiIiIiIiIiIiIiIiIiIiIiIiIiIiIiIiIiIiI=","height":1536,"key":"ERERERERERERERERERERERERERERERERERERERERERE=","nonce":"MzMzMzMzMzMzMzMz","size":412337,"viewOnce":false,"width":2048}],"body":"Meeting notes","groupId":"0f7a2b8e-6c1d-4f3a-9b2e-5d4c3b2a1f00","kind":"attachment","timestamp":1800000720000,"v":1}
```

### `text-mentions`

A group text mentioning one member (MSGR-6.2-ANDROID): `mentions` after `body` (and after `expireTimerSeconds` when
present, before `profileKey`). 141 bytes of JSON, padded to 160 bytes.

```json vector=text-mentions bytes=141 padded=160
{"v":1,"kind":"text","timestamp":1700000000000,"body":"@Ines can you bring the minutes?","mentions":["7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"]}
```

### `text-link-preview`

A text with a full link preview (MSGR-5.12-ANDROID): `linkPreview` after `body` with `url`, `title`, `description`
and the thumbnail pointer `image` (fixed filler key, nonce and digest, a 600 × 315 JPEG). 492 bytes of JSON, padded to
640 bytes.

```json vector=text-link-preview bytes=492 padded=640
{"v":1,"kind":"text","timestamp":1700000000000,"body":"Agenda: https://example.com/agenda","linkPreview":{"url":"https://example.com/agenda","title":"Tenants meeting agenda","description":"Items for Thursday","image":{"attachmentId":"3c2b1a0f-4e5d-4c6b-8a7f-6e5d4c3b2a19","key":"ERERERERERERERERERERERERERERERERERERERERERE=","nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":18432,"contentType":"image/jpeg","viewOnce":false,"width":600,"height":315}}}
```

### `text-link-preview-title-only`

A preview with a title and nothing else (no description, no image). 138 bytes of JSON, padded to 160 bytes.

```json vector=text-link-preview-title-only bytes=138 padded=160
{"v":1,"kind":"text","timestamp":1700000000000,"body":"https://example.org","linkPreview":{"url":"https://example.org","title":"Example"}}
```

### `text-link-preview-profile-key`

A preview naming only its url, in a first message: `profileKey` still comes last, after `linkPreview`. 180 bytes of
JSON, padded to 320 bytes.

```json vector=text-link-preview-profile-key bytes=180 padded=320
{"v":1,"kind":"text","timestamp":1700000000000,"body":"https://example.org","linkPreview":{"url":"https://example.org"},"profileKey":"REREREREREREREREREREREREREREREREREREREREREQ="}
```

### `group-key`

A group key (fixed filler, 32 bytes of `0x55`) at revision 3. 140 bytes of JSON, padded to 160 bytes.

```json vector=group-key bytes=140 padded=160
{"v":1,"kind":"groupKey","groupId":"5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e","key":"VVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVU=","revision":3}
```

### `sender-key-distribution`

A sender-key distribution (the message bytes are fixed filler, 48 bytes of `0x77`; a real one is libsignal's
serialized SenderKeyDistributionMessage). 176 bytes of JSON, padded to 320 bytes.

```json vector=sender-key-distribution bytes=176 padded=320
{"v":1,"kind":"senderKeyDistribution","groupId":"5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e","distributionMessage":"d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3d3"}
```

### `group-disband`

MSGR-33.13-ANDROID: group `00000000-0000-4000-8000-0000000000aa` disbanded at 1800000000000, in the disband
contract's sorted-key form (`groupId`, `kind`, `timestamp`, `v`). 104 bytes of JSON, padded to 160 bytes.

```json vector=group-disband bytes=104 padded=160
{"groupId":"00000000-0000-4000-8000-0000000000aa","kind":"groupDisband","timestamp":1800000000000,"v":1}
```

### `screenshot-policy`

MSGR-33.9-ANDROID: the sender requires the peer to block screenshots, in the sorted-key form. 86 bytes of JSON, padded
to 160 bytes.

```json vector=screenshot-policy bytes=86 padded=160
{"blockScreenshotters":true,"kind":"screenshotPolicy","timestamp":1800000000000,"v":1}
```

### `screenshot-policy-off`

The same document stopping the requirement. 87 bytes of JSON, padded to 160 bytes.

```json vector=screenshot-policy-off bytes=87 padded=160
{"blockScreenshotters":false,"kind":"screenshotPolicy","timestamp":1800000000000,"v":1}
```

### `screenshot-lock`

This device allows screenshots in a chat that requires blocking them. 71 bytes of JSON, padded to 160 bytes.

```json vector=screenshot-lock bytes=71 padded=160
{"kind":"screenshotLock","locked":true,"timestamp":1800000000000,"v":1}
```

### `text-block-screenshotters`

A text sent while the sender's requirement is on: `blockScreenshotters` after the body, written only when `true`.
86 bytes of JSON, padded to 160 bytes.

```json vector=text-block-screenshotters bytes=86 padded=160
{"v":1,"kind":"text","timestamp":1700000000000,"body":"hi","blockScreenshotters":true}
```

### `reaction`

A 👍 on the message `2a1f6c0e-…` sent at 1700000000000 (`targetTimestamp`, then `targetAuthorAci`, `emoji`,
`remove`). 144 bytes of JSON, padded to 160 bytes (16 zero bytes; 320 hex characters).

```json vector=reaction bytes=144 padded=160
{"v":1,"kind":"reaction","targetTimestamp":1700000000000,"targetAuthorAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","emoji":"👍","remove":false}
```

### `reaction-remove`

Removing the reactor's ❤ (U+2764, three UTF-8 bytes) from the same message. 142 bytes of JSON, padded to 160 bytes
(18 zero bytes; 320 hex characters).

```json vector=reaction-remove bytes=142 padded=160
{"v":1,"kind":"reaction","targetTimestamp":1700000000000,"targetAuthorAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","emoji":"❤","remove":true}
```

### `edit`

The sender's own message sent at 1700000000000, re-worded. 82 bytes of JSON, padded to 160 bytes (78 zero bytes;
320 hex characters).

```json vector=edit bytes=82 padded=160
{"v":1,"kind":"edit","targetTimestamp":1700000000000,"body":"Meet at 6 pm, not 5"}
```

### `pin`

Pinning the message `2a1f6c0e-…` sent at 1700000000000. 123 bytes of JSON, padded to 160 bytes (37 zero bytes; 320
hex characters).

```json vector=pin bytes=123 padded=160
{"v":1,"kind":"pin","targetTimestamp":1700000000000,"targetAuthorAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","unpin":false}
```

### `pin-unpin`

Unpinning the same message. 122 bytes of JSON, padded to 160 bytes (38 zero bytes; 320 hex characters).

```json vector=pin-unpin bytes=122 padded=160
{"v":1,"kind":"pin","targetTimestamp":1700000000000,"targetAuthorAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","unpin":true}
```

### `call-offer`

A video call's offer (MSGR-8.2-ANDROID): `sdp` after `type`, `video` after it. The SDP is a short filler with a
filler DTLS fingerprint; its CRLF line ends are the `\r\n` escapes. 193 bytes of JSON, padded to 320 bytes (127 zero
bytes; 640 hex characters).

```json vector=call-offer bytes=193 padded=320
{"v":1,"kind":"call","callId":"9b1c2d3e-4f50-4a61-8b72-c3d4e5f60718","type":"offer","sdp":"v=0\r\no=- 4611731400430051336 2 IN IP4 127.0.0.1\r\na=fingerprint:sha-256 AB:CD:EF\r\n","video":true}
```

### `call-ice`

One trickled relay candidate for the same call (`candidates` after `type`). 257 bytes of JSON, padded to 320 bytes
(63 zero bytes; 640 hex characters).

```json vector=call-ice bytes=257 padded=320
{"v":1,"kind":"call","callId":"9b1c2d3e-4f50-4a61-8b72-c3d4e5f60718","type":"ice","candidates":[{"sdpMid":"0","sdpMLineIndex":0,"candidate":"candidate:842163049 1 udp 1677729535 192.0.2.10 61665 typ relay raddr 0.0.0.0 rport 0 generation 0"}],"video":false}
```

### `call-hangup`

The caller gives up after 60 s unanswered (`reason` last). 118 bytes of JSON, padded to 160 bytes (42 zero bytes;
320 hex characters).

```json vector=call-hangup bytes=118 padded=160
{"v":1,"kind":"call","callId":"9b1c2d3e-4f50-4a61-8b72-c3d4e5f60718","type":"hangup","video":false,"reason":"timeout"}
```

### `nickname-sync-set`

The nickname "Mars" set for a contact (MSGR-18.4-ANDROID; the ticket's `set` vector). 122 bytes of JSON, padded to
160 bytes (38 zero bytes; 320 hex characters).

```json vector=nickname-sync-set bytes=122 padded=160
{"v":1,"kind":"nicknameSync","timestamp":1767225600000,"peerAci":"0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60","nickname":"Mars"}
```

### `nickname-sync-remove`

The same contact's nickname removed a minute later (the ticket's `remove` vector): `nickname` is `""`, never omitted.
118 bytes of JSON, padded to 160 bytes (42 zero bytes; 320 hex characters).

```json vector=nickname-sync-remove bytes=118 padded=160
{"v":1,"kind":"nicknameSync","timestamp":1767225660000,"peerAci":"0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60","nickname":""}
```

### `story-text`

A text story (MSGR-23.2-ANDROID; iOS MSGR-23.3-IOS and desktop MSGR-23.4-DESKTOP commit the same bytes) with a
caption and a link, no group. 189 bytes of JSON, padded to 320 bytes (131 zero bytes; 640 hex characters).

```json vector=story-text bytes=189 padded=320
{"v":1,"kind":"story","timestamp":1767225600000,"text":{"body":"Rally at noon","background":"#3E6B14","font":"display"},"caption":"See you there","link":{"url":"https://example.org/rally"}}
```

### `story-photo-group`

A group photo story: the `attachment` object is one pointer, exactly as an `attachment` kind's list entry (filler key,
nonce and digest as in `attachment-photo`), then `caption`, then `groupId`. 406 bytes of JSON, padded to 480 bytes
(74 zero bytes; 960 hex characters).

```json vector=story-photo-group bytes=406 padded=480
{"v":1,"kind":"story","timestamp":1767225600000,"attachment":{"attachmentId":"5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c","key":"ERERERERERERERERERERERERERERERERERERERERERE=","nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":48213,"contentType":"image/jpeg","viewOnce":false,"width":1080,"height":1920},"caption":"Tonight","groupId":"5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"}
```

### `story-reply`

A reply to Mara's story from the viewer (MSGR-23.5-ANDROID), copied byte for byte from msgr-ios's `story-reply`
(MSGR-23.6-IOS, the send-side owner), so its keys are sorted — `body`, `kind`, `storyContext {authorAci, timestamp}`,
`timestamp`, `v`. 162 bytes of JSON, padded to 320 bytes (158 zero bytes; 640 hex characters).

```json vector=story-reply bytes=162 padded=320
{"body":"Count me in","kind":"text","storyContext":{"authorAci":"00000000-0000-4000-8000-000000000011","timestamp":1767303000000},"timestamp":1767312000000,"v":1}
```

### `story-reaction`

A ❤️ (U+2764 U+FE0F, six UTF-8 bytes) on the same story, copied byte for byte from msgr-ios's `story-reaction`: sorted
keys, `story: true` and the reaction's own `timestamp`. 185 bytes of JSON, padded to 320 bytes (135 zero bytes; 640 hex
characters).

```json vector=story-reaction bytes=185 padded=320
{"emoji":"❤️","kind":"reaction","remove":false,"story":true,"targetAuthorAci":"00000000-0000-4000-8000-000000000011","targetTimestamp":1767303000000,"timestamp":1767312001000,"v":1}
```

## Decode-only vectors

These must read as **Unsupported** (with the `kind` shown, or none), never as an error.

### `unknown-kind`

A kind this build does not know (a later ticket's, or another client's).

```json vector=unknown-kind decode=unsupported kind=hologram
{"v":1,"kind":"hologram","timestamp":1700000000000}
```

### `future-version`

A later document version, even of a known kind.

```json vector=future-version decode=unsupported kind=text
{"v":2,"kind":"text","timestamp":1700000000000,"body":"hi"}
```

### `missing-body`

A text without its required `body`.

```json vector=missing-body decode=unsupported kind=text
{"v":1,"kind":"text","timestamp":1700000000000}
```

### `reaction-without-target-timestamp`

A reaction that names its target by `timestamp` instead of `targetTimestamp` (MSGR-5.6-ANDROID): not a reaction this
build can apply.

```json vector=reaction-without-target-timestamp decode=unsupported kind=reaction
{"v":1,"kind":"reaction","timestamp":1700000000000,"targetAuthorAci":"2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f","emoji":"👍","remove":false}
```

### `call-offer-without-sdp`

An offer with no session description (MSGR-8.2-ANDROID): nothing a callee could answer.

```json vector=call-offer-without-sdp decode=unsupported kind=call
{"v":1,"kind":"call","callId":"9b1c2d3e-4f50-4a61-8b72-c3d4e5f60718","type":"offer","video":true}
```

### `nickname-sync-without-nickname`

A nicknameSync with no `nickname` (MSGR-18.4-ANDROID): every field is required, so it is rejected — never read as a
removal.

```json vector=nickname-sync-without-nickname decode=unsupported kind=nicknameSync
{"v":1,"kind":"nicknameSync","timestamp":1767225600000,"peerAci":"0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"}
```

### `story-text-and-attachment`

A story carrying BOTH `text` and `attachment` (MSGR-23.2-ANDROID): the spec says exactly one, so it is rejected as a
whole — and a receiver stores nothing for it (no story, no "Unsupported message" row).

```json vector=story-text-and-attachment decode=unsupported kind=story
{"v":1,"kind":"story","timestamp":1767225600000,"text":{"body":"x","background":"#3E6B14","font":"body"},"attachment":{"attachmentId":"5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c","key":"ERERERERERERERERERERERERERERERERERERERERERE=","nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":48213,"contentType":"image/jpeg","viewOnce":false}}
```

### `story-http-link`

A story whose `link.url` is not https (MSGR-23.2-ANDROID): rejected as a whole, never stored without its link.

```json vector=story-http-link decode=unsupported kind=story
{"v":1,"kind":"story","timestamp":1767225600000,"text":{"body":"x","background":"#3E6B14","font":"body"},"link":{"url":"http://example.org"}}
```

### `screenshot-policy-without-flag`

A screenshotPolicy with no `blockScreenshotters` (MSGR-33.9-ANDROID): every field is required, so it is rejected —
never read as a requirement being cleared.

```json vector=screenshot-policy-without-flag decode=unsupported kind=screenshotPolicy
{"kind":"screenshotPolicy","timestamp":1800000000000,"v":1}
```

### `screenshot-policy-non-boolean`

A screenshotPolicy whose `blockScreenshotters` is the string "true": rejected as a whole.

```json vector=screenshot-policy-non-boolean decode=unsupported kind=screenshotPolicy
{"blockScreenshotters":"true","kind":"screenshotPolicy","timestamp":1800000000000,"v":1}
```

### `screenshot-lock-without-locked`

A screenshotLock with no `locked`: rejected as a whole, never read as an unlock.

```json vector=screenshot-lock-without-locked decode=unsupported kind=screenshotLock
{"kind":"screenshotLock","timestamp":1800000000000,"v":1}
```

## Decode-to-text vectors

These must read as the readable `text` shown — never Unsupported — though they are not canonical (re-encoding them
gives other bytes).

### `text-link-preview-unknown-keys`

A preview carrying a key this build does not know, in a document carrying another (MSGR-5.12-ANDROID): both are
ignored and the preview reads as `url` + `title`.

```json vector=text-link-preview-unknown-keys decode=text
{"v":1,"kind":"text","timestamp":1700000000000,"body":"https://example.org","linkPreview":{"url":"https://example.org","title":"Example","siteName":"Example Org"},"futureField":1}
```

### `text-block-screenshotters-non-boolean`

A text whose `blockScreenshotters` is the string "yes" (MSGR-33.9-ANDROID): the field reads as absent and the text
still reads — a bad field never hides a message.

```json vector=text-block-screenshotters-non-boolean decode=text
{"v":1,"kind":"text","timestamp":1700000000000,"body":"hi","blockScreenshotters":"yes"}
```

### `text-link-preview-invalid`

A preview whose `url` is not https and whose `title` is a number: the preview is dropped, the text reads.

```json vector=text-link-preview-invalid decode=text
{"v":1,"kind":"text","timestamp":1700000000000,"body":"see https://example.org","linkPreview":{"url":"http://example.org","title":7}}
```
