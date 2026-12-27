package chat.schildi.revenge.model

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals

class RoomBatchTest {
    @Test fun boundedReadsPreserveOrder() = runBlocking {
        var active = 0
        var peak = 0
        val keys = (1..11).toList()
        val result = keys.readInBatches {
            peak = maxOf(peak, ++active)
            repeat(12 - it) { yield() }
            active--
            it
        }
        assertEquals(keys, result)
        assertEquals(4, peak)
    }
}
