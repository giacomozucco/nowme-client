package chat.schildi.revenge.notification

import kotlin.test.Test
import kotlin.test.assertEquals

class NotificationEventIdsTest {
    @Test fun tracksEvictionAndCaptions() {
        val full = listOf("1", "2", "3")
        assertEquals(listOf("2", "3", "4"), notificationEventIds(full, "4", 1, 3))
        assertEquals(listOf("3", "4", "4"), notificationEventIds(full, "4", 2, 3))
        assertEquals(listOf("2", "3", "4", "4"), notificationEventIds(full, "4", 2, 4))
    }
}
