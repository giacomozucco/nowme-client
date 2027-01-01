package chat.schildi.revenge.model.conversation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LongMessageCollapseTest {

    @Test fun lineThresholdNeverCollapsesUpTo20Lines() {
        assertFalse(isLongEnoughToCollapse(lineCount = 1))
        assertFalse(isLongEnoughToCollapse(lineCount = 4))
        assertFalse(isLongEnoughToCollapse(lineCount = 8))
        assertFalse(isLongEnoughToCollapse(lineCount = 9))
        assertFalse(isLongEnoughToCollapse(lineCount = 15))
        assertFalse(isLongEnoughToCollapse(lineCount = 20))
        assertTrue(isLongEnoughToCollapse(lineCount = 21))
    }

    @Test fun collapsedHeightUsesActualEighthLineBottomWithoutFontCap() {
        // Normal formatted text: snaps to exact bottom of 8th line
        assertEquals(
            164,
            collapsedHeightPx(
                fullHeightPx = 600,
                lineCount = 30,
                eighthLineBottomPx = 164,
            ),
        )
        // Tall inline image/table within the first 8 lines: keeps real 8th line bottom without slicing
        assertEquals(
            500,
            collapsedHeightPx(
                fullHeightPx = 900,
                lineCount = 25,
                eighthLineBottomPx = 500,
            ),
        )
        // Missing 8th line bottom falls back to full height instead of arbitrary cut
        assertEquals(
            600,
            collapsedHeightPx(
                fullHeightPx = 600,
                lineCount = 25,
                eighthLineBottomPx = null,
            ),
        )
    }

    @Test fun settingDisabledAndShortMessagesNeverCollapse() {
        assertEquals(
            LongMessageDisplayState.NORMAL,
            decideLongMessageDisplay(
                LongMessageCollapseInputs(settingEnabled = false, isLongEnough = true)
            ),
        )
        assertEquals(
            LongMessageDisplayState.NORMAL,
            decideLongMessageDisplay(
                LongMessageCollapseInputs(settingEnabled = true, isLongEnough = false)
            ),
        )
        assertEquals(
            LongMessageDisplayState.NORMAL,
            decideLongMessageDisplay(
                LongMessageCollapseInputs(
                    settingEnabled = true,
                    isNormalRenderContext = false,
                    isLongEnough = true,
                )
            ),
        )
        assertEquals(
            LongMessageDisplayState.COLLAPSED,
            decideLongMessageDisplay(
                LongMessageCollapseInputs(settingEnabled = true, isLongEnough = true)
            ),
        )
    }

    @Test fun rule2ExemptionsNeverCollapse() {
        val base = LongMessageCollapseInputs(settingEnabled = true, isLongEnough = true)
        assertEquals(LongMessageDisplayState.NORMAL, decideLongMessageDisplay(base.copy(isNewest = true)))
        assertEquals(LongMessageDisplayState.NORMAL, decideLongMessageDisplay(base.copy(isUnreadOnOpen = true)))
        assertEquals(LongMessageDisplayState.NORMAL, decideLongMessageDisplay(base.copy(arrivedWhileOpen = true)))
        assertEquals(LongMessageDisplayState.NORMAL, decideLongMessageDisplay(base.copy(isThreadFocus = true)))
        assertEquals(LongMessageDisplayState.NORMAL, decideLongMessageDisplay(base.copy(isSelected = true)))
        assertEquals(LongMessageDisplayState.NORMAL, decideLongMessageDisplay(base.copy(isBeingEdited = true)))
        assertEquals(LongMessageDisplayState.NORMAL, decideLongMessageDisplay(base.copy(isSending = true)))
    }

    @Test fun jumpTargetSearchAndManualOverrides() {
        val base = LongMessageCollapseInputs(settingEnabled = true, isLongEnough = true)
        // Jump target expands with Show less button
        assertEquals(
            LongMessageDisplayState.EXPANDED,
            decideLongMessageDisplay(base.copy(isJumpTarget = true)),
        )
        // User manually collapses a previously jumped message -> stays collapsed
        assertEquals(
            LongMessageDisplayState.COLLAPSED,
            decideLongMessageDisplay(base.copy(isJumpTarget = true, userOverrideExpanded = false)),
        )
        // User manually expands a normal message -> stays expanded
        assertEquals(
            LongMessageDisplayState.EXPANDED,
            decideLongMessageDisplay(base.copy(userOverrideExpanded = true)),
        )
        // Active search always shows full message so hidden matches are visible
        assertEquals(
            LongMessageDisplayState.NORMAL,
            decideLongMessageDisplay(base.copy(isSearchActive = true, userOverrideExpanded = false)),
        )
    }

    @Test fun timelineTrackerHandlesUnreadPaginationAndArrivals() {
        val tracker = LongMessageTimelineTracker()
        // Reversed (newest first): e4 (unread), e3 (unread), e2 (read marker), e1 (older read)
        val initial = listOf(
            TimelineCollapseEventInfo("e4", timestamp = 400L),
            TimelineCollapseEventInfo("e3", timestamp = 300L),
            TimelineCollapseEventInfo("e2", timestamp = 200L),
            TimelineCollapseEventInfo("e1", timestamp = 100L),
        )
        tracker.update(
            reversedEvents = initial,
            isLive = true,
            fullyReadMarkerIds = setOf("e2"),
            hasUnreadMessages = true,
        )
        assertTrue(tracker.isNewest("e4"))
        assertTrue(tracker.isUnreadOnOpen("e4"))
        assertTrue(tracker.isUnreadOnOpen("e3"))
        assertFalse(tracker.isUnreadOnOpen("e2"))
        assertFalse(tracker.isUnreadOnOpen("e1"))

        // Backward pagination loads older read message e0 -> NOT arrivedWhileOpen, NOT unread
        val afterPagination = initial + TimelineCollapseEventInfo("e0", timestamp = 50L)
        tracker.update(
            reversedEvents = afterPagination,
            isLive = true,
            fullyReadMarkerIds = setOf("e2"),
            hasUnreadMessages = true,
        )
        assertFalse(tracker.arrivedWhileOpen("e0"))
        assertFalse(tracker.isUnreadOnOpen("e0"))
        assertFalse(tracker.isNewest("e0"))

        // New message e5 arrives while chat is open -> exempt; previous newest e4 stays exempt
        val afterArrival = listOf(TimelineCollapseEventInfo("e5", timestamp = 500L)) + afterPagination
        tracker.update(
            reversedEvents = afterArrival,
            isLive = true,
            fullyReadMarkerIds = setOf("e2"),
            hasUnreadMessages = true,
        )
        assertTrue(tracker.isNewest("e5"))
        assertTrue(tracker.arrivedWhileOpen("e5"))
        assertTrue(tracker.isNewest("e4"))
        assertFalse(tracker.arrivedWhileOpen("e1"))
    }

    @Test fun provisionalUnreadPreservesShownIdsWhenUnreadDropsOrMarkerAdvances() {
        val tracker = LongMessageTimelineTracker()
        val initial = listOf(
            TimelineCollapseEventInfo("e3", timestamp = 300L),
            TimelineCollapseEventInfo("e2", timestamp = 200L),
            TimelineCollapseEventInfo("e1", timestamp = 100L),
        )
        // Open with unread messages but marker not yet loaded
        tracker.update(
            reversedEvents = initial,
            isLive = true,
            fullyReadMarkerIds = emptySet(),
            hasUnreadMessages = true,
        )
        assertTrue(tracker.provisionalUnreadUntilMarker)
        assertTrue(tracker.isUnreadOnOpen("e2"))

        // Unread count drops to zero before marker arrives: already shown IDs stay exempt
        tracker.update(
            reversedEvents = initial,
            isLive = true,
            fullyReadMarkerIds = emptySet(),
            hasUnreadMessages = false,
        )
        assertFalse(tracker.provisionalUnreadUntilMarker)
        assertTrue(tracker.isUnreadOnOpen("e2"))
        assertTrue(tracker.isUnreadOnOpen("e1"))

        // Marker arrives already advanced past e2: e2 stays exempt
        tracker.update(
            reversedEvents = initial,
            isLive = true,
            fullyReadMarkerIds = setOf("e3"),
            hasUnreadMessages = false,
        )
        assertTrue(tracker.isUnreadOnOpen("e2"))
    }

    @Test fun initialMarkerRemainsUsedForPaginationAfterUnreadDropsToZero() {
        val tracker = LongMessageTimelineTracker()
        val page1 = listOf(
            TimelineCollapseEventInfo("e4", timestamp = 400L),
            TimelineCollapseEventInfo("e3", timestamp = 300L),
        )
        tracker.update(
            reversedEvents = page1,
            isLive = true,
            fullyReadMarkerIds = setOf("e1"),
            hasUnreadMessages = true,
        )
        assertTrue(tracker.isUnreadOnOpen("e4"))
        assertTrue(tracker.isUnreadOnOpen("e3"))

        // Unread drops to 0, then backward pagination loads e2, e1 (marker), e0
        val page2 = page1 + listOf(
            TimelineCollapseEventInfo("e2", timestamp = 200L, isPagination = true),
            TimelineCollapseEventInfo("e1", timestamp = 100L, isPagination = true),
            TimelineCollapseEventInfo("e0", timestamp = 50L, isPagination = true),
        )
        tracker.update(
            reversedEvents = page2,
            isLive = true,
            fullyReadMarkerIds = setOf("e4"),
            hasUnreadMessages = false,
        )
        assertTrue(tracker.isUnreadOnOpen("e2"))
        assertFalse(tracker.isUnreadOnOpen("e1"))
        assertFalse(tracker.isUnreadOnOpen("e0"))
    }

    @Test fun multiArrivalBatchAndOriginClassification() {
        val tracker = LongMessageTimelineTracker()
        val initial = listOf(
            TimelineCollapseEventInfo("e1", timestamp = 100L),
        )
        tracker.update(reversedEvents = initial, isLive = true)

        // Two arrivals in the same batch [300, 200, 100] even without origin flags: both must be protected
        val batch = listOf(
            TimelineCollapseEventInfo("e3", timestamp = 300L),
            TimelineCollapseEventInfo("e2", timestamp = 200L),
            TimelineCollapseEventInfo("e1", timestamp = 100L),
        )
        tracker.update(reversedEvents = batch, isLive = true)
        assertTrue(tracker.arrivedWhileOpen("e3"))
        assertTrue(tracker.arrivedWhileOpen("e2"))

        // Out-of-order sync arrival with older timestamp is still protected; pagination is not
        val next = listOf(
            TimelineCollapseEventInfo("e3", timestamp = 300L),
            TimelineCollapseEventInfo("e2", timestamp = 200L),
            TimelineCollapseEventInfo("e_skew", timestamp = 95L, isSync = true),
            TimelineCollapseEventInfo("e1", timestamp = 100L),
            TimelineCollapseEventInfo("e_page", timestamp = 350L, isPagination = true),
        )
        tracker.update(reversedEvents = next, isLive = true)
        assertTrue(tracker.arrivedWhileOpen("e_skew"))
        assertFalse(tracker.arrivedWhileOpen("e_page"))
    }

    @Test fun mergedModeKeepsProvisionalUnreadUntilBoundaryResolves() {
        val tracker = LongMessageTimelineTracker()
        val events = listOf(
            TimelineCollapseEventInfo("a_read_300", timestamp = 300L),
            TimelineCollapseEventInfo("b_unread_200", timestamp = 200L),
            TimelineCollapseEventInfo("older_100", timestamp = 100L),
        )
        // Waiting for network B's marker: no single-network marker passed, hasUnreadMessages = true
        tracker.update(
            reversedEvents = events,
            isLive = true,
            fullyReadMarkerIds = emptySet(),
            mergedFirstUnreadReversedIndex = null,
            hasUnreadMessages = true,
        )
        assertTrue(tracker.provisionalUnreadUntilMarker)
        assertTrue(tracker.isUnreadOnOpen("b_unread_200"))

        // Boundary resolves at index 1 (b_unread_200); later paginated older_50 collapses
        val afterPagination = events + TimelineCollapseEventInfo("older_50", timestamp = 50L, isPagination = true)
        tracker.update(
            reversedEvents = afterPagination,
            isLive = true,
            fullyReadMarkerIds = emptySet(),
            mergedFirstUnreadReversedIndex = 1,
            hasUnreadMessages = true,
        )
        assertFalse(tracker.provisionalUnreadUntilMarker)
        assertTrue(tracker.isUnreadOnOpen("b_unread_200"))
        assertFalse(tracker.isUnreadOnOpen("older_50"))
    }

    @Test fun stateEventDoesNotStealNewestMessageButCanBeReadMarker() {
        val tracker = LongMessageTimelineTracker()
        val events = listOf(
            TimelineCollapseEventInfo("state_rename", timestamp = 400L, isMessage = false),
            TimelineCollapseEventInfo("msg_last", timestamp = 300L, isMessage = true),
            TimelineCollapseEventInfo("state_marker", timestamp = 200L, isMessage = false),
            TimelineCollapseEventInfo("msg_old", timestamp = 100L, isMessage = true),
        )
        tracker.update(
            reversedEvents = events,
            isLive = true,
            fullyReadMarkerIds = setOf("state_marker"),
            hasUnreadMessages = true,
        )
        assertEquals("msg_last", tracker.newestEventId)
        assertTrue(tracker.isNewest("msg_last"))
        assertFalse(tracker.isNewest("state_rename"))
        assertTrue(tracker.isUnreadOnOpen("msg_last"))
        assertFalse(tracker.isUnreadOnOpen("msg_old"))
    }

    @Test fun reversedListScrollAnchorKeepsTopStableAndVisible() {
        // Expanding: top at 500px from bottom stays at 500px
        assertEquals(
            500,
            reversedListScrollOffsetForTopAnchor(
                topPosBeforePx = 500,
                sizeAfterPx = 1000,
                viewportEndOffsetPx = 800,
                expanding = true,
            ),
        )
        // Collapsing when top was visible (500 <= 800): top stays at 500px
        assertEquals(
            -300,
            reversedListScrollOffsetForTopAnchor(
                topPosBeforePx = 500,
                sizeAfterPx = 200,
                viewportEndOffsetPx = 800,
                expanding = false,
            ),
        )
        // Collapsing when top was scrolled above viewport (1100 > 800): clamped to viewportEnd - margin (784)
        assertEquals(
            -584,
            reversedListScrollOffsetForTopAnchor(
                topPosBeforePx = 1100,
                sizeAfterPx = 200,
                viewportEndOffsetPx = 800,
                expanding = false,
                topMarginPx = 16,
            ),
        )
    }
}
