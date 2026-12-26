package chat.schildi.revenge.model

import chat.schildi.revenge.UiState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.timeline.ReceiptType
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

private const val TYPE = "com.giacomozucco.nowme.snooze"
// A successful write may reach the local SDK cache only on the next sync.
private data class Pending(val until: Long?, val previous: Long?)
private val writes = MutableStateFlow<Map<ScopedRoomId, Pending>>(emptyMap())

private suspend fun MatrixClient.until(id: RoomId, refresh: Boolean = false) =
    (if (refresh) fetchRoomAccountData(id, TYPE) else getRoomAccountData(id, TYPE)).mapCatching { raw ->
    raw?.let { Json.parseToJsonElement(it).jsonObject["until"]?.jsonPrimitive?.longOrNull }
        ?.takeIf { it > 0 }
}

private val changes = java.util.concurrent.ConcurrentHashMap<ScopedRoomId, Mutex>()
private fun lock(key: ScopedRoomId) = changes.computeIfAbsent(key) { Mutex() }

suspend fun MatrixClient.snooze(id: RoomId, until: Long?): Boolean =
    lock(ScopedRoomId(sessionId, id)).withLock { writeSnooze(id, until) }

private suspend fun MatrixClient.writeSnooze(id: RoomId, until: Long?): Boolean {
    val previous = this.until(id).getOrNull()
    val event = if (until == null) null else getJoinedRoom(id)?.use {
        it.liveTimeline.getLatestEventId().getOrNull()
    }
    val result = setRoomAccountData(id, TYPE, buildJsonObject {
        until?.let { put("until", it) }
        event?.let { put("event_id", it.value) }
    }.toString())
    if (result.isSuccess) {
        val key = ScopedRoomId(sessionId, id)
        if (until == null) UiState.appStateStore.rememberSnooze(key, null)
        writes.update { it + (key to Pending(until, previous)) }
    }
    return result.isSuccess
}

private suspend fun handleSnooze(key: ScopedRoomId, deadline: Long) = lock(key).withLock {
    val client = UiState.currentClientFor(key.sessionId) ?: return@withLock
    val pending = writes.value[key]
    val current = if (pending != null) pending.until else client.until(key.roomId).getOrNull()
    if (current != deadline) return@withLock

    val store = UiState.appStateStore
    val handled = store.config.filterNotNull().first().handledSnoozes.firstOrNull {
        it.room.map() == key && it.until == deadline
    }
    if (deadline <= System.currentTimeMillis()) {
        client.getJoinedRoom(key.roomId)?.use { room ->
            if (client.until(key.roomId, refresh = true).getOrNull() != deadline) return@withLock
            if (room.setImportant(true).isSuccess && client.until(key.roomId, refresh = true).getOrNull() == deadline) {
                client.writeSnooze(key.roomId, null)
            }
        }
        return@withLock
    }
    if (handled?.fullyRead == true) return@withLock
    val raw = client.getRoomAccountData(key.roomId, TYPE).getOrNull() ?: return@withLock
    val data = Json.parseToJsonElement(raw).jsonObject
    if (data["until"]?.jsonPrimitive?.longOrNull != deadline) return@withLock
    val event = data["event_id"]?.jsonPrimitive?.takeIf { it.isString && it.content.startsWith("$") }
        ?.let { io.element.android.libraries.matrix.api.core.EventId(it.content) } ?: return@withLock
    client.getJoinedRoom(key.roomId)?.use { room ->
        if (handled == null) {
            if (room.liveTimeline.sendReadReceipt(event, ReceiptType.READ_PRIVATE).isFailure) return@withLock
            store.rememberSnooze(key, deadline)
        }
        if (room.liveTimeline.sendReadReceipt(event, ReceiptType.FULLY_READ).isFailure) return@withLock
        if (room.info().isMarkedUnread && room.setUnreadFlag(false).isFailure) return@withLock
        store.rememberSnooze(key, deadline, fullyRead = true)
    }
}

data class Snoozes(val deadlines: Map<ScopedRoomId, Long>, val now: Long) {
    fun active(room: ScopedRoomSummary) = (deadlines[room.key] ?: 0) > now
}

// Poll only local account data. Wake separately at deadlines, even without a sync.
@OptIn(ExperimentalCoroutinesApi::class)
fun observeSnoozes(rooms: Flow<List<ScopedRoomSummary>>) = flow {
    var previous = emptyMap<ScopedRoomId, Long>()
    val keys = rooms.map { list -> list.mapTo(mutableSetOf()) { it.key } }.distinctUntilChanged()
    val polls = flow {
        while (true) {
            emit(Unit)
            delay(30_000)
        }
    }
    combine(keys, polls) { ids, _ -> ids }.collect { ids ->
        val snapshot = writes.value
        val observed = mutableSetOf<ScopedRoomId>()
        val remembered = UiState.appStateStore.config.filterNotNull().first().handledSnoozes
            .mapTo(mutableSetOf()) { it.room.map() }
        val next = mutableMapOf<ScopedRoomId, Long>()
        for (id in ids) {
            val client = UiState.currentClientFor(id.sessionId) ?: continue
            val result = client.until(id.roomId)
            if (result.isSuccess) observed.add(id)
            result.getOrElse { previous[id] }?.let { next[id] = it }
            if (id in remembered && id !in snapshot && result.isSuccess && id !in next) {
                lock(id).withLock {
                    if (id !in writes.value) UiState.appStateStore.rememberSnooze(id, null)
                }
            }
        }
        previous = next
        writes.update { pending ->
            pending.filterNot { (id, change) ->
                // Keep masking a stale SDK value even if sync takes more than one poll.
                id in observed && snapshot[id] === change &&
                    (next[id] == change.until || next[id] != change.previous)
            }
        }
        emit(next.toMap())
    }
}.combine(writes) { local, pending ->
    local.toMutableMap().apply {
        pending.forEach { (id, change) ->
            if (change.until == null) remove(id) else put(id, change.until)
        }
    }
}.transformLatest { deadlines ->
    while (true) {
        val now = System.currentTimeMillis()
        emit(Snoozes(deadlines, now))
        val next = deadlines.values.filter { it > now }.minOrNull() ?: break
        delay((next - System.currentTimeMillis()).coerceIn(1L, 60_000L))
    }
}.onEach { state ->
    for ((key, deadline) in state.deadlines) {
        // A room can disappear during sync. Retry on the next poll.
        try {
            handleSnooze(key, deadline)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            continue
        }
    }
}.flowOn(Dispatchers.IO)
