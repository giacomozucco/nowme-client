package chat.schildi.revenge.model

import chat.schildi.revenge.model.conversation.hiddenEventIds
import chat.schildi.revenge.model.conversation.knownHiddenEvents
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import io.element.android.libraries.matrix.api.search.MessageSearchResult
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.PollContent
import io.element.android.libraries.matrix.api.timeline.item.event.StickerContent
import io.element.android.libraries.matrix.api.timeline.item.event.getDisplayName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.Normalizer

data class FoundMessage(
    val room: ScopedRoomSummary,
    val eventId: EventId,
    val sender: String?,
    val isOwn: Boolean,
    val snippet: SearchSnippet,
    val timestamp: Long,
    val primaryRoom: ScopedRoomSummary? = null,
)

/** Text around the first match, with the ranges to highlight. */
data class SearchSnippet(val text: String, val matches: List<IntRange>)

data class MessageSearchState(
    val query: String,
    val messages: List<FoundMessage>,
    val loading: Boolean,
    val endReached: Boolean,
    /** Some accounts could not be searched. */
    val failed: Boolean,
    val page: Int,
)

/**
 * NowMe: searches the messages stored on this device, in all [clients] together, newest first.
 * Every query gets its own cursors, so results never mix with those of the previous one.
 * PII: queries and messages are never logged.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun searchMessages(
    clients: List<MatrixClient>,
    query: Flow<String?>,
    rooms: Flow<List<ScopedRoomSummary>>,
    loadMore: Channel<Unit>,
): Flow<MessageSearchState?> = query.map { it?.trim().orEmpty() }.distinctUntilChanged().transformLatest { text ->
    if (text.length < 2 || clients.isEmpty()) {
        emit(null)
        return@transformLatest
    }
    emit(MessageSearchState(text, emptyList(), loading = true, endReached = false, failed = false, page = 0))
    delay(200)
    while (loadMore.tryReceive().isSuccess) Unit
    emitAll(searchOnce(clients, text, rooms, loadMore))
}

private fun searchOnce(
    clients: List<MatrixClient>,
    text: String,
    rooms: Flow<List<ScopedRoomSummary>>,
    loadMore: Channel<Unit>,
): Flow<MessageSearchState> = channelFlow {
    val cursors = clients.map { it to it.messageSearchService.createMessageSearch(this) }
    val words = searchWords(text)
    // Page number and accounts that stopped answering
    val progress = MutableStateFlow(0 to emptySet<SessionId>())
    val refused = cursors.filter { (_, cursor) -> cursor.setQuery(text).isFailure }.map { it.first.sessionId }.toSet()
    progress.value = 0 to refused
    launch {
        loadMore.receiveAsFlow().collect {
            val stopped = progress.value.second
            val failed = cursors.filter { it.first.sessionId !in stopped }
                .map { (client, cursor) -> async { client.sessionId.takeIf { cursor.paginate().isFailure } } }
                .awaitAll().filterNotNull()
            progress.update { (page, before) -> page + 1 to before + failed }
        }
    }
    val results = combine(cursors.map { (client, cursor) ->
        combine(cursor.results, cursor.paginationState) { found, pagination -> Triple(client, found, pagination) }
    }) { it.toList() }
    val stored = mutableMapOf<Pair<SessionId, RoomId>, Set<String>>()
    combine(results, rooms, progress, knownHiddenEvents, MergedChats.state) { found, summaries, (page, stopped), known, people ->
        val byId = summaries.associateBy { it.sessionId to it.summary.roomId }
        val messages = found.flatMap { (client, list, _) ->
            list.mapNotNull { result ->
                val key = client.sessionId to result.roomId
                val room = byId[key] ?: return@mapNotNull null
                // If the list of hidden messages cannot be read, do not risk showing one
                val hidden = known[key] ?: stored[key]
                    ?: hiddenEventIds(client, result.roomId)?.also { stored[key] = it }
                    ?: return@mapNotNull null
                if (result.eventId.value in hidden) null
                else result.toFoundMessage(client.sessionId, room, resolvePrimaryRoom(room, byId, people), words)
            }
        }.distinctBy { it.room.sessionId to it.eventId }.sortedByDescending { it.timestamp }
        val active = found.filter { it.first.sessionId !in stopped }
        MessageSearchState(
            query = text,
            messages = messages,
            loading = active.any { it.third is MessageSearchPaginationState.Loading },
            endReached = active.all { (it.third as? MessageSearchPaginationState.Idle)?.endReached == true },
            failed = stopped.isNotEmpty(),
            page = page,
        )
    }.conflate().collect { send(it) }
}

internal fun resolvePrimaryRoom(
    room: ScopedRoomSummary,
    byId: Map<Pair<SessionId, RoomId>, ScopedRoomSummary>,
    people: Map<SessionId, List<MergedPerson>>,
): ScopedRoomSummary? {
    val person = people[room.sessionId]?.firstOrNull { room.summary.roomId.value in it.rooms } ?: return null
    val chats = person.roomIds.mapNotNull { byId[room.sessionId to it] }
    val primary = chats.firstOrNull() ?: return null
    val alias = chats.map { it.summary.info }.firstAlias() ?: return primary
    val summary = primary.summary
    return primary.copy(summary = summary.copy(info = summary.info.copy(privateRoomName = alias)))
}

private fun MessageSearchResult.toFoundMessage(
    session: SessionId,
    room: ScopedRoomSummary,
    primaryRoom: ScopedRoomSummary?,
    words: List<String>,
): FoundMessage? {
    val body = when (val event = content) {
        is MessageContent -> event.body
        is StickerContent -> event.bestDescription
        is PollContent -> event.question
        else -> return null
    }
    return FoundMessage(
        room = room,
        eventId = eventId,
        sender = senderProfile.getDisplayName() ?: senderId.value,
        isOwn = senderId.value == session.value,
        snippet = searchSnippet(body, words),
        timestamp = timestamp,
        primaryRoom = primaryRoom,
    )
}

private val marks = Regex("\\p{M}+")

/** Lower case without accents, like the index. */
private fun fold(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").lowercase()

internal fun searchWords(query: String): List<String> =
    fold(query).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.distinct()

internal fun searchSnippet(body: String, words: List<String>, length: Int = 140): SearchSnippet {
    val text = body.replace(Regex("\\s+"), " ").trim()
    // Every searched word matches the beginning of a word in the message
    val found = Regex("[\\p{L}\\p{N}\\p{M}]+").findAll(text).mapNotNull { word ->
        val folded = fold(word.value)
        val match = words.filter { folded.startsWith(it) }.maxByOrNull { it.length } ?: return@mapNotNull null
        // Accents can take more characters than the letters the user typed
        var end = 0
        while (end < word.value.length && fold(word.value.take(end)).length < match.length) end++
        while (end < word.value.length && Character.getType(word.value[end]) == Character.NON_SPACING_MARK.toInt()) end++
        word.range.first until word.range.first + end
    }.toList()
    if (text.length <= length) return SearchSnippet(text, found)
    val first = found.firstOrNull()?.first ?: 0
    var start = (first - length / 3).coerceIn(0, text.length - length)
    if (start > 0) start = text.indexOf(' ', start).takeIf { it in start..first }?.plus(1) ?: start
    if (start > 0 && text[start].isLowSurrogate()) start++
    var end = (start + length).coerceAtMost(text.length)
    if (end < text.length && text[end].isLowSurrogate()) end--
    val prefix = if (start > 0) "…" else ""
    val shift = prefix.length - start
    return SearchSnippet(
        prefix + text.substring(start, end) + if (end < text.length) "…" else "",
        found.filter { it.first >= start && it.last < end }.map { it.first + shift..it.last + shift },
    )
}
