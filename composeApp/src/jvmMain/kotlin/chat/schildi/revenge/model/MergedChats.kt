package chat.schildi.revenge.model

import io.element.android.libraries.matrix.api.MatrixClient
import chat.schildi.revenge.ScCoroutines
import chat.schildi.revenge.UiState
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * NowMe: chats with the same person on different networks, shown as one.
 * The list lives in the global account data of the Matrix account, so every device receives it with the sync
 * and it survives a reinstall. Only chats of the same Matrix account can be merged.
 */
const val MERGED_CHATS_TYPE = "chat.nowme.merged_chats"
private const val VERSION = 1

@Serializable
data class MergedChatsContent(val version: Int = VERSION, val people: List<MergedPerson> = emptyList())

/** [rooms] has at least two entries. The first one gives the person their name and avatar. */
@Serializable
data class MergedPerson(val id: String, val rooms: List<String>) {
    val primary get() = RoomId(rooms.first())
    val roomIds get() = rooms.map(::RoomId)
}

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Null when there is nothing stored. Throws when the content is unreadable or newer than this version: never overwrite it. */
internal fun parseMergedChats(raw: String?): MergedChatsContent? {
    if (raw.isNullOrBlank()) return null
    val content = json.decodeFromString<MergedChatsContent>(raw)
    require(content.version == VERSION) { "Unsupported merged chats version ${content.version}" }
    // A room belongs to one person only, whatever another client may have written.
    val seen = mutableSetOf<String>()
    return content.copy(people = content.people.mapNotNull { person ->
        person.copy(rooms = person.rooms.distinct().filter { it.startsWith("!") && it !in seen })
            .takeIf { it.rooms.size > 1 }?.also { seen += it.rooms }
    })
}

internal fun MergedChatsContent.merge(first: RoomId, second: RoomId, newId: () -> String): MergedChatsContent {
    if (first == second) return this
    val a = people.firstOrNull { first.value in it.rooms }
    val b = people.firstOrNull { second.value in it.rooms }
    if (a != null && a == b) return this
    val merged = MergedPerson(
        id = a?.id ?: b?.id ?: newId(),
        rooms = ((a?.rooms ?: listOf(first.value)) + (b?.rooms ?: listOf(second.value))).distinct(),
    )
    return copy(people = people.filterNot { it == a || it == b } + merged)
}

internal fun MergedChatsContent.separate(room: RoomId) = copy(people = people.mapNotNull { person ->
    if (room.value !in person.rooms) person
    else person.copy(rooms = person.rooms - room.value).takeIf { it.rooms.size > 1 }
})

/** One row of the inbox: a single chat, or all the chats of a person with the most recent one first. */
data class PersonChats(
    val primary: ScopedRoomSummary,
    val chats: List<ScopedRoomSummary>,
    val alias: String? = primary.summary.info.chatAlias,
) {
    val displayName get() = alias ?: primary.summary.info.name ?: primary.key.roomId.value
    val latest get() = chats.first()
    val isMerged get() = chats.size > 1
}

/**
 * Groups the rooms of a person at the position of the first one found, so the order of the list is kept.
 * The primary chat may be missing from the list (left, or not synced yet): the first available one replaces it.
 */
internal fun List<ScopedRoomSummary>.groupByPerson(people: Map<SessionId, List<MergedPerson>>): List<PersonChats> {
    if (people.values.all { it.isEmpty() }) return map { PersonChats(it, listOf(it)) }
    val personOf = people.flatMap { (session, list) ->
        list.flatMap { person -> person.roomIds.map { ScopedRoomId(session, it) to (session to person) } }
    }.toMap()
    val members = filter { it.key in personOf }.groupBy { personOf.getValue(it.key) }
    val done = mutableSetOf<Pair<SessionId, MergedPerson>>()
    return mapNotNull { room ->
        val person = personOf[room.key] ?: return@mapNotNull PersonChats(room, listOf(room))
        if (!done.add(person)) return@mapNotNull null
        val chats = members.getValue(person).sortedByDescending { it.activityTime ?: 0L }
        val order = person.second.roomIds
        val ordered = chats.sortedBy { order.indexOf(it.summary.roomId) }
        PersonChats(ordered.first(), chats, ordered.map { it.summary.info }.firstAlias())
    }
}

/** Last known people, readable without starting the session and room list machinery of [MergedChats]. */
@Volatile
internal var knownPeople: Map<SessionId, List<MergedPerson>> = emptyMap()
    private set

