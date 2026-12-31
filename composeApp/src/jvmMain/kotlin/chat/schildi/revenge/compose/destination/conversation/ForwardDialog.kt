package chat.schildi.revenge.compose.destination.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.search.SearchInput
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.ScopedRoomKey
import chat.schildi.revenge.model.conversation.*
import io.element.android.libraries.matrix.api.media.MediaSource
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*

// NowMe: both context-menu forwarding and selection use this modal.
@Composable
internal fun ForwardDialog(vm: ConversationViewModel) {
    val state = vm.forwarding.collectAsState().value ?: return
    Dialog(onDismissRequest = vm::dismissForward) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.widthIn(max = 480.dp).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.forward_title), style = MaterialTheme.typography.titleLarge)
                when {
                    state.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.targets.isEmpty() -> ForwardPicker(vm)
                    else -> {
                        val failed = state.failed.isNotEmpty()
                        val ambiguous = state.targets.groupingBy { it.name }.eachCount()
                        val names = state.failed.ifEmpty { state.targets }.joinToString {
                            if (ambiguous[it.name] == 1) it.name else "${it.name} (${it.account})"
                        }
                        val label = when {
                            state.unreadable -> Res.string.forward_unavailable
                            failed -> Res.string.forward_error
                            else -> Res.string.forward_success
                        }
                        Text(stringResource(label, names), Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = vm::dismissForward) { Text(stringResource(Res.string.forward_close)) }
                            if (failed) Button(onClick = { vm.sendForward(state.targets) }) {
                                Text(stringResource(Res.string.forward_retry))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ForwardPicker(vm: ConversationViewModel) {
    val rooms by RevengeRoomListDataSource.allRooms.collectAsState(emptyList())
    val targets = remember(rooms) { rooms.mapNotNull { it.forwardTarget() }.distinctBy { it.key } }
    var query by remember { mutableStateOf("") }
    val writable = remember { mutableStateMapOf<ScopedRoomKey, Boolean>() }
    val matches = remember(targets, query) { targets.matchingTargets(query) }
    val visible by remember(matches) {
        derivedStateOf { matches.filter { writable[it.key] != false } }
    }
    val selected = remember { mutableStateMapOf<ScopedRoomKey, ForwardTarget>() }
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
    fun toggle(target: ForwardTarget) {
        if (selected.remove(target.key) == null) selected[target.key] = target
    }
    fun enter() {
        // Enter only selects, so it can never send to fewer chats than expected. Ctrl+Enter or the button sends.
        visible.getOrNull(cursor)?.let(::toggle)
    }
    if (selected.isNotEmpty()) FlowRow(
        Modifier.fillMaxWidth().heightIn(max = 120.dp).verticalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        selected.values.sortedBy { it.name.lowercase() }.forEach { target ->
            InputChip(
                selected = true,
                onClick = { selected.remove(target.key) },
                label = { Text(target.name, Modifier.widthIn(max = 200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Icon(Icons.Default.Close, stringResource(Res.string.forward_remove), Modifier.size(18.dp)) },
            )
        }
    }
    SearchInput(query, { query = it }, Modifier.focusRequester(focus).onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (it.key) {
            Key.DirectionUp -> cursor = (cursor - 1).coerceAtLeast(0)
            Key.DirectionDown -> cursor = (cursor + 1).coerceAtMost(visible.lastIndex.coerceAtLeast(0))
            Key.Enter, Key.NumPadEnter -> if (!it.isCtrlPressed) enter()
                else if (selected.isNotEmpty()) vm.sendForward(selected.values.toList())
            Key.Escape -> vm.dismissForward()
            else -> return@onPreviewKeyEvent false
        }
        true
    }, true, { query = "" }, ::enter)
    if (visible.isEmpty()) Text(stringResource(Res.string.forward_empty))
    LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 440.dp), state = list) {
        itemsIndexed(visible, key = { _, target -> target.key.toRaw().toString() }) { index, target ->
            LaunchedEffect(target.key) {
                if (target.key !in writable) {
                    val allowed = target.key.canForwardHere()
                    writable[target.key] = allowed
                    if (!allowed) selected.remove(target.key)
                }
            }
            ListItem(
                modifier = Modifier.clickable { toggle(target) },
                colors = ListItemDefaults.colors(containerColor = if (cursor == index)
                    MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface),
                headlineContent = { Text(target.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(target.account, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingContent = {
                    AvatarImage(target.avatar?.let(::MediaSource), 40.dp, target.name, sessionId = target.key.sessionId)
                },
                trailingContent = { Checkbox(target.key in selected, onCheckedChange = null) },
            )
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = vm::dismissForward) { Text(stringResource(Res.string.forward_close)) }
        Button(enabled = selected.isNotEmpty(), onClick = { vm.sendForward(selected.values.toList()) }) {
            Text(stringResource(Res.string.forward_send, selected.size))
        }
    }
}
