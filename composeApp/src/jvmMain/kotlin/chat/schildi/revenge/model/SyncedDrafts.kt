package chat.schildi.revenge.model

import chat.schildi.matrixsdk.nowme.search.NowMeSearchEnvironment
import chat.schildi.revenge.UiState
import chat.schildi.revenge.config.ScAppDirs
import chat.schildi.revenge.config.writeTextAtomically
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TYPE = "chat.nowme.draft"
// Rooms whose draft is also shown in the inbox without opening them.
private const val RECENT_ROOMS = 50

@Serializable
internal data class RemoteDraft(
    val id: String,
    val text: String,
    @SerialName("updated_ts") val time: Long,
    val origin: String,
    @SerialName("reply_to") val reply: String? = null,
    val version: Int = 1,
)

private val wire = Json { encodeDefaults = true; explicitNulls = false; ignoreUnknownKeys = true }

internal fun parseDraft(raw: String): RemoteDraft? = runCatching {
    val obj = wire.parseToJsonElement(raw).jsonObject
    require(obj["version"] == JsonPrimitive(1))
    require(obj["updated_ts"]?.jsonPrimitive?.isString == false)
    require(listOf("id", "origin", "text").all { obj[it]?.jsonPrimitive?.isString == true })
    require("reply_to" !in obj || obj["reply_to"]!!.jsonPrimitive.isString)
    wire.decodeFromJsonElement<RemoteDraft>(obj).also {
        require(it.id.isNotBlank() && it.origin.isNotBlank() && it.text.length <= 20000)
        require(it.time in 0..253402300799999L)
        it.reply?.let { id ->
            require(id.startsWith('$') && id.length > 1 && id.none(Char::isWhitespace))
        }
    }
}.getOrNull()

@Serializable
internal data class DraftHistory(
    val changed: Long = 0,
    val synced: RemoteDraft? = null,
    val sent: String? = null,
    val clearing: Boolean = false,
    val pending: Boolean = false,
    val previousId: String? = null,
)

internal data class DraftBody(val text: String = "", val reply: String? = null)
private val RemoteDraft.body get() = DraftBody(text, reply)
internal enum class DraftAction { KEEP, APPLY, PUSH, ACK }

internal fun decideDraft(
    local: DraftBody?, history: DraftHistory, remote: RemoteDraft?,
    now: Long, origin: String, encrypted: Boolean, resumed: Boolean = false,
): DraftAction {
    if (encrypted || local == null) return DraftAction.KEEP
    if (resumed && remote != null && remote.body != local) {
        if (remote.id == history.previousId && history.synced?.body == local) return DraftAction.KEEP
        return DraftAction.APPLY
    }
    val last = history.synced
    val dirty = history.clearing || local != (last?.body ?: DraftBody())
    if (remote == null || remote.id == history.previousId ||
        (last != null && remote.id == last.id && remote.origin == last.origin)
    ) return if (dirty) DraftAction.PUSH else DraftAction.KEEP
    if (history.clearing && local == DraftBody() && remote.body != local) return DraftAction.PUSH
    if (remote.origin == origin && last != null && remote.time <= last.time)
        return if (dirty) DraftAction.PUSH else DraftAction.KEEP
    if (remote.body == local) return DraftAction.ACK
    if (local == DraftBody() && remote.text == history.sent &&
        remote.time <= maxOf(history.changed, last?.time ?: 0L) + 30000
    ) return DraftAction.PUSH
    if (history.pending && dirty) return DraftAction.PUSH
    // Writers advance the timestamp past the version they edited, even on a slow clock.
    if (last != null && remote.time < last.time) return DraftAction.PUSH
    if (history.changed > 0 && (now - history.changed in 0..3000 ||
            (remote.time < history.changed && (last == null || remote.time <= last.time)) ||
            (dirty && last != null))
    ) return DraftAction.PUSH
    return DraftAction.APPLY
}

/**
 * Captions, notices, emotes and stickers start from the text in the composer. The server still holds what was typed
 * before the change of type, and would bring it back. Null for edits and reactions: they only set that text aside.
 */
internal fun DraftHistory.afterSent(draft: DraftValue, now: Long): DraftHistory? =
    if (!draft.type.sendsNewTimelineMessage()) null
    else copy(changed = now, sent = draft.textContent.text.takeIf { it.isNotEmpty() }, clearing = true)

