package chat.schildi.revenge.compose.destination.conversation

import chat.schildi.revenge.compose.destination.conversation.event.SpeechButton
import chat.schildi.revenge.compose.destination.conversation.event.TranscribeButton
import chat.schildi.revenge.compose.destination.conversation.event.reading
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.actions.actionProvider
import chat.schildi.revenge.actions.hierarchicalKeyboardActionProvider
import chat.schildi.revenge.compose.components.WithContextMenu
import chat.schildi.revenge.compose.destination.conversation.event.markReadMenu
import chat.schildi.revenge.compose.destination.conversation.event.contextMenu
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.compose.focus.rememberFocusId
import chat.schildi.revenge.config.keybindings.Action
import chat.schildi.revenge.model.emojiCatalog
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import kotlinx.collections.immutable.persistentListOf
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import chat.schildi.revenge.actions.currentActionContext
import chat.schildi.revenge.compose.components.PlatformBackHandler
import chat.schildi.revenge.model.conversation.ConversationViewModel
import chat.schildi.revenge.model.conversation.chronological
import chat.schildi.revenge.model.isForwardable
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import java.text.DateFormat
import java.util.Date

@Composable
internal fun MessageSelectionBar(viewModel: ConversationViewModel, selected: Collection<EventTimelineItem>) {
    val context = currentActionContext()
    val messages = selected.chronological { it.timestamp }
    PlatformBackHandler { viewModel.clearSelection() }
    val single = messages.singleOrNull()
    val permissions = viewModel.roomPermissions.collectAsState().value
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 432.dp
        val canReply = permissions?.canSendMessages == true
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = viewModel::clearSelection) {
                    Icon(Icons.Default.Close, stringResource(Res.string.selection_exit))
                }
                Text(messages.size.toString(), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (wide) SelectionTools(viewModel, messages, single, canReply)
                IconButton(onClick = {
                    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    context.copyToClipboard(messages.joinToString("\n\n") {
                        "${it.sender.value} [${time.format(Date(it.timestamp))}]\n${(it.content as MessageContent).body}"
                    })
                    viewModel.clearSelection()
                }) {
                    Icon(Icons.Default.ContentCopy, stringResource(Res.string.selection_copy))
                }
                IconButton(
                    enabled = messages.all { (it.content as MessageContent).type.isForwardable() },
                    onClick = { viewModel.forwardSelection(messages) },
                ) {
                    Icon(Icons.AutoMirrored.Filled.Forward, stringResource(Res.string.selection_forward))
                }
                IconButton(onClick = { viewModel.deletion.value = messages }) {
                    Icon(Icons.Default.Delete, stringResource(Res.string.selection_delete))
                }
                key(messages.last().eventId, single != null) {
                    SelectionMenu(viewModel, messages.last(), single != null)
                }
            }
            if (!wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                SelectionTools(viewModel, messages, single, canReply)
            }
            if (single != null && permissions?.canSendReactions == true) {
                key(single.eventId) {
                    ReactionStrip { emoji ->
                        if (viewModel.toggleReaction(EventOrTransactionId.from(single.eventId, single.transactionId), emoji))
                            viewModel.clearSelection()
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionTools(
    viewModel: ConversationViewModel,
    messages: List<EventTimelineItem>,
    single: EventTimelineItem?,
    canReply: Boolean,
) {
    if (single != null && canReply) {
        // Reply is dispatched through the same event provider as the desktop shortcuts.
        val handler = LocalKeyboardActionHandler.current
        val id = rememberFocusId()
        val provider = remember(viewModel, single) {
            viewModel.getKeyboardActionProviderForEvent(single, null, null)
        }
        IconButton(
            modifier = Modifier.keyFocusable(id = id, addClickListener = false,
                actionProvider = actionProvider(keyActions = provider.hierarchicalKeyboardActionProvider())),
            onClick = {
                handler.handleAction(id, Action.Event.ComposeReply)
                viewModel.clearSelection()
            },
        ) { Icon(Icons.AutoMirrored.Filled.Reply, stringResource(Res.string.action_reply)) }
    }
    val queue = messages.mapNotNull { it.reading(viewModel.sessionId) }
    Box(Modifier.width(48.dp)) { queue.firstOrNull()?.let { SpeechButton(it, queue) } }
    Box(Modifier.width(48.dp)) { TranscribeButton(viewModel.sessionId, messages) }
}

@Composable
private fun SelectionMenu(viewModel: ConversationViewModel, event: EventTimelineItem, single: Boolean) {
    val id = rememberFocusId()
    val handler = LocalKeyboardActionHandler.current
    val metadata = viewModel.timelineItemsState.collectAsState().value?.items?.firstOrNull {
        (it.item as? MatrixTimelineItem.Event)?.eventId == event.eventId
    }?.messageMetadata
    val provider = remember(viewModel, event, metadata) {
        viewModel.getKeyboardActionProviderForEvent(event, metadata, null)
    }
    val entries = if (single) event.contextMenu(viewModel, viewModel.sessionId, viewModel.roomId,
        viewModel.roomPermissions.collectAsState().value, metadata, LocalThreadId.current,
        selection = true) else persistentListOf(markReadMenu())
    WithContextMenu(id, entries) { menu ->
        IconButton(
            modifier = Modifier.keyFocusable(id = id, addClickListener = false,
                actionProvider = actionProvider(primaryAction = menu, keyActions = provider.hierarchicalKeyboardActionProvider())),
            onClick = { handler.openContextMenu(id) },
        ) { Icon(Icons.Default.MoreVert, stringResource(Res.string.selection_more)) }
    }
}

@Composable
private fun ReactionStrip(react: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        for (emoji in listOf("👍", "❤️", "😂", "😮", "😢", "🙏")) {
            IconButton(modifier = Modifier.weight(1f), onClick = { react(emoji) }) {
                Text(emoji, style = MaterialTheme.typography.titleLarge)
            }
        }
        IconButton(modifier = Modifier.weight(1f), onClick = { expanded = true }) {
            Icon(Icons.Default.Add, stringResource(Res.string.action_react))
        }
    }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text(stringResource(Res.string.action_react)) },
        text = {
            LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.heightIn(max = 360.dp)) {
                items(emojiCatalog.size) { index ->
                    val emoji = emojiCatalog[index].value
                    IconButton(onClick = { expanded = false; react(emoji) }) {
                        Text(emoji, style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { expanded = false }) { Text(stringResource(Res.string.selection_cancel)) }
        },
    )
}

@Composable
internal fun DeleteMessages(viewModel: ConversationViewModel, modifier: Modifier) {
    val host = remember(viewModel) { SnackbarHostState() }
    SnackbarHost(host, modifier)
    val undo = stringResource(Res.string.inbox_undo)
    LaunchedEffect(viewModel) {
        for (result in viewModel.deleteResults) {
            val summary = org.jetbrains.compose.resources.getString(
                Res.string.selection_result, result.deleted.toString(), result.hiddenCount.toString(), result.errors.toString()
            )
            if (host.showSnackbar(summary, undo.takeIf { result.undo.isNotEmpty() }, duration = SnackbarDuration.Long)
                == SnackbarResult.ActionPerformed) viewModel.undoHide(result.undo)
        }
    }
    val messages = viewModel.deletion.collectAsState().value
    if (messages.isEmpty()) return
    val permissions = viewModel.roomPermissions.collectAsState().value
    val limits = produceState<chat.schildi.revenge.model.conversation.DeleteLimits?>(null, viewModel, messages) {
        value = viewModel.limits()
    }.value
    val reason = when {
        messages.any { if (it.isOwn) permissions?.canRedactOwn == false else permissions?.canRedactOther != true } ->
            Res.string.delete_permission
        limits?.unsupported == true -> Res.string.delete_unsupported
        limits != null && messages.any { limits.expired(it.timestamp) } -> Res.string.delete_expired
        else -> null
    }
    val dismiss = { viewModel.deletion.value = emptyList<EventTimelineItem>() }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(Res.string.selection_confirm, messages.size)) },
        text = {
            androidx.compose.foundation.layout.Column {
                if (reason != null) Text(stringResource(reason))
                else if (limits == null) CircularProgressIndicator()
                else TextButton(onClick = { viewModel.deleteMessages(messages, true, limits) }) {
                    Text(stringResource(Res.string.delete_everyone))
                }
                TextButton(onClick = {
                    viewModel.deleteMessages(messages, false, chat.schildi.revenge.model.conversation.DeleteLimits())
                }) { Text(stringResource(Res.string.delete_me)) }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(Res.string.selection_cancel)) } },
    )
}
