package chat.schildi.revenge.model.conversation

import io.element.android.libraries.matrix.api.core.EventId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplyComposerTest {
    private val opened = EventId("\$opened")
    private val child = EventId("\$child")
    private val initial = ReplyComposer(opened, "hello")

    @Test fun targetChoice() {
        assertEquals(opened, initial.target)
        val selected = initial.select(child)
        assertEquals(child, selected.target)
        assertEquals(selected, selected.select(null))
        assertEquals(initial, selected.select(opened))
    }

    @Test fun pendingSendLocksTargetAndRejectsDoubleTap() {
        val pending = initial.select(child).begin()!!
        assertNull(pending.begin())
        assertEquals(child, pending.select(opened).target)
        assertEquals("hello", pending.draft)
        assertEquals("", pending.finish(true) { "" }.draft)
    }

    @Test fun failureKeepsTextAndParentForRetry() {
        val failed = initial.select(child).begin()!!.finish(false) { error("must not clear") }
        assertTrue(failed.failed)
        assertFalse(failed.sending)
        assertEquals("hello", failed.draft)
        assertEquals(child, failed.begin()!!.target)
    }
}
