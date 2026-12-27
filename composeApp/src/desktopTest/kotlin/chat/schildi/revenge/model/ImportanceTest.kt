package chat.schildi.revenge.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFailsWith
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
}
