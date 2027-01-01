package chat.schildi.revenge.compose.destination.conversation.event

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class TranscriptionCancellationTest {
    @Test fun cancellingUploadDisconnectsBlockedRequest() = runBlocking {
        var calls = 0
        val upload = launch(start = CoroutineStart.UNDISPATCHED) {
            disconnectOnCancellation { calls++ }
            awaitCancellation()
        }
        upload.cancelAndJoin()
        assertEquals(1, calls)
    }

    @Test fun normalCleanupDoesNotTriggerCancellationHandler() = runBlocking {
        var calls = 0
        disconnectOnCancellation { calls++ }.cancelAndJoin()
        assertEquals(0, calls)
    }
}
