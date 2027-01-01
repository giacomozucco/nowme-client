package chat.schildi.revenge.model

import io.element.android.libraries.matrix.api.core.RoomId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

class MergedChatsTest {
    private val a = RoomId("!a:x")
    private val b = RoomId("!b:x")
    private val c = RoomId("!c:x")
    private val d = RoomId("!d:x")
    private fun MergedChatsContent.rooms() = people.map { it.rooms }

    @Test fun checksBothSidesAgainstFreshGroups() {
        val pair = MergedChatsContent().merge(a, b) { "1" }
        val own = pair.people.single()
        pair.checkPerson(a, own)
        pair.checkPerson(c, null)
        assertFails { pair.merge(c, d) { "2" }.checkPerson(c, null) }
        assertFails { pair.merge(a, d) { "2" }.checkPerson(b, own) }
        assertFails { pair.separate(b).checkPerson(b, own) }
    }

    @Test fun intermediateEchoDoesNotReplaceNewerWrite() {
        val empty = MergedChatsContent()
        val pair = empty.merge(a, b) { "1" }
        val three = pair.merge(a, c) { "2" }
        val pending = PendingMergedChats(three, listOf(empty, pair))
        assertEquals(three, pending.pending(empty)?.pending(pair)?.content)
        assertEquals(three, pending.pending(pair)?.pending(empty)?.content)
        assertNull(pending.pending(three))
        assertNull(pending.pending(empty.merge(c, d) { "3" }))
        val split = PendingMergedChats(empty, listOf(empty, pair))
        val echo = split.pending(empty)?.pending(pair)
        assertEquals(empty, echo?.content)
        assertNull(echo?.pending(empty))
    }

    @Test
    fun mergesAndSeparates() {
        val two = MergedChatsContent().merge(a, b) { "1" }
        assertEquals(listOf(listOf("!a:x", "!b:x")), two.rooms())
        assertEquals(two, two.merge(b, a) { "2" })
        val three = two.merge(c, a) { "2" }
        assertEquals(listOf(listOf("!c:x", "!a:x", "!b:x")), three.rooms())
        assertEquals(listOf(listOf("!c:x", "!b:x")), three.separate(a).rooms())
        assertEquals(emptyList(), two.separate(a).people)
    }

    @Test
    fun joinsTwoPeople() {
        val content = MergedChatsContent().merge(a, b) { "1" }.merge(c, d) { "2" }.merge(a, d) { "3" }
        assertEquals(listOf(listOf("!a:x", "!b:x", "!c:x", "!d:x")), content.rooms())
        assertEquals("1", content.people.single().id)
    }

    @Test
    fun readsOnlyWhatItUnderstands() {
        assertNull(parseMergedChats(null))
        assertEquals(emptyList(), parseMergedChats("{}")!!.people)
        val raw = """{"version":1,"x":2,"people":[{"id":"1","rooms":["!a:x","!b:x"]},{"id":"2","rooms":["!b:x","!c:x"]}]}"""
        assertEquals(listOf(listOf("!a:x", "!b:x")), parseMergedChats(raw)!!.rooms())
        val broken = """{"people":[{"id":"1","rooms":["!a:x"]},{"id":"2","rooms":["!a:x","!b:x"]}]}"""
        assertEquals(listOf(listOf("!a:x", "!b:x")), parseMergedChats(broken)!!.rooms())
        assertFails { parseMergedChats("""{"version":2}""") }
        assertFails { parseMergedChats("not json") }
    }
}
