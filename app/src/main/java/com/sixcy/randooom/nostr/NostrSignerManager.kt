package com.sixcy.randooom.nostr

import android.content.Context
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import org.json.JSONArray
import org.json.JSONObject

class NostrSignerManager(context: Context) {
    private val prefs = context.getSharedPreferences("randooom_nostr_keys", Context.MODE_PRIVATE)
    private val keyPair: KeyPair
    private val signer: NostrSignerInternal

    init {
        val existing = prefs.getString("priv_hex", null)
        keyPair = if (!existing.isNullOrBlank()) {
            val priv = existing.hexToByteArray()
            // pubkey will be derived by secp256k1 inside KeyPair when possible; fallback to generated if invalid
            runCatching { KeyPair(priv, ByteArray(0), true) }.getOrElse {
                KeyPair().also { save(it) }
            }
        } else {
            KeyPair().also { save(it) }
        }
        // Ensure we have a persisted usable key
        if (prefs.getString("priv_hex", null).isNullOrBlank()) save(keyPair)
        signer = NostrSignerInternal(keyPair)
    }

    private fun save(kp: KeyPair) {
        val priv = kp.privKey ?: return
        prefs.edit().putString("priv_hex", priv.toHexKey()).apply()
    }

    fun pubKeyHex(): String = signer.signerSync.pubKey

    fun signAppMessage(contentJson: String, createdAtSec: Long = System.currentTimeMillis() / 1000L): JSONObject {
        val tags = arrayOf(arrayOf("t", "randooom"))
        val event = signer.signerSync.sign<com.vitorpamplona.quartz.nip01Core.core.Event>(createdAtSec, 1, tags, contentJson)
        return JSONObject(event.toJson())
    }
}
