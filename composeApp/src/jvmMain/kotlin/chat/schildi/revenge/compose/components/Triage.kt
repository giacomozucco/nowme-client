package chat.schildi.revenge.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ManageAccounts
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
import androidx.compose.ui.window.Popup
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.preferences.value
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import kotlin.math.abs
import kotlin.math.roundToInt

private val feedback = MutableSharedFlow<Pair<Boolean, Boolean>>(extraBufferCapacity = 4)

@Composable
fun TriageFeedback(conversation: Boolean) {
    val host = remember { SnackbarHostState() }
    val ok = stringResource(Res.string.triage_ok)
    val error = stringResource(Res.string.triage_error)
    LaunchedEffect(conversation, ok, error) {
        feedback.collect { (fromEvent, success) ->
            if (fromEvent == conversation) host.showSnackbar(if (success) ok else error)
        }
    }
    if (host.currentSnackbarData != null) Popup(Alignment.BottomCenter) {
        SnackbarHost(host, Modifier.padding(16.dp))
    }
}

private enum class Request(val label: org.jetbrains.compose.resources.StringResource, val icon: androidx.compose.ui.graphics.vector.ImageVector, val verb: String) {
    Schedule(Res.string.triage_reschedule, Icons.Default.Schedule, "Rischedula"),
    Delegate(Res.string.triage_delegate, Icons.Default.ManageAccounts, "Delega")
}

private fun ask(key: ScopedRoomId, target: String, action: Request, info: RoomInfo?, event: String?) {
    GlobalActionsScope.launch {
        val success = runCatching {
            val client = checkNotNull(UiState.currentClientFor(key.sessionId))
            val source = info ?: client.getRoom(key.roomId)?.use { it.info() }
            val name = source?.name ?: key.roomId.value
            val payload = buildJsonObject {
                put("msgtype", "m.text")
                put("body", "${action.verb}: $name")
                putJsonObject("gz.triage") {
                    put("azione", action.verb.lowercase())
                    put("room_id", key.roomId.value)
                    put("room_name", name)
                    event?.let { put("event_id", it) }
                    put("rete", source?.bridgeState?.firstOrNull()?.protocol?.let { it.id ?: it.displayName }.orEmpty())
                    put("ultimi", chat.schildi.revenge.model.RecentMessages.get(key))
                }
            }
            checkNotNull(client.getJoinedRoom(RoomId(target))).use {
                it.sendRaw("m.room.message", payload.toString()).getOrThrow()
            }
        }.isSuccess
        feedback.emit((event != null) to success)
    }
}

@Composable
fun triageEntries(key: ScopedRoomId, info: RoomInfo? = null, event: String? = null): Array<ContextMenuEntry> {
    val target = ScPrefs.ASSISTANT_ROOM.value().trim()
    if (target.isEmpty()) return emptyArray()
    return Request.entries.map { request ->
        ContextMenuCallbackEntry(request.label.toStringHolder(), rememberVectorPainter(request.icon), action = {
            ask(key, target, request, info, event)
            ActionResult.Success()
        })
    }.toTypedArray()
}

@Composable
fun TriageSwipe(id: ScopedRoomId, info: RoomInfo, enabled: Boolean, content: @Composable () -> Unit) {
    val target = ScPrefs.ASSISTANT_ROOM.value().trim()
    if (!enabled || target.isEmpty()) return content()
    var x by remember(id, target) { mutableFloatStateOf(0f) }
    val latest by rememberUpdatedState(info)
    Box(Modifier.clipToBounds().pointerInput(id, target) {
        detectHorizontalDragGestures(
            onDragCancel = { x = 0f },
            onDragEnd = {
                if (abs(x) >= size.width * .4f) {
                    ask(id, target, if (x > 0) Request.Schedule else Request.Delegate, latest, null)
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
            Row(Modifier.matchParentSize().background(if (right) colors.primaryContainer else colors.tertiaryContainer).padding(12.dp),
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
