package chat.schildi.revenge.model.conversation

internal fun <K, V> Map<K, V>.toggleMessage(key: K, message: V) =
    if (containsKey(key)) minus(key) else plus(key to message)

// NowMe
internal fun <T : Any> List<T?>.rangeBetween(anchor: T?, target: T): IntRange? {
    val from = anchor?.let(::indexOf)?.takeIf { it >= 0 } ?: return null
    val to = indexOf(target).takeIf { it >= 0 } ?: return null
    return minOf(from, to)..maxOf(from, to)
}

/** Three letters or more: a sentence, not an emoji or a short key such as "+1" or "ok". */
internal fun String.looksLikeReply() = !trim().startsWith(":") && count(Char::isLetter) >= 3

internal fun <T> Collection<T>.chronological(timestamp: (T) -> Long) = sortedBy(timestamp)

internal fun <T> List<T>.redactionPlan(canRedactOther: Boolean, own: (T) -> Boolean) =
    partition { canRedactOther || own(it) }
