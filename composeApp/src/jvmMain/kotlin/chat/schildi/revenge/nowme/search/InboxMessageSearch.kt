/*
 * NowMe: message search behind the inbox search field.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.nowme.search

import chat.schildi.matrixsdk.nowme.search.NowMeMessageSearch
import chat.schildi.matrixsdk.nowme.search.NowMeSearchQuery
import chat.schildi.revenge.CombinedSessions
import chat.schildi.revenge.LoadedSession
import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import io.element.android.libraries.matrix.api.search.MessageSearchResult
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.Normalizer

/** One message found by the inbox search. */
data class InboxMessageHit(
    val sessionId: SessionId,
    val roomId: RoomId,
    val eventId: EventId,
    val senderId: UserId,
    val senderProfile: ProfileDetails,
    val content: EventContent,
    /** Origin server timestamp, milliseconds since the epoch. */
    val timestamp: Long,
)

data class InboxMessageSearchState(
    /** The query the hits belong to, or null when no message search is running. */
    val query: String?,
    /** Newest first, one entry per (room, event) even when several accounts share the room. */
    val hits: ImmutableList<InboxMessageHit> = persistentListOf(),
    val isLoading: Boolean = false,
    val canLoadMore: Boolean = false,
    /** True when no account could search (e.g. the local index is not available). */
    val isUnavailable: Boolean = false,
) {
    companion object {
        val Idle = InboxMessageSearchState(query = null)
    }
}

/**
 * Runs the same query on the local message index of every signed-in account and merges the
 * results, newest first.
 *
 * One cursor per account is created on the first non-blank query and kept while the query
 * changes (the SDK search service is stateful and meant to be reused); all cursors are released
 * when the query becomes blank, when the account list changes, or when [scope] ends.
 *
 * PII: queries and message contents are never logged.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class InboxMessageSearch(
    private val scope: CoroutineScope,
    private val sessions: CombinedSessions,
    /** NowMe: (account, room) pairs whose messages never show up in the results (archived chats). */
    private val excludedRooms: Flow<Set<Pair<SessionId, RoomId>>> = flowOf(emptySet()),
) {
    private val log = Logger.withTag("InboxMessageSearch")

    private data class Cursors(
        val scope: CoroutineScope,
        val bySession: Map<SessionId, NowMeMessageSearch>,
    )

    private val query = MutableStateFlow("")
    private val cursors = MutableStateFlow<Cursors?>(null)
    private val activeQuery = MutableStateFlow<String?>(null)
    private val failedSessions = MutableStateFlow<Set<SessionId>>(emptySet())
    private var searchJob: Job? = null

    init {
        // Creating and closing the SDK search services does index I/O: keep it off the main thread
        scope.launch(Dispatchers.IO) {
            combine(
                query.debounce { if (it.isBlank()) 0L else DEBOUNCE_MS },
                sessions,
            ) { q, s -> q.trim() to s }
                .distinctUntilChanged()
                .collect { (q, s) ->
                    // The SDK service runs one query at a time: let a running one finish (its FFI
                    // call cannot be interrupted) before the next, so results never come from an
                    // older query.
                    searchJob?.cancelAndJoin()
                    if (q.isEmpty()) {
                        releaseCursors()
                        activeQuery.value = null
                        return@collect
                    }
                    val current = ensureCursors(s.map { it.client.sessionId to it })
                    activeQuery.value = q
                    failedSessions.value = emptySet()
                    searchJob = current.scope.launch {
                        current.bySession.forEach { (sessionId, cursor) ->
                            launch {
                                cursor.search(NowMeSearchQuery(text = q)).onFailure {
                                    log.w { "Message search failed for one account: ${it::class.simpleName}" }
                                    failedSessions.update { it + sessionId }
                                }
                            }
                        }
                    }
                }
        }
        scope.coroutineContext[Job]?.invokeOnCompletion { releaseCursors() }
    }

    val state: StateFlow<InboxMessageSearchState> = combine(
        cursors.flatMapLatest { current ->
            if (current == null || current.bySession.isEmpty()) {
                flowOf(Pair(emptyList<InboxMessageHit>(), emptyList<MessageSearchPaginationState>()))
            } else {
                val perSession = current.bySession.map { (sessionId, cursor) ->
                    combine(cursor.results, cursor.paginationState) { results, pagination ->
                        Pair(results.map { it.toHit(sessionId) }, pagination)
                    }
                }
                combine(perSession) { all ->
                    Pair(all.flatMap { it.first }, all.map { it.second })
                }
            }
        },
        activeQuery,
        failedSessions,
        excludedRooms.distinctUntilChanged(),
    ) { (hits, pagination), activeQuery, failed, excluded ->
        if (activeQuery == null) {
            InboxMessageSearchState.Idle
        } else {
            val sessionCount = pagination.size
            // Filter before merging, so a room archived on one account still shows its messages
            // through another account where it is not archived
            val merged = mergeHits(hits.filterNot { (it.sessionId to it.roomId) in excluded })
            InboxMessageSearchState(
                query = activeQuery,
                hits = merged,
                isLoading = pagination.any { it is MessageSearchPaginationState.Loading },
                // A page made only of archived hits must not hide the pages after it
                canLoadMore = hits.isNotEmpty() &&
                    pagination.any { it is MessageSearchPaginationState.Idle && !it.endReached },
                // No account could open a search service, or every search failed
                isUnavailable = sessionCount == 0 || failed.size >= sessionCount,
            )
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, InboxMessageSearchState.Idle)

    fun setQuery(text: String?) {
        query.value = text.orEmpty()
    }

    /** Ask every account that has more results for its next page. */
    fun loadMore() {
        val current = cursors.value ?: return
        current.bySession.values.forEach { cursor ->
            val pagination = cursor.paginationState.value
            if (pagination is MessageSearchPaginationState.Idle && !pagination.endReached) {
                current.scope.launch { cursor.paginate() }
            }
        }
    }

    private fun ensureCursors(sessions: List<Pair<SessionId, LoadedSession>>): Cursors {
        val current = cursors.value
        if (current != null && current.bySession.keys == sessions.map { it.first }.toSet()) {
            return current
        }
        releaseCursors()
        val cursorScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.IO)
        val bySession = sessions.mapNotNull { (sessionId, session) ->
            runCatching { sessionId to session.client.messageSearchService.createNowMeSearch(cursorScope) }
                .onFailure { log.w { "Could not open message search for one account: ${it::class.simpleName}" } }
                .getOrNull()
        }.toMap()
        return Cursors(cursorScope, bySession).also { cursors.value = it }
    }

    private fun releaseCursors() {
        val current = cursors.value ?: return
        cursors.value = null
        current.scope.cancel()
    }

    companion object {
        private const val DEBOUNCE_MS = 300L

        /** Deduplicate by (room, event), keeping the first account that found it; newest first. */
        fun mergeHits(hits: List<InboxMessageHit>): ImmutableList<InboxMessageHit> =
            hits.distinctBy { it.roomId to it.eventId }
                .sortedByDescending { it.timestamp }
                .toImmutableList()
    }
}

