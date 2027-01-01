package chat.schildi.revenge.compose.destination.inbox

import shire.res.generated.resources.snooze_until
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.sp
import chat.schildi.revenge.notification.networkLabel
import shire.res.generated.resources.merged_network_matrix
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.IconButton
import chat.schildi.revenge.compose.components.makeNormal
import shire.res.generated.resources.inbox_make_normal
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import chat.schildi.revenge.model.isImportant
import chat.schildi.revenge.model.PersonChats
import chat.schildi.revenge.model.archived
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.preferences.value
import chat.schildi.lib.util.formatUnreadCount
import chat.schildi.revenge.DateTimeFormat
import chat.schildi.revenge.Destination
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.LocalDestinationState
import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.buildNavigationActionProvider
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.components.ComposeSessionScope
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.model.snoozedUntil
import chat.schildi.revenge.plaintext.EventTextFormat
import chat.schildi.revenge.plaintext.sanitizeDirection
import chat.schildi.revenge.actions.HierarchicalKeyboardActionProvider
import chat.schildi.revenge.actions.InteractionAction
import chat.schildi.revenge.actions.currentActionContext
import chat.schildi.revenge.actions.actionProvider
import chat.schildi.revenge.actions.hierarchicalKeyboardActionProvider
import chat.schildi.revenge.actions.plainTextCopyAction
import chat.schildi.revenge.compose.components.WithContextMenu
import chat.schildi.revenge.compose.components.WithTrackedAction
import chat.schildi.revenge.compose.components.thenIf
import chat.schildi.revenge.compose.focus.rememberFocusId
import chat.schildi.revenge.model.conversation.ConversationViewModel
import chat.schildi.revenge.model.InboxViewModel
import chat.schildi.revenge.model.PendingAction
import chat.schildi.revenge.model.ScopedRoomKey
import chat.schildi.theme.scExposures
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.preferOpenAtBottom
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.api.timeline.item.event.getDisplayName
import io.element.android.libraries.matrix.api.user.MatrixUser
import chat.schildi.revenge.model.ScopedRoomSummary
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.inbox_draft_preview
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_join
import shire.res.generated.resources.membership_change_invited
import shire.res.generated.resources.message_placeholder_invite
import shire.res.generated.resources.message_placeholder_invite_by
import shire.res.generated.resources.message_placeholder_invite_by_disambiguated
import shire.res.generated.resources.message_placeholder_tombstone
import shire.res.generated.resources.room_type_space
import kotlin.math.max

internal fun mergedBadgeDescription(networks: List<String>) =
    "${networks.first()}, merged with ${networks.drop(1).joinToString()}"

