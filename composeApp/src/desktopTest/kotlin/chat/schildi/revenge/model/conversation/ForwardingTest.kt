package chat.schildi.revenge.model.conversation

import chat.schildi.revenge.model.ScopedRoomKey
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

// NowMe
class ForwardingTest {
    private fun room(id: String, name: String, person: String) = ForwardTarget(
        ScopedRoomKey(SessionId("@me:example.org"), RoomId("!$id:example.org")),
        name, "work", null, listOf(person)
    )

    @Test fun matchesChatAndPersonKeepingInboxOrder() {
        val recent = room("a", "Zürich", "José")
        val older = room("b", "Caffè", "ZURICH")
        val rooms = listOf(recent, room("c", "London", "Sam"), older)
        assertEquals(rooms, rooms.matchingTargets(" "))
        assertEquals(listOf(recent, older), rooms.matchingTargets(" zuRICH "))
        assertEquals(listOf(recent), rooms.matchingTargets("JOSE"))
        assertEquals(listOf(older), rooms.matchingTargets("caffe"))
    }

    @Test fun retryResumesOnlyFailedRoomsInMessageOrder() = runBlocking {
        val progress = ForwardProgress(listOf("a", "b", "c", "a"), 3)
        val sent = mutableListOf<String>()
        val attempts = mutableListOf<String>()
        suspend fun attempt(fail: Boolean) = progress.attempt { key, enqueue ->
            attempts.add(key)
            if (fail && key == "c") error("room unavailable")
            enqueue { index ->
                if (fail && key == "a" && index == 1) error("send failed")
                sent.add("$key$index")
            }
        }
        assertEquals(listOf("a", "c"), attempt(true))
        assertEquals(emptyList(), attempt(false))
        assertEquals(emptyList(), attempt(false))
        assertEquals(listOf("a", "b", "c", "a", "c"), attempts)
        assertEquals(listOf("a0", "b0", "b1", "b2", "a1", "a2", "c0", "c1", "c2"), sent)
    }
}
