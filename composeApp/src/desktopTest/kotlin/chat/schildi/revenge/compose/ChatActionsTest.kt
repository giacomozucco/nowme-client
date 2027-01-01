package chat.schildi.revenge.compose

import chat.schildi.revenge.compose.destination.conversation.inlineVoiceTools
import chat.schildi.revenge.compose.destination.inbox.mergedBadgeDescription
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatActionsTest {
    @Test
    fun voiceToolsMoveToMoreBelow432Dp() {
        assertFalse(inlineVoiceTools(360f))
        assertFalse(inlineVoiceTools(431.9f))
        assertTrue(inlineVoiceTools(432f))
        assertTrue(inlineVoiceTools(800f))
    }

    @Test
    fun badgeAnnouncesLatestNetworkFirstIncludingMatrix() {
        assertEquals("Matrix, merged with Signal", mergedBadgeDescription(listOf("Matrix", "Signal")))
        assertEquals(
            "WhatsApp, merged with Telegram, Signal",
            mergedBadgeDescription(listOf("WhatsApp", "Telegram", "Signal")),
        )
    }
}
