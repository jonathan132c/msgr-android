package app.msgr.core.devices

import app.msgr.core.profile.ProfileKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import java.util.Base64

/**
 * The provisioning envelope (MSGR-7.2-ANDROID AC2): the ticket's contract vector reproduced byte for byte with the
 * ephemeral key and nonce injected, and a random-key round trip the test opens with the new device's private key — the
 * identity key pair and link code come back, the private key bytes never appear in the ciphertext, and the whole body
 * stays under 16 KiB.
 */
class ProvisioningEnvelopeTest {
    private fun pair(seed: Int): ECKeyPair {
        val secret = ECPrivateKey(ByteArray(32) { seed.toByte() })
        return ECKeyPair(secret.getPublicKey(), secret)
    }

    @Test
    fun `the vector's keys, agreement and derived key are libsignal's X25519 and HKDF`() {
        val newDevice = pair(0x11)
        val ephemeral = pair(0x22)

        val agreement = ProvisioningEnvelope.agreement(ephemeral.privateKey, newDevice.publicKey)

        assertEquals(NEW_DEVICE_PUBLIC, hex(newDevice.publicKey.serialize()), "new-device public key")
        assertEquals(EPHEMERAL_PUBLIC, hex(ephemeral.publicKey.serialize()), "ephemeral public key")
        assertEquals(AGREEMENT, hex(agreement), "agreement")
        assertEquals(DERIVED_KEY, hex(ProvisioningEnvelope.deriveKey(agreement)), "derived key")
    }

    @Test
    fun `the vector plaintext is exactly the contract's JSON, without profileKey when there is none`() {
        val plaintext = ProvisioningEnvelope.plaintext(ProvisioningSecrets(VECTOR_ACI, byteArrayOf(0), "L"))

        assertEquals(VECTOR_PLAINTEXT, String(plaintext, Charsets.UTF_8), "plaintext")
    }

    @Test
    fun `sealing the vector with the injected ephemeral key and nonce yields the vector's ciphertext`() {
        val plaintext = ProvisioningEnvelope.plaintext(ProvisioningSecrets(VECTOR_ACI, byteArrayOf(0), "L"))

        val body =
            ProvisioningEnvelope.seal(
                pair(0x11).publicKey.serialize(),
                plaintext,
                ephemeral = pair(0x22),
                nonce = ByteArray(12) { 0x33 },
            )

        assertEquals(VECTOR_CIPHERTEXT, body.ciphertext, "ciphertext with tag")
        assertEquals(b64(unhex(EPHEMERAL_PUBLIC)), body.ephemeralPublicKey, "ephemeralPublicKey")
        assertEquals(b64(ByteArray(12) { 0x33 }), body.nonce, "nonce")
        val expected =
            """{"ephemeralPublicKey":"${body.ephemeralPublicKey}","nonce":"${body.nonce}",""" +
                """"ciphertext":"$VECTOR_CIPHERTEXT"}"""
        assertEquals(expected, body.json(), "PUT body field order")
    }

    @Test
    fun `a random-key envelope opens to the identity key pair and link code and leaks no private key`() {
        val newDevice = ECKeyPair.generate()
        val identity = IdentityKeyPair.generate()
        val profileKey = ProfileKey.generate()
        val secrets = ProvisioningSecrets(VECTOR_ACI, identity.serialize(), "a-one-time-link-code", profileKey)

        val body = ProvisioningEnvelope.seal(newDevice.publicKey.serialize(), ProvisioningEnvelope.plaintext(secrets))

        val opened = checkNotNull(ProvisioningEnvelope.open(newDevice.privateKey, body)) { "the envelope did not open" }
        val document = Json.parseToJsonElement(String(opened, Charsets.UTF_8)).jsonObject
        assertEquals(setOf("v", "aci", "identityKeyPair", "linkCode", "profileKey"), document.keys, "plaintext keys")
        assertArrayEquals(identity.serialize(), unb64(document.text("identityKeyPair")), "identity key pair bytes")
        assertEquals("a-one-time-link-code", document.text("linkCode"), "link code")
        assertEquals(profileKey, ProfileKey.fromBase64(document.text("profileKey")), "profile key")
        val ciphertext = unb64(body.ciphertext)
        assertFalse(ciphertext.contains(identity.privateKey.serialize()), "the ciphertext carries the private key")
        assertFalse(body.json().contains(b64(identity.privateKey.serialize())), "the body carries the private key")
        val size = body.json().toByteArray(Charsets.UTF_8).size
        assertTrue(size < 16_384, "payload is $size bytes")
    }

    @Test
    fun `another device's private key, or a tampered ciphertext, opens to nothing`() {
        val newDevice = ECKeyPair.generate()
        val body = ProvisioningEnvelope.seal(newDevice.publicKey.serialize(), VECTOR_PLAINTEXT.toByteArray())
        val flipped = unb64(body.ciphertext).also { it[0] = (it[0].toInt() xor 1).toByte() }

        assertNull(ProvisioningEnvelope.open(ECKeyPair.generate().privateKey, body), "opened with another key")
        assertNull(ProvisioningEnvelope.open(newDevice.privateKey, body.copy(ciphertext = b64(flipped))), "tampered")
    }

    @Test
    fun `secrets and bodies print no key material`() {
        val identity = IdentityKeyPair.generate().serialize()
        val secrets = ProvisioningSecrets(VECTOR_ACI, identity, "code", ProfileKey.generate())
        val body = ProvisioningEnvelope.seal(ECKeyPair.generate().publicKey.serialize(), "{}".toByteArray())

        assertEquals("ProvisioningSecrets(profileKey=true)", secrets.toString(), "secrets")
        assertFalse(body.toString().contains(body.ciphertext), "body toString: $body")
    }

    private fun JsonObject.text(key: String): String = checkNotNull(this[key]).jsonPrimitive.content

    private fun ByteArray.contains(needle: ByteArray): Boolean {
        val starts = 0..size - needle.size
        return starts.any { start -> needle.indices.all { this[start + it] == needle[it] } }
    }

    private companion object {
        const val VECTOR_ACI = "00000000-0000-4000-8000-000000000001"
        const val NEW_DEVICE_PUBLIC = "057b4e909bbe7ffe44c465a220037d608ee35897d31ef972f07f74892cb0f73f13"
        const val EPHEMERAL_PUBLIC = "050faa684ed28867b97f4a6a2dee5df8ce974e76b7018e3f22a1c4cf2678570f20"
        const val AGREEMENT = "9e004098efc091d4ec2663b4e9f5cfd4d7064571690b4bea97ab146ab9f35056"
        const val DERIVED_KEY = "08489c751487ad0ec94ad835023fc2b829745f33b873744b608a2f386b52074d"
        const val VECTOR_PLAINTEXT =
            """{"v":1,"aci":"00000000-0000-4000-8000-000000000001","identityKeyPair":"AA==","linkCode":"L"}"""
        const val VECTOR_CIPHERTEXT =
            "TFiOLI2U4YlKXN4bv5rD44oJNdIdDlk0KtplAE8iwJRkWVOBPjbNojHw2P5B0mQzpj9rno9k6oFDps+R61t7qMOpP4mdcqgzbFmviXkI" +
                "kzO+FS9+isNvb2WpL7BE5ytwQsUBCkULV7Xl3r87"

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        fun unhex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

        fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
    }
}
