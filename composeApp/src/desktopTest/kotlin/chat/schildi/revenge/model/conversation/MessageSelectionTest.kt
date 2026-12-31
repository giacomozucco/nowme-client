package chat.schildi.revenge.model.conversation

import kotlin.test.Test
import kotlin.test.assertEquals

class MessageSelectionTest {
    @Test fun toggleAndSort() {
        val selected = mapOf("b" to 2).toggleMessage("a", 1)
        assertEquals(listOf(1, 2), selected.values.chronological { it.toLong() })
        assertEquals(mapOf("a" to 1), selected.toggleMessage("b", 3))
    }

    @Test fun range() {
        val ids = listOf("a", "b", "c", "d")
        assertEquals(1..3, ids.rangeBetween("d", "b"))
        assertEquals(1..3, ids.rangeBetween("b", "d"))
        assertEquals(null, ids.rangeBetween(null, "b"))
        assertEquals(null, ids.rangeBetween("x", "b"))
    }

    @Test fun wordsAreNotReactions() {
        assertEquals(listOf(false, false, false, false, true), listOf("👍", "+1", "ok", ":smile:", "va bene").map { it.looksLikeReply() })
    }

    @Test fun skipOthersWithoutPermission() {
        val messages = listOf(true, false, false)
        assertEquals(2, messages.redactionPlan(false) { it }.second.size)
        assertEquals(0, messages.redactionPlan(true) { it }.second.size)
    }
}
