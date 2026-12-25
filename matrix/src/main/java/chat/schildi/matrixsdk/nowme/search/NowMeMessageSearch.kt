/*
 * NowMe: global search over the local (Rust SDK) message index.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 * Please see LICENSE files in the repository root for full details.
 */

package chat.schildi.matrixsdk.nowme.search

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.search.MessageSearch
import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import io.element.android.libraries.matrix.api.search.MessageSearchResult
import io.element.android.libraries.matrix.impl.search.MessageSearchResultsProcessor
import io.element.android.libraries.matrix.impl.util.TaskHandleBag
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.SearchServiceInterface
import org.matrix.rustcomponents.sdk.SearchServicePaginationStateListener
import org.matrix.rustcomponents.sdk.SearchServiceResultsListener
import org.matrix.rustcomponents.sdk.SearchServiceResultsUpdate
import uniffi.matrix_sdk_ui.SearchServicePaginationState

/**
 * One search cursor of one session, taking a structured [NowMeSearchQuery] instead of raw text.
 *
 * Same lifecycle as Element X's `RustMessageSearch` (one per search screen, released when [scope]
 * completes), but:
 * - filters (sender, date, links) are pushed down into the index query;
 * - a room set is passed to the SDK (NowMe patch), so scoping is exact instead of a client-side
 *   filter on a global stream;
 * - a blank query clears the results instead of failing.
 *
 * PII: queries and message bodies are never logged.
 */
class NowMeMessageSearch(
    private val inner: SearchServiceInterface,
    private val onClose: () -> Unit,
    scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
) : MessageSearch {
    private val innerResults = MutableStateFlow<List<MessageSearchResult>>(emptyList())
    private val processor = MessageSearchResultsProcessor(results = innerResults, coroutineContext = dispatcher)
    private val taskHandles = TaskHandleBag()
    private val subscriptionMutex = Mutex()
    private var subscribedToResults = false
    private val updates = Channel<List<SearchServiceResultsUpdate>>(Channel.UNLIMITED)

    override val results: StateFlow<ImmutableList<MessageSearchResult>> = innerResults
        .map { it.toImmutableList() }
        .stateIn(scope, SharingStarted.Eagerly, persistentListOf())

    private val mutablePaginationState = MutableStateFlow(inner.paginationState().toNowMe())
    override val paginationState: StateFlow<MessageSearchPaginationState> = mutablePaginationState.asStateFlow()

    init {
        updates.consumeAsFlow()
            .onEach { processor.postUpdates(it) }
            .launchIn(scope)

        taskHandles += inner.subscribeToPaginationStateUpdates(
            object : SearchServicePaginationStateListener {
                override fun onUpdate(paginationState: SearchServicePaginationState) {
                    mutablePaginationState.value = paginationState.toNowMe()
                }
            }
        )

        scope.coroutineContext.job.invokeOnCompletion {
            taskHandles.dispose()
            updates.close()
            onClose()
        }
    }

    /** Run [query], replacing the current results with its first page. */
    suspend fun search(query: NowMeSearchQuery): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions {
            subscribeToResultsIfNeeded()
            val tantivy = query.toTantivy()
            when {
                // Nothing to search: an empty room set clears the results without parsing anything.
                tantivy == null -> inner.setQueryInRooms("", emptyList())
                query.roomIds != null -> inner.setQueryInRooms(tantivy, query.roomIds.toList())
                else -> inner.setQuery(tantivy)
            }
        }
    }

    /** Plain text, every room. */
    override suspend fun setQuery(query: String): Result<Unit> = search(NowMeSearchQuery(text = query))

    override suspend fun paginate(): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions { inner.paginate() }
    }

    private suspend fun subscribeToResultsIfNeeded() {
        subscriptionMutex.withLock {
            if (subscribedToResults) return@withLock
            taskHandles += inner.subscribeToResults(
                object : SearchServiceResultsListener {
                    override fun onUpdate(updates: List<SearchServiceResultsUpdate>) {
                        this@NowMeMessageSearch.updates.trySend(updates)
                    }
                }
            )
            subscribedToResults = true
        }
    }

    companion object {
        /** A new cursor on [client]'s local index, released when [scope] completes. */
        fun create(
            client: Client,
            scope: CoroutineScope,
            dispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): NowMeMessageSearch {
            val service = client.searchService()
            return NowMeMessageSearch(
                inner = service,
                onClose = { service.close() },
                scope = scope,
                dispatcher = dispatcher,
            )
        }
    }
}

private fun SearchServicePaginationState.toNowMe(): MessageSearchPaginationState = when (this) {
    is SearchServicePaginationState.Idle -> MessageSearchPaginationState.Idle(endReached = endReached)
    SearchServicePaginationState.Loading -> MessageSearchPaginationState.Loading
}
