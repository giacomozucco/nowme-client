package chat.schildi.revenge.compose.destination.conversation

import chat.schildi.revenge.compose.destination.conversation.event.SpeechButton
import chat.schildi.revenge.compose.destination.conversation.event.transcribeAction
import chat.schildi.revenge.compose.destination.conversation.event.rememberSpeech
import chat.schildi.revenge.compose.destination.conversation.event.isReading
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.compose.components.ContextMenuCallbackEntry
import kotlinx.collections.immutable.toPersistentList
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
import chat.schildi.revenge.model.ReactionEmojis
import chat.schildi.revenge.model.useReactionHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

internal fun inlineVoiceTools(widthDp: Float) = widthDp >= 432f

@Composable
internal fun MessageSelectionBar(viewModel: ConversationViewModel, selected: Collection<EventTimelineItem>) {
    val context = currentActionContext()
    val messages = selected.chronological { it.timestamp }
    PlatformBackHandler { viewModel.clearSelection() }
    val single = messages.singleOrNull()
    val permissions = viewModel.roomPermissions.collectAsState().value
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = inlineVoiceTools(maxWidth.value)
        val queue = messages.mapNotNull { it.reading(viewModel.sessionId) }
        val transcribe = transcribeAction(viewModel.sessionId, messages)
        val overflow = if (wide) emptyList() else listOfNotNull(
            queue.firstOrNull()?.let { first ->
                val speak = rememberSpeech(first.session)
                val active = isReading(first)
                ContextMenuCallbackEntry(
                    (if (active) Res.string.stop_reading else Res.string.read_aloud).toStringHolder(),
                    rememberVectorPainter(if (active) Icons.Default.Stop else Icons.Default.VolumeUp),
                    action = {
                        withContext(Dispatchers.Main) { speak(queue) }
                        ActionResult.Success()
                    },
                )
            },
            transcribe?.let { run ->
                ContextMenuCallbackEntry(
                    Res.string.voice_transcribe.toStringHolder(),
                    rememberVectorPainter(Icons.Default.Subtitles),
                    action = {
                        withContext(Dispatchers.Main) { run() }
                        ActionResult.Success()
                    },
                )
            },
        )
        val canReply = permissions?.canSendMessages == true
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = viewModel::clearSelection) {
                    Icon(Icons.Default.Close, stringResource(Res.string.selection_exit))
                }
                Text(messages.size.toString(), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                SelectionTools(viewModel, single, canReply)
                if (wide) {
                    queue.firstOrNull()?.let { SpeechButton(it, queue) }
                    if (transcribe != null) IconButton(onClick = transcribe) {
                        Icon(Icons.Default.Subtitles, stringResource(Res.string.voice_transcribe))
                    }
                }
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
                    SelectionMenu(viewModel, messages.last(), single != null, overflow)
                }
            }
            if (single != null && permissions?.canSendReactions == true) {
                key(single.eventId) {
                    ReactionStrip(viewModel) { emoji ->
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
}

@Composable
private fun SelectionMenu(
    viewModel: ConversationViewModel,
    event: EventTimelineItem,
    single: Boolean,
    overflow: List<ContextMenuCallbackEntry>,
) {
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
    WithContextMenu(id, (overflow + entries).toPersistentList()) { menu ->
        IconButton(
            modifier = Modifier.keyFocusable(id = id, addClickListener = false,
                actionProvider = actionProvider(primaryAction = menu, keyActions = provider.hierarchicalKeyboardActionProvider())),
            onClick = { handler.openContextMenu(id) },
        ) { Icon(Icons.Default.MoreVert, stringResource(Res.string.selection_more)) }
    }
}

@Composable
private fun ReactionButton(emoji: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Text(emoji, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun ReactionStrip(viewModel: ConversationViewModel, react: (String) -> Unit) {
    val reactions = remember(viewModel) {
        ReactionEmojis(if (useReactionHistory) viewModel.recentEmojis.value.map { it.emoji to it.count.toULong() } else emptyList())
    }
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        for (emoji in reactions.strip) {
            IconButton(modifier = Modifier.weight(1f), onClick = { react(emoji) }) {
                Text(emoji, style = MaterialTheme.typography.titleLarge)
            }
        }
        IconButton(modifier = Modifier.weight(1f), onClick = { expanded = true }) {
            Icon(Icons.Default.Add, stringResource(Res.string.action_react))
        }
    }
    if (!expanded) return
    var query by remember { mutableStateOf("") }
    AlertDialog(
        modifier = if (useReactionHistory) Modifier.imePadding() else Modifier,
        onDismissRequest = { expanded = false },
        title = {
            if (useReactionHistory) OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(Res.string.reaction_search)) },
            ) else Text(stringResource(Res.string.action_react))
        },
        text = {
            key(query) {
                val results by produceState<List<String>?>(null) {
                    value = withContext(Dispatchers.Default) { reactions.search(query) }
                }
                val emojis = results
                when {
                    emojis == null -> CircularProgressIndicator()
                    emojis.isEmpty() -> Text(stringResource(Res.string.reaction_empty))
                    else -> LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.heightIn(max = 360.dp)) {
                        if (query.isBlank() && reactions.frequent.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(stringResource(Res.string.reaction_frequent))
                            }
                            items(reactions.frequent) { emoji ->
                                ReactionButton(emoji) { expanded = false; react(emoji) }
                            }
                        }
                        items(emojis) { emoji ->
                            ReactionButton(emoji) { expanded = false; react(emoji) }
                        }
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
