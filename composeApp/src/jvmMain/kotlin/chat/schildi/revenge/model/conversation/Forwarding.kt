package chat.schildi.revenge.model.conversation

import chat.schildi.revenge.UiState
import chat.schildi.revenge.model.MergedPerson
import chat.schildi.revenge.model.ScopedRoomKey
import chat.schildi.revenge.model.ScopedRoomSummary
import chat.schildi.revenge.model.groupByPerson
import chat.schildi.revenge.notification.formatPersonWithNetwork
import chat.schildi.revenge.notification.distinctNetworkLabels
import chat.schildi.revenge.notification.networkLabel
import chat.schildi.matrixsdk.ScTimelineFilterSettings
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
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

internal data class ForwardChoice(
    val target: ForwardTarget,
    val network: String,
)

/** One row in the forward picker: a single chat, or a merged person with the latest chat first. */
internal data class ForwardEntry(
    val id: String,
    val name: String,
    val avatar: String?,
    val sessionId: SessionId,
    val choices: List<ForwardChoice>,
) {
    val isMerged get() = choices.size > 1
    private val foldedName = name.foldName()

    fun matches(term: String) = term in foldedName || choices.any { it.target.matches(term) }

    fun writableChoices(writable: Map<ScopedRoomKey, Boolean>): List<ForwardChoice> =
        choices.filter { writable[it.target.key] != false }

    fun activeChoice(chosenKey: ScopedRoomKey?, writable: Map<ScopedRoomKey, Boolean>): ForwardChoice? {
        val allowed = writableChoices(writable)
        if (allowed.isEmpty()) return null
        return chosenKey?.let { key -> allowed.firstOrNull { it.target.key == key } } ?: allowed.first()
    }
}

internal fun List<ForwardEntry>.matchingEntries(query: String): List<ForwardEntry> {
    val term = query.trim().foldName()
    return if (term.isEmpty()) this else filter { it.matches(term) }
}

internal fun List<ScopedRoomSummary>.forwardEntries(
    people: Map<SessionId, List<MergedPerson>>,
    matrixLabel: String,
): List<ForwardEntry> {
    val eligible = filter {
        val info = it.summary.info
        !info.isSpace && info.currentUserMembership == CurrentUserMembership.JOINED
    }.distinctBy { it.key }
    return eligible.groupByPerson(people).mapNotNull { person ->
        if (!person.isMerged) {
            val room = person.primary
            val target = room.forwardTarget() ?: return@mapNotNull null
            ForwardEntry(
                id = room.key.toRaw().toString(),
                name = target.name,
                avatar = target.avatar,
                sessionId = room.sessionId,
                choices = listOf(ForwardChoice(target, room.summary.info.networkLabel(matrixLabel))),
            )
        } else {
            val primaryInfo = person.primary.summary.info
            val personName = primaryInfo.privateRoomName ?: primaryInfo.name ?: person.primary.summary.roomId.value
            val personAvatar = primaryInfo.avatarUrl ?: primaryInfo.heroes.singleOrNull()?.avatarUrl
            val networks = distinctNetworkLabels(
                person.chats.map { it.summary.info.networkLabel(matrixLabel) },
                person.chats.map { it.summary.info.name },
            )
            val choices = person.chats.zip(networks).mapNotNull { (chat, network) ->
                val raw = chat.forwardTarget() ?: return@mapNotNull null
                ForwardChoice(
                    target = raw.copy(name = formatPersonWithNetwork(personName, network), avatar = personAvatar),
                    network = network,
                )
            }
            if (choices.isEmpty()) return@mapNotNull null
            val personId = people[person.primary.sessionId]
                ?.firstOrNull { person.primary.summary.roomId.value in it.rooms }
                ?.id
            ForwardEntry(
                id = personId?.let { "person:${person.primary.sessionId.value}:$it" } ?: person.primary.key.toRaw().toString(),
                name = personName,
                avatar = personAvatar,
                sessionId = person.primary.sessionId,
                choices = choices,
            )
        }
    }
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
