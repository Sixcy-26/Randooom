package com.sixcy.randooom.peer

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class GroupKeyManager(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("randooom_group_keys", Context.MODE_PRIVATE)
    private val secureRandom = SecureRandom()

    data class GroupKey(val key: ByteArray, val version: Int)

    fun getOrCreate(groupId: String, accountPubkey: String): GroupKey {
        val existing = load(groupId, accountPubkey)
        if (existing != null) return existing
        val fresh = ByteArray(32).also { secureRandom.nextBytes(it) }
        val gk = GroupKey(fresh, 1)
        save(groupId, accountPubkey, gk)
        return gk
    }

    fun load(groupId: String, accountPubkey: String): GroupKey? {
        val name = prefName(groupId, accountPubkey)
        val raw = prefs.getString(name, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val version = obj.optInt("v", 1).coerceAtLeast(1)
            val iv = Base64.decode(obj.getString("iv"), Base64.NO_WRAP)
            val ct = Base64.decode(obj.getString("ct"), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreKey(alias(accountPubkey)), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(ct)
            try { GroupKey(plain.copyOf(), version) } finally { plain.fill(0) }
        }.getOrNull()
    }

    fun save(groupId: String, accountPubkey: String, key: GroupKey) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey(alias(accountPubkey)))
        val ct = cipher.doFinal(key.key)
        val obj = JSONObject().apply {
            put("v", key.version)
            put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
        }
        prefs.edit().putString(prefName(groupId, accountPubkey), obj.toString()).apply()
    }

    fun rotate(groupId: String, accountPubkey: String): GroupKey {
        val old = load(groupId, accountPubkey)
        val nextVersion = ((old?.version ?: 0) + 1).coerceAtLeast(2)
        val fresh = ByteArray(32).also { secureRandom.nextBytes(it) }
        val gk = GroupKey(fresh, nextVersion)
        save(groupId, accountPubkey, gk)
        old?.key?.fill(0)
        return gk
    }

    fun importKey(groupId: String, accountPubkey: String, keyBytes: ByteArray, version: Int) {
        val current = load(groupId, accountPubkey)
        if (current != null && current.version >= version) {
            current.key.fill(0)
            return
        }
        current?.key?.fill(0)
        save(groupId, accountPubkey, GroupKey(keyBytes.copyOf(), version.coerceAtLeast(1)))
    }

    fun clearForAccount(accountPubkey: String) {
        val clean = accountPubkey.trim().lowercase()
        val prefix = "gk__"
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { e.remove(it) }
        e.apply()
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val a = alias(clean)
            if (ks.containsAlias(a)) ks.deleteEntry(a)
        }
    }

    fun clearAllMemoryCache() { /* no in-memory cache kept; keys loaded on demand */ }

    private fun prefName(groupId: String, accountPubkey: String): String =
        "gk__"

    private fun alias(accountPubkey: String): String = "randooom_group_master_"

    private fun getOrCreateKeystoreKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
