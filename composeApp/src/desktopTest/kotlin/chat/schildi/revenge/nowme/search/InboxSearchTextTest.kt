/*
 * NowMe: tests for the inbox search helpers.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.nowme.search

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.LegacyCallInviteContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InboxSearchTextTest {
    @Test
    fun foldRemovesAccentsAndCase() {
        assertEquals("perche cosi", InboxSearchText.fold("Perché Così"))
    }

    @Test
    fun everyWordMustMatchAndPrefixesRankFirst() {
        val words = InboxSearchText.words("mar ros")
        assertEquals(0, InboxSearchText.matchRank("Mario Rossi", words))
        assertEquals(1, InboxSearchText.matchRank("Mario Carrossi", words))
        assertNull(InboxSearchText.matchRank("Mario Bianchi", words))
        assertNull(InboxSearchText.matchRank(null, words))
    }

    @Test
    fun accentInsensitiveRoomNames() {
        assertEquals(0, InboxSearchText.matchRank("Caffè Lugano", InboxSearchText.words("caffe")))
    }

    @Test
    fun excerptKeepsShortTextAndCutsLongTextBeforeTheMatch() {
        assertEquals("breve testo", InboxSearchText.excerpt("breve\ntesto", listOf("testo")))
        val long = "a".repeat(60) + " parola chiave " + "b".repeat(60)
        val excerpt = InboxSearchText.excerpt(long, listOf("chiave"))
        assertTrue(excerpt.startsWith("…"))
        assertTrue(excerpt.contains("chiave"))
    }

    @Test
    fun hitsAreDedupedByRoomAndEventAndNewestFirst() {
        fun hit(session: String, event: String, ts: Long) = InboxMessageHit(
            sessionId = SessionId(session),
            roomId = RoomId("!room:example.org"),
            eventId = EventId(event),
            senderId = UserId("@a:example.org"),
            senderProfile = ProfileDetails.Unavailable,
            content = LegacyCallInviteContent,
            timestamp = ts,
        )
        val merged = InboxMessageSearch.mergeHits(
            listOf(
                hit("@one:example.org", "\$old", 1),
                hit("@one:example.org", "\$new", 3),
                hit("@two:example.org", "\$new", 3),
                hit("@two:example.org", "\$mid", 2),
            )
        )
        assertEquals(listOf("\$new", "\$mid", "\$old"), merged.map { it.eventId.value })
        assertEquals("@one:example.org", merged.first().sessionId.value)
    }
}
