package chat.schildi.revenge.model

import chat.schildi.matrixsdk.ROOM_ACCOUNT_DATA_PERSONAL_ROOM_NAME
import chat.schildi.matrixsdk.RoomNamePrivateContent
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.Json

internal val RoomInfo.chatAlias get() = privateRoomName?.takeIf(String::isNotBlank)

internal fun List<RoomInfo>.firstAlias() = firstNotNullOfOrNull { it.chatAlias }

internal fun RoomInfo.aliasFor(
    session: SessionId,
    people: Map<SessionId, List<MergedPerson>> = knownPeople,
    rooms: List<ScopedRoomSummary>? = null,
): String? {
    val person = people[session]?.firstOrNull { id.value in it.rooms } ?: return chatAlias
    val summaries = rooms ?: RevengeRoomListDataSource.allRooms.replayCache.lastOrNull().orEmpty()
    return person.roomIds.mapNotNull { room ->
        if (room == id) this
        else summaries.firstOrNull { it.sessionId == session && it.summary.roomId == room }?.summary?.info
    }.firstAlias()
}

internal fun Flow<RoomInfo?>.withChatAlias(session: SessionId) =
    combine(this, MergedChats.state, RevengeRoomListDataSource.allRooms) { info, people, rooms ->
        info?.copy(privateRoomName = info.aliasFor(session, people, rooms))
    }.distinctUntilChanged()

internal suspend fun writeAlias(
    rooms: List<RoomId>,
    name: String,
    write: suspend (RoomId, String) -> Result<Unit>,
): Result<Unit> {
    var failure: Throwable? = null
    for ((index, room) in rooms.withIndex()) {
        val value = if (index == 0 && name.isNotBlank()) name else ""
        val error = try {
            write(room, value).exceptionOrNull()
        } catch (e: Exception) {
            e
        }
        if (error is CancellationException) throw error
        if (error != null) {
            if (value.isNotEmpty()) return Result.failure(error)
            failure = error
        }
    }
    return if (failure == null) Result.success(Unit) else Result.failure(failure)
}

internal suspend fun ScopedRoomId.saveAlias(name: String, expected: MergedPerson? = MergedChats.personOf(this)): Result<Unit> {
    return MergedChats.withPerson(this, expected) { client ->
        writeAlias(expected?.roomIds ?: listOf(roomId), name.trim()) { room, value ->
            val content = if (value.isEmpty()) "{}" else Json.encodeToString(RoomNamePrivateContent(value))
            client.setRoomAccountData(room, ROOM_ACCOUNT_DATA_PERSONAL_ROOM_NAME, content)
        }
    }
}