internal class PendingMergedChats(val content: MergedChatsContent, val previous: List<MergedChatsContent>) {
    // A quick merge followed by a split can return to the initial cached value.
    fun pending(stored: MergedChatsContent): PendingMergedChats? {
        val index = previous.indexOf(stored)
        if (index < 0) return null
        if (previous.lastIndexOf(content) in 0 until index) {
            return PendingMergedChats(content, previous.filterNot { it == content })
        }
        return this
    }
}

internal fun MergedChatsContent.checkPerson(room: RoomId, expected: MergedPerson?) {
    check(people.firstOrNull { room.value in it.rooms } == expected) { "These chats changed or are unavailable." }
}

object MergedChats {
    private val scope = ScCoroutines.scope(Dispatchers.IO, "MergedChats")
    private val writing = Mutex()
    // A successful write may reach the local SDK cache only on the next sync.
    private val written = MutableStateFlow<Map<SessionId, PendingMergedChats>>(emptyMap())

    @OptIn(FlowPreview::class)
    private fun changes(): Flow<Unit> = combine(
        RevengeRoomListDataSource.allRooms.map { }.sample(1_000).onStart { emit(Unit) },
        flow { while (true) { emit(Unit); delay(30_000) } },
        UiState.combinedSessions,
    ) { _, _, _ -> }

    /** Merged people of each account. Read from the local copy of the account data, no network. */
    val state: StateFlow<Map<SessionId, List<MergedPerson>>> = flow {
        var last = emptyMap<SessionId, MergedChatsContent>()
        combine(changes(), written) { _, pending -> pending }.collect { pending ->
            last = UiState.combinedSessions.value.associate { session ->
                val id = session.client.sessionId
                val stored = session.client.getAccountData(MERGED_CHATS_TYPE)
                    .mapCatching { parseMergedChats(it) ?: MergedChatsContent() }
                    .getOrElse {
                        if (it is CancellationException) throw it
                        return@associate id to (pending[id]?.content ?: last[id] ?: MergedChatsContent())
                    }
                val own = pending[id]
                val remaining = own?.pending(stored)
                if (remaining !== own) written.update {
                    if (it[id] !== own) it else if (remaining == null) it - id else it + (id to remaining)
                }
                id to (remaining?.content ?: stored)
            }
            emit(last.mapValues { it.value.people }.also { knownPeople = it })
        }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun personOf(key: ScopedRoomId): MergedPerson? =
        state.value[key.sessionId]?.firstOrNull { key.roomId.value in it.rooms }

    /** The chats of [other] join the person of [key], which keeps its name and avatar. */
    suspend fun merge(key: ScopedRoomId, other: RoomId): Result<Unit> =
        update(key.sessionId) { it.merge(key.roomId, other) { java.util.UUID.randomUUID().toString() } }

    /** Takes one chat out of its person. With two chats, both go back to being separate. */
    suspend fun separate(key: ScopedRoomId): Result<Unit> = update(key.sessionId) { it.separate(key.roomId) }

    internal suspend fun merge(key: ScopedRoomId, other: RoomId, own: MergedPerson?, target: MergedPerson?) =
        update(key.sessionId) {
            it.checkPerson(key.roomId, own)
            it.checkPerson(other, target)
            it.merge(key.roomId, other) { java.util.UUID.randomUUID().toString() }
        }

    internal suspend fun separate(key: ScopedRoomId, own: MergedPerson?) = update(key.sessionId) {
        it.checkPerson(key.roomId, own)
        it.separate(key.roomId)
    }

    internal suspend fun withPerson(key: ScopedRoomId, expected: MergedPerson?, write: suspend (MatrixClient) -> Result<Unit>) =
        update(key.sessionId) { current ->
            current.checkPerson(key.roomId, expected)
            write(this).getOrThrow()
            current
        }

    private suspend fun update(session: SessionId, change: suspend MatrixClient.(MergedChatsContent) -> MergedChatsContent): Result<Unit> =
        writing.withLock {
            try {
                val client = UiState.currentClientFor(session) ?: error("Account unavailable")
                val stored = parseMergedChats(client.getAccountData(MERGED_CHATS_TYPE).getOrThrow()) ?: MergedChatsContent()
                val pending = written.value[session]?.pending(stored)
                val current = pending?.content ?: stored
                val next = client.change(current)
                if (next != current) {
                    client.setAccountData(MERGED_CHATS_TYPE, json.encodeToString(MergedChatsContent.serializer(), next)).getOrThrow()
                    written.update { it + (session to PendingMergedChats(next, pending?.previous.orEmpty() + current)) }
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
}
