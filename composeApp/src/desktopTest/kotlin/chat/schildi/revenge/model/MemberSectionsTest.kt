package chat.schildi.revenge.model

import chat.schildi.revenge.model.userlist.RoomMemberItem
import chat.schildi.revenge.model.userlist.splitMembers
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BridgeState
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemberSectionsTest {
    private fun member(id: Int, service: Boolean = false) = RoomMemberItem(
        RoomMember(
            userId = UserId(id.toString()),
            displayName = null,
            avatarUrl = null,
            membership = RoomMembershipState.JOIN,
            isNameAmbiguous = false,
            powerLevel = 0L,
            isIgnored = false,
            role = RoomMember.Role.User,
            membershipChangeReason = null,
            isServiceMember = service,
            displayedStatus = null,
        )
    )

    private val self = member(0)
    private val bot = member(1)
    private val bridge = BridgeState("", bot.userId.value, null)

    @Test fun noBridge() {
        val people = listOf(self, member(2))
        assertEquals(people, splitMembers(people + self, self.userId, emptyList()).people)
    }

    @Test fun bridgeAndFunctionalMembers() {
        val service = member(3, true)
        val result = splitMembers(listOf(self, bot, service, member(2)), self.userId, listOf(bridge))
        assertEquals(listOf(bot, service), result.technical)
        assertEquals(listOf(self, member(2)), result.people)
    }

    @Test fun onlySelfLeft() {
        val flagged = member(0, true)
        val result = splitMembers(listOf(flagged, bot), self.userId, listOf(bridge))
        assertEquals(listOf(flagged), result.people)
        assertEquals(listOf(bot), result.technical)
    }

    @Test fun ordinaryBotStaysVisible() {
        val result = splitMembers(listOf(self, bot), self.userId, emptyList())
        assertTrue(bot in result.people)
    }

    @Test fun everythingHiddenFallsBackToAll() {
        val items = listOf(bot, member(2, true))
        val result = splitMembers(items, self.userId, listOf(bridge))
        assertEquals(items, result.people)
        assertTrue(result.technical.isEmpty())
    }
}
