package com.sixcy.randooom.peer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class EncryptionHelperTest {

    @Test
    fun v3_roundTrip_256bit_withAad() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val aad = "randooom-dm-v3|alice|bob".toByteArray(Charsets.UTF_8)
        val enc = EncryptionHelper.encryptV3Gcm("halo rahasia 123", key, aad)
        assertTrue(enc.startsWith(EncryptionHelper.V3_GCM_PREFIX))
        assertEquals("halo rahasia 123", EncryptionHelper.decryptV3Gcm(enc, key, aad))
    }

    @Test
    fun v3_tamperedCiphertext_failsClosed() {
        val key = ByteArray(32) { 7 }
        val aad = "aad".toByteArray(Charsets.UTF_8)
        val enc = EncryptionHelper.encryptV3Gcm("pesan", key, aad)
        val body = enc.removePrefix(EncryptionHelper.V3_GCM_PREFIX)
        val parts = body.split(":")
        val ct = Base64.getDecoder().decode(parts[1])
        ct[0] = (ct[0].toInt() xor 0x01).toByte()
        val tampered = EncryptionHelper.V3_GCM_PREFIX + parts[0] + ":" + Base64.getEncoder().encodeToString(ct)
        try { EncryptionHelper.decryptV3Gcm(tampered, key, aad); fail("Expected tamper failure") } catch (_: Exception) {}
    }

    @Test
    fun v3_wrongAad_failsClosed() {
        val key = ByteArray(32) { 9 }
        val enc = EncryptionHelper.encryptV3Gcm("pesan", key, "aad-a".toByteArray(Charsets.UTF_8))
        try { EncryptionHelper.decryptV3Gcm(enc, key, "aad-b".toByteArray(Charsets.UTF_8)); fail("Expected AAD mismatch") } catch (_: Exception) {}
    }

    @Test
    fun decryptAuto_v3Failure_returnsPlaceholder_notPlaintext() {
        val key = ByteArray(32) { 1 }
        val enc = EncryptionHelper.encryptV3Gcm("secret", key, "aad".toByteArray(Charsets.UTF_8))
        val out = EncryptionHelper.decryptAuto(enc, key32 = ByteArray(32) { 2 }, aad = "aad".toByteArray(Charsets.UTF_8))
        assertEquals(EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER, out)
    }

    @Test
    fun encryptV3_invalidKey_failsClosed() {
        try { EncryptionHelper.encryptV3Gcm("x", ByteArray(16), ByteArray(0)); fail("Expected invalid key failure") } catch (_: Exception) {}
    }

    @Test
    fun legacyV1_ecb_canBeRead() {
        val secret = "randooom_v3_e2ee_dm_a_b"
        val padded = (secret + "0123456789abcdef").take(16).toByteArray(Charsets.UTF_8)
        val key = SecretKeySpec(padded, "AES")
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val legacy = Base64.getEncoder().encodeToString(cipher.doFinal("pesan lama".toByteArray(Charsets.UTF_8)))
        assertEquals("pesan lama", EncryptionHelper.decryptAuto(legacy, secret))
    }

    @Test
    fun legacyV2_gcm_canBeRead_butTamperedV2_notPlaintext() {
        val secret = "randooom_v3_e2ee_dm_a_b"
        val padded = (secret + "0123456789abcdef").take(16).toByteArray(Charsets.UTF_8)
        val key = SecretKeySpec(padded, "AES")
        val iv = ByteArray(12) { 3 }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal("pesan v2".toByteArray(Charsets.UTF_8))
        val v2 = EncryptionHelper.V2_GCM_PREFIX + Base64.getEncoder().encodeToString(iv) + ":" + Base64.getEncoder().encodeToString(ct)
        assertEquals("pesan v2", EncryptionHelper.decryptAuto(v2, secret))
        val bad = v2.substring(0, v2.length - 2) + "AA"
        assertEquals(EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER, EncryptionHelper.decryptAuto(bad, secret))
    }
}
