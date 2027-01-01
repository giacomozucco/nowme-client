package chat.schildi.revenge.compose.destination.inbox

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InboxRowTest {
    @Test
    fun derivesCanonicalSpaceAvatarAcrossHierarchy() {
        val spaces = mapOf(
            "!child:x" to (null to "!parent:x"),
            "!parent:x" to ("mxc://x/avatar" to null),
        )
        assertEquals("mxc://x/avatar", deriveCanonicalSpaceAvatar("!child:x", spaces::get))
        assertNull(deriveCanonicalSpaceAvatar(null, spaces::get))
        assertNull(deriveCanonicalSpaceAvatar("!missing:x", spaces::get))
    }

    @Test
    fun breaksCyclesInCanonicalSpaceParents() {
        val selfLoop = mapOf("!a:x" to (null to "!a:x"))
        assertNull(deriveCanonicalSpaceAvatar("!a:x", selfLoop::get))

        val twoCycle = mapOf(
            "!a:x" to (null to "!b:x"),
            "!b:x" to (null to "!a:x"),
        )
        assertNull(deriveCanonicalSpaceAvatar("!a:x", twoCycle::get))
    }
}
