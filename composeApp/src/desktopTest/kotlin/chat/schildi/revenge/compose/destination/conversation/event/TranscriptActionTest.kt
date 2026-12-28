package chat.schildi.revenge.compose.destination.conversation.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TranscriptActionTest {
    @Test fun bulkNeverHidesOrRestartsExistingTranscripts() {
        for (configured in listOf(false, true)) {
            assertEquals(TranscriptAction.SHOW, transcriptAction(false, true, configured))
            assertEquals(TranscriptAction.TOGGLE, transcriptAction(true, true, configured))
        }
    }

    @Test fun missingOrFailedTranscriptsNeedAServer() {
        for (single in listOf(false, true)) {
            assertEquals(TranscriptAction.START, transcriptAction(single, false, true))
            assertNull(transcriptAction(single, false, false))
        }
    }
}
