package chat.schildi.revenge.compose.destination.conversation

import chat.schildi.revenge.compose.destination.inbox.currentChatAlias
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import chat.schildi.revenge.compose.components.importanceEntry
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.MergedChats
import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.model.groupByPerson
import chat.schildi.revenge.model.mergeable
import chat.schildi.revenge.compose.destination.inbox.ContactMergeDialog
import chat.schildi.revenge.compose.destination.inbox.contactEntry
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PestControlRodent
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import kotlinx.collections.immutable.toPersistentList
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.dp
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.Destination
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.LocalDestinationState
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.InteractionAction
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.actions.actionProvider
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.components.ContextMenuActionEntry
import chat.schildi.revenge.compose.components.ContextMenuDecoration
import chat.schildi.revenge.compose.components.ContextMenuSubmenuEntry
import chat.schildi.revenge.compose.components.TopNavigation
import chat.schildi.revenge.compose.components.TopNavigationCloseOrNavigateToInboxIcon
import chat.schildi.revenge.compose.components.TopNavigationIcon
import chat.schildi.revenge.compose.components.TopNavigationSearchOrTitle
import chat.schildi.revenge.compose.components.TopNavigationTitle
import chat.schildi.revenge.compose.components.WithContextMenu
import chat.schildi.revenge.compose.destination.split.LocalMultiPaneMeta
import chat.schildi.revenge.compose.focus.LocalFocusParent
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.compose.focus.rememberFocusId
import chat.schildi.revenge.config.keybindings.Action
import chat.schildi.revenge.config.keybindings.DestinationEnum
import chat.schildi.revenge.model.conversation.RoomPreviewViewModel
import chat.schildi.revenge.preferences.isEnabled
import chat.schildi.revenge.preferences.value
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.painterResource
import io.element.android.libraries.matrix.api.sync.SyncState
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.chat_offline
import shire.res.generated.resources.chat_syncing
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_back
import shire.res.generated.resources.action_close_unread
import shire.res.generated.resources.action_show_room_members
import shire.res.generated.resources.dev_tools_title
import shire.res.generated.resources.keep_24px
import shire.res.generated.resources.pinned_messages
import shire.res.generated.resources.pref_always_show_sdk_unread_line_title_short
import shire.res.generated.resources.pref_hide_media_always_short
import shire.res.generated.resources.pref_hide_media_never_short
import shire.res.generated.resources.pref_hide_media_public_short
import shire.res.generated.resources.pref_hide_media_title
import shire.res.generated.resources.pref_show_dev_infos_title_short
import shire.res.generated.resources.pref_threaded_replies_in_main_timeline_title_short
import shire.res.generated.resources.pref_view_hidden_events_title_short
import shire.res.generated.resources.pref_view_redactions_title_short
import shire.res.generated.resources.inbox_important
import shire.res.generated.resources.room_details_title
import shire.res.generated.resources.thread
import shire.res.generated.resources.thread_in

