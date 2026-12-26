package chat.schildi.revenge.model

data class NormalMark(val eventId: String?, val ts: Long)

internal fun isDismissed(mark: NormalMark?, latestTs: Long?, latestEventId: String?): Boolean =
    mark != null && (latestTs == null || latestTs <= mark.ts ||
        (latestEventId != null && latestEventId == mark.eventId))
