package chat.schildi.revenge.model

import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import chat.schildi.revenge.UiState
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

private const val TYPE = "chat.nowme.normal_until"
private data class PendingMark(
    val previous: Set<NormalMark?>,
    val current: NormalMark?,
    val started: Long = System.nanoTime(),
)
private val pending = MutableStateFlow<Map<ScopedRoomId, PendingMark>>(emptyMap())

private val missingAccountData = Regex(
    """\bM_NOT_FOUND\b|^(?:room )?account data not found\b|^not found$""",
    RegexOption.IGNORE_CASE,
)

internal inline fun readNormalData(read: () -> Result<String?>): Result<String?> = try {
    Result.success(read().getOrThrow())
} catch (e: Exception) {
    if (e is kotlinx.coroutines.CancellationException) throw e
    val missing = when (e) {
        is ClientException.MatrixApi -> e.kind == ErrorKind.NotFound
        else -> missingAccountData.containsMatchIn(e.message.orEmpty())
    }
    if (missing) Result.success(null) else Result.failure(e)
}

internal fun normalBoundary(timestamp: Long?, eventId: String?, now: Long = System.currentTimeMillis()) =
    NormalMark(eventId, timestamp ?: now)

internal suspend fun MatrixClient.normalMark(key: ScopedRoomId): Result<NormalMark?> {
    val write = pending.value[key]
    return readNormalData { getRoomAccountData(key.roomId, TYPE) }.mapCatching { raw ->
        val data = raw?.let { Json.parseToJsonElement(it).jsonObject }
        val cached = data?.get("ts")?.jsonPrimitive?.longOrNull?.let {
            NormalMark(data["event_id"]?.jsonPrimitive?.contentOrNull, it)
        }
        // Keep a successful write visible until sync catches up.
        // Undo can race the echo of both writes. Bound the wait if sync skips the intermediate value.
        if (write != null && cached in write.previous && System.nanoTime() - write.started < 60_000_000_000L) {
            write.current
        } else {
            if (write != null) pending.update { if (it[key] === write) it - key else it }
            cached
        }
    }
}

internal suspend fun MatrixClient.writeMark(key: ScopedRoomId, old: NormalMark?, mark: NormalMark?): Result<Unit> {
    if (old == mark) return Result.success(Unit)
    return setRoomAccountData(key.roomId, TYPE, buildJsonObject {
        if (mark != null) {
            put("event_id", mark.eventId)
            put("ts", mark.ts)
        }
    }.toString()).onSuccess {
        pending.update { writes ->
            val previous = writes[key]?.previous.orEmpty() + old
            writes + (key to PendingMark(previous, mark))
        }
    }
}

internal suspend fun MatrixClient.latestId(key: ScopedRoomId): String? = try {
    getJoinedRoom(key.roomId)?.use { it.liveTimeline.getLatestEventId().getOrThrow()?.value }
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    co.touchlab.kermit.Logger.withTag("NormalMark").w("Latest event unavailable", e)
    null
}

internal suspend fun <T, R> List<T>.readInBatches(read: suspend (T) -> R): List<R> =
    coroutineScope {
        val result = ArrayList<R>(size)
        for (batch in chunked(4)) {
            result.addAll(batch.map { async { read(it) } }.awaitAll())
        }
        result
    }

private fun ScopedRoomSummary.needsDismissalCheck(): Boolean =
    !summary.info.isFavorite && (isImportant(true) || isImportant(false))

// Poll the local SDK cache for changes from other devices, as for snoozes.
internal fun Flow<List<ScopedRoomSummary>>.withDismissals(): Flow<List<ScopedRoomSummary>> = flow {
    val marks = mutableMapOf<ScopedRoomId, NormalMark?>()
    val checked = mutableMapOf<ScopedRoomId, Pair<Long, String?>>()
    var lastWrites = emptyMap<ScopedRoomId, PendingMark>()
    var lastPoll = -1L
    val ticks = flow {
        var tick = 0L
        while (true) {
            emit(tick++)
            delay(30_000)
        }
    }
    combine(this@withDismissals, ticks, pending) { rooms, tick, writes ->
        val refresh = tick != lastPoll
        lastPoll = tick
        val relevant = rooms.mapNotNullTo(mutableSetOf()) { room ->
            room.key.takeIf { room.needsDismissalCheck() || it in writes }
        }
        marks.keys.retainAll(relevant)
        checked.keys.retainAll(relevant)
        val priorWrites = lastWrites
        lastWrites = writes
        val missing = relevant.filter { key ->
            refresh || key !in marks || priorWrites[key] !== writes[key]
        }
        missing.readInBatches { key ->
            key to UiState.currentClientFor(key.sessionId)?.normalMark(key)
        }.forEach { (key, result) -> result?.onSuccess { marks[key] = it } }
        rooms.map { room ->
            val key = room.key
            if (key !in relevant) return@map room
            val mark = marks[key] ?: return@map room
            val ts = room.summary.latestEventTimestamp
            if (ts != null && ts > mark.ts && mark.eventId != null && (checked[key]?.first != ts || (refresh && checked[key]?.second == mark.eventId))) {
                val id = UiState.currentClientFor(key.sessionId)?.latestId(key)
                checked[key] = ts to id
            }
            room.copy(dismissed = isDismissed(mark, ts, checked[key]?.second))
        }
    }.collect { emit(it) }
}
