package chat.schildi.revenge.actions

import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.media.MediaDownloadRepo
import chat.schildi.revenge.media.ScopedMediaKey
import chat.schildi.revenge.util.MimeUtil
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.MediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val opening = MutableStateFlow(emptySet<ScopedMediaKey>())
internal val openingAttachments = opening.asStateFlow()

internal fun ActionContext.openAttachment(
    scope: CoroutineScope,
    sessionId: SessionId,
    roomId: RoomId?,
    source: MediaSource,
    timestamp: Long,
    mimeType: String?,
    filename: String?,
): ActionResult {
    val key = ScopedMediaKey(sessionId, source.safeUrl)
    // Claim synchronously, before dispatching IO, including for cache hits.
    while (true) {
        val current = opening.value
        if (key in current) return ActionResult.Success()
        if (opening.compareAndSet(current, current + key)) break
    }
    scope.launch(Dispatchers.IO) {
        val result = try {
            val file = MediaDownloadRepo.requestAttachmentDownload(
                sessionId, roomId, timestamp, source, mimeType, filename,
            ).getOrThrow()
            ensureActive()
            platformOpenFile(platformContext, file, mimeType ?: MimeUtil.detectMimeType(file))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.toActionResult()
        }
        if (result is ActionResult.Failure) {
            publishMessage(AppMessage(result.message.toStringHolder(), isError = true, uniqueId = "open/${key.url}"))
        }
        onAsyncActionResult(result)
        // Desktop.open and startActivity may return before the viewer appears.
        if (result is ActionResult.Success) delay(500)
    }.invokeOnCompletion { opening.update { it - key } }
    return ActionResult.Success(async = true)
}
