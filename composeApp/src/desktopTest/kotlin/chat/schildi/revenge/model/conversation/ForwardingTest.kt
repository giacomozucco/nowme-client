package chat.schildi.revenge.model.conversation

import chat.schildi.revenge.model.ScopedRoomKey
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// NowMe
class ForwardingTest {
    private val session = SessionId("@me:example.org")

    private fun room(id: String, name: String, person: String, account: String = "work") = ForwardTarget(
        ScopedRoomKey(session, RoomId("!$id:example.org")),
        name, account, null, listOf(person)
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

    @Test fun mergedEntryMatchesPersonAndNetworksAndRespectsChoice() {
        val signal = ForwardChoice(room("s", "Anna (Signal)", "Anna S.", "Signal · @me:example.org"), "Signal")
        val whatsapp = ForwardChoice(room("w", "Anna (WhatsApp)", "Anna W.", "WhatsApp · @me:example.org"), "WhatsApp")
        val anna = ForwardEntry("person:anna", "Anna", null, session, listOf(signal, whatsapp))
        val bob = ForwardEntry("room:bob", "Bob", null, session, listOf(ForwardChoice(room("b", "Bob", "Bob"), "Telegram")))
        val entries = listOf(anna, bob)

        assertEquals(entries, entries.matchingEntries(""))
        assertEquals(listOf(anna), entries.matchingEntries("anna"))
        assertEquals(listOf(anna), entries.matchingEntries("whatsapp"))
        assertEquals(listOf(bob), entries.matchingEntries("bob"))

        // Defaults to the first (latest) choice, respects explicit selection, and skips non-writable rooms.
        assertEquals(signal, anna.activeChoice(null, emptyMap()))
        assertEquals(whatsapp, anna.activeChoice(whatsapp.target.key, emptyMap()))
        assertEquals(whatsapp, anna.activeChoice(null, mapOf(signal.target.key to false)))
        assertEquals(signal, anna.activeChoice(whatsapp.target.key, mapOf(whatsapp.target.key to false)))
        assertNull(anna.activeChoice(null, mapOf(signal.target.key to false, whatsapp.target.key to false)))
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
