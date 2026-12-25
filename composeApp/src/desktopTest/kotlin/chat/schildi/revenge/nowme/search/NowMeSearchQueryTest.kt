/*
 * NowMe: tests for the global search query wrapper.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.nowme.search

import chat.schildi.matrixsdk.nowme.search.NowMeBackfillBlockReason
import chat.schildi.matrixsdk.nowme.search.NowMeBackfillPolicy
import chat.schildi.matrixsdk.nowme.search.NowMeBackfillProgress
import chat.schildi.matrixsdk.nowme.search.NowMeSearchQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NowMeSearchQueryTest {
    @Test
    fun wordsAreRequired() {
        assertEquals("+ci +vediamo +al +rist", NowMeSearchQuery(text = "  ci vediamo\tal rist ").toTantivy())
    }

    @Test
    fun accentsArePassedThroughForTheIndexToFold() {
        assertEquals("+perché", NowMeSearchQuery(text = "perché").toTantivy())
    }

    @Test
    fun operatorsAreEscaped() {
        assertEquals("+https\\://example.org/a", NowMeSearchQuery(text = "https://example.org/a").toTantivy())
        assertEquals("+\\-meno +C++", NowMeSearchQuery(text = "-meno C++").toTantivy())
        assertEquals("+cats +\\AND +dogs", NowMeSearchQuery(text = "cats AND dogs").toTantivy())
        assertEquals("+\\\"quoted\\\"", NowMeSearchQuery(text = "\"quoted\"").toTantivy())
        assertEquals("+wor\\*", NowMeSearchQuery(text = "wor*").toTantivy())
    }

    @Test
    fun tokensWithoutLettersAreDropped() {
        assertEquals("+ciao", NowMeSearchQuery(text = "ciao :) 😀").toTantivy())
        assertTrue(NowMeSearchQuery(text = ":) 😀").isBlank)
    }

    @Test
    fun blankQuery() {
        assertTrue(NowMeSearchQuery().isBlank)
        assertNull(NowMeSearchQuery(text = "   ").toTantivy())
        assertNull(NowMeSearchQuery(roomIds = setOf("!a:b")).toTantivy())
    }

    @Test
    fun senders() {
        assertEquals(
            "+(sender:\"@mario:example.org\")",
            NowMeSearchQuery(senders = listOf("@mario:example.org")).toTantivy(),
        )
        assertEquals(
            "+ciao +(sender:\"@a:x\" sender:\"@b:x\")",
            NowMeSearchQuery(text = "ciao", senders = listOf("@a:x", "@b:x")).toTantivy(),
        )
    }

    @Test
    fun dateRange() {
        // 2026-12-01T00:00:00Z and 2026-12-19T12:34:56.789Z
        val from = 1_796_083_200_000L
        val to = 1_797_683_696_789L
        assertEquals("2026-12-01T00:00:00Z", NowMeSearchQuery.formatDate(from))
        assertEquals("2026-12-19T12:34:56Z", NowMeSearchQuery.formatDate(to))
        assertEquals(
            "+x +date:[2026-12-01T00:00:00Z TO 2026-12-19T12:34:56Z]",
            NowMeSearchQuery(text = "x", fromMillis = from, toMillis = to).toTantivy(),
        )
        assertEquals("+date:[2026-12-01T00:00:00Z TO *]", NowMeSearchQuery(fromMillis = from).toTantivy())
        assertEquals("+date:[* TO 2026-12-01T00:00:00Z]", NowMeSearchQuery(toMillis = from).toTantivy())
    }

    @Test
    fun linksOnly() {
        assertEquals("+lugano +http", NowMeSearchQuery(text = "lugano", linksOnly = true).toTantivy())
        assertFalse(NowMeSearchQuery(linksOnly = true).isBlank)
    }

    @Test
    fun backfillPolicies() {
        val phone = NowMeBackfillPolicy.PHONE
        assertEquals(13, phone.maxWeeks)
        assertEquals(NowMeBackfillBlockReason.METERED_NETWORK, phone.blockedReason(isNetworkUnmetered = false, isAppActive = true))
        assertEquals(NowMeBackfillBlockReason.APP_IN_BACKGROUND, phone.blockedReason(isNetworkUnmetered = true, isAppActive = false))
        assertNull(phone.blockedReason(isNetworkUnmetered = true, isAppActive = true))

        val desktop = NowMeBackfillPolicy.DESKTOP
        assertEquals(52, desktop.maxWeeks)
        assertNull(desktop.blockedReason(isNetworkUnmetered = false, isAppActive = false))
    }

    @Test
    fun progressFraction() {
        val progress = NowMeBackfillProgress(
            reindexing = false, totalRooms = 10, step = 2, totalSteps = 4,
            roomsInStep = 8, roomsDoneInStep = 4, weeksDone = 4, maxWeeks = 16,
        )
        assertEquals(0.375f, progress.fraction)
        assertEquals(0f, progress.copy(reindexing = true).fraction)
        assertEquals(0.5f, progress.copy(roomsInStep = 0).fraction)
    }
}
