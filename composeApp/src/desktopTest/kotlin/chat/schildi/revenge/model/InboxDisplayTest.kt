package chat.schildi.revenge.model

import kotlin.test.Test
import kotlin.test.assertEquals

class InboxDisplayTest {
    @Test fun restoringAccounts() {
        assertEquals(InboxDisplay.Loading, inboxDisplay(false, false, true))
    }

    @Test fun waitingForRoomLists() {
        assertEquals(InboxDisplay.Loading, inboxDisplay(false, true, false))
    }

    @Test fun partialResultsAreVisibleImmediately() {
        assertEquals(InboxDisplay.Content, inboxDisplay(true, true, false))
        assertEquals(InboxDisplay.Content, inboxDisplay(true, false, false))
    }

    @Test fun finishedWithoutVisibleChats() {
        assertEquals(InboxDisplay.Empty, inboxDisplay(false, true, true))
    }
}
