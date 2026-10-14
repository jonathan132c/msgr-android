# Safety number contract (v2)

A safety number is what two msgr users compare to know that nobody sits between them (MSGR-2.6-ANDROID; iOS:
MSGR-2.7-IOS). Both platforms must show the SAME 60 digits for the same two accounts, and each must accept the
other's QR code, so this file is the contract: every vector below is checked by
`core/src/test/kotlin/app/msgr/core/safety/SafetyNumberVectorsTest.kt`, which reads THIS file, and iOS checks the
same vectors in its repo.

Implementation: `core/src/main/kotlin/app/msgr/core/safety/SafetyNumbers.kt`, a thin wrapper over libsignal's
`NumericFingerprintGenerator` (no crypto of msgr's own).

## Parameters

| parameter | value |
| --- | --- |
| generator | libsignal `NumericFingerprintGenerator` (iterated SHA-512 over the identity key and stable identifier) |
| iterations | `5200` |
| fingerprint version | `2` |
| stable identifier | the account's ACI as its **16 raw UUID bytes**, big-endian (libsignal `ServiceId.Aci` binary form) — NOT the UTF-8 string |
| identity key | the 33-byte serialized libsignal `IdentityKey` (`0x05` type byte + 32-byte Curve25519 public key) |
| displayed digits | 60 decimal digits, shown as 12 groups of 5 (3 rows of 4) in JetBrains Mono |
| QR payload | the scannable fingerprint's serialized protobuf bytes, encoded as **standard Base64 text** (RFC 4648, with padding) |

The QR code holds Base64 TEXT rather than raw bytes because barcode readers (ML Kit on Android, AVFoundation on
iOS) hand back reliable text for a byte-mode code only when it is valid text. A scanner decodes the Base64 and calls
libsignal's `ScannableFingerprint.compareTo` with the bytes: equal fingerprints are a match, different ones a
mismatch, and anything that does not decode or parse (or another fingerprint version) is "unreadable", shown as a
mismatch. Scanning your OWN code is a mismatch by design: libsignal compares your local half with their remote half.

## Vectors

Each fenced block is one vector, one `key=value` per line. Keys are hex; `digits` is the displayable text;
`qrPayload` is the Base64 the QR code carries when the LOCAL side shows its code. The two blocks are the same pair of
accounts seen from each side: `digits` must be equal in both, and each side's `qrPayload` must compare as a match
against the other side's number.

```text vector=alice-to-bob
localAci=2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f
localIdentityKey=0507a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c
remoteAci=7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d
remoteIdentityKey=05493e82fc74464a59268817623d2053c5eb8e2cc4a988b4fee179ec6b010d531d
digits=091465175186877176892168344092407970500743791407188329973815
qrPayload=CAISIgog096nWroN2yKV50jXi3edlx53nxmye8J60ysudv6clMgaIgogGC3wVz3eXHl7TxnYx6BvMZbCtu4aMzbdQ+nVpYJ3z+Y=
```

```text vector=bob-to-alice
localAci=7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d
localIdentityKey=05493e82fc74464a59268817623d2053c5eb8e2cc4a988b4fee179ec6b010d531d
remoteAci=2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f
remoteIdentityKey=0507a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c
digits=091465175186877176892168344092407970500743791407188329973815
qrPayload=CAISIgogGC3wVz3eXHl7TxnYx6BvMZbCtu4aMzbdQ+nVpYJ3z+YaIgog096nWroN2yKV50jXi3edlx53nxmye8J60ysudv6clMg=
```

Displayed: `09146 51751 86877 17689 / 21683 44092 40797 05007 / 43791 40718 83299 73815`.
