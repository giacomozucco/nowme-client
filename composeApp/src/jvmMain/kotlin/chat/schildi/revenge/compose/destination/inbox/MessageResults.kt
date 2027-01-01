package chat.schildi.revenge.compose.destination.inbox

import chat.schildi.revenge.model.chatAlias
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.schildi.matrixsdk.nowme.search.NowMeSearchEnvironment
import chat.schildi.revenge.DateTimeFormat
import chat.schildi.revenge.Destination
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.buildNavigationActionProvider
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.model.FoundMessage
import chat.schildi.revenge.model.MessageSearchState
import chat.schildi.revenge.notification.formatPersonWithNetwork
import chat.schildi.revenge.notification.networkLabel
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*

/** NowMe: how many chats a search shows before the messages. */
internal const val SEARCH_CHATS = 5

@Composable
private fun SearchHeader(text: String) = Text(
    text,
    Modifier.fillMaxWidth().padding(horizontal = Dimens.windowPadding, vertical = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun SearchNote(text: String) = Text(
    text,
    Modifier.fillMaxWidth().padding(horizontal = Dimens.windowPadding, vertical = 12.dp),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

internal fun LazyListScope.messageResults(state: MessageSearchState?, chats: Int, hiddenChats: Int, showAllChats: () -> Unit, loadMore: () -> Unit) {
    if (chats == 0) item(key = "search-no-chats") { SearchNote(stringResource(Res.string.search_no_chats)) }
    if (hiddenChats > 0) item(key = "search-all-chats") {
        TextButton(showAllChats, Modifier.padding(horizontal = Dimens.windowPadding)) {
            Text(stringResource(Res.string.search_all_chats, chats + hiddenChats))
        }
    }
    item(key = "search-messages") {
        Column {
            SearchHeader(stringResource(Res.string.search_messages))
            if (state?.loading == true) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    val messages = state?.messages.orEmpty()
    items(messages, key = { "message ${it.room.sessionId.value} ${it.eventId.value}" }) { MessageResult(it) }
    if (state == null) return
    // A new page can add nothing visible, so the key follows the pages and not the messages
    if (!state.endReached && !state.loading) item(key = "search-more ${state.query} ${state.page}") {
        // Shown only when the end of the list is on screen
        LaunchedEffect(Unit) { loadMore() }
        Spacer(Modifier.height(1.dp))
    }
    item(key = "search-coverage") {
        val months = (NowMeSearchEnvironment.policy.maxWeeks * 12 + 26) / 52
        SearchNote(
            when {
                state.failed -> stringResource(Res.string.search_failed)
                messages.isEmpty() && state.endReached -> stringResource(Res.string.search_no_messages, months)
                else -> stringResource(Res.string.search_coverage, months)
            }
        )
    }
}

@Composable
private fun MessageResult(message: FoundMessage) {
    val room = message.room
    val primary = message.primaryRoom
    val displayRoom = primary ?: room
    val info = displayRoom.summary.info
    val personName = info.chatAlias ?: info.name ?: displayRoom.summary.roomId.value
    val title = if (primary != null) {
        formatPersonWithNetwork(
            personName,
            room.summary.info.networkLabel(stringResource(Res.string.merged_network_matrix)),
        )
    } else {
        personName
    }
    Row(
        Modifier.fillMaxWidth().keyFocusable(
            FocusRole.LIST_ITEM,
            actionProvider = buildNavigationActionProvider {
                Destination.Conversation(room.sessionId, room.summary.roomId, CreateTimelineParams.Focused(message.eventId))
            },
        ).padding(horizontal = Dimens.windowPadding, vertical = Dimens.listPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            source = (info.avatarUrl ?: info.heroes.singleOrNull()?.avatarUrl)?.let(::MediaSource),
            size = Dimens.Inbox.avatar,
            displayName = personName,
            sessionId = room.sessionId,
        )
        Column(Modifier.weight(1f).padding(start = Dimens.Inbox.avatarItemPadding)) {
            Row {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    DateTimeFormat.formatTimestampAsDateOrTime(message.timestamp),
                    Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val roomName = room.summary.info.chatAlias ?: room.summary.info.name
            val sender = if (message.isOwn) stringResource(Res.string.search_you)
            else message.sender.takeIf { it != personName && it != roomName }
            Text(
                buildAnnotatedString {
                    sender?.let { append("$it: ") }
                    val start = length
                    append(message.snippet.text)
                    message.snippet.matches.forEach {
                        addStyle(SpanStyle(fontWeight = FontWeight.Bold), start + it.first, start + it.last + 1)
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
