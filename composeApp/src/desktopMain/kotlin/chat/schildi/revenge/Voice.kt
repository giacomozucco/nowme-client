package chat.schildi.revenge.compose.composer

import androidx.compose.runtime.*
import chat.schildi.revenge.model.DraftValue
import chat.schildi.revenge.model.conversation.ConversationViewModel

internal actual val voiceAvailable = false
@Composable
internal actual fun VoiceButton(model: ConversationViewModel, draft: DraftValue) = Unit
