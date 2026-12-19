/*
 * NowMe: debug probe for local search latency.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 * Please see LICENSE files in the repository root for full details.
 */

package chat.schildi.matrixsdk.nowme.search

import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.matrix.rustcomponents.sdk.Client
import timber.log.Timber
import kotlin.time.measureTimedValue

/**
 * Day-1 measurement aid: runs the queries listed in the environment variable
 * `NOWME_SEARCH_PROBE` (separated by `|`) against the local index and logs, for each, the time to
 * the first page and the number of hits. Desktop only in practice (Android has no environment).
 *
 * Example: `NOWME_SEARCH_PROBE='ristorante|rist|perche' nowme`
 *
 * PII: queries are logged by position only, never their text, and no message content is logged.
 */
object NowMeSearchProbe {
    const val ENV = "NOWME_SEARCH_PROBE"

    suspend fun runFromEnvironment(client: Client, label: String) {
        val queries = System.getenv(ENV)?.split('|')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
        if (queries.isNotEmpty()) run(client, queries, label)
    }

    suspend fun run(client: Client, queries: List<String>, label: String) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val search = NowMeMessageSearch.create(client, scope)
            queries.forEachIndexed { index, query ->
                val (result, elapsed) = measureTimedValue { search.search(NowMeSearchQuery(text = query)) }
                val endReached = (search.paginationState.value as? MessageSearchPaginationState.Idle)?.endReached
                // Results are applied asynchronously; give the processor a moment.
                kotlinx.coroutines.delay(50)
                Timber.i(
                    "NowMeSearch probe ($label) q#${index + 1} chars=${query.length} " +
                        "ok=${result.isSuccess} firstPageMs=${elapsed.inWholeMilliseconds} " +
                        "hits=${search.results.value.size} endReached=$endReached"
                )
            }
        } finally {
            scope.cancel()
        }
    }
}