@Composable
fun InboxRow(
    viewModel: InboxViewModel,
    person: PersonChats,
    openRoom: ScopedRoomSummary,
    draftPreview: String?,
    openAlias: (ScopedRoomKey) -> Unit,
    openContact: (ScopedRoomKey, Boolean) -> Unit,
    user: MatrixUser?,
    needsAccountDisambiguation: Boolean,
    modifier: Modifier = Modifier,
    drafts: List<ThreadId?>? = null,
    iconsOnly: Boolean = false,
) {
    val room = person.latest
    val primary = person.primary.summary
    ComposeSessionScope(room.sessionId) {
        val focusId = rememberFocusId()
        val actionContext = currentActionContext()
        WithContextMenu(
            focusId = focusId,
            entries = room.contextMenu(viewModel, focusId, person, openAlias, openContact),
        ) { openContextMenu ->
            val forceOpenAtUnread = ScPrefs.FORCE_OPEN_AT_UNREAD.value()
            chat.schildi.revenge.compose.components.TriageSwipe(person,
                viewModel.inboxView.collectAsState().value != chat.schildi.revenge.model.InboxView.Archived && !room.summary.isInvite()) {
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimens.Inbox.avatar + Dimens.listPadding * 2)
                        .keyFocusable(
                            FocusRole.LIST_ITEM,
                            focusId,
                            actionProvider = buildNavigationActionProvider(
                                initialTitle = {
                                    ConversationViewModel.windowTitle(
                                        roomInfo = primary.info.copy(privateRoomName = person.alias),
                                        accountUserDisplayName = user?.displayName,
                                        sessionId = room.sessionId,
                                    )
                                },
                                keyActions = inboxRowKeyboardActionProvider(viewModel, person, isInvite = room.summary.isInvite()),
                                secondaryAction = openContextMenu,
                                copyActions = plainTextCopyAction { person.displayName },
                            ) {
                                val destination = Destination.Conversation(
                                    openRoom.sessionId,
                                    openRoom.summary.roomId,
                                    preferOpenAtUnread = if (!forceOpenAtUnread && openRoom.summary.info.preferOpenAtBottom()) {
                                        false
                                    } else {
                                        null
                                    }
                                )
                                viewModel.consumePendingShareIntoDraft(actionContext, openRoom.sessionId, openRoom.summary.roomId)
                                destination
                            },
                        )
                        .padding(
                            horizontal = Dimens.windowPadding,
                            vertical = Dimens.listPadding,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        val bridgeProtocol = primary.info.bridgeState
                            .firstOrNull { it.protocol?.avatarUrl != null }
                            ?.protocol
                        val allowAvatar = !room.summary.isInvite() || !ScPrefs.HIDE_INVITE_AVATARS.value()
                        val avatarSource = if (allowAvatar) {
                            primary.info.avatarUrl?.let(::MediaSource)
                                ?: primary.info.heroes.singleOrNull()?.avatarUrl?.let(::MediaSource)
                                        ?: primary.info.canonicalSpaceParent
                                    ?.takeIf { ScPrefs.CANONICAL_PARENT_SPACE_AVATAR_FALLBACK.value() }
                                    ?.let {
                                        viewModel.spaceSummariesByKey.collectAsState().value
                                            .deriveCanonicalSpaceAvatarRecursive(room.sessionId, it)
                                            ?.let(::MediaSource)
                                    }
                        } else {
                            null
                        }
                        AvatarImage(
                            source = avatarSource,
                            size = Dimens.Inbox.avatar,
                            displayName = person.displayName,
                            fallbackColorSource = bridgeProtocol?.avatarUrl?.let(::MediaSource),
                        )
                        val protocol = room.summary.info.bridgeState.firstOrNull { it.protocol?.avatarUrl != null }?.protocol
                        // Keep the logo anchored even when the count needs extra space on the start side.
                        Row(
                            Modifier.align(Alignment.BottomEnd).width(Dimens.Inbox.avatar)
                                .wrapContentWidth(Alignment.End, unbounded = true)
                                .sizeIn(minWidth = Dimens.Inbox.avatar),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            val account = user?.avatarUrl?.takeIf { needsAccountDisambiguation }
                            Box {
                                if (account != null && user != null) AvatarImage(
                                    source = MediaSource(account),
                                    size = Dimens.Inbox.accountAvatar,
                                    shape = Dimens.ownAccountAvatarShape,
                                    displayName = user.displayName ?: user.userId.value,
                                )
                            }
                            val semantics = if (person.isMerged) {
                                val matrix = stringResource(Res.string.merged_network_matrix)
                                val description = mergedBadgeDescription(person.chats.map { it.summary.info.networkLabel(matrix) })
                                Modifier.clearAndSetSemantics { contentDescription = description }
                            } else Modifier
                            Row(semantics, verticalAlignment = Alignment.Bottom) {
                                if (person.isMerged) Text(
                                    "+${person.chats.size - 1}",
                                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                                        .heightIn(min = 16.dp).padding(horizontal = 2.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    maxLines = 1,
                                )
                                protocol?.avatarUrl?.let { bridgeAvatar ->
                                    AvatarImage(
                                        source = MediaSource(bridgeAvatar),
                                        size = Dimens.Inbox.accountAvatar,
                                        shape = CircleShape,
                                        displayName = protocol.displayName ?: protocol.id ?: "",
                                    )
                                }
                            }
                        }
                        if (iconsOnly) {
                            ScUnreadCounter(
                                person,
                                modifier = Modifier.align(Alignment.TopEnd),
                            )
                        }
                    }
                    if (!iconsOnly) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = Dimens.Inbox.avatarItemPadding)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                ScNameAndTimestampRow(person, drafts)
                            }
                            val snoozes = viewModel.snoozes.collectAsState().value
                            person.snoozedUntil(snoozes)?.let { deadline ->
                                val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                                Text(org.jetbrains.compose.resources.stringResource(shire.res.generated.resources.Res.string.snooze_until,
                                    date.format(java.util.Date(deadline))), style = MaterialTheme.typography.labelSmall)
                            }
                            Row(modifier = Modifier.fillMaxWidth()) {
                                ScLastMessageAndIndicatorRow(viewModel, person, draftPreview)
                            }
                        }
                        if (person.isImportant(ScPrefs.CLIENT_GENERATED_UNREAD_COUNTS.value())) {
                            IconButton(
                                onClick = { makeNormal(person.chats.map { it.key }) },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = stringResource(Res.string.inbox_make_normal),
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ScNameAndTimestampRow(
    person: PersonChats,
    drafts: List<ThreadId?>? = null,
) {
    val room = person.primary.summary
    // Name
    val primaryName = person.displayName
    val secondaryName = if (person.alias != null && room.info.name != null) {
        room.info.name
    } else {
        null
    }
    Text(
        modifier = Modifier
            .thenIf(secondaryName == null && !room.info.isSpace) {
                weight(1f)
            },
        style = MaterialTheme.typography.titleMedium,
        text = primaryName,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    if (room.info.isSpace) {
        Text(
            modifier = Modifier
                .padding(start = Dimens.horizontalItemPadding)
                .thenIf(secondaryName == null) {
                    weight(1f)
                },
            style = MaterialTheme.typography.titleMedium,
            text = stringResource(Res.string.room_type_space),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
    if (secondaryName != null) {
        Text(
            modifier = Modifier
                .padding(start = Dimens.horizontalItemPadding)
                .weight(1f),
            style = MaterialTheme.typography.titleMedium,
            text = secondaryName,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
    Row(
        horizontalArrangement = Dimens.horizontalArrangement,
        modifier = Modifier.padding(start = Dimens.horizontalItemPaddingBig),
    ) {
        if (!drafts.isNullOrEmpty()) {
            Row(
                horizontalArrangement = Dimens.horizontalArrangementSmall,
            ) {
                // Threaded draft
                if (drafts.any { it != null }) {
                    Icon(
                        imageVector = Icons.Default.Gesture,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.Inbox.smallIcon),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Main timeline draft
                if (drafts.any { it == null }) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.Inbox.smallIcon),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // Low prio
        if (person.archived && ScPrefs.BURY_LOW_PRIORITY.value()) {
            Icon(
                imageVector = Icons.Default.Archive,
                contentDescription = null,
                modifier = Modifier.size(Dimens.Inbox.smallIcon),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Timestamp
        (if (person.isMerged) person.latest.activityTime else room.latestEventTimestamp)?.let { timestamp ->
            Text(
                text = DateTimeFormat.formatTimestampAsDateOrTime(timestamp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RowScope.ScLastMessageAndIndicatorRow(
    viewModel: InboxViewModel,
    person: PersonChats,
    draftPreview: String?,
) {
    val scopedRoom = person.latest
    val room = scopedRoom.summary
    // Last Message
    val messagePreview = if (draftPreview != null) {
        AnnotatedString(stringResource(Res.string.inbox_draft_preview, draftPreview))
    } else if (room.isInvite()) {
        room.info.inviter?.let { inviter ->
            val displayName = inviter.displayName
            if (displayName != null && room.info.name != displayName) {
                stringResource(Res.string.message_placeholder_invite_by_disambiguated, displayName, inviter.userId.value)
            } else {
                stringResource(Res.string.message_placeholder_invite_by, inviter.userId.value)
            }
        }?.let(::AnnotatedString) ?: AnnotatedString(stringResource(Res.string.message_placeholder_invite))
    } else if (room.info.successorRoom != null) {
        AnnotatedString(stringResource(Res.string.message_placeholder_tombstone))
    } else {
        when (val event = room.latestEvent) {
            is LatestEventValue.Local -> EventTextFormat.eventToText(
                event.content,
                scopedRoom.latestEventMessageMetadata,
                event.senderProfile,
                event.senderId
            ).let(::AnnotatedString)
            LatestEventValue.None -> null
            is LatestEventValue.Remote -> {
                val eventText = EventTextFormat.eventToText(
                    event.content,
                    scopedRoom.latestEventMessageMetadata,
                    event.senderProfile,
                    event.senderId,
                )
                if (event.isOwn || room.isDm) {
                    AnnotatedString(eventText)
                } else {
                    val senderName = event.senderProfile.getDisplayName() ?: event.senderId.value
                    .sanitizeDirection()
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                            append(senderName.sanitizeDirection())
                            append(": ")
                        }
                        append(eventText.sanitizeDirection())
                    }
                }
            }
            is LatestEventValue.RoomInvite -> event.inviterId?.let { inviterId ->
                event.invitedProfile.getDisplayName()?.let {
                    stringResource(
                        Res.string.membership_change_invited,
                        inviterId,
                        it
                    )
                }?.let(::AnnotatedString)
            } ?: AnnotatedString(stringResource(Res.string.message_placeholder_invite))
        } ?: AnnotatedString("")
    }
    Row(
        modifier = Modifier
            .weight(1f)
            .padding(end = Dimens.horizontalItemPaddingBig),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (room.isInvite() && !ScPrefs.HIDE_INVITE_AVATARS.value()) {
            val inviter = room.info.inviter
            inviter?.avatarUrl?.let {
                AvatarImage(
                    source = MediaSource(it),
                    size = 12.dp,
                    displayName = inviter.displayName ?: inviter.userId.value,
                    modifier = Modifier.padding(end = Dimens.horizontalItemPadding),
                )
            }
        }
        Text(
            text = messagePreview,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }

    // Unread
    Row(
        modifier = Modifier.heightIn(min = Dimens.Inbox.smallIcon),
        horizontalArrangement = Dimens.horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (room.isInvite()) {
            val actionContext = currentActionContext()
            val destinationStateHolder = LocalDestinationState.current
            fun join(): Boolean {
                val result = viewModel.joinRoom(actionContext, scopedRoom.sessionId, room.roomId)
                if (result is ActionResult.Success) {
                    destinationStateHolder?.navigate(
                        Destination.Conversation(
                            scopedRoom.sessionId,
                            scopedRoom.summary.roomId,
                            preferOpenAtUnread = false,
                        )
                    )
                }
                return result is ActionResult.Actioned
            }
            WithTrackedAction(PendingAction.RoomJoin(room.roomId)) { enabled ->
                Button(
                    modifier = Modifier.keyFocusable(
                        actionProvider = actionProvider(
                            primaryAction = if (enabled) InteractionAction.Invoke(::join) else null,
                        ),
                        addMouseFocusable = false,
                        addClickListener = false,
                    ),
                    enabled = enabled,
                    onClick = { join() },
                ) {
                    Text(stringResource(Res.string.action_join))
                }
            }
        }
        ScUnreadCounter(person)
    }
}

data class RoomUnreadCounts(
    val highlightCount: Long,
    val notificationCount: Long,
    val unreadCount: Long,
    val markedUnread: Boolean,
    val unreadUnderestimate: Boolean,
) {
    fun hasUnread() = markedUnread || notificationCount > 0L || highlightCount > 0L || unreadCount > 0L || unreadUnderestimate
    fun canMarkUnread() = !markedUnread && notificationCount == 0L && highlightCount == 0L
}

internal operator fun RoomUnreadCounts.plus(other: RoomUnreadCounts) = RoomUnreadCounts(
    highlightCount + other.highlightCount,
    notificationCount + other.notificationCount,
    unreadCount + other.unreadCount,
    markedUnread || other.markedUnread,
    unreadUnderestimate || other.unreadUnderestimate,
)

@Composable
internal fun PersonChats.unreadCounts(): RoomUnreadCounts {
    var counts = latest.summary.unreadCounts()
    for (index in 1 until chats.size) counts += chats[index].summary.unreadCounts()
    return counts
}

@Composable
fun RoomSummary.unreadCounts(): RoomUnreadCounts {
    val allowSilentUnreadCount = ScPrefs.RENDER_SILENT_UNREAD.value()
    return if (ScPrefs.CLIENT_GENERATED_UNREAD_COUNTS.value()) {
        val renderUnderestimates = ScPrefs.INDICATE_UNREAD_COUNT_UNDERESTIMATES.value()
        RoomUnreadCounts(
            highlightCount = info.numUnreadMentions,
            notificationCount = info.numUnreadNotifications,
            unreadCount = if (allowSilentUnreadCount) info.numUnreadMessages else 0,
            markedUnread = info.isMarkedUnread,
            unreadUnderestimate = renderUnderestimates && info.unreadCountUnderestimate,
        )
    } else {
        RoomUnreadCounts(
            highlightCount = info.highlightCount,
            notificationCount = info.notificationCount,
            unreadCount = if (allowSilentUnreadCount) info.unreadCount else 0,
            markedUnread = info.isMarkedUnread,
            unreadUnderestimate = false,
        )
    }
}

@Composable
private fun ScUnreadCounter(
    person: PersonChats,
    modifier: Modifier = Modifier,
) {
    val invites = person.chats.filter { it.summary.isInvite() }
    val unseen = if (invites.isEmpty()) false else {
        val seen = remember { UiState.appStateStore.seenInvites() }.collectAsState(emptySet()).value
        invites.any { it.key !in seen }
    }
    val (highlightCount, notificationCount, unreadCount, markedUnread, underestimate) = person.unreadCounts()
    val count: String
    val badgeColor: Color
    var outlinedBadge = false
    when {
        invites.size == person.chats.size -> {
            if (!unseen) {
                return
            }
            count = "!"
            badgeColor = MaterialTheme.scExposures.notificationBadgeColor
        }
        ScPrefs.DUAL_MENTION_UNREAD_COUNTS.value() && highlightCount > 0 && (notificationCount > highlightCount || unreadCount > highlightCount) -> {
            val fullUnreadToUse = max(unreadCount, notificationCount)
            count = "${formatUnreadCount(highlightCount)}/${formatUnreadCount(fullUnreadToUse, underestimate)}"
            badgeColor = MaterialTheme.scExposures.mentionBadgeColor
        }
        notificationCount > 0 -> {
            count = formatUnreadCount(notificationCount, underestimate)
            badgeColor = if (highlightCount > 0)
                MaterialTheme.scExposures.mentionBadgeColor
            else
                MaterialTheme.scExposures.notificationBadgeColor
        }
        highlightCount > 0 -> {
            count = formatUnreadCount(highlightCount, underestimate)
            badgeColor = MaterialTheme.scExposures.mentionBadgeColor
        }
        markedUnread -> {
            count = "!"
            badgeColor = MaterialTheme.scExposures.notificationBadgeColor
            outlinedBadge = true
        }
        unreadCount > 0 -> {
            count = formatUnreadCount(unreadCount, underestimate)
            badgeColor = MaterialTheme.scExposures.unreadBadgeColor
        }
        underestimate -> {
            count = "?"
            badgeColor = MaterialTheme.scExposures.unreadBadgeColor
        }
        unseen -> {
            count = "!"
            badgeColor = MaterialTheme.scExposures.notificationBadgeColor
        }
        else -> {
            // No badge to show
            return
        }
    }
    Box (
        modifier = modifier
            .let {
                if (outlinedBadge)
                    it.border(2.dp, badgeColor, RoundedCornerShape(30.dp))
                else
                    it.background(badgeColor, RoundedCornerShape(30.dp))
            }
            .sizeIn(minWidth = 24.dp, minHeight = 24.dp)
    ) {
        Text(
            text = if (unseen && count != "!") "$count!" else count,
            color = if (outlinedBadge) badgeColor else MaterialTheme.scExposures.colorOnAccent,
            style = MaterialTheme.typography.bodySmall.let { if (outlinedBadge) it.copy(fontWeight = FontWeight.Bold) else it },
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 4.dp)
        )
    }
}

fun RoomSummary.isInvite() = info.currentUserMembership == CurrentUserMembership.INVITED

@Composable
private fun inboxRowKeyboardActionProvider(
    viewModel: InboxViewModel,
    person: PersonChats,
    isInvite: Boolean,
): HierarchicalKeyboardActionProvider {
    val ownHandler = remember(viewModel, person, isInvite) {
        val room = person.latest.key
        viewModel.getKeyboardActionProviderForRoom(room.sessionId, room.roomId, isInvite, person)
    }
    return ownHandler.hierarchicalKeyboardActionProvider()
}

internal fun deriveCanonicalSpaceAvatar(
    canonicalSpaceParent: String?,
    lookup: (String) -> Pair<String?, String?>?,
): String? {
    var current = canonicalSpaceParent
    val visited = hashSetOf<String>()
    while (current != null && visited.add(current)) {
        val (avatarUrl, nextParent) = lookup(current) ?: return null
        if (avatarUrl != null) return avatarUrl
        current = nextParent
    }
    return null
}

private fun Map<ScopedRoomKey, RoomSummary>.deriveCanonicalSpaceAvatarRecursive(
    sessionId: SessionId,
    canonicalSpaceParent: String?,
): String? = deriveCanonicalSpaceAvatar(canonicalSpaceParent) { spaceId ->
    get(ScopedRoomKey(sessionId, RoomId(spaceId)))?.info?.let { it.avatarUrl to it.canonicalSpaceParent }
}
