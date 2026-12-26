package com.sixcy.randooom.backup

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupEncryptionV2Test {

    @Test
    fun roundTrip_encryptDecrypt_preservesPayloadAndNcryptsec() {
        val ncryptsec = "ncryptsec1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqtest"
        val profile = "{\"pubkey_hex\":\"abc123\",\"full_name\":\"Alice\"}"
        val friends = "[\"f1\",\"f2\"]"
        val groups = "[{\"id\":\"g1\"}]"
        val chats = "{\"private_messages\":{\"f1\":[]},\"group_messages\":[]}"

        val encrypted = BackupEncryptionV2.encryptBackup(
            passphrase = "TestPass123".toCharArray(),
            ncryptsec = ncryptsec,
            profileJson = profile,
            friendsJson = friends,
            groupsJson = groups,
            chatsJson = chats
        )

        val container = JSONObject(encrypted)
        assertEquals(BackupEncryptionV2.FORMAT_V2, container.getString("format"))
        assertEquals(2, container.getInt("version"))
        assertTrue(container.getString("salt").isNotBlank())
        assertTrue(container.getString("iv").isNotBlank())
        assertTrue(container.getString("ciphertext").isNotBlank())

        val decrypted = BackupEncryptionV2.decryptBackup("TestPass123".toCharArray(), encrypted)
        assertEquals(BackupEncryptionV2.FORMAT_V2, decrypted.getString("format"))
        assertEquals(2, decrypted.getInt("version"))
        assertEquals(ncryptsec, decrypted.getString("ncryptsec"))
        assertTrue(decrypted.getString("ncryptsec").startsWith("ncryptsec1"))
        assertEquals("Alice", decrypted.getJSONObject("profile").getString("full_name"))
        assertEquals(2, decrypted.getJSONArray("friends").length())
        assertEquals("g1", decrypted.getJSONArray("groups").getJSONObject(0).getString("id"))
        assertTrue(decrypted.getJSONObject("chats").has("private_messages"))
    }

    @Test
    fun decryptBackup_wrongPassphrase_failsClosed() {
        val encrypted = BackupEncryptionV2.encryptBackup(
            passphrase = "CorrectPass123".toCharArray(),
            ncryptsec = "ncryptsec1dummy",
            profileJson = "{}",
            friendsJson = "[]",
            groupsJson = "[]",
            chatsJson = "{}"
        )
        try {
            BackupEncryptionV2.decryptBackup("WrongPass123".toCharArray(), encrypted)
            fail("Expected failure for wrong passphrase")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("salah", ignoreCase = true) == true || e.message?.contains("rusak", ignoreCase = true) == true)
        }
    }

    @Test
    fun decryptBackup_corruptedPayload_failsClosed() {
        val encrypted = BackupEncryptionV2.encryptBackup(
            passphrase = "CorrectPass123".toCharArray(),
            ncryptsec = "ncryptsec1dummy",
            profileJson = "{}",
            friendsJson = "[]",
            groupsJson = "[]",
            chatsJson = "{}"
        )
        val container = JSONObject(encrypted)
        val ct = container.getString("ciphertext")
        val bad = (if (ct.last() == 'A') "B" else "A") + ct.substring(1)
        container.put("ciphertext", bad)
        try {
            BackupEncryptionV2.decryptBackup("CorrectPass123".toCharArray(), container.toString())
            fail("Expected failure for corrupted payload")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.isNotBlank() == true)
        }
    }

    @Test
    fun decryptBackup_unknownSchema_failsClosed() {
        val encrypted = BackupEncryptionV2.encryptBackup(
            passphrase = "CorrectPass123".toCharArray(),
            ncryptsec = "ncryptsec1dummy",
            profileJson = "{}",
            friendsJson = "[]",
            groupsJson = "[]",
            chatsJson = "{}"
        )
        val container = JSONObject(encrypted)
        container.put("format", "randooom-backup-v999")
        try {
            BackupEncryptionV2.decryptBackup("CorrectPass123".toCharArray(), container.toString())
            fail("Expected failure for unknown schema")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message?.contains("tidak dikenali", ignoreCase = true) == true)
        }
    }
}
