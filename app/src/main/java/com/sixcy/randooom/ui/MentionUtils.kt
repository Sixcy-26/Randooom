package com.sixcy.randooom.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.sixcy.randooom.peer.PeerUser

data class MentionCandidate(val pubkey: String, val displayName: String, val username: String)

fun normalizeMentionKey(pubkey: String): String = pubkey.trim().lowercase()

fun extractMentionPubkeys(text: String, candidates: List<MentionCandidate>): List<String> {
    if (text.isBlank()) return emptyList()
    val lower = text.lowercase()
    val out = linkedSetOf<String>()
    for (c in candidates) {
        val pk = normalizeMentionKey(c.pubkey)
        if (!Regex("^[0-9a-f]{64}$").matches(pk)) continue
        val uname = c.username.trim().removePrefix("@").lowercase()
        val name = c.displayName.trim().lowercase()
        val tokens = listOfNotNull(uname.takeIf { it.isNotBlank() }?.let { "@$it" }, name.takeIf { it.isNotBlank() && !it.contains(" ") }?.let { "@$it" })
        if (tokens.any { lower.contains(it) }) out.add(pk)
    }
    // also support explicit @<shorthex> accidental? no
    return out.toList()
}

fun activeMentionQuery(text: String): String? {
    // trigger when last token is @query (start or after whitespace)
    val m = Regex("(^|\\s)@([A-Za-z0-9_\\-]{0,32})$").find(text) ?: return null
    return m.groupValues[2]
}

fun applyMentionCompletion(text: String, candidate: MentionCandidate): String {
    val token = candidate.username.trim().removePrefix("@").ifBlank { candidate.displayName.trim().replace(" ", "_") }
    val repl = "@$token "
    return Regex("(^|\\s)@([A-Za-z0-9_\\-]{0,32})$").replace(text) { mr -> mr.groupValues[1] + repl }
}

fun buildMentionAnnotatedText(
    text: String,
    mentionPubkeys: List<String>,
    resolveName: (String) -> String,
    resolveUsername: (String) -> String,
    mentionColor: Color
): AnnotatedString {
    val mentionTokens = mutableMapOf<String, String>() // tokenLower -> pubkey
    for (pk in mentionPubkeys.map { normalizeMentionKey(it) }.distinct()) {
        val uname = resolveUsername(pk).trim().removePrefix("@")
        val dname = resolveName(pk).trim()
        if (uname.isNotBlank()) mentionTokens["@$uname".lowercase()] = pk
        val compact = dname.replace(" ", "_")
        if (compact.isNotBlank()) mentionTokens["@$compact".lowercase()] = pk
        if (dname.isNotBlank() && !dname.contains(" ")) mentionTokens["@$dname".lowercase()] = pk
    }
    if (mentionTokens.isEmpty()) return AnnotatedString(text)
    val regex = Regex("(^|\\s)(@[A-Za-z0-9_\\-]+)")
    return buildAnnotatedString {
        var last = 0
        for (m in regex.findAll(text)) {
            val range = m.groups[2]!!.range
            val start = range.first
            val end = range.last + 1
            if (start > last) append(text.substring(last, start))
            val token = text.substring(start, end)
            val pk = mentionTokens[token.lowercase()]
            if (pk != null) {
                pushStringAnnotation(tag = "mention", annotation = pk)
                withStyle(SpanStyle(color = mentionColor, fontWeight = FontWeight.SemiBold)) { append(token) }
                pop()
            } else {
                append(token)
            }
            last = end
        }
        if (last < text.length) append(text.substring(last))
    }
}

fun peerToMentionCandidate(u: PeerUser): MentionCandidate =
    MentionCandidate(pubkey = normalizeMentionKey(u.id), displayName = u.fullName, username = u.username)

@androidx.compose.runtime.Composable
fun MentionText(
    text: String,
    mentions: List<String>,
    resolveName: (String) -> String,
    resolveUsername: (String) -> String,
    mentionColor: Color,
    onMentionClick: (String) -> Unit = {},
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    color: Color = Color.Unspecified,
    fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    fontWeight: FontWeight? = null
) {
    val annotated = buildMentionAnnotatedText(text, mentions, resolveName, resolveUsername, mentionColor)
    androidx.compose.foundation.text.ClickableText(
        text = annotated,
        modifier = modifier,
        style = androidx.compose.ui.text.TextStyle(color = color, fontSize = fontSize, fontWeight = fontWeight),
        onClick = { offset ->
            annotated.getStringAnnotations(tag = "mention", start = offset, end = offset).firstOrNull()?.let { onMentionClick(it.item) }
        }
    )
}