@Composable
fun ConversationTopNavigation(
    viewModel: RoomPreviewViewModel,
    hasTimeline: Boolean,
    compact: Boolean,
    syncState: SyncState? = null,
    loading: Boolean = false,
) {
    val roomInfo = viewModel.roomInfo.collectAsState().value
    val roomName = currentChatAlias(viewModel.sessionId, viewModel.roomInfo) ?: roomInfo?.name
    val title = if (LocalThreadId.current != null) {
        roomName?.let {
            stringResource(Res.string.thread_in, it)
        } ?: stringResource(Res.string.thread)
    } else {
        roomName ?: ""
    }
    val avatar = roomInfo?.avatarUrl?.let { MediaSource(it) }
        ?: roomInfo?.takeIf { it.isDirect }?.heroes?.singleOrNull()?.avatarUrl?.let(::MediaSource)
    val keyHandler = LocalKeyboardActionHandler.current
    val focusParent = LocalFocusParent.current
    val destinationState = LocalDestinationState.current
    TopNavigation {
        // In a collapsed split the conversation is the only rendered child (index 0).
        val inboxVisible = generateSequence(LocalMultiPaneMeta.current) { it.parentMeta }.any {
            it.parent == DestinationEnum.InboxConversationSplit && it.childIndex == 1
        }
        if (!inboxVisible) {
            ConversationBackButton()
        }
        // Running is the normal steady state of an active sync: show the icon only while loading or when sync is down.
        val offline = syncState == SyncState.Offline || syncState == SyncState.Error || syncState == SyncState.Terminated
        if (offline || loading) {
            Icon(
                imageVector = if (offline) Icons.Default.CloudOff else Icons.Default.Sync,
                contentDescription = stringResource(if (offline) Res.string.chat_offline else Res.string.chat_syncing),
                modifier = Modifier.padding(horizontal = 4.dp).size(16.dp),
            )
        }
        when (viewModel.timelineParams) {
            is CreateTimelineParams.Threaded -> TopNavigationSearchOrTitle(stringResource(Res.string.thread))
            is CreateTimelineParams.PinnedOnly -> TopNavigationSearchOrTitle(stringResource(Res.string.pinned_messages))
            else -> {
                if (avatar != null) {
                    AvatarImage(
                        source = avatar,
                        size = Dimens.topAppBarIconSize,
                        displayName = title,
                        modifier = Modifier.padding(
                            start = Dimens.windowPadding,
                            top = Dimens.listPadding,
                            bottom = Dimens.listPadding,
                        ),
                    )
                }
                if (hasTimeline) {
                    TopNavigationSearchOrTitle(title) {
                        destinationState?.navigate(Destination.RoomDetails(viewModel.sessionId, viewModel.roomId))
                    }
                } else {
                    TopNavigationTitle(title) {
                        destinationState?.navigate(Destination.RoomDetails(viewModel.sessionId, viewModel.roomId))
                    }
                }
                if (focusParent != null) {
                    // In compact mode, hide what can be reached via room click or room details anyway
                    if (!compact) {
                        TopNavigationIcon(
                            Icons.Default.Info,
                            stringResource(Res.string.room_details_title),
                        ) {
                            destinationState?.navigate(Destination.RoomDetails(viewModel.sessionId, viewModel.roomId))
                        }
                        TopNavigationIcon(
                            Icons.Default.Group,
                            stringResource(Res.string.action_show_room_members),
                        ) {
                            destinationState?.navigate(Destination.RoomMembers(viewModel.sessionId, viewModel.roomId))
                        }
                    }
                    if (ScPrefs.DEV_QUICK_OPTIONS.value()) {
                        val focusId = rememberFocusId()
                        val mediaPolicyValue = ScPrefs.HIDE_MEDIA.value()
                        WithContextMenu(
                            focusId = focusId,
                            entries = persistentListOf(
                                ContextMenuActionEntry(
                                    Res.string.pref_view_redactions_title_short.toStringHolder(),
                                    null,
                                    Action.Global.ToggleSetting,
                                    persistentListOf(
                                        ScPrefs.VIEW_REDACTIONS.sKey,
                                    ),
                                    keyboardShortcut = Key.R,
                                    decoration = ContextMenuDecoration.Toggle(ScPrefs.VIEW_REDACTIONS.value()),
                                    enabled = ScPrefs.VIEW_REDACTIONS.isEnabled(),
                                ),
                                ContextMenuActionEntry(
                                    Res.string.pref_view_hidden_events_title_short.toStringHolder(),
                                    null,
                                    Action.Global.ToggleSetting,
                                    persistentListOf(
                                        ScPrefs.VIEW_HIDDEN_EVENTS.sKey,
                                    ),
                                    keyboardShortcut = Key.H,
                                    decoration = ContextMenuDecoration.Toggle(ScPrefs.VIEW_HIDDEN_EVENTS.value()),
                                    enabled = ScPrefs.VIEW_HIDDEN_EVENTS.isEnabled(),
                                ),
                                ContextMenuActionEntry(
                                    Res.string.pref_threaded_replies_in_main_timeline_title_short.toStringHolder(),
                                    null,
                                    Action.Global.ToggleSetting,
                                    persistentListOf(
                                        ScPrefs.THREAD_REPLIES_IN_MAIN_TIMELINE.sKey,
                                    ),
                                    keyboardShortcut = Key.T,
                                    decoration = ContextMenuDecoration.Toggle(ScPrefs.THREAD_REPLIES_IN_MAIN_TIMELINE.value()),
                                    enabled = ScPrefs.THREAD_REPLIES_IN_MAIN_TIMELINE.isEnabled(),
                                ),
                                ContextMenuActionEntry(
                                    Res.string.pref_show_dev_infos_title_short.toStringHolder(),
                                    null,
                                    Action.Global.ToggleSetting,
                                    persistentListOf(
                                        ScPrefs.SHOW_DEV_INFOS.sKey,
                                    ),
                                    keyboardShortcut = Key.I,
                                    decoration = ContextMenuDecoration.Toggle(ScPrefs.SHOW_DEV_INFOS.value()),
                                    enabled = ScPrefs.SHOW_DEV_INFOS.isEnabled(),
                                ),
                                ContextMenuActionEntry(
                                    Res.string.pref_always_show_sdk_unread_line_title_short.toStringHolder(),
                                    null,
                                    Action.Global.ToggleSetting,
                                    persistentListOf(
                                        ScPrefs.ALWAYS_SHOW_SDK_UNREAD_LINE.sKey,
                                    ),
                                    keyboardShortcut = Key.R,
                                    decoration = ContextMenuDecoration.Toggle(ScPrefs.ALWAYS_SHOW_SDK_UNREAD_LINE.value()),
                                    enabled = ScPrefs.ALWAYS_SHOW_SDK_UNREAD_LINE.isEnabled(),
                                ),
                                ContextMenuSubmenuEntry(
                                    Res.string.pref_hide_media_title.toStringHolder(),
                                    null,
                                    rememberFocusId(),
                                    persistentListOf(
                                        ContextMenuActionEntry(
                                            Res.string.pref_hide_media_never_short.toStringHolder(),
                                            null,
                                            Action.Global.SetSetting,
                                            persistentListOf(
                                                ScPrefs.HIDE_MEDIA.sKey,
                                                ScPrefs.HideMediaMode.NEVER.name,
                                            ),
                                            keyboardShortcut = Key.N,
                                            decoration = ContextMenuDecoration.CheckMark.takeIf { mediaPolicyValue == ScPrefs.HideMediaMode.NEVER.name },
                                        ),
                                        ContextMenuActionEntry(
                                            Res.string.pref_hide_media_public_short.toStringHolder(),
                                            null,
                                            Action.Global.SetSetting,
                                            persistentListOf(
                                                ScPrefs.HIDE_MEDIA.sKey,
                                                ScPrefs.HideMediaMode.PUBLIC.name,
                                            ),
                                            keyboardShortcut = Key.P,
                                            decoration = ContextMenuDecoration.CheckMark.takeIf { mediaPolicyValue == ScPrefs.HideMediaMode.PUBLIC.name },
                                        ),
                                        ContextMenuActionEntry(
                                            Res.string.pref_hide_media_always_short.toStringHolder(),
                                            null,
                                            Action.Global.SetSetting,
                                            persistentListOf(
                                                ScPrefs.HIDE_MEDIA.sKey,
                                                ScPrefs.HideMediaMode.ALWAYS.name,
                                            ),
                                            keyboardShortcut = Key.A,
                                            decoration = ContextMenuDecoration.CheckMark.takeIf { mediaPolicyValue == ScPrefs.HideMediaMode.ALWAYS.name },
                                        ),
                                    ),
                                    decoration = when (mediaPolicyValue) {
                                        ScPrefs.HideMediaMode.NEVER.name -> ContextMenuDecoration.Custom(Icons.Default.Close)
                                        ScPrefs.HideMediaMode.PUBLIC.name -> ContextMenuDecoration.Custom(Icons.Default.Public)
                                        ScPrefs.HideMediaMode.ALWAYS.name -> ContextMenuDecoration.Custom(Icons.Default.Check)
                                        else -> null
                                    }
                                ),
                                ContextMenuActionEntry(
                                    Res.string.dev_tools_title.toStringHolder(),
                                    null,
                                    Action.Navigation.NavigateAuto,
                                    persistentListOf(
                                        DestinationEnum.RoomDevTools.destName,
                                        viewModel.sessionId.value,
                                        viewModel.roomId.value,
                                    ),
                                    keyboardShortcut = Key.D,
                                ),
                            ),
                        ) { openContextMenu ->
                            TopNavigationIcon(
                                Icons.Default.PestControlRodent,
                                stringResource(Res.string.dev_tools_title),
                                modifier = Modifier.keyFocusable(
                                    FocusRole.SHADOW_ITEM,
                                    id = focusId,
                                    actionProvider = actionProvider(
                                        primaryAction = openContextMenu,
                                    ),
                                    addClickListener = false,
                                ),
                            ) {
                                openContextMenu ?: return@TopNavigationIcon
                                keyHandler.executeAction(openContextMenu, destinationState)
                            }
                        }
                    }
                    if (hasTimeline) {
                        val rooms = RevengeRoomListDataSource.allRooms.collectAsState(emptyList()).value
                        val people = MergedChats.state.collectAsState().value
                        val person = remember(rooms, people, viewModel) {
                            rooms.groupByPerson(people).firstOrNull { person ->
                                person.chats.any { it.sessionId == viewModel.sessionId && it.summary.roomId == viewModel.roomId }
                            }
                        }
                        val room = person?.chats?.first { it.summary.roomId == viewModel.roomId }
                        var contact by remember { mutableStateOf<Pair<ScopedRoomId, Boolean>?>(null) }
                        contact?.let { (source, separate) -> ContactMergeDialog(source, separate) { contact = null } }
                        if (room != null) {
                            val focusId = rememberFocusId()
                            WithContextMenu(
                                focusId = focusId,
                                entries = listOfNotNull(
                                    room.importanceEntry(conversation = true, chats = person.chats),
                                    if (room.mergeable) contactEntry(person.primary.key, false) { id, separate -> contact = id to separate } else null,
                                    if (person.isMerged) contactEntry(person.primary.key, true) { id, separate -> contact = id to separate } else null,
                                ).toPersistentList(),
                            ) { openContextMenu ->
                                TopNavigationIcon(
                                    Icons.Default.MoreVert,
                                    stringResource(Res.string.inbox_important),
                                    modifier = Modifier.keyFocusable(
                                        FocusRole.SHADOW_ITEM,
                                        id = focusId,
                                        actionProvider = actionProvider(primaryAction = openContextMenu),
                                        addClickListener = false,
                                    ),
                                ) {
                                    openContextMenu ?: return@TopNavigationIcon
                                    keyHandler.executeAction(openContextMenu, destinationState)
                                }
                            }
                        }
                        if (!roomInfo?.pinnedEventIds.isNullOrEmpty()) {
                            TopNavigationIcon(
                                painterResource(Res.drawable.keep_24px),
                                stringResource(Res.string.pinned_messages),
                            ) {
                                destinationState?.navigate(Destination.Conversation(viewModel.sessionId, viewModel.roomId, CreateTimelineParams.PinnedOnly))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationBackButton() {
    val destinationState = LocalDestinationState.current
    val keyHandler = LocalKeyboardActionHandler.current
    val canBypassMarkReadOnClose = ScPrefs.AUTO_MARK_AS_READ_TRIGGER.value() == ScPrefs.AutoMarkAsReadTrigger.ROOM_CLOSE.name
    if (canBypassMarkReadOnClose) {
        val directLongpressAction = ScPrefs.LONGPRESS_CLOSE_TO_UNREAD.value()
        val focusId = rememberFocusId()
        WithContextMenu(
            focusId = focusId,
            entries = persistentListOf(
                ContextMenuActionEntry(
                    Res.string.action_back.toStringHolder(),
                    null,
                    Action.Navigation.CloseDestination,
                    keyboardShortcut = Key.C,
                ),
                ContextMenuActionEntry(
                    Res.string.action_close_unread.toStringHolder(),
                    null,
                    Action.Conversation.CloseConversationBypassingReadTracking,
                    keyboardShortcut = Key.U,
                ),
            ),
        ) { openContextMenu ->
            // Cannot use TopNavigationIcon / IconButton for longpress actions :/
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                stringResource(Res.string.action_back),
                modifier = Modifier.keyFocusable(
                    FocusRole.SHADOW_ITEM,
                    id = focusId,
                    actionProvider = actionProvider(
                        primaryAction = InteractionAction.Invoke {
                            destinationState?.closeScreen(keyHandler)
                            true
                        },
                        secondaryAction = if (directLongpressAction) {
                            InteractionAction.HandleAction(focusId, Action.Conversation.CloseConversationBypassingReadTracking)
                        } else {
                            openContextMenu
                        },
                    ),
                ).minimumInteractiveComponentSize().size(24.dp),
            )
        }
    } else {
        TopNavigationCloseOrNavigateToInboxIcon(showBackArrow = true)
    }
}
