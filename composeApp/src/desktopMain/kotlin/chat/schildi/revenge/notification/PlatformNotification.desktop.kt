package chat.schildi.revenge.notification

import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.AppMessage
import chat.schildi.revenge.model.ScopedRawRoomId
import chat.schildi.revenge.plaintext.NotificationEventTextFormat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.notification.NotificationData
import org.jetbrains.compose.resources.getString
import shire.res.generated.resources.Res
import shire.res.generated.resources.merged_network_matrix

actual suspend fun platformNotify(
    id: NotificationId,
    title: String,
    message: String,
    largeImage: MediaSource?
) = DesktopNotifier.notify(
    id = id,
    title = title,
    message = message,
    largeImage = largeImage,
)

actual suspend fun platformNotifyMessage(
    id: NotificationId.Event,
    data: NotificationData,
) {
    val merged = resolveMergedNotification(
        sessionId = id.sessionId,
        roomId = id.roomId,
        fallbackTitle = data.roomDisplayName ?: data.getDisambiguatedDisplayName(data.senderId),
        fallbackAvatarUrl = data.roomAvatarUrl ?: data.senderAvatarUrl,
        matrixNetworkLabel = getString(Res.string.merged_network_matrix),
        clientProvider = { UiState.currentClientFor(it) },
    )
    val formatted = NotificationEventTextFormat.notificationToText(data)
    platformNotify(
        id = id,
        title = merged.title ?: data.getDisambiguatedDisplayName(data.senderId),
        message = formatted,
        largeImage = merged.avatarUrl?.let(::MediaSource),
    )
}

actual suspend fun platformNotifyAppMessage(
    id: NotificationId.AppMessage,
    data: AppMessage,
    transient: Boolean
) = DesktopNotifier.notify(
    id,
    title = (data.notificationTitle ?: data.message).renderSuspend(),
    message = data.message.renderSuspend(),
    largeImage = null,
)

actual fun platformActiveNotificationRooms(): List<ScopedRawRoomId> = emptyList()

actual fun platformAutoDismissNotification(sessionId: SessionId, roomId: RoomId, latestRead: List<EventId>) = false

actual fun platformDismissNotification(sessionId: SessionId, roomId: RoomId): Boolean = false

actual fun platformRedactNotificationMessage(sessionId: SessionId, roomId: RoomId, eventId: EventId) = false
