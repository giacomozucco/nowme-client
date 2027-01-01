package chat.schildi.revenge.model.conversation

const val LONG_MESSAGE_COLLAPSE_THRESHOLD_LINES = 20
const val LONG_MESSAGE_COLLAPSED_VISIBLE_LINES = 8

enum class LongMessageDisplayState {
    /** Message is not eligible to collapse (or short enough): show full text, no toggle button. */
    NORMAL,
    /** Message is collapsed to [LONG_MESSAGE_COLLAPSED_VISIBLE_LINES] lines with a "Show more" button. */
    COLLAPSED,
    /** Message is collapsible and currently expanded with a "Show less" button. */
    EXPANDED,
}

data class LongMessageCollapseInputs(
    val settingEnabled: Boolean,
    val isNormalRenderContext: Boolean = true,
    val isLongEnough: Boolean,
    val isNewest: Boolean = false,
    val isUnreadOnOpen: Boolean = false,
    val arrivedWhileOpen: Boolean = false,
    val isThreadFocus: Boolean = false,
    val isSelected: Boolean = false,
    val isBeingEdited: Boolean = false,
    val isSending: Boolean = false,
    val isSearchActive: Boolean = false,
    val isJumpTarget: Boolean = false,
    val userOverrideExpanded: Boolean? = null,
)

fun decideLongMessageDisplay(inputs: LongMessageCollapseInputs): LongMessageDisplayState {
    if (!inputs.settingEnabled || !inputs.isNormalRenderContext || !inputs.isLongEnough) {
        return LongMessageDisplayState.NORMAL
    }
    val isExempt = inputs.isNewest ||
        inputs.isUnreadOnOpen ||
        inputs.arrivedWhileOpen ||
        inputs.isThreadFocus ||
        inputs.isSelected ||
        inputs.isBeingEdited ||
        inputs.isSending
    if (isExempt) {
        return LongMessageDisplayState.NORMAL
    }
    if (inputs.isSearchActive) {
        return LongMessageDisplayState.NORMAL
    }
    val expanded = inputs.userOverrideExpanded ?: inputs.isJumpTarget
    return if (expanded) {
        LongMessageDisplayState.EXPANDED
    } else {
        LongMessageDisplayState.COLLAPSED
    }
}

fun isLongEnoughToCollapse(lineCount: Int): Boolean =
    lineCount > LONG_MESSAGE_COLLAPSE_THRESHOLD_LINES

fun collapsedHeightPx(
    fullHeightPx: Int,
    lineCount: Int,
    eighthLineBottomPx: Int?,
): Int {
    val safeFull = fullHeightPx.coerceAtLeast(1)
    val desired = if (eighthLineBottomPx != null && lineCount >= LONG_MESSAGE_COLLAPSED_VISIBLE_LINES) {
        eighthLineBottomPx
    } else {
        safeFull
    }
    return desired.coerceIn(1, safeFull)
}

/**
 * Computes the `scrollOffset` for `LazyListState.scrollToItem(index, scrollOffset)` in a
 * `reverseLayout = true` LazyColumn so that:
 * - expanding ("Show more") keeps the top of the message at the same visual position;
 * - collapsing ("Show less") keeps the top of the message at the same visual position if it was
 *   already visible, or brings the top of the message into view if it was scrolled above.
 */
fun reversedListScrollOffsetForTopAnchor(
    topPosBeforePx: Int,
    sizeAfterPx: Int,
    viewportEndOffsetPx: Int,
    expanding: Boolean,
    topMarginPx: Int = 0,
): Int {
    val maxVisibleTop = (viewportEndOffsetPx - topMarginPx).coerceAtLeast(0)
    val desiredTop = if (expanding) {
        topPosBeforePx
    } else {
        minOf(topPosBeforePx, maxVisibleTop)
    }
    return sizeAfterPx - desiredTop
}

data class TimelineCollapseEventInfo(
    val eventId: String,
    val timestamp: Long,
    val isLocal: Boolean = false,
    val isSync: Boolean = false,
    val isPagination: Boolean = false,
    val isMessage: Boolean = true,
)

/**
 * Pure session tracker for timeline-level collapse exemptions:
 * - newest message of the chat;
 * - messages unread when the chat was opened;
 * - messages that arrived while the chat is open (excluding older messages loaded via pagination).
 */
class LongMessageTimelineTracker {
    private var initialLiveCaptured = false
    private var liveWatermarkTimestamp = Long.MIN_VALUE
    private val seenLiveIds = HashSet<String>()
    private var initialFullyReadIds: Set<String> = emptySet()
    private var hadUnreadOnOpen = false
    private var markerResolved = false