private fun MessageSearchResult.toHit(sessionId: SessionId) = InboxMessageHit(
    sessionId = sessionId,
    roomId = roomId,
    eventId = eventId,
    senderId = senderId,
    senderProfile = senderProfile,
    content = content,
    timestamp = timestamp,
)

/**
 * Text normalisation shared by the inbox room-name filter: lower case, accents removed, so that
 * "perche" finds "Perché".
 */
object InboxSearchText {
    private val MARKS = Regex("\\p{Mn}+")
    private val WHITESPACE = Regex("\\s+")

    fun fold(text: String): String =
        MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase()

    fun words(query: String): List<String> = fold(query).split(WHITESPACE).filter { it.isNotEmpty() }

    /**
     * Rank of [name] for [queryWords], or null if it does not match. Every query word must be a
     * prefix of some word of the name, or appear inside it; prefixes rank first.
     */
    fun matchRank(name: String?, queryWords: List<String>): Int? {
        if (name == null || queryWords.isEmpty()) return null
        val folded = fold(name)
        val nameWords = folded.split(WHITESPACE).filter { it.isNotEmpty() }
        var rank = 0
        for (word in queryWords) {
            rank += when {
                nameWords.any { it.startsWith(word) } -> 0
                folded.contains(word) -> 1
                else -> return null
            }
        }
        return rank
    }

    /**
     * A one-line excerpt of [text] around the first query word, so the match is visible even in
     * long messages.
     */
    fun excerpt(text: String, queryWords: List<String>, contextChars: Int = 40): String {
        val flat = text.replace(WHITESPACE, " ").trim()
        if (queryWords.isEmpty() || flat.length <= contextChars * 2) return flat
        val folded = fold(flat)
        // Folding can change the length (decomposed characters); only use the position when it
        // is safe to map back.
        if (folded.length != flat.length) return flat
        val first = queryWords.mapNotNull { w -> folded.indexOf(w).takeIf { it >= 0 } }.minOrNull() ?: return flat
        if (first <= contextChars) return flat
        val start = flat.lastIndexOf(' ', first - contextChars / 2).let { if (it < 0) first - contextChars / 2 else it + 1 }
        return "…" + flat.substring(start.coerceIn(0, flat.length))
    }
}
