package com.sixcy.randooom.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class PinBackupCryptoTest {
    @Test
    fun roundtrip_encrypt_decrypt_returns_same_nsec() {
        val uid = "firebase-uid-123"
        val npub = "npub1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq0z2k8a"
        val nsec = "nsec1exampleexampleexampleexampleexampleexampleexampleexamplee"
        val pin = "123456".toCharArray()

        val payload = PinBackupCrypto.encryptNsec(uid, npub, nsec, pin.copyOf())
        val out = PinBackupCrypto.decryptNsec(uid, npub, payload, pin.copyOf())

        assertEquals(nsec, out)
        assertEquals(PinBackupCrypto.VERSION, payload.version)
        assertEquals(PinBackupCrypto.KDF, payload.kdf)
        assertEquals(PinBackupCrypto.ITERATIONS, payload.iterations)
        assertTrue(payload.salt.isNotBlank())
        assertTrue(payload.iv.isNotBlank())
        assertTrue(payload.ciphertext.isNotBlank())
    }

    @Test
    fun wrong_pin_throws_invalid_pin() {
        val uid = "uid-a"
        val npub = "npub1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq0z2k8a"
        val nsec = "nsec1secret"
        val payload = PinBackupCrypto.encryptNsec(uid, npub, nsec, "123456".toCharArray())

        assertThrows(InvalidPinException::class.java) {
            PinBackupCrypto.decryptNsec(uid, npub, payload, "654321".toCharArray())
        }
    }

    @Test
    fun wrong_uid_throws_invalid_pin() {
        val npub = "npub1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq0z2k8a"
        val payload = PinBackupCrypto.encryptNsec("uid-a", npub, "nsec1secret", "123456".toCharArray())

        assertThrows(InvalidPinException::class.java) {
            PinBackupCrypto.decryptNsec("uid-b", npub, payload, "123456".toCharArray())
        }
    }

    @Test
    fun wrong_npub_throws_invalid_pin() {
        val uid = "uid-a"
        val npubA = "npub1aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val npubB = "npub1bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val payload = PinBackupCrypto.encryptNsec(uid, npubA, "nsec1secret", "123456".toCharArray())

        assertThrows(InvalidPinException::class.java) {
            PinBackupCrypto.decryptNsec(uid, npubB, payload, "123456".toCharArray())
        }
    }

    @Test
    fun invalid_iterations_rejected() {
        val uid = "uid-a"
        val npub = "npub1aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val good = PinBackupCrypto.encryptNsec(uid, npub, "nsec1secret", "123456".toCharArray())
        val bad = good.copy(iterations = 99_999)

        assertThrows(IllegalArgumentException::class.java) {
            PinBackupCrypto.decryptNsec(uid, npub, bad, "123456".toCharArray())
        }
    }

    @Test
    fun short_pin_rejected() {
        val uid = "uid-a"
        val npub = "npub1aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

        assertThrows(IllegalArgumentException::class.java) {
            PinBackupCrypto.encryptNsec(uid, npub, "nsec1secret", "12345".toCharArray())
        }
    }

    @Test
    fun pure_hmacsha256_pbkdf2_matches_jdk_secret_key_factory() {
        val salt = ByteArray(16) { (it * 7 + 3).toByte() }
        val cases = listOf(
            "123456".toCharArray(),
            "P@ss!#2026".toCharArray(),
            "000000".toCharArray()
        )

        cases.forEach { pin ->
            val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(PBEKeySpec(pin, salt, PinBackupCrypto.ITERATIONS, 256))
                .encoded
            val actual = PinBackupCrypto.deriveKey(pin, salt, PinBackupCrypto.ITERATIONS)
            assertArrayEquals(expected, actual)
        }
    }
}
