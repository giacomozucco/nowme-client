package chat.schildi.revenge.matrix

import io.element.android.libraries.matrix.api.timeline.item.event.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Collections

@Serializable
data class SendFailure(
    val id: String,
    @SerialName("room_id") val roomId: String,
    val kind: String,
    val size: Long,
    val reason: String,
    val detail: String,
    val device: String,
    val ts: Long,
)

@Serializable
data class FailureReport(val v: Int = 1, val failures: List<SendFailure> = emptyList()) {
    fun merge(add: List<SendFailure>, remove: Set<String>) = FailureReport(
        failures = (add + failures).filterNot { it.id in remove }
            .sortedByDescending { it.ts }.distinctBy { it.id }.take(20)
    )
}

@Serializable
data class PendingFailure(val failure: SendFailure, val recoverable: Boolean) {
    fun due(now: Long) = !recoverable || now - failure.ts > 600_000
}

fun uploadError(size: Long, limit: Long?): String? {
    if (limit == null || size <= limit) return null
    fun mb(bytes: Long) = java.math.BigDecimal.valueOf(bytes, 6).stripTrailingZeros().toPlainString()
    return "Too large: ${mb(size)} MB, the server accepts ${mb(limit)} MB"
}

// Never retain the SDK error, body, filename or caption.
data class SendInfo(val kind: String, val size: Long, val reason: String, val detail: String)

fun EventTimelineItem.sendInfo(): SendInfo {
    val (kind, size) = when (val type = (content as? MessageContent)?.type) {
        is VideoMessageType -> "m.video" to type.info?.size
        is ImageMessageType -> "m.image" to type.info?.size
        is FileMessageType -> "m.file" to type.info?.size
        is AudioMessageType -> "m.audio" to type.info?.size
        is VoiceMessageType -> "m.audio" to type.info?.size
        is TextMessageType -> "m.text" to 0L
        is NoticeMessageType -> "m.notice" to 0L
        is EmoteMessageType -> "m.emote" to 0L
        else -> "m.room.message" to 0L
    }
    val (reason, detail) = when (val error = localSendState) {
        is LocalEventSendState.Failed.MissingMediaContent -> "media_missing" to "Media is no longer available"
        is LocalEventSendState.Failed.InvalidMimeType -> "other" to "Invalid media type"
        is LocalEventSendState.Failed.SendingFromUnverifiedDevice -> "other" to "Verify this device first"
        is LocalEventSendState.Failed.VerifiedUserChangedIdentity -> "other" to "Recipient identity changed"
        is LocalEventSendState.Failed.VerifiedUserHasUnsignedDevice -> "other" to "Recipient has an unverified device"
        is LocalEventSendState.Failed.Unknown -> when {
            Regex("413|too[ _]large", RegexOption.IGNORE_CASE).containsMatchIn(error.error) -> "too_large" to "File too large"
            Regex("403|forbidden", RegexOption.IGNORE_CASE).containsMatchIn(error.error) -> "forbidden" to "Sending is forbidden"
            error.isRecoverable -> "network" to "Temporary connection failure"
            else -> "other" to "Server could not send message"
        }
        else -> "other" to "Send failed"
    }
    return SendInfo(kind, size ?: 0, reason, detail)
}

// Queue callbacks carry transaction IDs. Keep only bounded, sanitized local echo metadata.
internal val sendInfoById = Collections.synchronizedMap(object : LinkedHashMap<Pair<String, String>, SendInfo>() {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String>, SendInfo>?) = size > 256
})
