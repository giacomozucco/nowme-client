package chat.schildi.revenge.matrix

import chat.schildi.lib.preferences.ScPreferencesStore
import chat.schildi.lib.preferences.ScPrefs
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.SendQueueUpdate
import io.element.android.libraries.matrix.api.sync.SyncState
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

private const val TYPE = "chat.nowme.send_failures"

@Serializable
private class Journal(
    val pending: MutableMap<String, PendingFailure> = mutableMapOf(),
    val published: MutableSet<String> = mutableSetOf(),
    val removed: MutableSet<String> = mutableSetOf(),
)

internal fun observeFailures(client: MatrixClient, prefs: ScPreferencesStore, scope: CoroutineScope) {
    scope.launch(Dispatchers.IO) {
        val file = File(client.sessionPaths.fileDirectory, "send-failures.json")
        prefs.settingFlow(ScPrefs.REPORT_FAILED_SENDS).distinctUntilChanged().collectLatest { enabled ->
            if (!enabled) {
                file.delete()
                return@collectLatest
            }
            coroutineScope {
                val updates = Channel<Pair<RoomId, SendQueueUpdate>?>(Channel.UNLIMITED)
                val jobs = mutableMapOf<RoomId, Job>()
                // Subscribe directly to Rust queues without opening timelines for every room.
                launch {
                    val allRooms = client.roomListService.allRooms
                    val memberships = allRooms.summaries.map { summaries ->
                        summaries.filter { it.info.currentUserMembership == CurrentUserMembership.JOINED }
                            .mapTo(mutableSetOf()) { it.roomId }
                    }.distinctUntilChanged()
                    merge(memberships.map { Unit }, allRooms.loadingState.map { Unit }).conflate().collect {
                        val rooms = client.getJoinedRoomIds().getOrNull() ?: return@collect
                        (jobs.keys - rooms).forEach { jobs.remove(it)?.cancel() }
                        for (room in rooms - jobs.keys) {
                            jobs[room] = launch {
                                client.sendQueueUpdates(room).collect { update ->
                                    if (update is SendQueueUpdate.SendError ||
                                        update is SendQueueUpdate.SentEvent ||
                                        update is SendQueueUpdate.CancelledLocalEvent
                                    ) updates.send(room to update)
                                }
                            }
                        }
                    }
                }
                launch { client.syncService.syncState.collect { updates.send(null) } }
                launch {
                    while (isActive) {
                        delay(15_000)
                        updates.send(null)
                    }
                }
                val json = Json {
                    ignoreUnknownKeys = true
                    encodeDefaults = true
                }
                val journal = runCatching { json.decodeFromString<Journal>(file.readText()) }.getOrNull() ?: Journal()
                fun save() {
                    runCatching {
                        val tmp = File(file.parentFile, file.name + ".tmp")
                        tmp.writeText(json.encodeToString(journal))
                        check(tmp.renameTo(file))
                    }.onFailure { Timber.w("Could not persist pending send failures") }
                }
                var lastRead: FailureReport? = null
                var lastWrite: FailureReport? = null
                for (change in updates) {
                    if (change != null) {
                        val (room, update) = change
                        when (update) {
                            is SendQueueUpdate.SendError -> {
                                val id = update.transactionId.value
                                val old = journal.pending[id]
                                val info = sendInfoById[client.sessionId.value to id]
                                val failure = SendFailure(
                                    id, room.value, info?.kind ?: "m.room.message", info?.size ?: 0,
                                    if (update.isRecoverable) "network" else info?.reason ?: "other",
                                    if (update.isRecoverable) "Temporary connection failure" else info?.detail ?: "Send failed",
                                    client.deviceId.value, old?.failure?.ts ?: System.currentTimeMillis()
                                )
                                journal.pending[id] = PendingFailure(failure, update.isRecoverable && old?.recoverable != false)
                                journal.removed.remove(id)
                                journal.published.remove(id)
                            }
                            else -> {
                                val id = when (update) {
                                    is SendQueueUpdate.SentEvent -> update.transactionId.value
                                    is SendQueueUpdate.CancelledLocalEvent -> update.transactionId.value
                                    else -> continue
                                }
                                sendInfoById.remove(client.sessionId.value to id)
                                if (journal.pending.remove(id) == null) continue
                                journal.published.remove(id)
                                journal.removed.add(id)
                            }
                        }
                        save()
                    }
                    if (client.syncService.syncState.value != SyncState.Running) continue
                    val now = System.currentTimeMillis()
                    val due = journal.pending.values.filter { it.due(now) }
                    if (due.all { it.failure.id in journal.published } && journal.removed.isEmpty()) continue
                    // Allow the timeline mapper to receive the failed local echo.
                    if (change?.second is SendQueueUpdate.SendError) delay(300)
                    runCatching {
                        val current = client.getAccountData(TYPE).getOrThrow()?.let {
                            json.decodeFromString<FailureReport>(it)
                        } ?: FailureReport()
                        if (current.v != 1) return@runCatching
                        // Account data reads can lag behind a successful write until the next sync.
                        val base = if (current == lastRead) lastWrite ?: current else current
                        val additions = due.map { (failure, recoverable) ->
                            if (failure.id in journal.published) return@map failure
                            val info = sendInfoById[client.sessionId.value to failure.id] ?: return@map failure
                            val limit = if (info.size > 0) client.getMaxFileUploadSize().getOrNull() else null
                            val tooLarge = uploadError(info.size, limit)
                            failure.copy(kind = info.kind, size = info.size,
                                reason = when {
                                    tooLarge != null -> "too_large"
                                    recoverable -> failure.reason
                                    else -> info.reason
                                },
                                detail = tooLarge ?: if (recoverable) failure.detail else info.detail)
                        }
                        val merged = base.merge(additions, journal.removed)
                        if (merged != base) client.setAccountData(TYPE, json.encodeToString(merged)).getOrThrow()
                        lastRead = current
                        lastWrite = merged
                        val retained = merged.failures.map { it.id }.toSet()
                        for (entry in additions) {
                            if (entry.id in retained) {
                                journal.pending[entry.id] = PendingFailure(entry, false)
                                journal.published.add(entry.id)
                            } else {
                                journal.pending.remove(entry.id)
                                journal.published.remove(entry.id)
                            }
                        }
                        // Keep IDs for later cancellation, even across restarts.
                        journal.removed.clear()
                        save()
                    }.onFailure {
                        currentCoroutineContext().ensureActive()
                        Timber.w("Could not sync send failures, will retry")
                    }
                }
            }
        }
    }
}
