package chat.schildi.revenge.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.ui.input.key.Key
import chat.schildi.revenge.model.PersonChats
import chat.schildi.revenge.model.ScopedRoomSummary
import chat.schildi.revenge.model.isImportant
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import chat.schildi.revenge.actionReason
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.model.setImportant
import chat.schildi.revenge.model.NormalUndo
import chat.schildi.revenge.model.applyToChats
import chat.schildi.revenge.preferences.value
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import kotlin.math.abs
import kotlin.math.roundToInt

internal val speechFallback = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
internal val feedback = MutableSharedFlow<Pair<Boolean, String?>>(extraBufferCapacity = 4)

private data class MadeNormal(val snapshots: Map<ScopedRoomId, NormalUndo>, val conversation: Boolean)
private val madeNormal = MutableSharedFlow<MadeNormal>(extraBufferCapacity = 4)

private suspend fun updateImportance(
    keys: List<ScopedRoomId>, important: Boolean, conversation: Boolean,
    undo: Map<ScopedRoomId, NormalUndo> = emptyMap(),
) {
    val snapshots = mutableMapOf<ScopedRoomId, NormalUndo>()
    val failure = keys.applyToChats { key ->
        UiState.currentClientFor(key.sessionId)?.getRoom(key.roomId)?.use {
            it.setImportant(important, undo[key]) { snapshot -> snapshots[key] = snapshot }
        } ?: error("Room unavailable")
    }
    if (snapshots.isNotEmpty()) madeNormal.emit(MadeNormal(snapshots, conversation))
    if (failure != null) feedback.emit(conversation to failure)
}

internal fun makeNormal(keys: List<ScopedRoomId>) {
    GlobalActionsScope.launch { updateImportance(keys, false, false) }
}

@Composable
internal fun ScopedRoomSummary.importanceEntry(
    conversation: Boolean, chats: List<ScopedRoomSummary> = listOf(this),
): ContextMenuCallbackEntry {
    val clientCounts = ScPrefs.CLIENT_GENERATED_UNREAD_COUNTS.value()
    val important = chats.any { it.isImportant(clientCounts) }
    return ContextMenuCallbackEntry(
        (if (important) Res.string.inbox_make_normal else Res.string.inbox_mark_important).toStringHolder(),
        rememberVectorPainter(if (important) Icons.Default.StarBorder else Icons.Default.Star),
        action = {
            GlobalActionsScope.launch { updateImportance(chats.map { it.key }, !important, conversation) }
            ActionResult.Success()
        },
        keyboardShortcut = Key.I,
    )
}

@Composable
fun BoxScope.TriageFeedback(conversation: Boolean) {
    val host = remember { SnackbarHostState() }
    val message = stringResource(Res.string.inbox_made_normal)
    val undo = stringResource(Res.string.inbox_undo)
    LaunchedEffect(message, undo, conversation) {
        madeNormal.collect { (snapshots, fromChat) ->
            if (conversation != fromChat) return@collect
            val result = host.showSnackbar(message, undo, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) {
                GlobalActionsScope.launch { updateImportance(snapshots.keys.toList(), true, conversation, snapshots) }
            }
        }
    }
    val fallback = stringResource(Res.string.speech_fallback)
    if (conversation) LaunchedEffect(fallback) {
        speechFallback.collect { host.showSnackbar(fallback, duration = SnackbarDuration.Short) }
    }
    val ok = stringResource(Res.string.triage_ok)
    LaunchedEffect(conversation, ok) {
        feedback.collect { (fromEvent, reason) ->
            if (fromEvent == conversation) {
                val message = if (reason == null) ok else org.jetbrains.compose.resources.getString(Res.string.triage_error, reason)
                if (reason != null) UiState.lastShownError = message.toStringHolder()
                host.showSnackbar(message)
            }
        }
    }
    Column(Modifier.align(Alignment.BottomCenter).zIndex(2f).navigationBarsPadding().padding(16.dp)) {
        // One line for each swipe, also after opening a chat, so every request can be undone until it leaves
        pendingRequests.collectAsState().value.forEach { pending ->
            key(pending) {
                Snackbar(
                    Modifier.padding(bottom = 8.dp),
                    action = { TextButton({ pending.undone.complete(Unit) }) { Text(undo, color = SnackbarDefaults.actionColor) } },
                ) { Text(stringResource(Res.string.triage_pending, pending.label)) }
            }
        }
        SnackbarHost(host)
    }
}

private val delegateIcon by lazy {
    ImageVector.Builder("Delegate", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(8f, 4f)
            curveTo(3f, 4f, 3f, 12f, 8f, 12f)
            curveTo(13f, 12f, 13f, 4f, 8f, 4f)
            close()
            moveTo(1f, 20f)
            lineTo(1f, 17f)
            curveTo(1f, 12f, 15f, 12f, 15f, 17f)
            lineTo(15f, 20f)
            close()
            moveTo(14f, 8f)
            lineTo(19f, 8f)
            lineTo(17f, 6f)
            lineTo(18.5f, 4.5f)
            lineTo(23f, 9f)
            lineTo(18.5f, 13.5f)
            lineTo(17f, 12f)
            lineTo(19f, 10f)
            lineTo(14f, 10f)
            close()
        }
    }.build()
}

private enum class Request(val label: org.jetbrains.compose.resources.StringResource, val icon: ImageVector, val wireName: String) {
    Schedule(Res.string.triage_reschedule, Icons.Default.Schedule, "rischedula"),
    Delegate(Res.string.triage_delegate, delegateIcon, "delega")
}

