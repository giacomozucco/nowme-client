package chat.schildi.revenge.model.conversation

import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.UiState
import chat.schildi.revenge.config.ScAppDirs
import chat.schildi.revenge.model.*
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.StringResource
import shire.res.generated.resources.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
internal data class ScheduledItem(val entry: Schedule, val draft: PersistedDraft? = null, val published: Boolean = false)

@Serializable
private data class ScheduleData(val messages: List<Schedule>)

private val writing = Mutex()
private val revision = MutableStateFlow(0L)
private val file by lazy { File(ScAppDirs.getUserDataDir(), "scheduled.json") }

private fun read(): List<ScheduledItem> =
    if (file.exists()) Json.decodeFromString(file.readText()) else emptyList()

private fun write(items: List<ScheduledItem>) {
    file.parentFile?.mkdirs()
    val temp = File(file.parentFile, "scheduled.tmp")
    temp.writeText(Json.encodeToString(items))
    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

internal class ScheduledMessages(private val model: ConversationViewModel) {
    val items = MutableStateFlow<List<ScheduledItem>>(emptyList())
    val notice = MutableStateFlow<StringResource?>(null)
    val changes get() = revision
    val busy = MutableStateFlow(false)
    private val unsaved = mutableSetOf<ScheduledItem>()
    private val room = model.roomId
    private val key = model.draftKey
    private val client get() = checkNotNull(UiState.currentClientFor(model.sessionId))

    private suspend fun MatrixClient.remote(refresh: Boolean): List<Schedule> {
        val data = if (refresh) fetchRoomAccountData(room, SCHEDULED) else getRoomAccountData(room, SCHEDULED)
        return data.getOrThrow()?.let { Json.decodeFromString<ScheduleData>(it).messages }
            .orEmpty().filter { it.room == room.value }
    }

    private suspend fun publish(entry: Schedule, add: Boolean) {
        val account = client
        withTimeoutOrNull(30_000L) {
            val next = account.remote(true).change(entry, add)
            account.setRoomAccountData(room, SCHEDULED, Json.encodeToString(ScheduleData(next))).getOrThrow()
        } ?: error("Scheduled list sync timed out")
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val before = revision.value
        // Most chats have nothing scheduled: no request when they open.
        val cached = runCatching { client.remote(false) }.getOrNull()
        val known = !cached.isNullOrEmpty() || unsaved.isNotEmpty() || read().any { it.entry.room == room.value }
        val remote = if (known) withTimeoutOrNull(30_000L) { runCatching { client.remote(true) }.getOrNull() } else null
        currentCoroutineContext().ensureActive()
        writing.withLock {
            // An action completed while the fetch was in flight. Never reinsert its stale result.
            if (before != revision.value) return@withLock
            val all = read()
            val local = all.filter { it.draft?.key() == key && key != null } + unsaved
            val now = System.currentTimeMillis()
            val visible = scheduledRows(local, remote, now, cached.orEmpty())
            val due = visible.filter { it.entry.time <= now }
            val earliest = due.minOfOrNull { it.entry.time }
            val arrived = if (earliest == null) emptyList<Long>() else model.scheduledArrivals().distinctBy { it.eventId }.mapNotNull { event ->
                if (!event.isOwn || !event.isRemote || event.timestamp < earliest - 60000) null
                else runCatching {
                    val raw = event.timelineItemDebugInfoProvider().originalJson ?: return@runCatching null
                    Json.parseToJsonElement(raw).jsonObject["content"]?.jsonObject?.get(SCHEDULED)?.jsonPrimitive?.longOrNull
                }.getOrNull()
            }
            val confirmed = deliveredSchedules(due.map { it.entry }, arrived)
            val delivered = due.filter { it.entry in confirmed }
            val remaining = visible - delivered.toSet()
            items.value = remaining.sortedBy { it.entry.time }
            if (remote != null && remote.any { it in confirmed }) {
                val next = remote.filterNot { it in confirmed }
                withTimeout(30_000L) {
                    client.setRoomAccountData(room, SCHEDULED, Json.encodeToString(ScheduleData(next))).getOrThrow()
                }
                revision.value++
            }
            unsaved.retainAll(remaining.toSet())
            val removed = local - remaining.toSet()
            if (removed.isNotEmpty()) write(all - removed.toSet())
        }
    }

    private fun launch(lockDraft: Boolean, action: suspend (unlock: () -> Unit) -> Unit): Boolean {
        val target = key
        if (target == null || !busy.compareAndSet(false, true)) {
            notice.value = Res.string.schedule_busy
            return false
        }
        if (lockDraft && !DraftRepo.tryBeginSend(target)) {
            busy.value = false
            notice.value = Res.string.schedule_busy
            return false
        }
        var locked = lockDraft
        fun unlock() {
            if (locked) {
                locked = false
                DraftRepo.clearSendInProgress(target)
            }
        }
        GlobalActionsScope.launch(Dispatchers.IO) {
            try {
                writing.withLock {
                    try {
                        action(::unlock)
                    } finally {
                        revision.value++
                    }
                }
            } catch (e: TimeoutCancellationException) {
                notice.value = Res.string.schedule_unknown
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice.value = Res.string.schedule_unknown
            }
        }.invokeOnCompletion {
            unlock()
            busy.value = false
        }
        return true
    }

    fun schedule(expected: DraftValue, time: Long) = launch(true) { unlock ->
        val target = checkNotNull(key)
        val wrapper = DraftRepo.lookupDraft(target)
        if (wrapper == null || !wrapper.snapshot().matchesScheduled(expected) || model.threadId.value != null ||
            model.isLoadingAttachment.value || expected.attachment != null || expected.editEventId != null ||
            !expected.canSend() || expected.type.persistedType() == null
        ) {
            notice.value = Res.string.schedule_invalid
            return@launch
        }
        val draft = checkNotNull(PersistedDraft.from(target, wrapper))
        val text = expected.textContent.toFormattedDraft(model.scheduleFormatSetting(), model.roomMarkdownFeatures.value)
        val sender = ((expected.inReplyTo as? InReplyTo.Ready)?.senderId?.value
            ?: draft.replyToEventId?.let { id -> model.scheduledArrivals().find { it.eventId?.value == id }?.sender?.value })
            ?.takeUnless { it == model.sessionId.value }
        val content = scheduledContent(expected.type, text, draft.replyToEventId, sender, time)
        val all = read()
        val delay = time - System.currentTimeMillis()
        if (time <= 0 || delay <= 0) {
            notice.value = Res.string.snooze_future
            return@launch
        }
        val account = client
        val item = withContext(NonCancellable) {
            val id = account.scheduleMessage(room, content.toString(), delay).getOrElse {
                notice.value = if (it is ClientException.MatrixApi && it.code != "M_UNKNOWN") {
                    Res.string.schedule_rejected
                } else Res.string.schedule_unknown
                return@withContext null
            }
            val item = ScheduledItem(Schedule(room.value, id, time), draft)
            try {
                write(all + item)
            } catch (e: Exception) {
                val cancelled = account.updateScheduledMessage(id, false).isSuccess
                if (!cancelled) {
                    unsaved += item
                    items.value = items.value + item
                }
                notice.value = if (cancelled) Res.string.schedule_rollback else Res.string.schedule_rollback_unknown
                return@withContext null
            }
            items.value = items.value + item
            try {
                withContext(Dispatchers.Main) {
                    val current = DraftRepo.lookupDraft(target)?.snapshot()
                    if (current?.matchesScheduled(expected) == true) DraftRepo.deleteDraft(target)
                }
                DraftRepo.flushDrafts()
            } catch (e: Exception) {
                notice.value = Res.string.schedule_storage
            }
            item
        } ?: return@launch
        unlock()
        try {
            publish(item.entry, true)
            write(all + item.copy(published = true))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notice.value = Res.string.schedule_storage
        }
    }

    fun update(item: ScheduledItem, sendNow: Boolean, edit: Boolean = false) = launch(edit) { unlock ->
        val target = checkNotNull(key)
        require(item.entry.room == room.value && item in items.value)
        if (edit) {
            val draft = checkNotNull(item.draft)
            require(draft.key() == target)
            if (!empty(target)) {
                notice.value = Res.string.schedule_empty
                return@launch
            }
            val restored = checkNotNull(draft.restore())
            if (!withContext(Dispatchers.Main) { DraftRepo.restoreWhileSending(target, restored) }) {
                notice.value = Res.string.schedule_empty
                return@launch
            }
            try {
                DraftRepo.flushDrafts()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice.value = Res.string.schedule_edit_failed
                return@launch
            }
        }
        val result = client.updateScheduledMessage(item.entry.delayId, sendNow)
        val error = result.exceptionOrNull()
        if (error != null && (error as? ClientException.MatrixApi)?.kind != ErrorKind.NotFound) {
            notice.value = Res.string.schedule_unknown
            return@launch
        }
        notice.value = when {
            error != null -> Res.string.schedule_missing
            sendNow -> Res.string.schedule_sent
            else -> Res.string.schedule_cancelled
        }
        unsaved -= item
        items.value = items.value - item
        if (item.draft != null) runCatching {
            write(read().filterNot { it.draft?.key() == target && it.entry == item.entry })
        }.onFailure { notice.value = Res.string.schedule_sync_failed }
        unlock()
        try {
            publish(item.entry, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notice.value = Res.string.schedule_sync_failed
        }
    }

    private fun empty(target: DraftKey): Boolean {
        val current = DraftRepo.lookupDraft(target)?.snapshot()
        return !model.isLoadingAttachment.value && (current == null ||
            current.textContent.text.isEmpty() && current.auxState == DraftAuxState())
    }
}
