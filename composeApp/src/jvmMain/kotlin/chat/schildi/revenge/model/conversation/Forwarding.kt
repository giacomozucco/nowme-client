package chat.schildi.revenge.model.conversation

import chat.schildi.revenge.UiState
import chat.schildi.revenge.model.ScopedRoomKey
import chat.schildi.revenge.model.ScopedRoomSummary
import chat.schildi.matrixsdk.ScTimelineFilterSettings
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.MessageEventType
import io.element.android.libraries.matrix.impl.timeline.RustTimeline
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.text.Normalizer

// NowMe: keep the Inbox ordering, including its tie breaks and account preferences.
private val marks = Regex("\\p{M}+")
private fun String.foldName() = Normalizer.normalize(lowercase(), Normalizer.Form.NFD).replace(marks, "")

internal data class ForwardTarget(val key: ScopedRoomKey, val name: String, val account: String,
                                  val avatar: String?, val people: List<String>) {
    private val index = (people + name + account).map { it.foldName() }
    fun matches(term: String) = index.any { term in it }
}

internal fun List<ForwardTarget>.matchingTargets(query: String): List<ForwardTarget> {
    val term = query.trim().foldName()
    return if (term.isEmpty()) this else filter { it.matches(term) }
}

internal fun ScopedRoomSummary.forwardTarget(): ForwardTarget? {
    val info = summary.info
    if (info.isSpace || info.currentUserMembership != CurrentUserMembership.JOINED) return null
    val network = info.bridgeState.firstOrNull()?.protocol?.displayName
    return ForwardTarget(key, info.privateRoomName ?: info.name ?: summary.roomId.value,
        listOfNotNull(network, sessionId.value).joinToString(" · "),
        info.avatarUrl ?: info.heroes.singleOrNull()?.avatarUrl,
        listOfNotNull(info.name, info.rawName) + info.heroes.flatMap { listOfNotNull(it.displayName, it.userId.value) })
}

// Summaries lack per-event power levels. Only resolve permissions for rows in view.
internal suspend fun ScopedRoomKey.canForwardHere(): Boolean {
    return try {
        UiState.currentClientFor(sessionId)?.getRoom(roomId)?.use { room ->
            room.roomPermissions().getOrNull()?.use {
                it.canOwnUserSendMessage(MessageEventType.RoomMessage)
            }
        } ?: true
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        true
    }
}

// Each destination advances independently, immediately after the SDK accepts a message.
private typealias SendMessageAt = suspend (Int) -> Unit
private typealias SendRemaining = suspend (SendMessageAt) -> Unit

internal class ForwardProgress<K>(keys: Collection<K>, private val count: Int) {
    private val next = keys.associateWith { 0 }.toMutableMap()
    suspend fun attempt(deliver: suspend (K, SendRemaining) -> Unit): List<K> {
        for ((key, start) in next) {
            if (start == count) continue
            try {
                deliver(key) { send ->
                    for (i in start until count) {
                        send(i)
                        next[key] = i + 1
                    }
                }
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                // Keep this cursor and continue with the other destinations.
            }
        }
        return next.filterValues { it < count }.keys.toList()
    }
}

internal data class ForwardState(
    val ids: List<EventId>,
    val targets: List<ForwardTarget> = emptyList(),
    val busy: Boolean = false,
    val unreadable: Boolean = false,
    val failed: List<ForwardTarget> = emptyList(),
)

internal class ForwardDelivery(private val targets: List<ForwardTarget>, count: Int) : AutoCloseable {
    private val progress = ForwardProgress(targets.map { it.key }, count)
    private val contents = mutableListOf<RustTimeline.ForwardContent>()

    suspend fun send(state: ForwardState, settings: ScTimelineFilterSettings,
                     read: suspend (EventId) -> RustTimeline.ForwardContent): ForwardState {
        try {
            for (id in state.ids.drop(contents.size)) contents.add(read(id))
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return state.copy(busy = false, unreadable = true, failed = targets)
        }
        val failed = progress.attempt { key, enqueue ->
            val client = checkNotNull(UiState.currentClientFor(key.sessionId))
            checkNotNull(client.getJoinedRoom(key.roomId, settings)).use { room ->
                room.roomPermissions().getOrNull()?.use {
                    check(it.canOwnUserSendMessage(MessageEventType.RoomMessage))
                }
                val timeline = room.liveTimeline as RustTimeline
                enqueue { timeline.sendForward(contents[it]) }
            }
        }
        return state.copy(busy = false, unreadable = false, failed = targets.filter { it.key in failed })
    }

    override fun close() {
        contents.forEach { it.close() }
        contents.clear()
    }
}
