# Content document schema (v1)

The content document is what two msgr clients put INSIDE the libsignal ciphertext (MSGR-3.6-ANDROID; the wire
contract's "Content document" section). Android and iOS must produce the SAME bytes for the same content, so this
file is the byte-level contract: every vector below is checked by `core/src/test/kotlin/app/msgr/core/content/
ContentSchemaVectorsTest.kt`, which reads THIS file, and iOS (MSGR-4.6-IOS) checks the same vectors in its repo.

Implementation: `core/src/main/kotlin/app/msgr/core/content/` (`Content`, `ContentCodec`).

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
