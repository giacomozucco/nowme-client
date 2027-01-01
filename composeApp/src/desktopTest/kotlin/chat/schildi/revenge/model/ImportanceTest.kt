package chat.schildi.revenge.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class ImportanceTest {
    @Test fun sdkExceptionsBecomeFailures() = runBlocking {
        val error = IllegalStateException("Room closed")
        assertSame(error, importanceResult { throw error }.exceptionOrNull())
        assertSame(error, importanceResult { Result.failure(error) }.exceptionOrNull())
    }

    @Test fun cancellationPropagates() {
        runBlocking {
            assertFailsWith<CancellationException> { importanceResult { throw CancellationException() } }
            assertFailsWith<CancellationException> { importanceResult { Result.failure(CancellationException()) } }
        }
    }

    @Test fun archivePreservesDismissalMark() {
        val old = NormalMark("\$old", 100L)
        val fresh = NormalMark("\$new", 200L)
        val undo = NormalUndo(1L, favorite = false, unread = false, mark = old, written = fresh, archived = false)
        assertEquals(old, nextNormalMark(favorite = false, value = true, undo = null, old = old) { fresh })
        assertEquals(old, nextNormalMark(favorite = false, value = false, undo = null, old = old) { fresh })
        assertNull(nextNormalMark(favorite = true, value = true, undo = null, old = old) { fresh })
        assertEquals(fresh, nextNormalMark(favorite = true, value = false, undo = null, old = old) { fresh })
        assertEquals(old, nextNormalMark(favorite = true, value = false, undo = undo, old = fresh) { fresh })
    }
}
