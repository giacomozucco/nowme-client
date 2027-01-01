package chat.schildi.revenge.nowme

import chat.schildi.revenge.matrix.FailureReport
import chat.schildi.revenge.matrix.PendingFailure
import chat.schildi.revenge.matrix.SendFailure
import chat.schildi.revenge.matrix.uploadError
import kotlin.test.*

class SendFailuresTest {
    private fun failure(ts: Long) =
        SendFailure("tx$ts", "!room", "m.text", 0, "network", "Offline", "device", ts)

    @Test fun mergeAcrossDevicesAndReplay() {
        val remote = failure(1).copy(device = "remote")
        val local = failure(2)
        val report = FailureReport(failures = listOf(remote, local))
        val newer = local.copy(ts = 3)
        val merged = report.merge(listOf(newer, local), emptySet())
        assertEquals(listOf(newer, remote), merged.failures)
        assertEquals(merged, merged.merge(listOf(newer), emptySet()))
        assertEquals(listOf(remote), merged.merge(listOf(local), setOf(local.id)).failures)
    }

    @Test fun capAfterDeduplication() {
        val entries = (1L..25L).map(::failure)
        val report = FailureReport().merge(entries + entries, emptySet())
        assertEquals(entries.takeLast(20).reversed(), report.failures)
    }

    @Test fun recoverableDeadline() {
        var now = 100L
        val clock = { now }
        val pending = PendingFailure(failure(clock()), true)
        assertFalse(pending.due(clock()))
        assertTrue(pending.copy(recoverable = false).due(clock()))
        now += 600_000
        assertFalse(pending.due(clock()))
        now++
        assertTrue(pending.due(clock()))
    }

    @Test fun uploadLimit() {
        assertNull(uploadError(100, null))
        assertNull(uploadError(100, 100))
        assertEquals("Too large: 237 MB, the server accepts 100 MB", uploadError(237_000_000, 100_000_000))
    }
}
