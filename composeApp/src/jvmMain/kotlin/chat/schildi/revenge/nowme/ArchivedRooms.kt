/*
 * NowMe: archived chats (tagged m.lowpriority) are silent.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.nowme

import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId

private val log = Logger.withTag("ArchivedRooms")

/**
 * True if [roomId] is archived (tagged `m.lowpriority`) for this account. Archived chats never
 * notify. Reads the locally cached room info only (no network request); an unknown room or a
 * failed lookup counts as not archived, so a real message is never dropped by mistake.
 */
suspend fun MatrixClient.isArchivedRoom(roomId: RoomId): Boolean = runCatching {
    getRoom(roomId)?.use { it.info().isLowPriority } ?: false
}.onFailure {
    log.w { "Could not read the archived state of a room: ${it::class.simpleName}" }
}.getOrDefault(false)
