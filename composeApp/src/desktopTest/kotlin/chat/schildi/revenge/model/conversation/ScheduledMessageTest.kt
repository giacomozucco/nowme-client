package chat.schildi.revenge.model.conversation

import androidx.compose.ui.text.TextRange
import chat.schildi.revenge.model.DraftAuxState
import chat.schildi.revenge.model.DraftType
import chat.schildi.revenge.model.DraftValue
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import com.beeper.android.messageformat.markdown.MatrixFormattedMessageDraft
import kotlinx.serialization.json.*
import java.time.ZonedDateTime
import kotlin.test.*

class ScheduledMessageTest {
    private val now = ZonedDateTime.parse("2026-03-28T20:00:00+01:00[Europe/Zurich]")

    @Test
    fun localTimesAcrossClockChange() {
        assertEquals(listOf("2026-03-28 21:00", "2026-03-28 18:00", "2026-03-29 09:30", "2026-03-30 09:30"),
            scheduleChoices(now).map { it.format(scheduleFormat) })
        assertNull(scheduleTime("2026-03-28 20:00", now))
        assertNull(scheduleTime("2026-03-28 18:00", now))
        assertNull(scheduleTime("2026-03-29 02:30", now))
        assertEquals(now.plusHours(1), scheduleTime("2026-03-28 21:00", now))
    }

    @Test
    fun formattedReply() {
        val text = MatrixFormattedMessageDraft(body = "hi", formattedBody = "<b>hi</b>",
            mentionedUserIds = listOf("@a:test"), mentionsRoom = true)
        val content = scheduledContent(DraftType.TEXT, text, "parent", "@a:test", 42)
        assertEquals(JsonPrimitive("<b>hi</b>"), content["formatted_body"])
        assertEquals(JsonPrimitive("parent"), content.getValue("m.relates_to").jsonObject
            .getValue("m.in_reply_to").jsonObject["event_id"])
        assertEquals(Json.parseToJsonElement("""{"user_ids":["@a:test"],"room":true}"""), content["m.mentions"])
        assertFailsWith<IllegalStateException> { scheduledContent(DraftType.EDIT, text, null, null, 42) }
    }

    @Test
    fun updatesOnlyOneDelayEvenAtSameTime() {
        val first = Schedule("!room:test", "a", 42)
        val second = first.copy(delayId = "b")
        val both = listOf(first).change(second, true)
        assertTrue(deliveredSchedules(both, listOf(42L)).isEmpty())
        assertEquals(both.toSet(), deliveredSchedules(both, listOf(42L, 42L)))
        assertEquals(both, both.change(second, true))
        assertEquals(listOf(second), both.change(first, false).change(first, false))
    }

    @Test
    fun missingPublishedRowExpiresOnlyAfterGraceAndSuccessfulFetch() {
        val entry = Schedule("!room:test", "a", 600_000)
        val local = ScheduledItem(entry, published = true)
        val other = entry.copy(delayId = "b")
        assertEquals(listOf(local, ScheduledItem(other)),
            scheduledRows(listOf(local), listOf(other), 899_999, emptyList()))
        assertEquals(emptyList(), scheduledRows(listOf(local), emptyList(), 900_000, listOf(entry)))
        assertEquals(listOf(local), scheduledRows(listOf(local), null, 900_000, listOf(entry)))
        assertEquals(listOf(local), scheduledRows(listOf(local), listOf(entry), 900_000, emptyList()))
        val pending = local.copy(published = false)
        assertEquals(listOf(pending), scheduledRows(listOf(pending), emptyList(), 900_000, emptyList()))
    }

    @Test
    fun pollOnlyAroundDelivery() {
        fun row(time: Long) = ScheduledItem(Schedule("!room:test", "a", time))
        assertEquals(Long.MAX_VALUE, schedulePollDelay(emptyList(), 0))
        assertEquals(3_540_000L, schedulePollDelay(listOf(row(3_600_000)), 0))
        assertEquals(10_000L, schedulePollDelay(listOf(row(60_000)), 0))
        assertEquals(10_000L, schedulePollDelay(listOf(row(0)), 1))
        assertEquals(Long.MAX_VALUE, schedulePollDelay(listOf(row(0)), 300_000))
    }

    @Test
    fun previewAndCursorDoNotChangeTheScheduledReply() {
        val id = EventId("\$parent")
        val expected = DraftValue(DraftAuxState(inReplyTo = InReplyTo.NotLoaded(id)))
        val current = expected.copy(auxState = DraftAuxState(inReplyTo = InReplyTo.Error(id, "offline")),
            textSelection = TextRange(1))
        assertTrue(current.matchesScheduled(expected))
        assertFalse(current.copy(auxState = DraftAuxState()).matchesScheduled(expected))
    }
}
