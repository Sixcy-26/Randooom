package com.sixcy.randooom.ui

object ReactionEmojiResolver {
    private val shortcodeMap = mapOf(
        "heart" to "❤️",
        "love" to "❤️",
        "like" to "👍",
        "+1" to "👍",
        "thumbsup" to "👍",
        "thumbs_up" to "👍",
        "thumbsdown" to "👎",
        "thumbs_down" to "👎",
        "-1" to "👎",
        "joy" to "😂",
        "laugh" to "😂",
        "haha" to "😂",
        "fire" to "🔥",
        "cry" to "😢",
        "sad" to "😢",
        "clap" to "👏",
        "pray" to "🙏",
        "100" to "💯",
        "rocket" to "🚀",
        "wow" to "😮",
        "angry" to "😡",
        "ok" to "👌",
        "party" to "🎉"
    )

    val defaultPicker: List<String> = listOf("👍", "❤️", "😂", "🔥", "😢")

    fun resolve(raw: String?): String {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return "👍"
        if (s == "+") return "👍"
        if (s == "-") return "👎"

        decodeUnicodeEscapes(s)?.let { return it }
        decodeHtmlNumeric(s)?.let { return it }

        val sc = s.lowercase().removePrefix(":").removeSuffix(":")
        shortcodeMap[sc]?.let { return it }

        // If it already looks like an emoji/symbol (non-ascii, short), keep it.
        if (s.any { it.code > 127 } && s.length <= 16 && !s.contains('{') && !s.contains("\"")) return s

        // Common broken placeholder chars from encoding issues -> default thumbs up
        if (s.all { it == '?' || it == '\uFFFD' || it == ' ' }) return "👍"

        // Unknown/corrupt payload (json/event id/code) -> safe fallback
        if (s.length > 16 || s.contains('{') || s.contains("event", true)) return "👍"
        return s
    }

    private fun decodeUnicodeEscapes(input: String): String? {
        // Handles \uD83D\uDC4D and \u2764
        val regex = Regex("""\\u([0-9a-fA-F]{4})""")
        if (!regex.containsMatchIn(input)) return null
        val sb = StringBuilder()
        var last = 0
        for (m in regex.findAll(input)) {
            sb.append(input, last, m.range.first)
            val code = m.groupValues[1].toIntOrNull(16) ?: return null
            sb.append(code.toChar())
            last = m.range.last + 1
        }
        sb.append(input, last, input.length)
        val out = sb.toString()
        return out.takeIf { it.any { c -> c.code > 127 } }
    }

    private fun decodeHtmlNumeric(input: String): String? {
        // Handles &#x1F44D; and &#128077;
        val hex = Regex("""&#x([0-9a-fA-F]+);""").find(input)
        if (hex != null) {
            val cp = hex.groupValues[1].toIntOrNull(16) ?: return null
            return runCatching { String(Character.toChars(cp)) }.getOrNull()
        }
        val dec = Regex("""&#(\d+);""").find(input)
        if (dec != null) {
            val cp = dec.groupValues[1].toIntOrNull() ?: return null
            return runCatching { String(Character.toChars(cp)) }.getOrNull()
        }
        // Handles U+1F44D
        val uPlus = Regex("""U\+([0-9a-fA-F]{4,8})""").find(input)
        if (uPlus != null) {
            val cp = uPlus.groupValues[1].toIntOrNull(16) ?: return null
            return runCatching { String(Character.toChars(cp)) }.getOrNull()
        }
        return null
    }
}
