package chat.schildi.revenge.notification

import chat.schildi.revenge.model.firstAlias
import chat.schildi.revenge.model.chatAlias
import chat.schildi.revenge.model.MERGED_CHATS_TYPE
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.knownPeople
import chat.schildi.revenge.model.parseMergedChats
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

private const val COLD_READ_TIMEOUT_MS = 1_000L

internal data class MergedNotificationPresentation(
    val title: String?,
    val avatarUrl: String?,
    val hasAlias: Boolean = false,
)

internal fun RoomInfo.networkLabel(matrixLabel: String): String =
    bridgeState.firstOrNull()?.protocol?.let {
        it.displayName?.takeIf(String::isNotBlank) ?: it.id?.takeIf(String::isNotBlank)
    } ?: matrixLabel

/** Two chats of a person on the same network are told apart by chat name, or by number if the names are missing or equal. */
internal fun distinctNetworkLabels(networks: List<String>, chatNames: List<String?>): List<String> =
    networks.mapIndexed { index, network ->
        val same = networks.indices.filter { networks[it] == network }
        val names = same.map { chatNames[it]?.takeIf(String::isNotBlank) }
        when {
            same.size == 1 -> network
            null !in names && names.distinct().size == names.size -> "$network · ${chatNames[index]}"
            else -> "$network ${same.indexOf(index) + 1}"
        }
    }

internal fun formatPersonWithNetwork(personName: String, network: String?): String =
    if (network.isNullOrBlank()) personName else "$personName ($network)"

internal fun shouldDismissNotificationForRoom(
    notificationTimestamp: Long,
    latestEventTimestamp: Long?,
    unreadCount: Long,
    numUnreadMessages: Long,
    notificationCount: Long,
    isMarkedUnread: Boolean,
): Boolean =
    !isMarkedUnread &&
        unreadCount == 0L &&
        numUnreadMessages == 0L &&
        notificationCount == 0L &&
        latestEventTimestamp != null &&
        latestEventTimestamp >= notificationTimestamp

/**
 * Resolves the person's primary name, avatar, and this chat's network for a merged notification.
 * A cold background process must not start the whole room list for this: it reads the local SDK store directly,
 * with a short timeout so notifications always appear immediately.
 */
internal suspend fun resolveMergedNotification(
    sessionId: SessionId,
    roomId: RoomId,
    fallbackTitle: String?,
    fallbackAvatarUrl: String?,
    matrixNetworkLabel: String,
    clientProvider: suspend (SessionId) -> MatrixClient?,
): MergedNotificationPresentation {
    val state = knownPeople
    val warm = sessionId in state
    var client: MatrixClient? = null
    suspend fun loadClient(): MatrixClient? = client ?: clientProvider(sessionId)?.also { client = it }

    val person = if (warm) {
        state[sessionId]?.firstOrNull { roomId.value in it.rooms }
    } else {
        withTimeoutOrNull(COLD_READ_TIMEOUT_MS) {
            runCatching {
                val raw = loadClient()?.getAccountData(MERGED_CHATS_TYPE)?.getOrNull()
                parseMergedChats(raw)?.people?.firstOrNull { roomId.value in it.rooms }
            }.getOrElse {
                if (it is CancellationException) throw it
                null
            }
        }
    }

    suspend fun roomInfo(id: RoomId): RoomInfo? =
        (if (warm) RevengeRoomListDataSource.cachedRoom(sessionId, id)?.summary?.info else null)
            ?: withTimeoutOrNull(COLD_READ_TIMEOUT_MS) {
                runCatching { loadClient()?.getRoomInfo(id)?.getOrNull() }.getOrElse {
                    if (it is CancellationException) throw it
                    null
                }
            }

    if (person == null) {
        val alias = if (warm) RevengeRoomListDataSource.cachedRoom(sessionId, roomId)?.summary?.info?.chatAlias
            else client?.let { roomInfo(roomId)?.chatAlias }
        return MergedNotificationPresentation(alias ?: fallbackTitle, fallbackAvatarUrl, alias != null)
    }
    val infos = mutableListOf<RoomInfo>()
    withTimeoutOrNull(COLD_READ_TIMEOUT_MS) {
        for (id in person.roomIds) {
            roomInfo(id)?.let { infos.add(it) }
            if (infos.any { it.id == roomId } && infos.firstAlias() != null) break
        }
    }
    val primaryInfo = infos.firstOrNull()
    val thisInfo = infos.firstOrNull { it.id == roomId }
    val alias = infos.firstAlias()
    val personName = alias ?: primaryInfo?.name?.takeIf(String::isNotBlank) ?: fallbackTitle
    val network = thisInfo?.networkLabel(matrixNetworkLabel)
    val title = personName?.let { formatPersonWithNetwork(it, network) }
    val avatarUrl = primaryInfo?.let { it.avatarUrl ?: it.heroes.singleOrNull()?.avatarUrl } ?: fallbackAvatarUrl
    return MergedNotificationPresentation(title = title, avatarUrl = avatarUrl, hasAlias = alias != null)
}
