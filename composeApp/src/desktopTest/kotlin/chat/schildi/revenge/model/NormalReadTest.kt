package chat.schildi.revenge.model

import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import kotlin.test.*

class NormalReadTest {
    @Test fun absentData() {
        assertNull(readNormalData { Result.failure(Exception("M_NOT_FOUND: missing")) }.getOrThrow())
        assertNull(readNormalData { error("Account data not found") }.getOrThrow())
        assertTrue(readNormalData { error("Room not found") }.isFailure)
        assertTrue(readNormalData { error("Permission denied") }.isFailure)
    }

    @Test fun structuredErrorTakesPrecedence() {
        val missing = ClientException.MatrixApi(ErrorKind.NotFound, "M_NOT_FOUND", "Missing", null)
        val denied = ClientException.MatrixApi(ErrorKind.Forbidden, "M_FORBIDDEN", "Not found", null)
        assertNull(readNormalData { throw missing }.getOrThrow())
        assertSame(denied, readNormalData { throw denied }.exceptionOrNull())
    }

    @Test fun missingSummary() {
        assertEquals(NormalMark("event", 123L), normalBoundary(null, "event", 123L))
        assertEquals(NormalMark(null, 123L), normalBoundary(null, null, 123L))
    }
}
