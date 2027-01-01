package chat.schildi.revenge.model.conversation

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.yield
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplyThreadTreeTest {
    @Test
    fun replyScopeStartsAtFocusAndExcludesMissingRows() {
        val rows = buildReplyThreadTree("b", listOf(
            ReplyTreeInput("a", null, 1),
            ReplyTreeInput("b", "a", 2),
            ReplyTreeInput("c", "b", 3),
            ReplyTreeInput("d", "c", 4),
        ).associateBy { it.eventId })
        val depth = rows.single { it.isFocus }.depth
        assertEquals(listOf("b", "c", "d"), rows.filter { it.inReplyScope(depth) }.map { it.eventId })
        assertFalse(ReplyTreeRow("b", depth, true, isMissing = true).inReplyScope(depth))
    }

    @Test
    fun onlyHideSentEchoWhenItsRemoteEventIsPresent() {
        val id = EventId("\$reply")
        val sent = LocalEventSendState.Sent(id)
        assertTrue(isConfirmedEcho(null, sent, setOf(id)))
        assertFalse(isConfirmedEcho(id, sent, setOf(id)))
        assertFalse(isConfirmedEcho(null, sent, setOf(EventId("\$other"))))
        assertFalse(isConfirmedEcho(null, null, setOf(id)))
    }

    private val idle = Timeline.PaginationStatus(isPaginating = false, hasMoreToLoad = true)

    @Test
    fun busyTimelineWaitsAndStopsIfOtherRequestReachedEnd() = runBlocking {
        val status = MutableStateFlow(idle.copy(isPaginating = true))
        val scan = launch { scanReplyPages(1, status) { error("Already at end") } }
        yield()
        assertTrue(scan.isActive)
        status.value = idle.copy(hasMoreToLoad = false)
        scan.join()
    }


    @Test
    fun forwardScanContinuesBeyondFivePagesAndResumesAtLimit() = runBlocking {
        var pages = 0
        scanReplyPages(REPLY_FORWARD_PAGES, MutableStateFlow(idle)) { ++pages == 115 }
        assertEquals(100, pages)
        scanReplyPages(REPLY_FORWARD_PAGES, MutableStateFlow(idle)) { ++pages == 115 }
        assertEquals(115, pages)
    }

    @Test
    fun cancellationStopsBeforeNextPage() = runBlocking {
        var pages = 0
        launch {
            scanReplyPages(REPLY_FORWARD_PAGES, MutableStateFlow(idle)) {
                pages++
                cancel()
                false
            }
        }.join()
        assertEquals(1, pages)
    }

    @Test
    fun explicitThreadReplyButNotFallbackLinksToParent() {
        fun raw(fallback: Boolean) = """
            {"content":{"m.relates_to":{"rel_type":"m.thread","event_id":"root",
            "is_falling_back":$fallback,"m.in_reply_to":{"event_id":"parent"}}}}
        """
        assertNull(parseInReplyToEventId(raw(true)))
        assertEquals("parent", parseInReplyToEventId(raw(false)))
    }

    @Test
    fun recentGrandchildJoinsWhenIntermediatePageArrives() {
        val nodes = listOf(
            ReplyTreeInput("focus", "root", 1L),
            ReplyTreeInput("root", null, 0L),
            ReplyTreeInput("sibling", "root", 2L),
            ReplyTreeInput("recent", "middle", 4L),
        ).associateBy { it.eventId }.toMutableMap()
        fun ids(focus: String) = buildReplyThreadTree(focus, nodes).map { it.eventId }
        assertEquals(listOf("root", "focus"), ids("focus"))
        nodes["middle"] = ReplyTreeInput("middle", "focus", 3L)
        assertEquals(listOf("root", "focus", "middle", "recent"), ids("focus"))
        assertEquals(listOf("root", "focus", "middle", "recent", "sibling"), ids("root"))
    }

    @Test
    fun plainHtmlReplyToBotReplyInUnencryptedRoom() {
        val events = listOf(
            "root" to """{"sender":"@human:example.org","type":"m.room.message","origin_server_ts":1,
                "content":{"msgtype":"m.text","body":"How?"}}""",
            "bot" to """{"sender":"@bot:example.org","type":"m.room.message","origin_server_ts":2,
                "content":{"msgtype":"m.text","body":"Run help","format":"org.matrix.custom.html",
                "formatted_body":"<ol><li><code>help</code> <a href='https://example.org'>Docs</a></li></ol>",
                "m.relates_to":{"m.in_reply_to":{"event_id":"root"}}}}""",
            "followup" to """{"sender":"@human:example.org","type":"m.room.message","origin_server_ts":3,
                "content":{"msgtype":"m.text","body":"Thanks","m.relates_to":{"m.in_reply_to":{"event_id":"bot"}}}}""",
        )
        val nodes = events.associate { (id, json) ->
            val meta = assertNotNull(parseRawEventMeta(json))
            assertFalse(meta.isEncrypted)
            id to ReplyTreeInput(id, meta.inReplyToEventId, meta.timestamp)
        }
        for (focus in listOf("bot", "followup")) {
            assertEquals(
                listOf(
                    ReplyTreeRow("root", 0, false),
                    ReplyTreeRow("bot", 1, focus == "bot"),
                    ReplyTreeRow("followup", 2, focus == "followup"),
                ),
                buildReplyThreadTree(focus, nodes),
            )
        }
    }

    @Test
    fun linearChainOrdersOldestAncestorToNewestReply() {
        val nodes = listOf(
            ReplyTreeInput("a", null, 100L),
            ReplyTreeInput("b", "a", 200L),
            ReplyTreeInput("c", "b", 300L),
            ReplyTreeInput("d", "c", 400L),
            ReplyTreeInput("e", "d", 500L),
        ).associateBy { it.eventId }

        val rows = buildReplyThreadTree("c", nodes)

        assertEquals(
            listOf(
                ReplyTreeRow("a", depth = 0, isFocus = false),
                ReplyTreeRow("b", depth = 1, isFocus = false),
                ReplyTreeRow("c", depth = 2, isFocus = true),
                ReplyTreeRow("d", depth = 3, isFocus = false),
                ReplyTreeRow("e", depth = 4, isFocus = false),
            ),
            rows,
        )
    }

    @Test
    fun branchesGroupSubtreesUnderParentInChronologicalSiblingOrder() {
        // Focus is "root". It has two direct replies "r1" (t=20) and "r2" (t=30),
        // plus an unrelated sibling off an ancestor that must NOT appear.
        val nodes = listOf(
            ReplyTreeInput("anc", null, 1L),
            ReplyTreeInput("unrelated", "anc", 5L),
            ReplyTreeInput("root", "anc", 10L),
            ReplyTreeInput("r2", "root", 30L),
            ReplyTreeInput("r1", "root", 20L),
            ReplyTreeInput("r1_child_late", "r1", 50L),
            ReplyTreeInput("r1_child_early", "r1", 25L),
            ReplyTreeInput("r2_child", "r2", 35L),
        ).associateBy { it.eventId }

        val rows = buildReplyThreadTree("root", nodes)

        assertEquals(
            listOf(
                ReplyTreeRow("anc", depth = 0, isFocus = false),
                ReplyTreeRow("root", depth = 1, isFocus = true),
                ReplyTreeRow("r1", depth = 2, isFocus = false, indent = 1),
                ReplyTreeRow("r1_child_early", depth = 3, isFocus = false, indent = 2),
                ReplyTreeRow("r1_child_late", depth = 3, isFocus = false, indent = 2, previewParentIndex = 2),
                ReplyTreeRow("r2", depth = 2, isFocus = false, indent = 1, previewParentIndex = 1),
                ReplyTreeRow("r2_child", depth = 3, isFocus = false, indent = 1),
            ),
            rows,
        )
    }

    @Test
    fun cycleInAncestorsStopsCleanlyWithoutDuplicates() {
        val nodes = listOf(
            ReplyTreeInput("a", "b", 100L),
            ReplyTreeInput("b", "a", 200L),
            ReplyTreeInput("c", "b", 300L),
        ).associateBy { it.eventId }

        val rows = buildReplyThreadTree("c", nodes)

        assertEquals(
            listOf(
                ReplyTreeRow("a", depth = 0, isFocus = false),
                ReplyTreeRow("b", depth = 1, isFocus = false),
                ReplyTreeRow("c", depth = 2, isFocus = true),
            ),
            rows,
        )
    }

    @Test
    fun selfCycleDoesNotLoop() {
        val nodes = mapOf(
            "a" to ReplyTreeInput("a", "a", 100L),
            "b" to ReplyTreeInput("b", "a", 200L),
        )

        val rows = buildReplyThreadTree("a", nodes)

        assertEquals(
            listOf(
                ReplyTreeRow("a", depth = 0, isFocus = true),
                ReplyTreeRow("b", depth = 1, isFocus = false),
            ),
            rows,
        )
    }

    @Test
    fun cycleInDescendantsDoesNotLoop() {
        val cyclicNodes = mapOf(
            "root" to ReplyTreeInput("root", "d2", 10L),
            "d1" to ReplyTreeInput("d1", "root", 20L),
            "d2" to ReplyTreeInput("d2", "d1", 30L),
        )

        val rows = buildReplyThreadTree("root", cyclicNodes)

        assertEquals(
            listOf(
                ReplyTreeRow("d1", depth = 0, isFocus = false),
                ReplyTreeRow("d2", depth = 1, isFocus = false),
                ReplyTreeRow("root", depth = 2, isFocus = true),
            ),
            rows,
        )
        assertEquals(rows.size, rows.map { it.eventId }.toSet().size)
    }

    @Test
    fun missingParentProducesPlaceholderRowAtTop() {
        val nodes = listOf(
            ReplyTreeInput("b", "missing_a", 200L),
            ReplyTreeInput("c", "b", 300L),
            ReplyTreeInput("d", "c", 400L),
        ).associateBy { it.eventId }

        val rows = buildReplyThreadTree("c", nodes)

        assertEquals(
            listOf(
                ReplyTreeRow("missing_a", depth = 0, isFocus = false, isMissing = true),
                ReplyTreeRow("b", depth = 1, isFocus = false, isMissing = false),
                ReplyTreeRow("c", depth = 2, isFocus = true, isMissing = false),
                ReplyTreeRow("d", depth = 3, isFocus = false, isMissing = false),
            ),
            rows,
        )
    }

    @Test
    fun orderingBreaksTiesByTimelineOrderThenEventId() {
        val nodes = listOf(
            ReplyTreeInput("root", null, 100L, timelineOrder = 0),
            ReplyTreeInput("r_b", "root", 200L, timelineOrder = 2),
            ReplyTreeInput("r_a", "root", 200L, timelineOrder = 1),
            ReplyTreeInput("r_tie_2", "root", 200L, timelineOrder = 3),
            ReplyTreeInput("r_tie_1", "root", 200L, timelineOrder = 3),
            ReplyTreeInput("r_no_ts", "root", null, timelineOrder = 0),
        ).associateBy { it.eventId }

        val rows = buildReplyThreadTree("root", nodes)

        assertEquals(
            listOf("root", "r_a", "r_b", "r_tie_1", "r_tie_2", "r_no_ts"),
            rows.map { it.eventId },
        )
    }

    @Test
    fun linearChainStaysFlatAcrossFocus() {
        val nodes = (0 until 30).associate { i ->
            i.toString() to ReplyTreeInput(i.toString(), if (i == 0) null else (i - 1).toString(), i.toLong())
        }
        val rows = buildReplyThreadTree("10", nodes)
        assertEquals((0 until 30).toList(), rows.map { it.depth })
        assertTrue(rows.all { it.indent == 0 && it.previewParentIndex == null })
    }

    @Test
    fun nestedForksCapIndentButKeepDepthAndParent() {
        val nodes = (1..4).flatMap { i ->
            listOf(
                ReplyTreeInput("$i", "${i - 1}", 1L),
                ReplyTreeInput("side$i", "${i - 1}", 2L),
            )
        }.associateBy { it.eventId }
        val rows = buildReplyThreadTree("0", nodes)
        assertTrue(rows.first().isMissing)
        assertEquals(listOf(0, 1, 2, 3, 3, 3, 3, 2, 1), rows.map { it.indent })
        assertEquals(4, rows[4].depth)
        assertNull(rows[4].previewParentIndex)
        assertEquals(3, rows[5].previewParentIndex)
        assertEquals(0, rows.last().previewParentIndex)
    }

    @Test
    fun parseRawEventMetaExtractsReplySenderTimestampAndStatus() {
        val replyJson = """
            {
              "type": "m.room.message",
              "sender": "@alice:example.org",
              "origin_server_ts": 1700000001234,
              "content": {
                "msgtype": "m.text",
                "body": "yes",
                "m.relates_to": {
                  "m.in_reply_to": {
                    "event_id": "${'$'}parent1"
                  }
                }
              }
            }
        """.trimIndent()
        val meta = parseRawEventMeta(replyJson)
        assertNotNull(meta)
        assertEquals("\$parent1", meta.inReplyToEventId)
        assertEquals(1700000001234L, meta.timestamp)
        assertEquals("@alice:example.org", meta.senderId)
        assertFalse(meta.isRedacted)
        assertFalse(meta.isEncrypted)

        val redactedJson = """
            {
              "type": "m.room.message",
              "sender": "@bob:example.org",
              "origin_server_ts": 1700000000000,
              "content": {},
              "unsigned": {
                "redacted_because": { "event_id": "${'$'}red1" }
              }
            }
        """.trimIndent()
        val redacted = parseRawEventMeta(redactedJson)
        assertNotNull(redacted)
        assertNull(redacted.inReplyToEventId)
        assertTrue(redacted.isRedacted)
        assertFalse(redacted.isEncrypted)

        val encryptedJson = """
            {
              "type": "m.room.encrypted",
              "sender": "@carol:example.org",
              "origin_server_ts": 1700000000500,
              "content": { "algorithm": "m.megolm.v1.aes-sha2" }
            }
        """.trimIndent()
        val encrypted = parseRawEventMeta(encryptedJson)
        assertNotNull(encrypted)
        assertTrue(encrypted.isEncrypted)
        assertFalse(encrypted.isRedacted)

        assertNull(parseRawEventMeta(null))
        assertNull(parseRawEventMeta("not json"))
    }

    @Test
    fun isEventNotFoundErrorDistinguishesNotFoundFromTransientFailures() {
        assertTrue(
            isEventNotFoundError(
                ClientException.MatrixApi(ErrorKind.NotFound, "M_NOT_FOUND", "Event not found", null)
            )
        )
        assertFalse(
            isEventNotFoundError(
                ClientException.MatrixApi(ErrorKind.Forbidden, "M_FORBIDDEN", "M_NOT_FOUND", null)
            )
        )
        assertFalse(
            isEventNotFoundError(
                ClientException.Generic("error sending request for url", null)
            )
        )
        assertTrue(isEventNotFoundError(RuntimeException("M_NOT_FOUND: unknown event")))
        assertTrue(isEventNotFoundError(null, "Server returned M_NOT_FOUND"))
        assertFalse(isEventNotFoundError(RuntimeException("timeout"), "network unreachable"))
        assertFalse(isEventNotFoundError(null, null))
    }
}
