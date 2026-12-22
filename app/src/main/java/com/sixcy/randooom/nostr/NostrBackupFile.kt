package com.sixcy.randooom.nostr

import org.json.JSONObject

data class NostrBackupFile(
    val format: String = FORMAT,
    val version: Int = SUPPORTED_VERSION,
    val pubkeyHex: String,
    val npub: String,
    val ncryptsec: String,
    val displayName: String,
    val updatedAt: Long = System.currentTimeMillis() / 1000L
) {
    fun toJson(): String = JSONObject().apply {
        put("format", format)
        put("version", version)
        put("pubkey_hex", pubkeyHex)
        put("npub", npub)
        put("ncryptsec", ncryptsec)
        put("display_name", displayName)
        put("updated_at", updatedAt)
    }.toString()

    companion object {
        const val FORMAT = "nostr_ncryptsec_backup"
        const val SUPPORTED_VERSION = 1
        const val MAX_FILE_BYTES = 100_000
        private const val MAX_DISPLAY_NAME_LEN = 64
        private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")

        fun parse(raw: String): NostrBackupFile {
            require(raw.toByteArray(Charsets.UTF_8).size <= MAX_FILE_BYTES) {
                "Ukuran file cadangan melebihi batas."
            }
            val o = JSONObject(raw)
            val format = o.optString("format", FORMAT).trim()
            val version = o.optInt("version", SUPPORTED_VERSION)
            require(format == FORMAT) { "Format file cadangan tidak dikenali." }
            require(version == SUPPORTED_VERSION) { "Versi file cadangan tidak didukung." }

            val pub = o.optString("pubkey_hex", "").trim().lowercase()
            val ncrypt = o.optString("ncryptsec", "").trim()
            val npub = o.optString("npub", "").trim()
            require(HEX_64_REGEX.matches(pub)) { "File cadangan tidak valid." }
            require(
                ncrypt.startsWith(KeyEncryption.PREFIX) || ncrypt.startsWith("ncryptsec1")
            ) { "File cadangan tidak valid." }
            require(npub.equals(Nip19.npub(pub), ignoreCase = true)) {
                "ID publik di file cadangan tidak cocok."
            }

            val safeName = o.optString("display_name", "")
                .replace(Regex("[\\p{Cntrl}]"), "")
                .trim()
                .take(MAX_DISPLAY_NAME_LEN)

            return NostrBackupFile(
                format = format,
                version = version,
                pubkeyHex = pub,
                npub = npub,
                ncryptsec = ncrypt,
                displayName = safeName,
                updatedAt = o.optLong("updated_at", 0L)
            )
        }

        fun defaultFileName(displayName: String, pubkeyHex: String): String {
            val clean = displayName.lowercase()
                .replace(Regex("[^a-z0-9\\s-]"), "")
                .trim()
                .replace(Regex("[\\s-]+"), "-")
                .take(24)
                .trim('-')
                .ifBlank { "akun" }
            val tag = pubkeyHex.take(6).lowercase()
            return "cadangan-akun-$clean-$tag.json"
        }

        fun shortTag(pubkeyHex: String): String = "#${pubkeyHex.take(6).uppercase()}"
    }
}
