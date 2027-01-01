package chat.schildi.revenge.compose.destination.inbox

import chat.schildi.revenge.model.groupByPerson
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.actionReason
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.components.ContextMenuCallbackEntry
import chat.schildi.revenge.compose.search.SearchInput
import chat.schildi.revenge.model.MergedChats
import chat.schildi.revenge.model.MergedPerson
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.model.ScopedRoomSummary
import chat.schildi.revenge.model.mergeable
import chat.schildi.revenge.model.conversation.forwardTarget
import chat.schildi.revenge.model.conversation.matchingTargets
import chat.schildi.revenge.notification.networkLabel
import io.element.android.libraries.matrix.api.media.MediaSource
import chat.schildi.revenge.GlobalActionsScope
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*

@Composable
internal fun NetworkBadge(chat: ScopedRoomSummary) {
    val info = chat.summary.info
    val name = info.networkLabel(stringResource(Res.string.merged_network_matrix))
    val url = info.bridgeState.firstOrNull { it.protocol?.avatarUrl != null }?.protocol?.avatarUrl
    AvatarImage(url?.let(::MediaSource), 20.dp, name, Modifier.padding(2.dp),
        sessionId = chat.sessionId, contentDescription = name)
}

private fun ScopedRoomSummary.label(matrix: String, alias: String? = null): String {
    val info = summary.info
    val original = info.name ?: key.roomId.value
    val name = if (alias == null || alias == original) original else "$alias · $original"
    return "$name (${info.networkLabel(matrix)})"
}

@Composable
internal fun ScopedRoomSummary.chatLabel(alias: String? = null) = label(stringResource(Res.string.merged_network_matrix), alias)

internal fun contactEntry(
    source: ScopedRoomId, separate: Boolean, open: (ScopedRoomId, Boolean) -> Unit,
) = ContextMenuCallbackEntry(
    (if (separate) Res.string.merged_separate else Res.string.merged_with).toStringHolder(),
    action = {
        open(source, separate)
        ActionResult.Success()
    },
)

@Composable
fun ContactMergeDialog(source: ScopedRoomId, separate: Boolean, close: () -> Unit) = key(source, separate) {
    val rooms by RevengeRoomListDataSource.allRooms.collectAsState(emptyList())
    val people by MergedChats.state.collectAsState()
    val matrix = stringResource(Res.string.merged_network_matrix)
    val chats = remember(rooms, source) {
        rooms.filter {
            it.sessionId == source.sessionId &&
                (if (separate) it.summary.info.currentUserMembership == CurrentUserMembership.JOINED else it.mergeable)
        }
    }
    val aliases = remember(rooms, people) {
        rooms.groupByPerson(people).flatMap { person -> person.chats.map { it.key to person.alias } }.toMap()
    }
    val groups = people[source.sessionId].orEmpty()
    val own = groups.firstOrNull { source.roomId.value in it.rooms }
    val candidates = remember(chats, own) {
        chats.filter {
            val same = it.key == source || own?.rooms?.contains(it.key.roomId.value) == true
            same == separate
        }
    }
    var selected by remember { mutableStateOf<ScopedRoomId?>(null) }
    val confirmedGroups = remember(selected) { groups }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val target = selected
    val other = groups.firstOrNull { target != null && target.roomId.value in it.rooms }
    fun names(id: ScopedRoomId, group: MergedPerson?) =
        (group?.roomIds ?: listOf(id.roomId)).joinToString { room ->
            chats.firstOrNull { it.key.roomId == room }?.let { it.label(matrix, aliases[it.key]) } ?: room.value
        }
    val chosen = candidates.firstOrNull { it.key == target }
    val unavailable = (target != null && groups != confirmedGroups) || chats.none { it.key == source } || (separate && own == null) ||
        (target != null && chosen == null)
    val changed = stringResource(Res.string.merged_changed)
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(if (separate) Res.string.merged_separate else Res.string.merged_with)) },
        text = {
            when {
                busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                failure != null || unavailable -> Text(failure ?: changed)
                chosen == null -> ContactPicker(candidates, aliases, matrix, close) { selected = it }
                else -> Text(
                    if (separate) stringResource(Res.string.merged_split_question, chosen.label(matrix, aliases[chosen.key]))
                    else stringResource(Res.string.merged_question, names(source, own), names(chosen.key, other)),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = {
            if (!busy && !unavailable && failure == null && target != null) TextButton(onClick = {
                if (busy) return@TextButton
                busy = true
                val write = GlobalActionsScope.async {
                    if (separate) MergedChats.separate(target, own)
                    else MergedChats.merge(source, target.roomId, own, other)
                }
                scope.launch {
                    write.await().onSuccess { close() }.onFailure { failure = it.actionReason() }
                    busy = false
                }
            }) { Text(stringResource(if (separate) Res.string.merged_remove else Res.string.merged_confirm)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = close) { Text(stringResource(Res.string.forward_close)) }
        },
    )
}

@Composable
private fun ContactPicker(chats: List<ScopedRoomSummary>, aliases: Map<ScopedRoomId, String?>, matrix: String, close: () -> Unit, select: (ScopedRoomId) -> Unit) {
    var query by remember { mutableStateOf("") }
    val targets = remember(chats, aliases, matrix) {
        chats.mapNotNull { chat -> chat.forwardTarget()?.copy(name = chat.label(matrix, aliases[chat.key])) }
    }
    val visible = remember(targets, query) {
        val matches = targets.matchingTargets(query).mapTo(hashSetOf()) { it.key }
        chats.filter { it.key in matches }
    }
    val list = rememberLazyListState()
    var cursor by remember(query) { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(cursor, query, visible.size) {
        if (visible.isNotEmpty()) {
            cursor = cursor.coerceIn(0, visible.lastIndex)
            list.scrollToItem(cursor)
        }
    }
    fun enter() { visible.getOrNull(cursor)?.let { select(it.key) } }
    Column {
        SearchInput(query, { query = it }, Modifier.focusRequester(focus).onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (it.key) {
                Key.DirectionUp -> cursor = (cursor - 1).coerceAtLeast(0)
                Key.DirectionDown -> cursor = (cursor + 1).coerceAtMost(visible.lastIndex.coerceAtLeast(0))
                Key.Enter, Key.NumPadEnter -> enter()
                Key.Escape -> close()
                else -> return@onPreviewKeyEvent false
            }
            true
        }, true, { query = "" }, ::enter)
        if (visible.isEmpty()) Text(stringResource(Res.string.merged_no_matches))
        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 440.dp), state = list) {
            itemsIndexed(visible, key = { _, chat -> chat.key.roomId.value }) { index, chat ->
                ListItem(
                    modifier = Modifier.clickable { select(chat.key) },
                    colors = ListItemDefaults.colors(containerColor = if (cursor == index)
                        MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface),
                    headlineContent = { Text(chat.label(matrix, aliases[chat.key])) },
                    leadingContent = { NetworkBadge(chat) },
                )
            }
        }
    }
}
