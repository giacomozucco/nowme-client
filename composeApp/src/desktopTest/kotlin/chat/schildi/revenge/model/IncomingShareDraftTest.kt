package chat.schildi.revenge.model

import com.beeper.android.messageformat.markdown.MatrixMarkdownContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.media.MediaSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IncomingShareDraftTest {
    @Test fun appendsOnlyAfterExistingText() {
        val shared = MatrixMarkdownContent("shared")
        assertEquals("draft\nshared", MatrixMarkdownContent("draft").appendShare(shared).text)
        assertEquals("shared", MatrixMarkdownContent("").appendShare(shared).text)
    }

    private fun file(index: Int): Attachment = Attachment.Generic(
        DraftAttachmentSource.Remote(MediaSource("mxc://example.org/$index"), "$index.txt"),
        FileInfo(null, null, null, null),
    )

    @Test fun appendRemoveAndLimit() {
        val files = List(20, ::file)
        val full = DraftAuxState().addFiles(files.take(2)).addFiles(files.drop(2))
        assertEquals(files, full.attachments)
        assertEquals(full, full.addFiles(listOf(file(20))))
        assertEquals(files.take(1) + files.drop(2), full.removeFile(1).attachments)
        assertEquals(DraftType.TEXT, DraftAuxState().addFiles(files.take(1)).removeFile(0).type)
    }

    @Test fun stopsOnFailureAndRetryHasNoCaptionOrReply() = runBlocking {
        val reply = InReplyTo.NotLoaded(EventId("\$event:x"))
        val files = List(4, ::file)
        var draft = DraftAuxState(inReplyTo = reply).addFiles(files)
        val attempts = mutableListOf<Attachment>()
        val result = draft.queueFiles("caption", send = { index, item, caption, quote ->
            attempts.add(item)
            assertEquals(if (index == 0) "caption" else null, caption)
            assertEquals(if (index == 0) reply else null, quote)
            if (index == 2) Result.failure(IllegalStateException()) else Result.success(Unit)
        }, progress = { draft = it })
        assertTrue(result.isFailure)
        assertEquals(files.take(3), attempts)
        assertEquals(files.drop(2), draft.attachments)
        assertNull(draft.inReplyTo)
        draft.queueFiles(null, send = { _, item, caption, quote ->
            attempts.add(item)
            assertNull(caption)
            assertNull(quote)
            Result.success(Unit)
        }, progress = {}).getOrThrow()
        assertEquals(files.take(3) + files.drop(2), attempts)
    }

    @Test fun restoresSingleAndMultipleFiles() = runBlocking {
        for (count in listOf(1, 3)) {
            val files = List(count, ::file)
            val record = PersistedDraft("session", "room", type = DraftType.ATTACHMENT, text = "",
                attachments = files.map { it.toPersistedAttachment() })
            val decoded = Json.decodeFromString<PersistedDraft>(Json.encodeToString(record))
            assertEquals(files, decoded.restore()?.auxState?.attachments)
        }
    }
}
