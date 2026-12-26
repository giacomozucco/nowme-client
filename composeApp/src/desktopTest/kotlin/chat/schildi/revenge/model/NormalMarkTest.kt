package chat.schildi.revenge.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NormalMarkTest {
    private val mark = NormalMark("one", 10)

    @Test fun dismissalBoundary() {
        assertFalse(isDismissed(null, 10, "one"))
        assertTrue(isDismissed(mark, null, null))
        assertTrue(isDismissed(mark, 9, "other"))
        assertTrue(isDismissed(mark, 10, "other"))
        assertTrue(isDismissed(mark, 11, "one"))
        assertFalse(isDismissed(mark, 11, "two"))
        assertFalse(isDismissed(NormalMark(null, 10), 11, null))
    }
}
