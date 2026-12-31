package chat.schildi.revenge.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.actions.openingAttachments
import chat.schildi.revenge.media.MediaDownloadRepo
import chat.schildi.revenge.media.ScopedMediaKey
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.actions.InteractionAction
import chat.schildi.revenge.actions.currentActionContext
import chat.schildi.revenge.actions.openAttachment
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.MediaSource

@Composable
fun clickToOpenImageAction(
    sessionId: SessionId?,
    mediaSource: MediaSource?,
    mimeType: String? = null,
    filename: String? = null,
    roomId: RoomId? = null,
    timestamp: Long = 0,
): InteractionAction? {
    sessionId ?: return null
    mediaSource ?: return null
    val actionContext = currentActionContext()
    val scope = rememberCoroutineScope()
    return InteractionAction.Invoke {
        actionContext.openAttachment(
            scope, sessionId, roomId, mediaSource, timestamp, mimeType, filename,
        ) is ActionResult.Success
    }
}

@Composable
internal fun AttachmentProgress(key: ScopedMediaKey, modifier: Modifier) {
    if (key !in openingAttachments.collectAsState().value) return
    val percent = MediaDownloadRepo.downloadPercentages.collectAsState().value[key]
    Box(modifier.background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        if (percent == null || percent == 100) {
            CircularProgressIndicator(modifier = Modifier.size(32.dp), color = Color.White)
        } else {
            CircularProgressIndicator(
                progress = { percent / 100f },
                modifier = Modifier.size(32.dp),
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.3f),
            )
        }
    }
}
