package chat.schildi.revenge.compose.destination.conversation

import chat.schildi.revenge.compose.destination.conversation.event.SpeechButton
import chat.schildi.revenge.compose.destination.conversation.event.TranscribeButton
import chat.schildi.revenge.compose.destination.conversation.event.reading
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = viewModel::clearSelection) {
            Icon(Icons.Default.Close, stringResource(Res.string.selection_exit))
        }
        Text(messages.size.toString(), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        val queue = messages.mapNotNull { it.reading(viewModel.sessionId) }
        queue.firstOrNull()?.let { SpeechButton(it, queue) }
        TranscribeButton(viewModel.sessionId, messages)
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
    }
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
