/*
 * NowMe: recent searches and message results under the inbox search field.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.compose.destination.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.DateTimeFormat
import chat.schildi.revenge.Destination
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.InteractionAction
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.actions.actionProvider
import chat.schildi.revenge.actions.buildNavigationActionProvider
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.components.TopNavigationIcon
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.model.InboxViewModel
import chat.schildi.revenge.model.ScopedRoomSummary
import chat.schildi.revenge.nowme.search.InboxMessageHit
import chat.schildi.revenge.nowme.search.InboxMessageSearchState
import chat.schildi.revenge.nowme.search.InboxSearchText
import chat.schildi.revenge.plaintext.EventTextFormat
import chat.schildi.revenge.plaintext.sanitizeDirection
import chat.schildi.theme.scExposures
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.timeline.item.event.getDisplayName
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.nowme_search_load_more
import shire.res.generated.resources.nowme_search_messages_header
import shire.res.generated.resources.nowme_search_messages_loading
import shire.res.generated.resources.nowme_search_messages_none
import shire.res.generated.resources.nowme_search_messages_unavailable
import shire.res.generated.resources.nowme_search_recent_clear
import shire.res.generated.resources.nowme_search_recent_header
import shire.res.generated.resources.nowme_search_recent_remove

/** Number of list items [inboxRecentSearchItems] adds for [recents]. */
fun inboxRecentSearchItemCount(recents: List<String>) = if (recents.isEmpty()) 0 else recents.size + 1

fun LazyListScope.inboxRecentSearchItems(
    viewModel: InboxViewModel,
    recents: ImmutableList<String>,
) {
    if (recents.isEmpty()) return
    item(key = "nowme_recent_header") {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dimens.windowPadding, vertical = Dimens.listPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Res.string.nowme_search_recent_header),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(Res.string.nowme_search_recent_clear),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.scExposures.accentColor,
                modifier = Modifier.keyFocusable(
                    role = FocusRole.AUX_ITEM,
                    actionProvider = actionProvider(
                        primaryAction = InteractionAction.Invoke {
                            viewModel.clearRecentSearches()
                            true
                        }
                    ),
                ).padding(Dimens.listPadding),
            )
        }
    }
    items(recents, key = { "nowme_recent_$it" }) { query ->
        val keyHandler = LocalKeyboardActionHandler.current
        Row(
            Modifier
                .fillMaxWidth()
                .keyFocusable(
                    role = FocusRole.LIST_ITEM,
                    actionProvider = actionProvider(
                        primaryAction = InteractionAction.Invoke {
                            keyHandler.onSearchType(query, viewModel, null)
                            true
                        }
                    ),
                )
                .padding(start = Dimens.windowPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Dimens.horizontalArrangement,
        ) {
            Icon(
                Icons.Default.History,
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(Dimens.Inbox.smallIcon),
            )
            Text(
                query,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TopNavigationIcon(Icons.Default.Close, stringResource(Res.string.nowme_search_recent_remove)) {
                viewModel.removeRecentSearch(query)
            }
        }
    }
}

fun LazyListScope.inboxMessageResultItems(
    viewModel: InboxViewModel,
    state: InboxMessageSearchState,
    roomsByRoomId: ImmutableMap<RoomId, List<ScopedRoomSummary>>,
) {
    val query = state.query ?: return
    item(key = "nowme_messages_header") {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.windowPadding, vertical = Dimens.listPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Dimens.horizontalArrangement,
        ) {
            Text(
                stringResource(Res.string.nowme_search_messages_header),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.isLoading) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            }
        }
    }
    // Only rooms of the accounts currently shown in the inbox (hidden accounts stay hidden)
    val hits = state.hits.filter { hit -> roomsByRoomId[hit.roomId]?.any { it.sessionId == hit.sessionId } == true }
    if (hits.isEmpty()) {
        item(key = "nowme_messages_empty") {
            Text(
                stringResource(
                    when {
                        state.isUnavailable -> Res.string.nowme_search_messages_unavailable
                        state.isLoading -> Res.string.nowme_search_messages_loading
                        else -> Res.string.nowme_search_messages_none
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Dimens.windowPadding, vertical = Dimens.listPadding),
            )
        }
        return
    }
    val queryWords = InboxSearchText.words(query)
    items(hits, key = { "nowme_hit_${it.sessionId.value}_${it.roomId.value}_${it.eventId.value}" }) { hit ->
        val room = roomsByRoomId[hit.roomId]?.let { rooms ->
            rooms.firstOrNull { it.sessionId == hit.sessionId } ?: rooms.firstOrNull()
        }
        InboxMessageHitRow(viewModel, hit, room, queryWords, query)
    }
    if (state.canLoadMore) {
        item(key = "nowme_messages_more") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(Res.string.nowme_search_load_more),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.scExposures.accentColor,
                    modifier = Modifier
                        .keyFocusable(
                            role = FocusRole.LIST_ITEM,
                            actionProvider = actionProvider(
                                primaryAction = InteractionAction.Invoke {
                                    viewModel.loadMoreMessageResults()
                                    true
                                }
                            ),
                        )
                        .padding(Dimens.windowPadding),
                )
            }
        }
    }
}

@Composable
private fun InboxMessageHitRow(
    viewModel: InboxViewModel,
    hit: InboxMessageHit,
    room: ScopedRoomSummary?,
    queryWords: List<String>,
    query: String,
) {
    val roomName = room?.summary?.info?.let { it.privateRoomName ?: it.name } ?: hit.roomId.value
    val senderName = hit.senderProfile.getDisplayName() ?: hit.senderId.value
    val text = EventTextFormat.eventToText(
        content = hit.content,
        messageMetadata = null,
        senderProfile = hit.senderProfile,
        senderId = hit.senderId,
        stripNewlines = true,
    )
    val excerpt = remember(text, queryWords) { InboxSearchText.excerpt(text, queryWords) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.Inbox.avatar + Dimens.listPadding * 2)
            .keyFocusable(
                FocusRole.LIST_ITEM,
                actionProvider = buildNavigationActionProvider {
                    viewModel.rememberSearch(query)
                    Destination.Conversation(
                        sessionId = hit.sessionId,
                        roomId = hit.roomId,
                        timelineParams = CreateTimelineParams.Focused(hit.eventId),
                    )
                },
            )
            .padding(horizontal = Dimens.windowPadding, vertical = Dimens.listPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            AvatarImage(
                source = room?.summary?.info?.avatarUrl?.let(::MediaSource)
                    ?: room?.summary?.info?.heroes?.singleOrNull()?.avatarUrl?.let(::MediaSource),
                size = Dimens.Inbox.avatar,
                displayName = roomName,
            )
            room?.let {
                NetworkBadge(
                    it.summary.info.bridgeState,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(start = Dimens.Inbox.avatarItemPadding),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    roomName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    DateTimeFormat.formatTimestampAsDateOrTime(hit.timestamp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Dimens.horizontalItemPaddingBig),
                )
            }
            Text(
                "${senderName.sanitizeDirection()}: ${excerpt.sanitizeDirection()}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
