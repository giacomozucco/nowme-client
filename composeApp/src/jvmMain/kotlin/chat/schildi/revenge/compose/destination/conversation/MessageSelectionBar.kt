package chat.schildi.revenge.compose.destination.conversation

import chat.schildi.revenge.compose.destination.conversation.event.SpeechButton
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
    var confirming by remember { mutableStateOf(false) }
    PlatformBackHandler { viewModel.clearSelection() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = viewModel::clearSelection) {
            Icon(Icons.Default.Close, stringResource(Res.string.selection_exit))
        }
        Text(messages.size.toString(), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        messages.singleOrNull()?.reading(viewModel.sessionId)?.let { SpeechButton(it) }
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
        IconButton(onClick = { confirming = true }) {
            Icon(Icons.Default.Delete, stringResource(Res.string.selection_delete))
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            text = { Text(stringResource(Res.string.selection_confirm, messages.size)) },
            confirmButton = {
                TextButton(onClick = { viewModel.redactSelection(context, messages) }) {
                    Text(stringResource(Res.string.selection_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(stringResource(Res.string.selection_cancel))
                }
            },
        )
    }
}
