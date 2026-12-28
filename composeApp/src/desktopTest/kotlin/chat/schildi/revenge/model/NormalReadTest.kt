package chat.schildi.revenge.model

import kotlin.test.*

class NormalReadTest {
    @Test fun absentData() {
        assertNull(readNormalData { Result.failure(Exception("M_NOT_FOUND: missing")) }.getOrThrow())
        assertNull(readNormalData { error("Account data not found") }.getOrThrow())
        assertTrue(readNormalData { error("Room not found") }.isFailure)
        assertTrue(readNormalData { error("Permission denied") }.isFailure)
    }

    @Test fun missingSummary() {
        assertEquals(NormalMark("event", 123L), normalBoundary(null, "event", 123L))
        assertEquals(NormalMark(null, 123L), normalBoundary(null, null, 123L))
    }
}
