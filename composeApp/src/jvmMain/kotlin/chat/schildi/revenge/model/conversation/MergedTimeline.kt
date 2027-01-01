package chat.schildi.revenge.model.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import chat.schildi.revenge.model.MergedChats
import chat.schildi.revenge.model.ScopedRoomId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.virtual.VirtualTimelineItem
import java.time.Instant
import java.time.ZoneId
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A reply started outside the conversation: a merged one must switch to this chat. */
internal val composeIn = MutableStateFlow<ScopedRoomId?>(null)

internal class ConversationRooms(key: ScopedRoomId) : ViewModel() {
    private val stores = mutableMapOf<RoomId, ViewModelStoreOwner>()

    init {
        viewModelScope.launch {
            MergedChats.state.collect { accounts ->
                val ids = accounts[key.sessionId]?.firstOrNull { key.roomId.value in it.rooms }?.roomIds.orEmpty()
                (stores.keys - ids.toSet()).forEach { stores.remove(it)?.viewModelStore?.clear() }
            }
        }
    }

    fun owner(id: RoomId) = stores.getOrPut(id) {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }

    override fun onCleared() = stores.values.forEach { it.viewModelStore.clear() }
}

internal data class HistoryWindow<T>(val source: T, val oldest: Long?, val hasMore: Boolean)

internal fun <T> limitingWindow(windows: List<HistoryWindow<T>>) =
    windows.filter { it.hasMore && it.oldest != null }.maxByOrNull { checkNotNull(it.oldest) }

internal fun <T> visibleHistory(events: List<T>, limit: HistoryWindow<*>?, timestamp: (T) -> Long): List<T> {
    val floor = limit?.oldest ?: Long.MIN_VALUE
    return events.filter { timestamp(it) >= floor }.sortedBy(timestamp)
}

internal fun <T> firstAfterMarker(events: List<T>, matches: (T) -> Boolean): T? {
    val index = events.indexOfFirst(matches)
    return if (index < 0) null else events.getOrNull(index + 1)
}

internal data class MergedTimeline(
    val batch: ConversationViewModel.TimelineItemsFilteredState,
    val limiter: ConversationViewModel?,
    val status: Timeline.PaginationStatus?,
    val boundary: Long?,
    val waitingForMarker: Boolean,
    val firstUnread: Int?,
    val missingUnread: Boolean,
    val unread: Long,
)

private data class Page(
    val room: ConversationViewModel,
    val events: List<ScTimelineItem>?,
    val status: Timeline.PaginationStatus?,
    val marker: FullyReadEventState?,
    val unread: Long?,
)

private fun ConversationViewModel.page() = combine(
    timelineItemsState.filter { it?.query.isNullOrBlank() }.map { batch ->
        val items = batch?.items ?: return@map null
        var older: MatrixTimelineItem.Event? = null
        items.mapIndexedNotNull { index, item ->
            if (item.item !is MatrixTimelineItem.Event) null
            else item.copy(sourceRoom = roomId, sourceIndex = items.lastIndex - index, olderInRoom = older)
                .also { older = item.item }
        }
    },
    backwardPaginationStatus,
    cachedFullyRead,
    roomInfo.map { it?.numUnreadMessages }.distinctUntilChanged(),
) { events, status, marker, unread ->
    Page(this, events, status, marker, unread)
}

internal fun mergedTimeline(rooms: List<ConversationViewModel>) = combine(rooms.map { it.page() }) { pages ->
    if (pages.any { it.events == null || it.status == null }) return@combine null
    val limit = limitingWindow(pages.map { page ->
        val oldest = page.events?.minOfOrNull { (it.item as MatrixTimelineItem.Event).event.timestamp }
        HistoryWindow(page, oldest, page.status?.hasMoreToLoad == true)
    })
    val events = visibleHistory(pages.flatMap { it.events.orEmpty() }, limit) {
        (it.item as MatrixTimelineItem.Event).event.timestamp
    }
    val zone = ZoneId.systemDefault()
    var day: Long? = null
    var waitingForMarker = pages.any { it.unread == null }
    var missingUnread = false
    val targets = pages.mapNotNull { page ->
        if ((page.unread ?: 0L) == 0L) return@mapNotNull null
        val marker = page.marker
        if (marker?.readMarker == null) {
            waitingForMarker = true
            return@mapNotNull null
        }
        val loaded = page.events.orEmpty()
        val target = firstAfterMarker(loaded) { marker.has((it.item as MatrixTimelineItem.Event).eventId) }
        if (target == null) {
            if (loaded.isNotEmpty() && page.status?.hasMoreToLoad == true &&
                !marker.has((loaded.last().item as MatrixTimelineItem.Event).eventId)
            ) missingUnread = true else waitingForMarker = true
        } else if (events.none { it === target }) missingUnread = true
        target
    }
    var firstUnread: Int? = null
    val rows = buildList {
        for (item in events) {
            val event = item.item as MatrixTimelineItem.Event
            val time = event.event.timestamp
            val date = Instant.ofEpochMilli(time).atZone(zone).toLocalDate().toEpochDay()
            if (date != day) {
                add(ScTimelineItem(MatrixTimelineItem.Virtual(UniqueId("day_$date"), VirtualTimelineItem.DayDivider(time))))
                day = date
            }
            if (firstUnread == null && targets.any { it === item }) firstUnread = size
            add(item)
        }
    }
    MergedTimeline(
        ConversationViewModel.TimelineItemsFilteredState(rows.toPersistentList(), null),
        limit?.source?.room, limit?.source?.status, limit?.oldest, waitingForMarker,
        firstUnread, missingUnread, pages.sumOf { it.unread ?: 0L },
    )
}.flowOn(Dispatchers.Default)
