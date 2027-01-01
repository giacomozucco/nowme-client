package chat.schildi.revenge.model.conversation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MergedTimelineTest {
    @Test fun newestIncompleteBoundaryLimitsAllRooms() {
        val first = HistoryWindow("first", 20L, true)
        val second = HistoryWindow("second", 40L, true)
        val complete = HistoryWindow("complete", 60L, false)
        assertEquals(second, limitingWindow(listOf(first, second, complete)))
        assertEquals(first, limitingWindow(listOf(first, second.copy(oldest = 10L), complete)))
        assertNull(limitingWindow(listOf(complete)))
    }

    @Test fun emptyRoomDoesNotLimitLoadedHistory() {
        val empty = HistoryWindow("empty", null, true)
        val loaded = HistoryWindow("loaded", 30L, true)
        assertNull(limitingWindow(listOf(empty)))
        assertEquals(loaded, limitingWindow(listOf(loaded, empty)))
        assertEquals(loaded, limitingWindow(listOf(loaded, empty.copy(hasMore = false))))
    }

    @Test fun unreadStartsInRoomOrderBeforeInterleaving() {
        val events = listOf("read", "membership", "redaction", "message")
        assertEquals("membership", firstAfterMarker(events) { it == "read" })
        assertNull(firstAfterMarker(events) { it == "absent" })
        assertNull(firstAfterMarker(events) { it == "message" })
    }

    @Test fun equalBoundariesHaveStablePriority() {
        val first = HistoryWindow("first", 30L, true)
        val second = first.copy(source = "second")
        assertEquals(first, limitingWindow(listOf(first, second)))
        assertEquals(second, limitingWindow(listOf(first.copy(hasMore = false), second)))
    }

    @Test fun interleavesWithoutCrossingTheBoundary() {
        val events = listOf("a" to 10L, "a" to 50L, "b" to 20L, "b" to 50L)
        val limit = HistoryWindow("b", 20L, true)
        assertEquals(
            listOf("b" to 20L, "a" to 50L, "b" to 50L),
            visibleHistory(events, limit) { it.second },
        )
        assertEquals(events.sortedBy { it.second }, visibleHistory(events, limit.copy(oldest = null)) { it.second })
        assertEquals(listOf(10L, 20L, 50L, 50L), visibleHistory(events, null) { it.second }.map { it.second })
    }
}
