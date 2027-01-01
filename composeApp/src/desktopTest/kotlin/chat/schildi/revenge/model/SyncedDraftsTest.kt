package chat.schildi.revenge.model

import com.beeper.android.messageformat.markdown.MatrixMarkdownContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncedDraftsTest {
    private val local = DraftBody("local")
    private val last = RemoteDraft("a", "local", 10000, "here")
    private val remote = RemoteDraft("b", "remote", 11000, "assistant", "\$event")
    private val state = DraftHistory(10000, last)

    private fun decide(
        body: DraftBody? = local,
        history: DraftHistory = state,
        incoming: RemoteDraft? = remote,
        now: Long = 20000,
        encrypted: Boolean = false,
    ) = decideDraft(body, history, incoming, now, "here", encrypted)

    @Test fun emptyComposer() = assertEquals(DraftAction.APPLY, decide(DraftBody(), DraftHistory()))
    @Test fun newer() = assertEquals(DraftAction.APPLY, decide())
    @Test fun older() = assertEquals(DraftAction.PUSH, decide(incoming = remote.copy(time = 9000)))
    @Test fun typing() = assertEquals(DraftAction.PUSH, decide(now = 12000))
    @Test fun pending() = assertEquals(DraftAction.PUSH, decide(DraftBody("changed")))
    @Test fun clockSkew() {
        val ahead = last.copy(time = 25000)
        assertEquals(DraftAction.PUSH, decide(DraftBody("changed"), state.copy(synced = ahead), ahead))
        assertEquals(DraftAction.APPLY, decide(history = state.copy(changed = 12000)))
    }
    @Test fun attachment() = assertEquals(DraftAction.KEEP, decide(body = null))
    @Test fun ownEcho() = assertEquals(DraftAction.KEEP, decide(incoming = last))
    @Test fun closingEditDoesNotRestoreCachedDraftAfterSend() {
        val cleared = state.copy(synced = last.copy(id = "clear", text = "", time = 15000), previousId = last.id)
        fun resume(history: DraftHistory, cached: RemoteDraft) =
            decideDraft(DraftBody(), history, cached, 20000, "here", encrypted = false, resumed = true)
        assertEquals(DraftAction.KEEP, resume(cleared, last))
        assertEquals(DraftAction.APPLY, resume(state, last))
        assertEquals(DraftAction.APPLY, resume(cleared, remote.copy(time = 19000)))
    }
    @Test fun afterSend() {
        val cleared = state.copy(synced = last.copy(text = ""), sent = remote.text)
        assertEquals(DraftAction.PUSH, decide(DraftBody(), cleared))
        assertEquals(DraftAction.PUSH, decide(DraftBody(), DraftHistory(clearing = true), null))
    }
    @Test fun sentCaptionClearsTextTypedBeforeAttaching() {
        fun sent(type: DraftType) = state.afterSent(
            DraftValue(DraftAuxState(type), MatrixMarkdownContent("local and more", emptyList())), 15000)
        val kept = setOf(DraftType.EDIT, DraftType.EDIT_CAPTION, DraftType.REACTION, DraftType.CUSTOM_STATE_EVENT)
        val cleared = requireNotNull(sent(DraftType.ATTACHMENT))
        assertEquals(DraftAction.PUSH, decide(DraftBody(), cleared, last))
        assertEquals(DraftAction.PUSH, decide(DraftBody(), cleared, remote))
        DraftType.entries.forEach { assertEquals(cleared.takeIf { _ -> it !in kept }, sent(it), it.name) }
    }
    @Test fun remoteClear() = assertEquals(DraftAction.APPLY, decide(incoming = remote.copy(text = "", reply = null)))
    @Test fun encrypted() = assertEquals(DraftAction.KEEP, decide(encrypted = true))
    @Test fun malformed() {
        val valid = """{"version":1,"id":"b","text":"remote","updated_ts":11000,"origin":"assistant","reply_to":"${'$'}event"}"""
        assertEquals(remote, parseDraft(valid))
        assertNull(parseDraft("{"))
        assertNull(parseDraft(valid.replace(":1,", ":2,")))
        assertNull(parseDraft(valid.replace("11000", "\"11000\"")))
        assertNull(parseDraft(valid.replace("remote", "x".repeat(20001))))
        assertNull(parseDraft(valid.replace("\$event", "invalid")))
    }
}
