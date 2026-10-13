# Content document schema (v1)

The content document is what two msgr clients put INSIDE the libsignal ciphertext (MSGR-3.6-ANDROID; the wire
contract's "Content document" section). Android and iOS must produce the SAME bytes for the same content, so this
file is the byte-level contract: every vector below is checked by `core/src/test/kotlin/app/msgr/core/content/
ContentSchemaVectorsTest.kt`, which reads THIS file, and iOS (MSGR-4.6-IOS) checks the same vectors in its repo.

Implementation: `core/src/main/kotlin/app/msgr/core/content/` (`Content`, `ContentCodec`, `AttachmentJson`).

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
| `text` | `timestamp`, `body`, optional `quote: {timestamp, authorAci, text}`, optional `expireTimerSeconds` |
| `receipt` | `type` (`"delivery"` or `"read"`), `timestamps` (array of ms) |
| `typing` | `action` (`"started"` or `"stopped"`), `timestamp` |
| `timerUpdate` | `timestamp`, `expireTimerSeconds` (0 = off) |
| `sentSync` | `destinationAci`, `timestamp`, `content` (the original document, verbatim, as a nested object) |
| `attachment` | `timestamp`, `attachments` (non-empty array of pointers, below), optional `expireTimerSeconds` |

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

## Padding

Before `SessionCipher.encrypt`, the UTF-8 bytes are padded with `0x00` up to the next multiple of **160** bytes:
`padded = ceil(len / 160) * 160`. A document whose length is already a multiple of 160 gets **no** padding. After
decryption, every trailing `0x00` byte is stripped before parsing (JSON text never ends in one). The padded hex form
of a vector is simply its UTF-8 bytes followed by the zero bytes, so its length is twice the padded length.

## Reading

A reader ignores keys it does not know. A document it cannot read — an unknown `kind`, a `v` other than 1,
malformed JSON, or a missing or mistyped required field — becomes an **"Unsupported message"** row; the envelope is
never dropped and reading never fails.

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
