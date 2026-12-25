/*
 * NowMe: global search query model.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.matrixsdk.nowme.search

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * A message search: free text plus the filters that can be pushed down into the local index.
 *
 * Semantics on the NowMe fork of the Rust SDK (`nowme/search` branch):
 * - every word is required (AND) and matches as a **prefix** (`rist` finds `ristorante`);
 * - accents are folded on both sides (`perche` finds `perché`);
 * - [roomIds], when set, restricts the search to exactly those rooms (an empty set finds nothing).
 *
 * PII: neither the text nor the built query is ever logged.
 */
data class NowMeSearchQuery(
    val text: String = "",
    /** Matrix user ids; a message from any of them matches. */
    val senders: List<String> = emptyList(),
    /** Inclusive lower bound, milliseconds since the epoch (the index has second precision). */
    val fromMillis: Long? = null,
    /** Inclusive upper bound, milliseconds since the epoch. */
    val toMillis: Long? = null,
    /** Only messages containing a link (`http…`). */
    val linksOnly: Boolean = false,
    /** Exact room scope, or null for every joined room. */
    val roomIds: Set<String>? = null,
) {
    /** True when there is nothing to search for (no words and no pushdown filter). */
    val isBlank: Boolean
        get() = textClauses().isEmpty() && senders.isEmpty() && fromMillis == null && toMillis == null && !linksOnly

    /**
     * The query string for the SDK's tantivy query parser, or null when [isBlank].
     */
    fun toTantivy(): String? {
        if (isBlank) return null
        val clauses = mutableListOf<String>()
        clauses += textClauses()
        if (linksOnly) clauses += "+http"
        if (senders.isNotEmpty()) {
            clauses += senders.joinToString(separator = " ", prefix = "+(", postfix = ")") { "sender:${it.quoted()}" }
        }
        if (fromMillis != null || toMillis != null) {
            clauses += "+date:[${fromMillis?.let(::formatDate) ?: "*"} TO ${toMillis?.let(::formatDate) ?: "*"}]"
        }
        return clauses.joinToString(separator = " ")
    }

    private fun textClauses(): List<String> = escapeWordsForTantivy(text)

    companion object {
        private val DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

        /** RFC 3339, second precision, UTC: the format tantivy's query parser expects for dates. */
        fun formatDate(millis: Long): String = DATE_FORMAT.format(Instant.ofEpochMilli(millis))

        private fun String.quoted(): String = "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}

// Escaping, copied from Element X's internal `TantivyQueryEscaper` (same rules, see its
// documentation): each word is escaped so the parser reads it literally, and made required.
// With the NowMe SDK patch every required word is also a prefix match.

private val ESCAPED_ANYWHERE = charArrayOf('\\', '^', '`', ':', '{', '}', '"', '\'', '[', ']', '(', ')', '*')
private val ESCAPED_WHEN_LEADING = charArrayOf('-', '+', '/', '>', '<', '!', '~')
private val OPERATOR_WORDS = setOf("AND", "OR", "NOT", "IN", "TO")
private val WHITESPACE_REGEX = Regex("\\s+")

internal fun escapeWordsForTantivy(text: String): List<String> =
    text.split(WHITESPACE_REGEX)
        .filter { it.isNotEmpty() }
        // A token without letters or digits indexes no terms: required, it could only empty the
        // results; optional, it is inert. Drop it.
        .filter { token -> token.any(Char::isLetterOrDigit) }
        .map { token -> "+${token.escapeToken()}" }

private fun String.escapeToken(): String = buildString(length + 8) {
    if (this@escapeToken in OPERATOR_WORDS) append('\\')
    this@escapeToken.forEachIndexed { index, char ->
        if (char in ESCAPED_ANYWHERE || index == 0 && char in ESCAPED_WHEN_LEADING) {
            append('\\')
        }
        append(char)
    }
}
