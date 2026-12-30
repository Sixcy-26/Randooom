package com.sixcy.randooom.nostr

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class NostrSignerManager(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    private var activeUid: String = "default"

    private var prefs = appContext.getSharedPreferences(prefsNameFor(activeUid), Context.MODE_PRIVATE)

    @Volatile
    private var keyPair: KeyPair? = loadExistingOrNull()

    @Volatile
    private var signer: NostrSignerInternal? = keyPair?.let { NostrSignerInternal(it) }

    @Synchronized
    fun switchAccount(firebaseUid: String, allowCreate: Boolean = false) {
        val safe = firebaseUid.trim().ifBlank { "default" }
        if (safe == activeUid && keyPair != null) return
        activeUid = safe
        prefs = appContext.getSharedPreferences(prefsNameFor(safe), Context.MODE_PRIVATE)
        keyPair = loadExistingOrNull()
        if (keyPair == null && allowCreate) {
            keyPair = generateAndStore()
        }
        signer = keyPair?.let { NostrSignerInternal(it) }
    }

    /** Muat kunci lokal UID aktif jika ada. Tidak membuat kunci baru. */
    @Synchronized
    fun loadLocalKeyForActiveAccount(): Boolean {
        if (keyPair != null) return true
        keyPair = loadExistingOrNull()
        signer = keyPair?.let { NostrSignerInternal(it) }
        return keyPair != null
    }

    /** Buat material kunci baru di memori (belum disimpan). Mengembalikan Pair(npub, nsec). */
    fun generateKeyMaterial(): Pair<String, String> {
        val fresh = KeyPair()
        val privHex = fresh.privKey?.toHexKey() ?: error("Gagal membuat kunci akun baru.")
        val kp = buildKeyPairOrThrow(privHex)
        val npub = Nip19.npub(kp.pubKey.toHexKey())
        val nsec = Nip19.nsec(privHex)
        return npub to nsec
    }

    /** Import nsec/hex untuk UID, simpan lokal, aktifkan jika UID aktif. Mengembalikan npub. */
    @Synchronized
    fun importNsecOrHexForUid(firebaseUid: String, nsecOrHex: String): String {
        val raw = nsecOrHex.trim()
        val privHex = if (raw.startsWith("nsec1")) {
            val (hrp, bytes) = Nip19.decode(raw)
            require(hrp == "nsec") { "Kunci akun tidak valid." }
            bytes.joinToString("") { "%02x".format(it) }
        } else {
            raw.lowercase()
        }
        val kp = buildKeyPairOrThrow(privHex)
        val npub = Nip19.npub(kp.pubKey.toHexKey())
        importPrivateKeyHexForUid(firebaseUid, privHex)
        return npub
    }

    /** Simpan private key hex untuk UID (tanpa mengaktifkan sesi kecuali UID aktif). */
    @Synchronized
    fun storePrivateKeyHexForUid(firebaseUid: String, privHex: String) {
        importPrivateKeyHexForUid(firebaseUid, privHex)
        val safeUid = firebaseUid.trim().ifBlank { "default" }
        if (safeUid == activeUid) {
            // importPrivateKeyHexForUid already activated
        }
    }

    /** Buat kunci baru dan simpan lokal untuk UID aktif. Panggil hanya setelah backup server sukses. */
    @Synchronized
    fun createAndStoreNewKeyForActiveAccount(): KeyPair {
        val fresh = generateAndStore()
        keyPair = fresh
        signer = NostrSignerInternal(fresh)
        return fresh
    }

    fun hasLocalKeyForActiveAccount(): Boolean = keyPair != null || hasLocalKeyForUid(activeUid)

    fun hasLocalKeyForUid(firebaseUid: String): Boolean {
        val safe = firebaseUid.trim().ifBlank { "default" }
        val p = appContext.getSharedPreferences(prefsNameFor(safe), Context.MODE_PRIVATE)
        return !p.getString(KEY_PRIV_ENC, null).isNullOrBlank() || !p.getString(KEY_PRIV_LEGACY, null).isNullOrBlank()
    }

    fun activeAccountUid(): String = activeUid

    private fun prefsNameFor(uid: String): String = "${PREFS_NAME_PREFIX}_${uid.replace(Regex("[^A-Za-z0-9_-]"), "_")}"

    private fun loadExistingOrNull(): KeyPair? {
        val encPayload = prefs.getString(KEY_PRIV_ENC, null)
        if (!encPayload.isNullOrBlank()) {
            return try {
                val privHex = decryptWithKeystore(encPayload)
                buildKeyPairOrThrow(privHex)
            } catch (e: Exception) {
                if (isRecoverableKeyLoadError(e)) {
                    android.util.Log.w("NostrSignerManager", "Kunci lokal tidak bisa dibuka; butuh pemulihan cadangan")
                    null
                } else {
                    throw e
                }
            }
        }
        val legacyHex = prefs.getString(KEY_PRIV_LEGACY, null)
        if (!legacyHex.isNullOrBlank()) {
            return try {
                val kp = buildKeyPairOrThrow(legacyHex)
                // Migrasi best-effort; jika gagal simpan terenkripsi, tetap pakai kunci hasil baca.
                runCatching { saveEncryptedAndRemoveLegacy(legacyHex.trim().lowercase()) }
                kp
            } catch (e: Exception) {
                if (isRecoverableKeyLoadError(e)) {
                    android.util.Log.w("NostrSignerManager", "Kunci lokal lama tidak valid; butuh pemulihan cadangan")
                    null
                } else {
                    throw e
                }
            }
        }
        return null
    }

    companion object {
        internal fun isRecoverableKeyLoadError(e: Exception): Boolean {
            return e is java.security.GeneralSecurityException ||
                e is android.security.keystore.KeyPermanentlyInvalidatedException ||
                e is java.security.ProviderException ||
                e is IllegalArgumentException ||
                e is IllegalStateException
        }

        // Tag baru untuk semua kanal Nostr Randooom 2.0 (terpisah dari versi lama)
        const val APP_TAG = RandooomProtocol.APP_TAG
        private const val PREFS_NAME_PREFIX = "randooom2_nostr_keys"
        private const val KEY_PRIV_LEGACY = "priv_hex"
        private const val KEY_PRIV_ENC = "priv_hex_enc_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "randooom2_nostr_master_key_v1"
        private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"
        private const val GCM_IV_LEN = 12
        private const val GCM_TAG_LEN_BYTES = 16
        private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")
    }

    private fun generateAndStore(): KeyPair {
        val fresh = KeyPair()
        val freshHex = fresh.privKey?.toHexKey() ?: error("Gagal membuat kunci akun baru.")
        check(saveEncrypted(freshHex)) { "Gagal menyimpan kunci akun ke perangkat." }
        return fresh
    }

    private fun buildKeyPairOrThrow(hex: String): KeyPair {
        val clean = hex.trim().lowercase()
        require(isValidPrivateKeyHex(clean)) { "Format kunci privat tidak valid." }
        val privBytes = clean.hexToByteArray()
        // Jangan zero privBytes karena KeyPair menyimpan referensinya di memori
        return KeyPair(privBytes, ByteArray(0), true)
    }

    private fun saveEncrypted(privHex: String): Boolean {
        return prefs.edit()
            .putString(KEY_PRIV_ENC, encryptWithKeystore(privHex))
            .commit()
    }

    private fun saveEncryptedAndRemoveLegacy(privHex: String) {
        val ok = prefs.edit()
            .putString(KEY_PRIV_ENC, encryptWithKeystore(privHex))
            .remove(KEY_PRIV_LEGACY)
            .commit()
        check(ok) { "Gagal memigrasikan kunci akun ke penyimpanan terenkripsi." }
    }

    @Synchronized
    fun importPrivateKeyHex(hex: String) {
        val clean = hex.trim().lowercase()
        val kp = buildKeyPairOrThrow(clean)
        val ok = prefs.edit()
            .putString(KEY_PRIV_ENC, encryptWithKeystore(clean))
            .remove(KEY_PRIV_LEGACY)
            .commit()
        check(ok) { "Gagal menyimpan kunci akun yang diimpor." }
        keyPair = kp
        signer = NostrSignerInternal(kp)
    }

    @Synchronized
    fun importPrivateKeyHexForUid(firebaseUid: String, hex: String) {
        val safeUid = firebaseUid.trim().ifBlank { "default" }
        val clean = hex.trim().lowercase()
        val kp = buildKeyPairOrThrow(clean) // validasi dulu
        val targetPrefs = appContext.getSharedPreferences(prefsNameFor(safeUid), Context.MODE_PRIVATE)
        val hadExisting = !targetPrefs.getString(KEY_PRIV_ENC, null).isNullOrBlank() || !targetPrefs.getString(KEY_PRIV_LEGACY, null).isNullOrBlank()
        val backupEnc = targetPrefs.getString(KEY_PRIV_ENC, null)
        val backupLegacy = targetPrefs.getString(KEY_PRIV_LEGACY, null)
        val ok = targetPrefs.edit()
            .putString(KEY_PRIV_ENC, encryptWithKeystore(clean))
            .remove(KEY_PRIV_LEGACY)
            .commit()
        if (!ok) {
            val restore = targetPrefs.edit()
            if (backupEnc != null) restore.putString(KEY_PRIV_ENC, backupEnc) else restore.remove(KEY_PRIV_ENC)
            if (backupLegacy != null) restore.putString(KEY_PRIV_LEGACY, backupLegacy) else restore.remove(KEY_PRIV_LEGACY)
            restore.apply()
            error("Gagal menyimpan kunci akun.")
        }
        if (safeUid == activeUid) {
            keyPair = kp
            signer = NostrSignerInternal(kp)
        } else if (!hadExisting) {
            // no-op: key is stored for that uid, will be loaded on switchAccount
        }
    }

    private fun requireSigner(): NostrSignerInternal =
        signer ?: error("Kunci akun belum siap. Selesaikan proses masuk akun dulu.")

    private fun requireKeyPair(): KeyPair =
        keyPair ?: error("Kunci akun belum siap. Selesaikan proses masuk akun dulu.")

    fun pubKeyHex(): String = requireSigner().signerSync.pubKey

    fun privKeyHex(): String? = requireKeyPair().privKey?.toHexKey()

    fun npub(): String = Nip19.npub(pubKeyHex())

    fun nsec(): String? = privKeyHex()?.let { Nip19.nsec(it) }

    fun signAppMessage(
        contentJson: String,
        createdAtSec: Long = System.currentTimeMillis() / 1000L,
        appTag: String = APP_TAG,
        targetPubKey: String? = null,
        mentionPubkeys: List<String> = emptyList(),
        extraTags: List<Array<String>> = emptyList()
    ): JSONObject {
        val tagList = mutableListOf(
            arrayOf("t", APP_TAG),
            arrayOf("client", RandooomProtocol.CLIENT_TAG_VALUE)
        )
        if (appTag.isNotBlank() && appTag != APP_TAG) tagList.add(arrayOf("t", appTag))
        extraTags.forEach { t -> if (t.isNotEmpty()) tagList.add(t) }
        val cleanTarget = targetPubKey?.trim()?.lowercase().orEmpty()
        if (cleanTarget.matches(Regex("^[0-9a-f]{64}$"))) tagList.add(arrayOf("p", cleanTarget))
        mentionPubkeys.map { it.trim().lowercase() }
            .filter { it.matches(Regex("^[0-9a-f]{64}$")) && it != cleanTarget }
            .distinct()
            .forEach { tagList.add(arrayOf("p", it)) }
        val tags = tagList.toTypedArray()
        val event = requireSigner().signerSync.sign<Event>(createdAtSec, 1, tags, contentJson)
        return JSONObject(event.toJson())
    }

    /** Nostr Kind 0: Profile Metadata Event */
    fun signMetadataEvent(
        name: String,
        displayName: String,
        about: String,
        picture: String? = null,
        createdAtSec: Long = System.currentTimeMillis() / 1000L
    ): JSONObject {
        val contentObj = JSONObject().apply {
            put("name", name)
            put("display_name", displayName)
            put("displayName", displayName)
            put("username", name)
            put("about", about)
            put("picture", picture ?: "")
            put("nip05", "$name@randooom2")
        }
        val tags = arrayOf(
            arrayOf("t", APP_TAG),
            arrayOf("t", RandooomProtocol.TAG_PROFILE),
            arrayOf("client", RandooomProtocol.CLIENT_TAG_VALUE)
        )
        val event = requireSigner().signerSync.sign<Event>(createdAtSec, 0, tags, contentObj.toString())
        return JSONObject(event.toJson())
    }

    /** Nostr NIP-38 Kind 30315: User Status / Presence Event */
    fun signPresenceEvent(
        presenceState: String,
        statusMessage: String = "",
        createdAtSec: Long = System.currentTimeMillis() / 1000L
    ): JSONObject {
        val contentObj = JSONObject().apply {
            put("presence", presenceState)
            put("statusMessage", statusMessage)
            put("timestamp", System.currentTimeMillis())
        }
        val tags = arrayOf(
            arrayOf("d", RandooomProtocol.D_PRESENCE),
            arrayOf("t", APP_TAG),
            arrayOf("t", RandooomProtocol.TAG_PRESENCE),
            arrayOf("client", RandooomProtocol.CLIENT_TAG_VALUE)
        )
        val event = requireSigner().signerSync.sign<Event>(createdAtSec, 30315, tags, contentObj.toString())
        return JSONObject(event.toJson())
    }

    /** Nostr Kind 3: Contact / Friends List Event */
    fun signContactListEvent(
        friendPubkeys: Set<String>,
        createdAtSec: Long = System.currentTimeMillis() / 1000L
    ): JSONObject {
        val tagsList = friendPubkeys.map { arrayOf("p", it) } + listOf(
            arrayOf("t", APP_TAG),
            arrayOf("t", RandooomProtocol.TAG_FRIEND),
            arrayOf("client", RandooomProtocol.CLIENT_TAG_VALUE)
        )
        val tags = tagsList.toTypedArray()
        val event = requireSigner().signerSync.sign<Event>(createdAtSec, 3, tags, "")
        return JSONObject(event.toJson())
    }

    /** Nostr Kind 40: Group Metadata Event */
    fun signGroupEvent(
        groupId: String,
        groupJson: String,
        memberPubkeys: List<String>,
        createdAtSec: Long = System.currentTimeMillis() / 1000L
    ): JSONObject {
        val pTags = memberPubkeys.map { arrayOf("p", it) }
        val tagsList = pTags + listOf(
            arrayOf("t", APP_TAG),
            arrayOf("t", RandooomProtocol.TAG_GROUP),
            arrayOf("client", RandooomProtocol.CLIENT_TAG_VALUE),
            arrayOf("e", groupId)
        )
        val tags = tagsList.toTypedArray()
        val event = requireSigner().signerSync.sign<Event>(createdAtSec, 40, tags, groupJson)
        return JSONObject(event.toJson())
    }

    /** Generic signer for raw Nostr events (used by Feed). */
    fun signEvent(
        kind: Int,
        content: String,
        tags: Array<Array<String>>,
        createdAtSec: Long = System.currentTimeMillis() / 1000L
    ): JSONObject {
        val event = requireSigner().signerSync.sign<Event>(createdAtSec, kind, tags, content)
        return JSONObject(event.toJson())
    }

    /** Nostr NIP-09 Kind 5: Event Deletion Request */
    fun signDeletionEvent(
        eventIds: List<String>,
        reason: String = "User requested deletion",
        createdAtSec: Long = System.currentTimeMillis() / 1000L
    ): JSONObject {
        return signDeletionEventFull(
            eventIds = eventIds,
            addressableCoords = emptyList(),
            kinds = emptyList(),
            reason = reason,
            createdAtSec = createdAtSec
        )
    }

    /**
     * NIP-98 HTTP Auth (kind 27235). Returns base64-encoded signed event JSON for Authorization: Nostr <token>.
     */
    fun signNip98AuthHeader(
        url: String,
        method: String,
        payloadBody: String? = null,
        createdAtSec: Long = System.currentTimeMillis() / 1000L
    ): String {
        val tags = mutableListOf(
            arrayOf("u", url),
            arrayOf("method", method.uppercase())
        )
        if (!payloadBody.isNullOrEmpty()) {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(payloadBody.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { b -> "%02x".format(b) }
            tags.add(arrayOf("payload", hex))
        }
        val event = requireSigner().signerSync.sign<Event>(createdAtSec, 27235, tags.toTypedArray(), "")
        val json = event.toJson()
        return android.util.Base64.encodeToString(json.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
    }

    fun signDeletionEventFull(
        eventIds: List<String>,
        addressableCoords: List<String> = emptyList(),
        kinds: List<Int> = emptyList(),
        reason: String = "",
        createdAtSec: Long = System.currentTimeMillis() / 1000L
    ): JSONObject {
        val eTags = eventIds.map { arrayOf("e", it) }
        val aTags = addressableCoords.map { arrayOf("a", it) }
        val kTags = kinds.map { arrayOf("k", it.toString()) }
        val tagsList = eTags + aTags + kTags + listOf(
            arrayOf("t", APP_TAG),
            arrayOf("t", RandooomProtocol.TAG_DELETE),
            arrayOf("client", RandooomProtocol.CLIENT_TAG_VALUE)
        )
        val tags = tagsList.toTypedArray()
        val event = requireSigner().signerSync.sign<Event>(createdAtSec, 5, tags, reason)
        return JSONObject(event.toJson())
    }

    /** Logout: lepas kunci dari memori saja. Kunci lokal per UID tetap disimpan untuk login ulang. */
    @Synchronized
    fun clearActiveSessionKey() {
        keyPair = null
        signer = null
    }

    /** Hapus kunci lokal akun aktif secara permanen dari perangkat (aksi eksplisit). */
    @Synchronized
    fun deleteLocalKeyForActiveAccount(): Boolean {
        val ok = prefs.edit()
            .remove(KEY_PRIV_ENC)
            .remove(KEY_PRIV_LEGACY)
            .commit()
        keyPair = null
        signer = null
        return ok
    }

    /** Kompatibilitas lama: jangan hapus kunci lokal; hanya lepas dari memori. */
    @Deprecated("Gunakan clearActiveSessionKey() untuk logout, atau deleteLocalKeyForActiveAccount() untuk hapus permanen.")
    fun clearKeys(): Boolean {
        clearActiveSessionKey()
        return true
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encryptWithKeystore(plainHex: String): String {
        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val plainBytes = plainHex.toByteArray(Charsets.UTF_8)
        return try {
            val ct = cipher.doFinal(plainBytes)
            val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(ct, Base64.NO_WRAP)
            "$ivB64:$ctB64"
        } finally {
            plainBytes.fill(0)
        }
    }

    private fun decryptWithKeystore(payload: String): String {
        val parts = payload.split(":")
        require(parts.size == 2) { "Format penyimpanan kunci lokal tidak valid." }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        require(iv.size == GCM_IV_LEN && ct.size >= GCM_TAG_LEN_BYTES) {
            "Data penyimpanan kunci lokal rusak."
        }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        val plainBytes = cipher.doFinal(ct)
        return try {
            String(plainBytes, Charsets.UTF_8)
        } finally {
            plainBytes.fill(0)
        }
    }

    private fun isValidPrivateKeyHex(hex: String): Boolean {
        return HEX_64_REGEX.matches(hex) && hex.any { it != '0' }
    }

}
