/*
 * NowMe: platform policy for the local search index backfill.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 * Please see LICENSE files in the repository root for full details.
 */

package chat.schildi.matrixsdk.nowme.search

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * How much history the local search index backfills, and when.
 *
 * @param maxWeeks depth of the backfill.
 * @param weeksPerStep how many weeks each sweep over all rooms adds (the SDK sweeps the most
 * recent step for every room first, then goes deeper).
 * @param unmeteredOnly only run on an unmetered network (Wi-Fi / Ethernet).
 * @param foregroundOnly only run while the app is in the foreground.
 */
data class NowMeBackfillPolicy(
    val maxWeeks: Int,
    val weeksPerStep: Int,
    val unmeteredOnly: Boolean,
    val foregroundOnly: Boolean,
) {
    companion object {
        /** Desktop: 12 months, 4 weeks per sweep, always. */
        val DESKTOP = NowMeBackfillPolicy(maxWeeks = 52, weeksPerStep = 4, unmeteredOnly = false, foregroundOnly = false)

        /** Phone: 3 months (the stock SDK depth), week by week, Wi-Fi only, app in the foreground. */
        val PHONE = NowMeBackfillPolicy(maxWeeks = 13, weeksPerStep = 1, unmeteredOnly = true, foregroundOnly = true)
    }

    /** Why the backfill may not run right now, or null if it may. */
    fun blockedReason(isNetworkUnmetered: Boolean, isAppActive: Boolean): NowMeBackfillBlockReason? = when {
        unmeteredOnly && !isNetworkUnmetered -> NowMeBackfillBlockReason.METERED_NETWORK
        foregroundOnly && !isAppActive -> NowMeBackfillBlockReason.APP_IN_BACKGROUND
        else -> null
    }
}

enum class NowMeBackfillBlockReason { METERED_NETWORK, APP_IN_BACKGROUND }

/**
 * Process-wide inputs for [SearchBackfillController]. The defaults are the desktop ones; Android
 * replaces them at application start, before any session is restored.
 */
object NowMeSearchEnvironment {
    @Volatile
    var policy: NowMeBackfillPolicy = NowMeBackfillPolicy.DESKTOP

    @Volatile
    var isNetworkUnmetered: StateFlow<Boolean> = MutableStateFlow(true)

    @Volatile
    var isAppActive: StateFlow<Boolean> = MutableStateFlow(true)
}