private class PendingRequest(val room: ScopedRoomId, val action: Request, val label: String) {
    val undone = kotlinx.coroutines.CompletableDeferred<Unit>()
}
private val pendingRequests = kotlinx.coroutines.flow.MutableStateFlow<List<PendingRequest>>(emptyList())
private const val UNDO_MILLIS = 5_000L

internal fun PersonChats.triageInfo(): RoomInfo {
    val info = latest.summary.info
    if (!isMerged) return info
    val naming = primary.summary.info
    return info.copy(name = naming.privateRoomName ?: naming.name ?: primary.key.roomId.value)
}

private fun PersonChats.cancelPendingSwipe() {
    pendingRequests.value.filter { pending -> chats.any { it.key == pending.room } }
        .forEach { it.undone.complete(Unit) }
}

/** A swipe is easy to make by mistake and sends recent messages to the assistant: leave time to undo it. */
private fun askUnlessUndone(person: PersonChats, target: String, action: Request, label: String) {
    person.cancelPendingSwipe()
    val key = person.latest.key
    val info = person.triageInfo()
    val name = info.name?.take(40)
    val request = PendingRequest(key, action, if (name == null) label else "$label: $name")
    pendingRequests.update { it + request }
    GlobalActionsScope.launch {
        kotlinx.coroutines.withTimeoutOrNull(UNDO_MILLIS) { request.undone.await() }
        pendingRequests.update { it - request }
        if (request.undone.complete(Unit)) ask(key, target, action, label, info, null)
    }
}

private fun ask(key: ScopedRoomId, target: String, action: Request, label: String, info: RoomInfo?, event: String?) {
    GlobalActionsScope.launch {
        val failure = runCatching {
            val client = checkNotNull(UiState.currentClientFor(key.sessionId))
            val source = info ?: client.getRoom(key.roomId)?.use { it.info() }
            val name = source?.name ?: key.roomId.value
            val triage = buildJsonObject {
                put("azione", action.wireName)
                put("room_id", key.roomId.value)
                put("room_name", name)
                event?.let { put("event_id", it) }
                put("rete", source?.bridgeState?.firstOrNull()?.protocol?.let { it.id ?: it.displayName }.orEmpty())
                put("ultimi", chat.schildi.revenge.model.RecentMessages.get(key))
            }
            // The assistant reads only the plain body, so the request travels there as a fenced block;
            // clients that render formatted_body show just the short label.
            val preview = chat.schildi.revenge.model.triagePreview("$label: $name")
            val json = triage.toString().replace("`", "\\u0060")
            val payload = buildJsonObject {
                put("msgtype", "m.text")
                put("body", "$preview\n```gz-triage\n$json\n```")
                put("format", "org.matrix.custom.html")
                put("formatted_body", preview.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                put("gz.triage", triage)
            }
            checkNotNull(client.getJoinedRoom(RoomId(target))).use {
                it.sendRaw("m.room.message", payload.toString()).getOrThrow()
            }
        }.exceptionOrNull()
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        if (failure != null) co.touchlab.kermit.Logger.withTag("Triage").e("Request failed", failure)
        feedback.emit((event != null) to failure?.actionReason())
    }
}

@Composable
fun triageEntries(key: ScopedRoomId, person: PersonChats? = null, event: String? = null): Array<ContextMenuEntry> {
    val target = ScPrefs.ASSISTANT_ROOM.value().trim()
    if (target.isEmpty()) return emptyArray()
    return Request.entries.map { request ->
        val label = stringResource(request.label)
        ContextMenuCallbackEntry(request.label.toStringHolder(), rememberVectorPainter(request.icon), action = {
            person?.cancelPendingSwipe()
            ask(key, target, request, label, person?.triageInfo(), event)
            ActionResult.Success()
        })
    }.toTypedArray()
}

@Composable
fun TriageSwipe(person: PersonChats, enabled: Boolean, content: @Composable () -> Unit) {
    val target = ScPrefs.ASSISTANT_ROOM.value().trim()
    if (!enabled || target.isEmpty()) return content()
    val id = person.latest.key
    var x by remember(id, target) { mutableFloatStateOf(0f) }
    val latest by rememberUpdatedState(person)
    val schedule = stringResource(Request.Schedule.label)
    val delegate = stringResource(Request.Delegate.label)
    Box(Modifier.clipToBounds().pointerInput(id, target, schedule, delegate) {
        detectHorizontalDragGestures(
            onDragCancel = { x = 0f },
            onDragEnd = {
                if (abs(x) >= size.width * .4f) {
                    val action = if (x > 0) Request.Schedule else Request.Delegate
                    askUnlessUndone(latest, target, action, if (x > 0) schedule else delegate)
                }
                x = 0f
            }
        ) { change, delta ->
            change.consume()
            x = (x + delta).coerceIn(-size.width.toFloat(), size.width.toFloat())
        }
    }) {
        if (x != 0f) {
            val right = x > 0
            val request = if (right) Request.Schedule else Request.Delegate
            val colors = MaterialTheme.colorScheme
            Row(Modifier.matchParentSize().drawWithContent {
                val left = if (right) 0f else size.width + x
                clipRect(left = left, right = left + abs(x)) { this@drawWithContent.drawContent() }
            }.background(if (right) colors.primaryContainer else colors.tertiaryContainer).padding(12.dp),
                horizontalArrangement = if (right) Arrangement.Absolute.Left else Arrangement.Absolute.Right,
                verticalAlignment = Alignment.CenterVertically) {
                Icon(request.icon, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(request.label))
            }
        }
        Box(Modifier.absoluteOffset { IntOffset(x.roundToInt(), 0) }) { content() }
    }
}
