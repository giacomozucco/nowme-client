package chat.schildi.revenge.bugreport

import kotlinx.serialization.json.*
import kotlin.test.*

class MatrixReportTest {
    @Test
    fun routeDependsOnEndpoint() {
        assertTrue(useMatrixReport(null))
        assertTrue(useMatrixReport(" "))
        assertFalse(useMatrixReport("https://example.org/report"))
    }

    @Test
    fun reuseOnlyJoinedRoomFromAccountData() {
        val id = "!bug:example.org"
        val data = buildJsonObject { put("room_id", id) }
        val joined = buildJsonArray { add(id) }
        assertEquals(id, joinedBugRoom(data, joined))
        assertNull(joinedBugRoom(data, buildJsonArray { add("!other:example.org") }))
        assertNull(joinedBugRoom(buildJsonObject {}, joined))
    }

    @Test
    fun credentialsAreMasked() {
        val line = """Authorization: Bearer abc {"access_token":"def","session_key":"ghi"}"""
        assertEquals("""Authorization: Bearer [redacted] {"access_token":"[redacted]","session_key":"[redacted]"}""",
            redactSecrets(line))
    }
}
