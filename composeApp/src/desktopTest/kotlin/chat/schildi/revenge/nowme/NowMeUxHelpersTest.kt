/*
 * NowMe: tests for small UX helpers (quick reactions, network markers).
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.nowme

import chat.schildi.revenge.compose.destination.conversation.event.reaction.DEFAULT_QUICK_REACTIONS
import chat.schildi.revenge.compose.destination.conversation.event.reaction.quickReactionEmojis
import chat.schildi.revenge.compose.destination.inbox.ChatNetworks
import io.element.android.libraries.matrix.api.room.BridgeState
import kotlin.test.Test
import kotlin.test.assertEquals

class NowMeUxHelpersTest {
    @Test
    fun quickReactionsPreferRecentThenDefaults() {
        assertEquals(DEFAULT_QUICK_REACTIONS, quickReactionEmojis(emptyList()))
        assertEquals(listOf("🔥", "👍", "❤️", "😂", "😮", "😢"), quickReactionEmojis(listOf("🔥", "👍")))
    }

    @Test
    fun networkFromBridgeState() {
        fun state(id: String?, name: String?) = listOf(
            BridgeState("k", "@bot:example.org", BridgeState.Protocol(id, name, null))
        )
        assertEquals("matrix", ChatNetworks.of(emptyList()).id)
        assertEquals("telegram", ChatNetworks.of(state("telegram", "Telegram")).id)
        assertEquals("whatsapp", ChatNetworks.of(state(null, "WhatsApp")).id)
        assertEquals("gmail", ChatNetworks.of(state("gmail", null)).id)
        assertEquals("Z", ChatNetworks.of(state("zulip", "Zulip")).label)
    }
}
