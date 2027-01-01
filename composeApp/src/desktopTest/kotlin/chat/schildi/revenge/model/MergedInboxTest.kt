package chat.schildi.revenge.model

import chat.schildi.revenge.model.conversation.forwardEntries
import chat.schildi.revenge.model.conversation.matchingEntries
import kotlinx.coroutines.runBlocking
import chat.schildi.revenge.compose.components.triageInfo
import chat.schildi.revenge.compose.destination.inbox.RoomUnreadCounts
import chat.schildi.revenge.compose.destination.inbox.plus
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.CallIntentConsensus
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.history.RoomHistoryVisibility
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import kotlinx.collections.immutable.persistentListOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MergedInboxTest {
    private val session = SessionId("@user:x")
    private val groups = mapOf(session to listOf(MergedPerson("person", listOf("!a:x", "!b:x"))))
    private val info = RoomInfo(
        id = RoomId("!a:x"), name = "Alice", rawName = null, topic = null, avatarUrl = null,
        isPublic = false, isDirect = true, isDm = true, isEncrypted = false, joinRule = null,
        isSpace = false, isFavorite = false, canonicalAlias = null, alternativeAliases = persistentListOf(),
        currentUserMembership = CurrentUserMembership.JOINED, inviter = null, activeMembersCount = 2,
        invitedMembersCount = 0, joinedMembersCount = 2, roomPowerLevels = null, highlightCount = 0,
        notificationCount = 0, userDefinedNotificationMode = null, hasRoomCall = false,
        activeRoomCallParticipants = persistentListOf(), isMarkedUnread = false, numUnreadMessages = 0,
        numUnreadNotifications = 0, numUnreadMentions = 0, heroes = persistentListOf(),
        pinnedEventIds = persistentListOf(), creators = persistentListOf(), historyVisibility = RoomHistoryVisibility.Shared,
        successorRoom = null, roomVersion = null, privilegedCreatorRole = false, isLowPriority = false,
        activeCallIntentConsensus = CallIntentConsensus.None,
    )

    private fun chat(info: RoomInfo, time: Long) =
        ScopedRoomSummary(session, RoomSummary(info, LatestEventValue.None), null, activityTime = time)

    @Test fun aliasUsesStoredOrderAndSkipsBlanks() {
        val first = chat(info.copy(privateRoomName = "First"), 1)
        val second = chat(info.copy(id = RoomId("!b:x"), privateRoomName = "Second"), 2)
        val blank = chat(info.copy(privateRoomName = "  "), 1)
        fun display(vararg chats: ScopedRoomSummary) = chats.toList().groupByPerson(groups).single().displayName
        assertEquals("First", display(second, first))
        assertEquals("Second", display(second, blank))
        assertEquals("First", display(first))
        assertEquals(info.name, display(blank))
    }

    @Test fun searchIncludesAliasAndOriginalNames() {
        val primary = chat(info.copy(name = "Original"), 1)
        val other = chat(info.copy(id = RoomId("!b:x"), name = "Other", privateRoomName = "Local"), 2)
        for (rooms in listOf(listOf(other), listOf(other, primary))) {
            val person = rooms.groupByPerson(groups).single()
            val targets = rooms.forwardEntries(groups, "Network")
            val terms = if (person.isMerged) listOf("local", "other", "original") else listOf("local", "other")
            for (term in terms) {
                assertEquals(0, person.searchRank(term))
                assertEquals("Local", targets.matchingEntries(term).single().name)
            }
        }
    }

    @Test fun saveStopsOnPrimaryFailureAndReportsFailedCleanup() = runBlocking {
        val ids = groups.getValue(session).single().roomIds + RoomId("!c:x")
        val writes = mutableListOf<Pair<RoomId, String>>()
        suspend fun save(value: String, fail: RoomId?) = writeAlias(ids, value) { id, name ->
            writes.add(id to name)
            if (id == fail) Result.failure(IllegalStateException()) else Result.success(Unit)
        }
        assertTrue(save("Local", ids.first()).isFailure)
        assertEquals(listOf(ids.first() to "Local"), writes)
        writes.clear()
        assertTrue(save("Local", ids[1]).isFailure)
        assertEquals(listOf(ids.first() to "Local", ids[1] to "", ids[2] to ""), writes)
        writes.clear()
        assertTrue(save("Local", null).isSuccess)
        assertEquals(listOf(ids.first() to "Local", ids[1] to "", ids[2] to ""), writes)
        writes.clear()
        assertTrue(save("", ids.first()).isFailure)
        assertEquals(ids.map { it to "" }, writes)
        writes.clear()
        assertTrue(save("", null).isSuccess)
        assertEquals(ids.map { it to "" }, writes)
    }

    @Test fun keepsPinnedPositionAndPrimaryButOpensLatest() {
        val primary = chat(info.copy(isFavorite = true), 1)
        val latest = chat(info.copy(id = RoomId("!b:x"), privateRoomName = "Work", isLowPriority = true), 2)
        val other = chat(info.copy(id = RoomId("!c:x")), 3)
        val rows = listOf(primary, other, latest).groupByPerson(groups)
        assertEquals(listOf(latest, other), rows.map { it.latest })
        val person = rows.first()
        assertEquals(primary, person.primary)
        assertEquals(0, person.searchRank("work"))
        assertEquals(1, person.searchRank("lice"))
        assertEquals(Int.MAX_VALUE, person.searchRank("unknown"))
        assertTrue(person.isImportant(true))
        assertFalse(person.archived)
        assertTrue(listOf(latest, chat(info.copy(isLowPriority = true), 1)).groupByPerson(groups).single().archived)
    }

    @Test fun opensNewestMatchingChatAndKeepsLatestForTriage() {
        val a = chat(info.copy(privateRoomName = "Home"), 1)
        val b = chat(info.copy(id = RoomId("!b:x"), name = "Work"), 2)
        val person = listOf(a, b).groupByPerson(groups).single()
        assertEquals(a, person.chatToOpen(setOf(a.key)))
        assertEquals(b, person.chatToOpen(setOf(a.key, b.key)))
        assertEquals(b, person.chatToOpen(null))
        assertEquals(null, person.chatToOpen(emptySet()))
        assertEquals(b.summary.info.copy(name = "Home"), person.triageInfo())
    }

    @Test fun newestDraftWinsEvenAfterNewerMessages() {
        val a = chat(info, 10).copy(draftPreview = "new")
        val b = chat(info.copy(id = RoomId("!b:x")), 20).copy(draftPreview = "old")
        val person = listOf(a, b).groupByPerson(groups).single()
        val draft = PersistedDraft(session.value, "!a:x", type = DraftType.TEXT, text = "new", updatedAt = 10)
        assertEquals("new", person.newestDraft(mapOf(a.key to draft,
            b.key to draft.copy(roomId = "!b:x", text = "old", updatedAt = 5))))
        assertEquals("new", person.copy(chats = listOf(b.copy(draftPreview = null), a)).newestDraft(mapOf(a.key to draft)))
    }

    @Test fun ignoresOtherAccounts() {
        val b = chat(info.copy(id = RoomId("!b:x")), 2)
        assertTrue(listOf(chat(info, 1), b.copy(sessionId = SessionId("@other:x"))).groupByPerson(groups).none { it.isMerged })
    }

    @Test fun bridgedChatsWithABotCanBeMerged() {
        val bridged = info.copy(isDm = false, activeMembersCount = 3)
        assertTrue(chat(bridged, 1).mergeable)
        assertTrue(chat(bridged.copy(isDirect = false), 1).mergeable)
        assertFalse(chat(bridged.copy(isDirect = false, activeMembersCount = 4), 1).mergeable)
        assertFalse(chat(bridged.copy(isSpace = true), 1).mergeable)
    }

    @Test fun snoozeEndsWhenFirstChatWakes() {
        val a = chat(info, 1)
        val b = chat(info.copy(id = RoomId("!b:x")), 2)
        val person = listOf(a, b).groupByPerson(groups).single()
        val both = Snoozes(mapOf(a.key to 20L, b.key to 30L), 10L)
        assertEquals(20L, person.snoozedUntil(both))
        assertEquals(null, person.snoozedUntil(both.copy(now = 20L)))
        assertEquals(null, person.snoozedUntil(both.copy(deadlines = mapOf(b.key to 30L))))
    }

    @Test fun sumsCountsAndKeepsFlags() {
        val a = RoomUnreadCounts(2, 3, 4, true, false)
        val b = RoomUnreadCounts(1, 2, 5, false, true)
        assertEquals(RoomUnreadCounts(3, 5, 9, true, true), a + b)
    }
}
