package chat.schildi.revenge.notification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MergedNotificationTest {
    @Test
    fun formatsPersonWithNetwork() {
        assertEquals("Anna (Signal)", formatPersonWithNetwork("Anna", "Signal"))
        assertEquals("Anna", formatPersonWithNetwork("Anna", null))
        assertEquals("Anna", formatPersonWithNetwork("Anna", ""))
        assertEquals("Anna", formatPersonWithNetwork("Anna", "   "))
    }

    @Test
    fun dismissesOnlyWhenSyncCaughtUpAndAllUnreadZero() {
        assertTrue(
            shouldDismissNotificationForRoom(
                notificationTimestamp = 1_000L,
                latestEventTimestamp = 1_000L,
                unreadCount = 0L,
                numUnreadMessages = 0L,
                notificationCount = 0L,
                isMarkedUnread = false,
            )
        )
        assertTrue(
            shouldDismissNotificationForRoom(
                notificationTimestamp = 1_000L,
                latestEventTimestamp = 1_500L,
                unreadCount = 0L,
                numUnreadMessages = 0L,
                notificationCount = 0L,
                isMarkedUnread = false,
            )
        )
        // Push arrived before sync delivered the event: must not dismiss.
        assertFalse(
            shouldDismissNotificationForRoom(
                notificationTimestamp = 1_000L,
                latestEventTimestamp = 900L,
                unreadCount = 0L,
                numUnreadMessages = 0L,
                notificationCount = 0L,
                isMarkedUnread = false,
            )
        )
        assertFalse(
            shouldDismissNotificationForRoom(
                notificationTimestamp = 1_000L,
                latestEventTimestamp = null,
                unreadCount = 0L,
                numUnreadMessages = 0L,
                notificationCount = 0L,
                isMarkedUnread = false,
            )
        )
        assertFalse(
            shouldDismissNotificationForRoom(
                notificationTimestamp = 1_000L,
                latestEventTimestamp = 1_000L,
                unreadCount = 1L,
                numUnreadMessages = 0L,
                notificationCount = 0L,
                isMarkedUnread = false,
            )
        )
        assertFalse(
            shouldDismissNotificationForRoom(
                notificationTimestamp = 1_000L,
                latestEventTimestamp = 1_000L,
                unreadCount = 0L,
                numUnreadMessages = 1L,
                notificationCount = 0L,
                isMarkedUnread = false,
            )
        )
        assertFalse(
            shouldDismissNotificationForRoom(
                notificationTimestamp = 1_000L,
                latestEventTimestamp = 1_000L,
                unreadCount = 0L,
                numUnreadMessages = 0L,
                notificationCount = 1L,
                isMarkedUnread = false,
            )
        )
        assertFalse(
            shouldDismissNotificationForRoom(
                notificationTimestamp = 1_000L,
                latestEventTimestamp = 1_000L,
                unreadCount = 0L,
                numUnreadMessages = 0L,
                notificationCount = 0L,
                isMarkedUnread = true,
            )
        )
    }
}
