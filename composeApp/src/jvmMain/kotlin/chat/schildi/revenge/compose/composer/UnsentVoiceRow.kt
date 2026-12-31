package chat.schildi.revenge.compose.composer

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.model.conversation.ConversationViewModel
import chat.schildi.revenge.model.conversation.UnsentVoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*

@Composable
internal fun UnsentVoiceRows(model: ConversationViewModel) {
    val thread = model.threadId.collectAsState().value?.value
    model.unsentVoices.collectAsState().value.filter { it.threadId == thread }.forEach { voice ->
        val seconds = voice.durationMs / 1000
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Mic, null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(
                    if (voice.sending) Res.string.voice_unsent_sending else Res.string.voice_unsent,
                    "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}",
                ),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton({ GlobalActionsScope.launch(Dispatchers.IO) { UnsentVoices.discard(voice) } }, enabled = !voice.sending) {
                Text(stringResource(Res.string.voice_unsent_discard))
            }
            TextButton({ model.retryVoice(voice) }, enabled = !voice.sending) { Text(stringResource(Res.string.voice_retry)) }
        }
    }
}
