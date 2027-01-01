package chat.schildi.revenge.compose.destination.inbox

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.model.MergedChats
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.model.chatAlias
import chat.schildi.revenge.model.firstAlias
import chat.schildi.revenge.model.saveAlias
import chat.schildi.revenge.model.withChatAlias
import chat.schildi.revenge.notification.networkLabel
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*

@Composable
internal fun currentChatAlias(session: SessionId, info: StateFlow<RoomInfo?>): String? =
    remember(session, info) { info.withChatAlias(session) }
        .collectAsState(info.value).value?.chatAlias

@Composable
internal fun AliasDialog(source: ScopedRoomId, fallback: RoomInfo? = null, close: () -> Unit) = key(source) {
    val groups by MergedChats.state.collectAsState()
    val rooms by RevengeRoomListDataSource.allRooms.collectAsState(emptyList())
    val person = groups[source.sessionId]?.firstOrNull { source.roomId.value in it.rooms }
    val ids = person?.roomIds ?: listOf(source.roomId)
    val infos = ids.map { id ->
        fallback?.takeIf { it.id == id } ?: rooms.firstOrNull {
            it.sessionId == source.sessionId && it.summary.roomId == id
        }?.summary?.info
    }
    val current = infos.filterNotNull().firstAlias()
    var edited by remember(person) { mutableStateOf<String?>(null) }
    val input = edited ?: current.orEmpty()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val matrix = stringResource(Res.string.merged_network_matrix)
    fun submit(value: String) {
        if (busy) return
        busy = true
        failed = false
        val write = GlobalActionsScope.async { source.saveAlias(value, person) }
        scope.launch {
            if (write.await().isSuccess) close() else {
                failed = true
                busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(if (current == null) Res.string.alias_set else Res.string.alias_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(input, { edited = it }, enabled = !busy, singleLine = true,
                    label = { Text(stringResource(Res.string.hint_room_name_private)) })
                infos.forEachIndexed { index, info ->
                    Text(if (info == null) ids[index].value else
                        "${info.name ?: info.id.value} (${info.networkLabel(matrix)})")
                }
                if (failed) Text(stringResource(Res.string.alias_failed), color = MaterialTheme.colorScheme.error)
                if (current != null) {
                    TextButton(onClick = { submit("") }, enabled = !busy) {
                        Text(stringResource(Res.string.alias_remove))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { submit(input) }, enabled = !busy && input.isNotBlank()) {
                Text(stringResource(Res.string.alias_save))
            }
        },
        dismissButton = {
            TextButton(onClick = close, enabled = !busy) { Text(stringResource(Res.string.alias_cancel)) }
        },
    )
}
