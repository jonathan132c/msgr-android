package app.msgr.core.devices

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import java.io.File
import java.util.Base64

/**
 * docs/provisioning.md is the device-linking contract iOS (MSGR-7.3-IOS) and the new-device side (MSGR-10.1-XREPO)
 * reproduce (MSGR-7.2-ANDROID). This reads THAT file — its path is passed by core/build.gradle.kts — so the doc and
 * [ProvisioningEnvelope] cannot drift apart: each documented intermediate and the ciphertext must be what the code
 * computes, and the documented private key must open the documented ciphertext to the documented plaintext.
 */
class ProvisioningVectorsTest {
    private val vector: Map<String, String> by lazy {
        val path = checkNotNull(System.getProperty("msgr.provisioning")) { "msgr.provisioning is not set" }
        val doc = File(path).readText(Charsets.UTF_8)
        val match = checkNotNull(FENCE.find(doc)) { "no vector=contract block in $path" }
        match.groupValues[1].lines().filter { it.isNotBlank() }.associate {
            val parts = it.split('=', limit = 2)
            parts[0].trim() to parts.getOrElse(1) { "" }.trim()
        }
    }

    private fun field(key: String): String = checkNotNull(vector[key]) { "the vector has no $key" }

    private fun pair(key: String): ECKeyPair {
        val secret = ECPrivateKey(hex(field(key)))
        return ECKeyPair(secret.getPublicKey(), secret)
    }

    @Test
    fun `the documented public keys, agreement and derived key are what libsignal computes`() {
        val newDevice = pair("newDevicePrivateKey")
        val ephemeral = pair("ephemeralPrivateKey")
        val agreement = ProvisioningEnvelope.agreement(ephemeral.privateKey, newDevice.publicKey)

        assertEquals(field("newDevicePublicKey"), toHex(newDevice.publicKey.serialize()), "newDevicePublicKey")
        assertEquals(field("ephemeralPublicKey"), toHex(ephemeral.publicKey.serialize()), "ephemeralPublicKey")
        assertEquals(field("agreement"), toHex(agreement), "agreement")
        assertEquals(field("derivedKey"), toHex(ProvisioningEnvelope.deriveKey(agreement)), "derivedKey")
    }

    @Test
    fun `sealing the documented plaintext yields the documented ciphertext`() {
        val body =
            ProvisioningEnvelope.seal(
                hex(field("newDevicePublicKey")),
                field("plaintext").toByteArray(Charsets.UTF_8),
                ephemeral = pair("ephemeralPrivateKey"),
                nonce = hex(field("nonce")),
            )

        assertEquals(field("ciphertext"), body.ciphertext, "ciphertext")
    }

    @Test
    fun `the documented private key opens the documented ciphertext to the documented plaintext`() {
        val body =
            ProvisioningBody(
                Base64.getEncoder().encodeToString(hex(field("ephemeralPublicKey"))),
                Base64.getEncoder().encodeToString(hex(field("nonce"))),
                field("ciphertext"),
            )

        val opened = ProvisioningEnvelope.open(pair("newDevicePrivateKey").privateKey, body)

        assertArrayEquals(field("plaintext").toByteArray(Charsets.UTF_8), opened, "opened plaintext")
    }

    private companion object {
        val FENCE = Regex("```text vector=contract\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)

        fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    }
}