internal object SyncedDrafts {
    val ready = CompletableDeferred<Unit>()
    val history = ConcurrentHashMap<DraftKey, DraftHistory>()
    val changes = MutableStateFlow(0L)
    private val active = ConcurrentHashMap<DraftKey, MutableSet<() -> Boolean>>()
    private val eligible = MutableStateFlow(emptySet<DraftKey>())
    @Volatile private var recent = emptyList<DraftKey>()
    private val workers = mutableMapOf<DraftKey, Job>()
    private val reads = Semaphore(4)
    private lateinit var origin: String
    private lateinit var scope: CoroutineScope

    fun reflectsSyncedText(key: DraftKey?, text: String): Boolean =
        key != null && history[key]?.synced?.text?.trim() == text

    fun open(key: DraftKey, recording: () -> Boolean) {
        if (key.threadId == null) active.getOrPut(key) { ConcurrentHashMap.newKeySet<() -> Boolean>() }.add(recording)
    }

    fun close(key: DraftKey, recording: () -> Boolean) {
        active[key]?.let {
            it.remove(recording)
            if (it.isEmpty()) active.remove(key)
        }
        flush(key)
    }

    fun sent(key: DraftKey, draft: DraftValue) {
        if (key.threadId != null || key !in eligible.value) return
        history[key] = (history[key] ?: DraftHistory()).afterSent(draft, System.currentTimeMillis()) ?: return
        changes.update { it + 1 }
    }

    // The SDK exposes room account data via its sync cache, without a per-type flow.
    suspend fun start() = coroutineScope {
        ready.await()
        val file = File(ScAppDirs.getUserDataDir(), "draft-origin")
        origin = try {
            if (file.exists()) file.readText() else UUID.randomUUID().toString().also {
                file.writeTextAtomically(it)
            }
        } catch (_: java.io.IOException) {
            return@coroutineScope
        }
        scope = this
        launch {
            RevengeRoomListDataSource.allRooms.map { rooms ->
                rooms.filter { it.summary.info.isEncrypted == false }
                    .sortedByDescending { it.summary.latestEventTimestamp ?: 0L }
                    .map { DraftKey(it.sessionId, it.summary.roomId, null) }
            }.distinctUntilChanged().collect { keys ->
                recent = keys.take(RECENT_ROOMS)
                val added = keys.toSet() - eligible.value
                eligible.value = keys.toSet()
                val drafted = DraftRepo.keys()
                withContext(Dispatchers.Main) {
                    added.filter { it in drafted || history.containsKey(it) || it in recent }.forEach { request(it) }
                }
            }
        }
        launch {
            var tick = 0
            while (true) {
                // Unsent changes still go out in the background; reading waits for the app to be visible.
                val visible = NowMeSearchEnvironment.isAppActive.value
                withContext(Dispatchers.Main) {
                    val keys = pending + if (visible) active.keys else emptySet()
                    (if (visible && ++tick % 30 == 0) keys + recent else keys).forEach { request(it) }
                }
                delay(1000)
            }
        }
    }

    fun flush(key: DraftKey? = null) {
        if (!::scope.isInitialized) return
        scope.launch(Dispatchers.Main) {
            if (key != null) request(key, true) else {
                localChanges()
                (pending + active.keys).forEach { request(it, true) }
            }
        }
    }

    suspend fun finish() = withContext(Dispatchers.Main) {
        localChanges()
        (pending + active.keys).forEach { request(it, true) }
        withTimeoutOrNull(2000) {
            while (workers.isNotEmpty()) workers.values.toList().joinAll()
        }
    }

    private val pending = mutableSetOf<DraftKey>()
    private val forced = mutableSetOf<DraftKey>()
    private val protectedKeys = mutableSetOf<DraftKey>()
    private val observed = mutableMapOf<DraftKey, DraftBody>()
    private val debounce = mutableMapOf<DraftKey, Job>()
    private val attempted = mutableMapOf<DraftKey, Long>()

    fun localChanges() {
        DraftRepo.keys().forEach { key ->
            if (key.threadId == null) track(key)
        }
    }

