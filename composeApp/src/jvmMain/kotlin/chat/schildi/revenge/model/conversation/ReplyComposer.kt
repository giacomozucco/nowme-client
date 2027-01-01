package chat.schildi.revenge.model.conversation

import io.element.android.libraries.matrix.api.core.EventId

// The field stays intact (including entities and selection) until the SDK accepts the send.
internal data class ReplyComposer<T>(
    val target: EventId,
    val draft: T,
    val sending: Boolean = false,
    val failed: Boolean = false,
) {
    fun select(id: EventId?) = if (sending || id == null) this else copy(target = id, failed = false)
    fun begin() = if (sending) null else copy(sending = true, failed = false)
    fun finish(accepted: Boolean, empty: () -> T) =
        if (accepted) ReplyComposer(target, empty()) else copy(sending = false, failed = true)
}
