package com.sixcy.randooom.nostr

import java.util.Locale

object Nip19 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    fun npub(pubKeyHex: String): String = encode("npub", hexToBytes(pubKeyHex))
    fun nsec(privKeyHex: String): String = encode("nsec", hexToBytes(privKeyHex))

    fun decode(bech: String): Pair<String, ByteArray> {
        val s = bech.trim().lowercase(Locale.US)
        val pos = s.lastIndexOf('1')
        require(pos >= 1 && pos + 7 <= s.length) { "Invalid bech32" }
        val hrp = s.substring(0, pos)
        val data = IntArray(s.length - 1 - pos)
        for (i in 0 until data.size) {
            val v = CHARSET.indexOf(s[pos + 1 + i])
            require(v >= 0) { "Invalid bech32 char" }
            data[i] = v
        }
        val values = data.copyOfRange(0, data.size - 6)
        val checksum = data.copyOfRange(data.size - 6, data.size)
        require(verifyChecksum(hrp, values, checksum)) { "Checksum invalid" }
        val bytes = convertBitsToBytes(values, 5, 8, false)
        return hrp to bytes
    }

    private fun verifyChecksum(hrp: String, data: IntArray, checksum: IntArray): Boolean {
        val values = IntArray(hrp.length * 2 + 1 + data.size + checksum.size)
        var idx = 0
        for (c in hrp) values[idx++] = c.code shr 5
        values[idx++] = 0
        for (c in hrp) values[idx++] = c.code and 31
        for (v in data) values[idx++] = v
        for (v in checksum) values[idx++] = v
        return polymod(values) == 1
    }

    private fun convertBitsToBytes(data: IntArray, fromBits: Int, toBits: Int, pad: Boolean): ByteArray {
        var acc = 0
        var bits = 0
        val maxv = (1 shl toBits) - 1
        val out = ArrayList<Byte>()
        for (value in data) {
            require(value >= 0 && (value shr fromBits) == 0) { "Invalid value" }
            acc = (acc shl fromBits) or value
            bits += fromBits
            while (bits >= toBits) {
                bits -= toBits
                out.add(((acc shr bits) and maxv).toByte())
            }
        }
        require(!( !pad && (bits >= fromBits || ((acc shl (toBits - bits)) and maxv) != 0) )) { "Invalid padding" }
        val result = ByteArray(out.size)
        for (i in out.indices) result[i] = out[i]
        return result
    }

    fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format(Locale.US, "%02x", b))
        return sb.toString()
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().lowercase(Locale.US)
        val out = ByteArray(clean.length / 2)
        var i = 0
        while (i < clean.length) {
            val hi = Character.digit(clean[i], 16)
            val lo = Character.digit(clean[i + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex" }
            out[i / 2] = ((hi shl 4) + lo).toByte()
            i += 2
        }
        return out
    }

    private fun encode(hrp: String, data: ByteArray): String {
        val values = convertBits(data, 8, 5, true)
        val checksum = checksum(hrp, values)
        val sb = StringBuilder(hrp.length + 1 + values.size + checksum.size)
        sb.append(hrp)
        sb.append('1')
        for (v in values) sb.append(CHARSET[v])
        for (v in checksum) sb.append(CHARSET[v])
        return sb.toString()
    }

    private fun convertBits(data: ByteArray, fromBits: Int, toBits: Int, pad: Boolean): IntArray {
        var acc = 0
        var bits = 0
        val maxv = (1 shl toBits) - 1
        val out = ArrayList<Int>()
        for (b in data) {
            acc = (acc shl fromBits) or (b.toInt() and 0xff)
            bits += fromBits
            while (bits >= toBits) {
                bits -= toBits
                out.add((acc shr bits) and maxv)
            }
        }
        if (pad) {
            if (bits > 0) out.add((acc shl (toBits - bits)) and maxv)
        } else {
            require(bits < fromBits)
            require(((acc shl (toBits - bits)) and maxv) == 0)
        }
        return out.toIntArray()
    }

    private fun checksum(hrp: String, data: IntArray): IntArray {
        val values = IntArray(hrp.length * 2 + 1 + data.size + 6)
        var idx = 0
        for (c in hrp) values[idx++] = c.code shr 5
        values[idx++] = 0
        for (c in hrp) values[idx++] = c.code and 31
        for (v in data) values[idx++] = v
        // leave 6 zeros for checksum
        val polymod = polymod(values) xor 1
        val out = IntArray(6)
        for (i in 0 until 6) out[i] = ((polymod shr (5 * (5 - i))) and 31)
        return out
    }

    private fun polymod(values: IntArray): Int {
        var chk = 1
        for (v in values) {
            val top = chk shr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            if ((top and 1) != 0) chk = chk xor 0x3b6a57b2
            if ((top and 2) != 0) chk = chk xor 0x26508e6d
            if ((top and 4) != 0) chk = chk xor 0x1ea119fa
            if ((top and 8) != 0) chk = chk xor 0x3d4233dd
            if ((top and 16) != 0) chk = chk xor 0x2a1462b3
        }
        return chk
    }
}
