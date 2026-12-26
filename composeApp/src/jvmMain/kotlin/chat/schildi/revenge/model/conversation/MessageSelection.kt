package chat.schildi.revenge.model.conversation

internal fun <K, V> Map<K, V>.toggleMessage(key: K, message: V) =
    if (containsKey(key)) minus(key) else plus(key to message)

internal fun <T> Collection<T>.chronological(timestamp: (T) -> Long) = sortedBy(timestamp)

internal fun <T> List<T>.redactionPlan(canRedactOther: Boolean, own: (T) -> Boolean) =
    partition { canRedactOther || own(it) }
