package chat.schildi.revenge.model

import com.beeper.android.messageformat.markdown.MatrixMarkdownContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IncomingShareDraftTest {
    @Test fun appendsOnlyAfterExistingText() {
        val shared = MatrixMarkdownContent("shared")
        assertEquals("draft\nshared", MatrixMarkdownContent("draft").appendShare(shared).text)
        assertEquals("shared", MatrixMarkdownContent("").appendShare(shared).text)
    }

    @Test fun keepsReplyUnlessReplacingAttachment() {
        val reply = InReplyTo.NotLoaded(EventId("\$event:x"))
        val aux = DraftAuxState(inReplyTo = reply)
        val file = Attachment.Generic(DraftAttachmentSource.Local("test", false), FileInfo(null, null, null, null))
        assertEquals(reply, aux.withShare(null).inReplyTo)
        assertEquals(aux.copy(type = DraftType.ATTACHMENT, attachment = file), aux.withShare(file))
        assertNull(aux.withShare(file).withShare(null).inReplyTo)
    }
}
