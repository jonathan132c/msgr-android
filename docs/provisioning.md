# Device-linking contract (provisioning envelope)

How a phone hands a new device (a tablet or desktop) the account's identity key pair and profile key without the relay
ever seeing either (MSGR-7.2-ANDROID; identical in MSGR-7.3-IOS; the new-device side, MSGR-10.1-XREPO, opens exactly
this; the relay routes are MSGR-7.1-SERVER's). This file is the contract: the vector below is checked by
`core/src/test/kotlin/app/msgr/core/devices/ProvisioningVectorsTest.kt`, which reads THIS file.

Implementation: `core/src/main/kotlin/app/msgr/core/devices/` — `ProvisioningQr` (the QR grammar),
`ProvisioningEnvelope` (plaintext, seal, open), `DeviceLinker` (link code, then provisioning), `DevicesClient` (the
routes). All cryptography is library code: libsignal's X25519 agreement and HKDF, javax.crypto's AES-GCM.

## The flow

1. The new device opens the unauthenticated provisioning socket (`/v1/provisioning/address`), receives its
   provisioning address, generates a libsignal key pair and shows the QR below.
2. The phone (Privacy → Linked devices → Link a device) scans it, shows a confirm screen under FLAG_SECURE, and on
   "Link this device" calls `POST /v1/devices/link-code` → `{"linkCode": "..."}`. A `409` means the account already
   has five devices: "You already have 5 devices", and nothing is provisioned.
3. The phone seals the envelope below to the scanned key and sends it with `PUT /v1/provisioning/{address}` (`204`; a
   `404` means the socket is gone — the new device must show a fresh code).
4. The new device opens the envelope and finishes with `PUT /v1/devices/link` using the link code, becoming device 2–5
   with its own password and registration id.

## QR grammar

```
msgr://link?address=<provisioning address>&key=<unpadded base64url of the new device's 33-byte public key>
```

- Scheme exactly `msgr`, host exactly `link`, no path; parameters in any order, each exactly once; unknown parameters
  are ignored.
- `address`: one URL path segment, `[A-Za-z0-9_-]{1,128}` (msgr-server mints 22 base64url characters).
- `key`: RFC 4648 §5 base64url WITHOUT padding of 33 bytes: `0x05` followed by the 32-byte X25519 public key.
- The phone refuses another scheme or host, a missing or repeated parameter, a key that is not 33 bytes or does not
  start with `0x05`, and a key libsignal refuses.

## Envelope

| step | value |
| --- | --- |
| ephemeral key | a fresh libsignal key pair per link (`ECKeyPair.generate()`) |
| agreement | X25519(ephemeral private, scanned public) — `ECPrivateKey.calculateAgreement` |
| key | HKDF-SHA256(agreement, salt = empty, info = UTF-8 `msgr-provisioning`) → 32 bytes (libsignal `HKDF`) |
| cipher | AES-256-GCM, 12-byte random nonce, no AAD, 16-byte tag appended to the ciphertext |

Plaintext — UTF-8 JSON, keys in exactly this order, no whitespace, `/` unescaped:

```
{"v":1,"aci":"<account aci>","identityKeyPair":"<base64 of IdentityKeyPair.serialize()>","linkCode":"<code>","profileKey":"<base64 of 32 bytes>"}
```

`profileKey` is omitted when the phone has none. The phone number is never in it. Base64 is RFC 4648 §4, padded.

`PUT /v1/provisioning/{address}` body, at most 16 KiB (16 384 bytes):

```
{"ephemeralPublicKey":"<base64 of 33 bytes>","nonce":"<base64 of 12 bytes>","ciphertext":"<base64 of ciphertext || tag>"}
```

## Handling the identity key pair

This is the one deliberate exception to "identity keys live only in Keystore-backed storage": the key pair is read
from msgr.db's protocol store for the length of one link, held in memory only, sealed to the scanned key before
anything is sent, and never written anywhere else or passed to the Logger (every value type redacts its toString).

## Vector

One fenced block, one `key=value` per line. Keys and the agreement are hex; `nonce` is hex; `plaintext` is the exact
UTF-8 text; `ciphertext` is the base64 of ciphertext || tag.

```text vector=contract
newDevicePrivateKey=1111111111111111111111111111111111111111111111111111111111111111
newDevicePublicKey=057b4e909bbe7ffe44c465a220037d608ee35897d31ef972f07f74892cb0f73f13
ephemeralPrivateKey=2222222222222222222222222222222222222222222222222222222222222222
ephemeralPublicKey=050faa684ed28867b97f4a6a2dee5df8ce974e76b7018e3f22a1c4cf2678570f20
agreement=9e004098efc091d4ec2663b4e9f5cfd4d7064571690b4bea97ab146ab9f35056
derivedKey=08489c751487ad0ec94ad835023fc2b829745f33b873744b608a2f386b52074d
nonce=333333333333333333333333
plaintext={"v":1,"aci":"00000000-0000-4000-8000-000000000001","identityKeyPair":"AA==","linkCode":"L"}
ciphertext=TFiOLI2U4YlKXN4bv5rD44oJNdIdDlk0KtplAE8iwJRkWVOBPjbNojHw2P5B0mQzpj9rno9k6oFDps+R61t7qMOpP4mdcqgzbFmviXkIkzO+FS9+isNvb2WpL7BE5ytwQsUBCkULV7Xl3r87
```

## Multi-device sending

Once a device is linked, every text, reaction, edit, pin and timer update the phone sends is also sent to the
account's own aci (`PUT /v1/messages/{ownAci}`, one envelope per own device except the sender, with MSGR-3.6's 409/410
repair-and-retry-once), wrapped as a `sentSync` content document — see `docs/content-schema.md`:

```
{"v":1,"kind":"sentSync","destinationAci":"<peer>","timestamp":<ms>,"content":<the original document>}
```

Receipts, typing and sentSyncs themselves are never wrapped. Incoming envelopes are already fanned out per device by
the server.
