package chat.schildi.revenge.model.conversation

import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.matrix.sendInfo
import chat.schildi.revenge.matrix.uploadError
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.SendQueueUpdate
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal suspend fun retryWithFeedback(
    event: EventTimelineItem,
    room: JoinedRoom?,
    retry: suspend () -> Result<Unit>,
): ActionResult = coroutineScope {
    val info = event.sendInfo()
    val id = event.transactionId
    if (room == null || id == null) return@coroutineScope ActionResult.Failure(info.detail)
    if (info.size > 0) {
        val limit = UiState.currentClientFor(event.sender)?.getMaxFileUploadSize()?.getOrNull()
        uploadError(info.size, limit)?.let { return@coroutineScope ActionResult.Failure(it) }
    }
    // A successful retry call only means the SDK accepted the request.
    val outcome = async(start = CoroutineStart.UNDISPATCHED) {
        withTimeoutOrNull(60_000) {
            room.subscribeToSendQueueUpdates().first {
                when (it) {
                    is SendQueueUpdate.SendError -> it.transactionId == id
                    is SendQueueUpdate.SentEvent -> it.transactionId == id
                    is SendQueueUpdate.CancelledLocalEvent -> it.transactionId == id
                    else -> false
                }
            }
        }
    }
    try {
        if (retry().isFailure) return@coroutineScope ActionResult.Failure(info.detail)
        when (val update = outcome.await()) {
            is SendQueueUpdate.SendError -> ActionResult.Failure(
                if (update.isRecoverable) "Temporary connection failure" else info.detail
            )
            null -> ActionResult.Failure("Delivery still unconfirmed")
            else -> ActionResult.Success()
        }
    } finally {
        outcome.cancel()
    }
}
