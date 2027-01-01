package chat.schildi.revenge.compose.destination.conversation.event.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.model.conversation.LongMessageCollapseInputs
import chat.schildi.revenge.model.conversation.LongMessageDisplayState
import chat.schildi.revenge.model.conversation.LongMessageTimelineTracker
import chat.schildi.revenge.model.conversation.TimelineCollapseEventInfo
import chat.schildi.revenge.model.conversation.decideLongMessageDisplay
import chat.schildi.revenge.model.conversation.reversedListScrollOffsetForTopAnchor
import chat.schildi.revenge.preferences.value
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

val LocalLongMessageCollapseState = compositionLocalOf<LongMessageCollapseState?> { null }

internal data class PendingScrollAnchor(
    val eventId: String,
    val itemKey: Any,
    val index: Int,
    val sizeBefore: Int,
    val topPosBefore: Int,
    val viewportEndOffset: Int,
    val expanding: Boolean,
    val nonce: Int,
)

class LongMessageCollapseState(
    initialFocusedEventId: String? = null,
    initialJumpTargetId: String? = null,
    private val reverseLayout: Boolean = true,
) {
    private val timelineTracker = LongMessageTimelineTracker()
    private val userOverrides = mutableStateMapOf<String, Boolean>()
    private var trackerRevision by mutableIntStateOf(0)
    private var anchorNonce = 0

    internal var listState: LazyListState? = null
    internal var pendingAnchor by mutableStateOf<PendingScrollAnchor?>(null)
        private set

    var settingEnabled by mutableStateOf(true)
    var focusedEventId by mutableStateOf(initialFocusedEventId)
    var searchActive by mutableStateOf(false)
    var selectedEventIds by mutableStateOf<Set<String>>(emptySet())
    var editingEventId by mutableStateOf<String?>(null)
    var jumpTargetEventId by mutableStateOf(initialJumpTargetId)
        private set

    init {
        if (initialJumpTargetId != null) {
            userOverrides[initialJumpTargetId] = true
        }
    }

    fun onJumpToEvent(eventId: String) {
        jumpTargetEventId = eventId
        userOverrides[eventId] = true
    }

    fun updateTimeline(
        reversedEvents: List<TimelineCollapseEventInfo>,
        isLive: Boolean,
        fullyReadMarkerIds: Set<String> = emptySet(),
        mergedFirstUnreadReversedIndex: Int? = null,
        hasUnreadMessages: Boolean = false,
    ) {
        if (timelineTracker.update(
                reversedEvents = reversedEvents,
                isLive = isLive,
                fullyReadMarkerIds = fullyReadMarkerIds,
                mergedFirstUnreadReversedIndex = mergedFirstUnreadReversedIndex,
                hasUnreadMessages = hasUnreadMessages,
            )
        ) {
            trackerRevision++
        }
    }

    fun displayStateFor(
        eventId: String,
        isLongEnough: Boolean = true,
        isSending: Boolean = false,
        isNormalRenderContext: Boolean = true,
    ): LongMessageDisplayState {
        if (!settingEnabled) return LongMessageDisplayState.NORMAL
        // Observe timeline tracker updates
        @Suppress("UNUSED_VARIABLE")
        val rev = trackerRevision
        return decideLongMessageDisplay(
            LongMessageCollapseInputs(
                settingEnabled = settingEnabled,
                isNormalRenderContext = isNormalRenderContext,
                isLongEnough = isLongEnough,
                isNewest = timelineTracker.isNewest(eventId),
                isUnreadOnOpen = timelineTracker.isUnreadOnOpen(eventId),
                arrivedWhileOpen = timelineTracker.arrivedWhileOpen(eventId),
                isThreadFocus = focusedEventId == eventId,
                isSelected = eventId in selectedEventIds,
                isBeingEdited = editingEventId == eventId,
                isSending = isSending,
                isSearchActive = searchActive,
                isJumpTarget = jumpTargetEventId == eventId,
                userOverrideExpanded = userOverrides[eventId],
            )
        )
    }

    fun toggle(eventId: String, expand: Boolean) {
        val ls = listState
        if (ls != null) {
            val info = ls.layoutInfo.visibleItemsInfo.firstOrNull { matchesEventKey(it.key, eventId) }
            if (info != null) {
                val topPosBefore = if (reverseLayout) info.offset + info.size else info.offset
                if (reverseLayout || (!expand && topPosBefore < 0)) {
                    pendingAnchor = PendingScrollAnchor(
                        eventId = eventId,
                        itemKey = info.key,
                        index = info.index,
                        sizeBefore = info.size,
                        topPosBefore = topPosBefore,
                        viewportEndOffset = ls.layoutInfo.viewportEndOffset,
                        expanding = expand,
                        nonce = ++anchorNonce,
                    )
                }
            }
        }
        userOverrides[eventId] = expand
    }

    internal fun clearPendingAnchor(nonce: Int) {
        if (pendingAnchor?.nonce == nonce) {
            pendingAnchor = null
        }
    }
}

internal fun matchesEventKey(key: Any, eventId: String): Boolean = when (key) {
    is EventId -> key.value == eventId
    is String -> key == eventId || key.endsWith(":$eventId")
    else -> false
}

@Composable
fun rememberLongMessageCollapseState(
    focusedEventId: EventId? = null,
    initialJumpTargetId: EventId? = null,
    listState: LazyListState? = null,
    reverseLayout: Boolean = true,
): LongMessageCollapseState {
    val state = remember(reverseLayout) {
        LongMessageCollapseState(
            initialFocusedEventId = focusedEventId?.value,
            initialJumpTargetId = initialJumpTargetId?.value,
            reverseLayout = reverseLayout,
        )
    }
    state.listState = listState
    state.settingEnabled = ScPrefs.COLLAPSE_LONG_MESSAGES.value()
    state.focusedEventId = focusedEventId?.value

    if (state.settingEnabled) {
        val density = LocalDensity.current
        val topMarginPx = with(density) { 8.dp.roundToPx() }
        LaunchedEffect(listState, state.pendingAnchor) {
            val anchor = state.pendingAnchor ?: return@LaunchedEffect
            val ls = listState ?: run {
                state.clearPendingAnchor(anchor.nonce)
                return@LaunchedEffect
            }
            try {
                val updated = withTimeoutOrNull(250L) {
                    snapshotFlow {
                        if (ls.isScrollInProgress) {
                            false to null
                        } else {
                            true to ls.layoutInfo.visibleItemsInfo.firstOrNull { it.key == anchor.itemKey }
                        }
                    }.first { (ok, info) ->
                        !ok || info == null || info.size != anchor.sizeBefore
                    }
                }
                val item = updated?.takeIf { it.first }?.second
                if (item == null || item.size == anchor.sizeBefore || ls.isScrollInProgress) {
                    return@LaunchedEffect
                }
                if (reverseLayout) {
                    val scrollOffset = reversedListScrollOffsetForTopAnchor(
                        topPosBeforePx = anchor.topPosBefore,
                        sizeAfterPx = item.size,
                        viewportEndOffsetPx = anchor.viewportEndOffset,
                        expanding = anchor.expanding,
                        topMarginPx = topMarginPx,
                    )
                    ls.scrollToItem(item.index, scrollOffset)
                } else if (!anchor.expanding && anchor.topPosBefore < 0) {
                    ls.scrollToItem(item.index, 0)
                }
            } finally {
                state.clearPendingAnchor(anchor.nonce)
            }
        }
    }

    return state
}