    private fun track(key: DraftKey): DraftBody? {
        if (key !in eligible.value) return null
        val body = DraftRepo.syncBody(key) ?: run {
            if (!DraftRepo.isSendInProgress(key)) protectedKeys.add(key)
            return null
        }
        if (key in protectedKeys) {
            // Removing an edit or attachment is not a deletion of the server draft.
            if (body == DraftBody() && history[key]?.clearing != true) {
                pending.add(key)
                return body
            }
            protectedKeys.remove(key)
        }
        val old = observed[key]
        if (old == null && body == DraftBody() && !history.containsKey(key)) return body
        observed[key] = body
        val state = history[key] ?: DraftHistory()
        if (old != body && (old != null || body != (state.synced?.body ?: DraftBody()))) {
            val time = if (old == null && state.changed > 0 && !state.clearing) state.changed
            else if (old == null) DraftRepo.lookupDraft(key)?.let {
                PersistedDraft.from(key, it)?.updatedAt
            } ?: System.currentTimeMillis() else System.currentTimeMillis()
            history[key] = state.copy(changed = time, sent = state.sent.takeIf { body == DraftBody() },
                pending = old != null || state.pending || state.changed == 0L && System.currentTimeMillis() - time in 0..3000,
                clearing = state.clearing && body == DraftBody())
            changes.update { it + 1 }
            pending.add(key)
            attempted.remove(key)
            debounce.remove(key)?.cancel()
            debounce[key] = scope.launch(Dispatchers.Main) {
                delay(1000)
                debounce.remove(key)
                request(key)
            }
        }
        return body
    }

    private fun request(key: DraftKey, force: Boolean = false) {
        if (!::scope.isInitialized || key !in eligible.value) return
        if (force) forced.add(key)
        if (workers[key]?.isActive == true) return
        workers[key] = scope.launch(Dispatchers.Main) {
            try {
                sync(key, forced.remove(key))
            } finally {
                workers.remove(key)
                if (forced.remove(key)) request(key, true)
            }
        }
    }

    private suspend fun sync(key: DraftKey, force: Boolean) {
        val client = UiState.currentClientFor(key.sessionId) ?: return
        fun allowed() = key in eligible.value && UiState.currentClientFor(key.sessionId) === client &&
                active[key]?.any { it() } != true &&
                client.roomListService.allRooms.summaries.replayCache.lastOrNull()
                    ?.firstOrNull { it.roomId == key.roomId }?.info?.isEncrypted == false
        if (!allowed() || track(key) == null) return
        val result = reads.withPermit {
            if (!allowed()) return
            readNormalData { client.getRoomAccountData(key.roomId, TYPE) }
        }
        if (result.isFailure || !allowed()) return
        val remote = result.getOrNull()?.let(::parseDraft)
        val body = track(key) ?: return
        val state = history[key] ?: DraftHistory()
        val now = System.currentTimeMillis()
        val action = decideDraft(body, state, remote, now, origin, false, protectedKeys.remove(key))
        val next = when (action) {
            DraftAction.KEEP -> {
                pending.remove(key)
                return
            }
            DraftAction.APPLY, DraftAction.ACK -> {
                val received = requireNotNull(remote)
                if (action == DraftAction.APPLY) {
                    if (!DraftRepo.applyRemote(key, received)) return
                    observed[key] = received.body
                }
                state.copy(synced = received, previousId = state.synced?.id, sent = null, clearing = false, pending = false)
            }
            DraftAction.PUSH -> {
                pending.add(key)
                if (!force && (now - state.changed in 0..999 || now - (attempted[key] ?: 0) < 5000)) return
                attempted[key] = now
                val time = maxOf(now, (state.synced?.time ?: 0) + 1, (remote?.time ?: 0) + 1)
                val outgoing = RemoteDraft(UUID.randomUUID().toString(), body.text, time, origin, body.reply)
                if (client.setRoomAccountData(key.roomId, TYPE, wire.encodeToString(outgoing)).isFailure) return
                attempted.remove(key)
                val current = history[key] ?: state
                current.copy(synced = outgoing, clearing = current != state && current.clearing,
                    pending = current != state && current.pending, previousId = remote?.id ?: state.synced?.id)
            }
        }
        if (DraftRepo.syncBody(key) == next.synced?.body && !next.clearing) pending.remove(key)
        history[key] = next
        changes.update { it + 1 }
    }
}
