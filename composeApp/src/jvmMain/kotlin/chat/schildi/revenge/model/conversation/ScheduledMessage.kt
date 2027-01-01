package chat.schildi.revenge.model.conversation

import chat.schildi.revenge.model.DraftType
import chat.schildi.revenge.model.DraftValue
import com.beeper.android.messageformat.markdown.MatrixFormattedMessageDraft
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.TemporalAdjusters

internal val scheduleFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)

internal fun scheduleChoices(now: ZonedDateTime): List<ZonedDateTime> {
    val morning = now.withHour(9).withMinute(30).withSecond(0).withNano(0)
    return listOf(now.plusHours(1), morning.withHour(18).withMinute(0), morning.plusDays(1),
        morning.with(TemporalAdjusters.next(DayOfWeek.MONDAY)))
}

internal fun scheduleTime(input: String, now: ZonedDateTime) = runCatching {
    LocalDateTime.parse(input, scheduleFormat).atZone(now.zone).also { it.toInstant().toEpochMilli() }
}.getOrNull()?.takeIf { it.isAfter(now) && it.format(scheduleFormat) == input }

internal const val SCHEDULED = "chat.nowme.scheduled"

@Serializable
internal data class Schedule(val room: String, val delayId: String, val time: Long)

internal fun List<Schedule>.change(entry: Schedule, add: Boolean): List<Schedule> =
    filterNot { it.delayId == entry.delayId } + listOfNotNull(entry.takeIf { add })

// Several devices can choose the same minute. Wait for the whole group before removing any of it.
internal fun deliveredSchedules(due: List<Schedule>, arrivals: List<Long>): Set<Schedule> {
    val counts = arrivals.groupingBy { it }.eachCount()
    return due.groupBy { it.time }.filter { (time, group) ->
        (counts[time] ?: 0) >= group.size
    }.values.flatten().toSet()
}

internal fun scheduledContent(
    type: DraftType, text: MatrixFormattedMessageDraft, reply: String?, replySender: String?, time: Long,
) = buildJsonObject {
    put("msgtype", when (type) {
        DraftType.TEXT -> "m.text"
        DraftType.NOTICE -> "m.notice"
        DraftType.EMOTE -> "m.emote"
        else -> error("Unsupported message type")
    })
    put("body", text.body)
    text.formattedBody?.let {
        put("format", "org.matrix.custom.html")
        put("formatted_body", it)
    }
    putJsonObject("m.mentions") {
        putJsonArray("user_ids") {
            (text.mentionedUserIds + listOfNotNull(replySender)).distinct().forEach { add(it) }
        }
        if (text.mentionsRoom) put("room", true)
    }
    if (reply != null) putJsonObject("m.relates_to") {
        putJsonObject("m.in_reply_to") { put("event_id", reply) }
    }
    // The delay ID is assigned only after submission. Match delivery without comparing message bodies.
    put(SCHEDULED, time)
}

internal fun DraftValue.matchesScheduled(expected: DraftValue) =
    textContent == expected.textContent && inReplyTo?.eventId == expected.inReplyTo?.eventId &&
        type == expected.type && attachment == null && editEventId == null

private const val GRACE_MS = 300_000L

internal fun schedulePollDelay(items: List<ScheduledItem>, now: Long): Long {
    val next = items.map { it.entry.time }.filter { it > now - GRACE_MS }.minOrNull()
    return when {
        next == null -> Long.MAX_VALUE
        next <= now + 60_000 -> 10_000
        else -> next - now - 60_000
    }
}

internal fun scheduledRows(
    local: List<ScheduledItem>, remote: List<Schedule>?, now: Long, cached: List<Schedule>,
): List<ScheduledItem> =
    (local.filter { item ->
        !item.published || remote == null || item.entry in remote || item.entry.time > now - GRACE_MS
    } + (remote ?: cached).map { ScheduledItem(it) }).distinctBy { it.entry.delayId }