    private val _unreadOnOpenIds = HashSet<String>()
    private val _arrivedWhileOpenIds = HashSet<String>()
    private val _stickyNewestIds = HashSet<String>()

    var newestEventId: String? = null
        private set

    var provisionalUnreadUntilMarker: Boolean = false
        private set

    fun isNewest(eventId: String): Boolean =
        eventId == newestEventId || eventId in _stickyNewestIds

    fun isUnreadOnOpen(eventId: String): Boolean =
        provisionalUnreadUntilMarker || eventId in _unreadOnOpenIds

    fun arrivedWhileOpen(eventId: String): Boolean =
        eventId in _arrivedWhileOpenIds

    /**
     * Updates exemptions from a reversed (newest-first) list of events in the current timeline.
     *
     * @return `true` if any tracked exemption changed.
     */
    fun update(
        reversedEvents: List<TimelineCollapseEventInfo>,
        isLive: Boolean,
        fullyReadMarkerIds: Set<String> = emptySet(),
        mergedFirstUnreadReversedIndex: Int? = null,
        hasUnreadMessages: Boolean = false,
    ): Boolean {
        var changed = false

        if (isLive && reversedEvents.isNotEmpty()) {
            val newest = reversedEvents.firstOrNull { it.isMessage }?.eventId
            if (newest != null) {
                if (newestEventId != newest) {
                    newestEventId = newest
                    changed = true
                }
                if (_stickyNewestIds.add(newest)) {
                    changed = true
                }
            }
        }

        if (isLive && reversedEvents.isNotEmpty()) {
            if (!initialLiveCaptured) {
                initialLiveCaptured = true
                liveWatermarkTimestamp = reversedEvents.maxOf { it.timestamp }
                for (ev in reversedEvents) {
                    seenLiveIds.add(ev.eventId)
                    if (ev.isLocal && _arrivedWhileOpenIds.add(ev.eventId)) {
                        changed = true
                    }
                }
            } else {
                val prevWatermark = liveWatermarkTimestamp
                var nextWatermark = liveWatermarkTimestamp
                for (ev in reversedEvents) {
                    if (ev.timestamp > nextWatermark) {
                        nextWatermark = ev.timestamp
                    }
                    if (ev.isLocal) {
                        seenLiveIds.add(ev.eventId)
                        if (_arrivedWhileOpenIds.add(ev.eventId)) {
                            changed = true
                        }
                        continue
                    }
                    if (ev.eventId !in seenLiveIds) {
                        val isArrival = ev.isSync || (!ev.isPagination && ev.timestamp >= prevWatermark)
                        seenLiveIds.add(ev.eventId)
                        if (isArrival && _arrivedWhileOpenIds.add(ev.eventId)) {
                            changed = true
                        }
                    }
                }
                liveWatermarkTimestamp = nextWatermark
            }
        }

        if (hasUnreadMessages && !markerResolved) {
            hadUnreadOnOpen = true
        }

        if (mergedFirstUnreadReversedIndex != null) {
            markerResolved = true
            if (provisionalUnreadUntilMarker) {
                provisionalUnreadUntilMarker = false
                changed = true
            }
            val limit = mergedFirstUnreadReversedIndex.coerceAtMost(reversedEvents.lastIndex)
            for (i in 0..limit) {
                if (_unreadOnOpenIds.add(reversedEvents[i].eventId)) {
                    changed = true
                }
            }
        } else {
            if (initialFullyReadIds.isEmpty() && fullyReadMarkerIds.isNotEmpty()) {
                initialFullyReadIds = fullyReadMarkerIds
            }
            val markerIds = initialFullyReadIds
            if (markerIds.isNotEmpty()) {
                if (provisionalUnreadUntilMarker) {
                    provisionalUnreadUntilMarker = false
                    changed = true
                }
                val markerIndex = reversedEvents.indexOfFirst { it.eventId in markerIds }
                if (markerIndex >= 0) {
                    markerResolved = true
                    for (i in 0 until markerIndex) {
                        if (_unreadOnOpenIds.add(reversedEvents[i].eventId)) {
                            changed = true
                        }
                    }
                } else if (isLive && (hasUnreadMessages || hadUnreadOnOpen)) {
                    for (ev in reversedEvents) {
                        if (_unreadOnOpenIds.add(ev.eventId)) {
                            changed = true
                        }
                    }
                }
            } else {
                val provisional = isLive && hasUnreadMessages
                if (provisionalUnreadUntilMarker != provisional) {
                    provisionalUnreadUntilMarker = provisional
                    changed = true
                }
                if (provisional) {
                    for (ev in reversedEvents) {
                        if (_unreadOnOpenIds.add(ev.eventId)) {
                            changed = true
                        }
                    }
                }
            }
        }

        return changed
    }
}
