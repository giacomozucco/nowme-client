package chat.schildi.revenge.model.conversation

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

private const val TYPE = "chat.nowme.hidden_events"
private val writes = Mutex()

/** What an open chat already knows, which can be newer than the last sync. */
internal val knownHiddenEvents = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<Pair<SessionId, RoomId>, Set<String>>())

/** Messages deleted "just for me" in [room], from what is already on this device. Null when it cannot be read. */
internal suspend fun hiddenEventIds(client: MatrixClient, room: RoomId): Set<String>? =
    client.getRoomAccountData(room, TYPE).mapCatching { raw ->
        raw?.let {
            Json.parseToJsonElement(it).jsonObject.getValue("event_ids").jsonArray.map { id -> id.jsonPrimitive.content }.toSet()
        }.orEmpty()
    }.getOrNull()

internal class HiddenEvents(private val room: RoomId) {
    val ids = kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>())
    private var awaitingSync = false

    private fun parse(raw: String?): Set<String> = raw?.let {
        Json.parseToJsonElement(it).jsonObject.getValue("event_ids").jsonArray
            .map { id -> id.jsonPrimitive.content }.toSet()
    }.orEmpty()

    private fun share(client: MatrixClient) = knownHiddenEvents.update { it + ((client.sessionId to room) to ids.value) }

    suspend fun refresh(client: MatrixClient) = writes.withLock {
        val cached = client.getRoomAccountData(room, TYPE).mapCatching { parse(it) }.getOrNull()
            ?: return@withLock
        // Several local writes can precede a sync. Even an older intermediate
        // value may be a real remote undo, so confirm conflicts with the server.
        if (awaitingSync && cached != ids.value) {
            val remote = client.fetchRoomAccountData(room, TYPE).mapCatching { parse(it) }.getOrNull()
                ?: return@withLock
            ids.value = remote
            awaitingSync = remote != cached
        } else {
            ids.value = cached
            awaitingSync = false
        }
        share(client)
    }

    suspend fun change(client: MatrixClient, events: Set<String>, hide: Boolean): Set<String>? = writes.withLock {
        val before = client.fetchRoomAccountData(room, TYPE).mapCatching { parse(it) }.getOrNull()
            ?: return@withLock null
        val after = if (hide) ((before - events) + events).toList().takeLast(2000).toSet() else before - events
        val content = buildJsonObject { putJsonArray("event_ids") { after.forEach { add(it) } } }
        if (client.setRoomAccountData(room, TYPE, content.toString()).isFailure) return@withLock null
        awaitingSync = true
        ids.value = after
        share(client)
        after - before
    }
}

internal data class DeleteLimits(val unsupported: Boolean = false, val seconds: Long? = null) {
    fun expired(timestamp: Long) = seconds?.let { (System.currentTimeMillis() - timestamp) / 1000 > it } == true
}

internal fun deleteLimits(state: List<String>): DeleteLimits {
    val features = state.mapNotNull { raw ->
        val event = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        if ((event?.get("type") as? JsonPrimitive)?.content != "com.beeper.room_features") null
        else event?.get("content") as? JsonObject
    }
    return DeleteLimits(
        features.any {
            val level = it["delete"] as? JsonPrimitive
            level?.content == "unsupported" || level?.intOrNull == -2
        },
        features.mapNotNull { (it["delete_max_age"] as? JsonPrimitive)?.longOrNull }
            .filter { it > 0 }.minOrNull()
    )
}
