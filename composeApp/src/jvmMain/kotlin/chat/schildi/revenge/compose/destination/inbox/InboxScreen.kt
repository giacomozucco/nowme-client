package chat.schildi.revenge.compose.destination.inbox

import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.compose.components.TriageFeedback
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.derivedStateOf
import shire.res.generated.resources.action_jump_to_latest
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.LocalDestinationState
import shire.res.generated.resources.create_room
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import chat.schildi.revenge.UiState
import chat.schildi.revenge.model.InboxDisplay
import chat.schildi.revenge.model.inboxDisplay
import kotlinx.coroutines.delay
import shire.res.generated.resources.inbox_still_loading
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.preferences.value
import chat.schildi.revenge.Destination
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.actions.LocalKeyboardActionProvider
import chat.schildi.revenge.actions.LocalListActionProvider
import chat.schildi.revenge.actions.hierarchicalKeyboardActionProvider
import chat.schildi.revenge.compose.components.DiagnosticsRow
import chat.schildi.revenge.compose.components.EmptyListScreen
import chat.schildi.revenge.compose.components.rememberLazyListStateKeyed
import chat.schildi.revenge.compose.focus.FocusContainer
import chat.schildi.revenge.compose.search.LocalSearchProvider
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.actions.InteractionAction
import chat.schildi.revenge.actions.actionProvider
import chat.schildi.revenge.actions.rememberListActions
import chat.schildi.revenge.compose.destination.split.requireSinglePaneLayout
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.config.keybindings.DestinationEnum
import chat.schildi.revenge.model.chatToOpen
import chat.schildi.revenge.model.newestDraft
import chat.schildi.revenge.model.DraftRepo
import chat.schildi.revenge.model.InboxViewModel
import chat.schildi.revenge.model.IncomingShare
import chat.schildi.revenge.model.spaces.PSEUDO_SPACE_ID_NO_FILTER
import chat.schildi.revenge.model.spaces.SpaceListDataSource
import chat.schildi.revenge.model.spaces.filterByVisible
import chat.schildi.revenge.model.spaces.resolveSelection
import chat.schildi.revenge.publishTitle
import chat.schildi.revenge.viewModelKey
import chat.schildi.theme.scExposures
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_account_management
import shire.res.generated.resources.empty_screen_placeholder_inbox
import shire.res.generated.resources.empty_screen_placeholder_space

@OptIn(FlowPreview::class)
@Composable
fun InboxScreen(
    destination: Destination.Inbox,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
) {
    if (requireSinglePaneLayout(DestinationEnum.InboxConversationSplit, ScPrefs.PREFER_DUAL_PANE_INBOX) { inbox ->
        Destination.InboxConversationMultiPane(
            inbox = inbox,
        )
    }) {
        return
    }

    val viewModel: InboxViewModel = viewModel(
        key = viewModelKey(destination),
        factory = viewModelFactory { initializer { InboxViewModel() } }
    )
    publishTitle(viewModel)

    // Filters that should reset list state
    // NowMe: make the destination searchable for external shares too.
    val shareHandler = LocalKeyboardActionHandler.current
    val pendingShare = IncomingShare.share.collectAsState().value
    LaunchedEffect(pendingShare) {
        if (pendingShare != null) {
            shareHandler.onSearchType("", viewModel, null)
            androidx.compose.runtime.withFrameNanos { }
            shareHandler.focusByRole(chat.schildi.revenge.actions.FocusRole.SEARCH_BAR)
        }
    }
    val searchQuery = shareHandler.searchQueryForDestination(viewModel)
    val accounts = viewModel.accounts.collectAsState().value
    val accountsSorted = viewModel.accountsSorted.collectAsState().value
    val selectorAccounts = accountsSorted?.takeIf { it.size > 1 || it.singleOrNull()?.hasSyncProblem() == true }
    val accountUnreadCounts = viewModel.accountUnreadCounts.collectAsState().value
    val spaceSelection = viewModel.spaceSelection.collectAsState().value
    val spaces = viewModel.spaces.collectAsState().value?.filterByVisible(
        spaceSelection,
        ScPrefs.PSEUDO_SPACE_HIDE_EMPTY_UNREAD.value(),
    )
    val selectedSpace = if (searchQuery.isNullOrBlank()) {
        spaces?.resolveSelection(spaceSelection, followWildcards = true)
    } else {
        // Search ignores spaces
        null
    }

    val reverseInbox = ScPrefs.REVERSE_INBOX.value()
    val reverse = reverseInbox && searchQuery.isNullOrBlank()
    val listState = rememberLazyListStateKeyed(
        reverse,
        destination,
        searchQuery,
        selectedSpace?.selectionId,
    )

    val previews by DraftRepo.inboxDrafts.collectAsState(emptyMap())
    val drafts by DraftRepo.threadsWithDrafts.collectAsState(persistentMapOf())
    var aliasRoom by remember { mutableStateOf<ScopedRoomId?>(null) }
    aliasRoom?.let { AliasDialog(it) { aliasRoom = null } }
    var contact by remember { mutableStateOf<Pair<ScopedRoomId, Boolean>?>(null) }
    contact?.let { (source, separate) -> ContactMergeDialog(source, separate) { contact = null } }
    FocusContainer(
        LocalSearchProvider provides viewModel,
        LocalKeyboardActionProvider provides viewModel.hierarchicalKeyboardActionProvider(),
        LocalListActionProvider provides rememberListActions(listState),
        modifier = modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        ),
        role = FocusRole.DESTINATION_ROOT_CONTAINER,
    ) {
        BoxWithConstraints {
            val iconsOnly = maxWidth < Dimens.Inbox.avatar * 3
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                val preferredSessionId = accountsSorted?.singleOrNull { it.isCurrentlyVisible }?.sessionId
                val roomsState = viewModel.filteredRooms.collectAsState().value
                InboxTopNavigation(
                    view = viewModel.inboxView.collectAsState().value,
                    importantCount = roomsState?.importantCount,
                    onView = viewModel::selectView,
                    showCreateRoom = !reverseInbox,
                    spaces = spaces.orEmpty(),
                    selection = spaceSelection,
                    onSelect = viewModel::setSpaceSelection,
                    preferredSessionId = preferredSessionId,
                )
                // NowMe: a search also finds messages, unless the user is choosing where to share something
                val searching = !roomsState?.searchTerm.isNullOrBlank() && pendingShare == null
                val messageSearch = viewModel.messageSearch.collectAsState().value
                var allChats by remember(roomsState?.searchTerm) { mutableStateOf(false) }
                val foundRooms = roomsState?.rooms
                val rooms = if (searching && !iconsOnly && !allChats && foundRooms != null && foundRooms.size > SEARCH_CHATS) {
                    remember(foundRooms) { foundRooms.take(SEARCH_CHATS) }
                } else foundRooms
                val roomsByRoomId = viewModel.roomsByRoomId.collectAsState().value
                val dmsByHeroes = viewModel.dmsByHeroes.collectAsState().value
                val needsAccountDisambiguation = (accountsSorted?.count { it.isCurrentlyVisible } ?: 0) > 1

                val spaceSwipeState = rememberSpaceSwipeState()
                val spaceSelectionState = spaces.toSelectionState(spaceSelection)

                if (ScPrefs.SHOW_DEV_INFOS.value()) {
                    DiagnosticsRow(Modifier.fillMaxWidth())
                }

                // Observe which rooms are visible in the list so subscribe to room list updates
                LaunchedEffect(listState, rooms, selectorAccounts) {
                    snapshotFlow {
                        // Adjust for header account selector offset
                        val roomsOffset = if (!reverse && selectorAccounts != null) 1 else 0
                        listState.layoutInfo.visibleItemsInfo.map { it.index - roomsOffset }
                    }
                        .debounce(200)
                        .collect { indices ->
                            val visibleRooms = indices.mapNotNull { rooms?.getOrNull(it) }
                            viewModel.onVisibleRoomsChanged(visibleRooms.flatMap { it.chats })
                        }
                }
                if (reverse && !rooms.isNullOrEmpty()) {
                    if (selectorAccounts != null) {
                        AccountSelectorRow(
                            viewModel = viewModel,
                            accounts = selectorAccounts,
                            unreadCounts = accountUnreadCounts,
                            modifier = Modifier.padding(vertical = Dimens.listPadding),
                        )
                    }
                    val activity = remember(rooms) { rooms.associate { it.primary.key to it.latest.activityTime } }
                    var previous by remember(listState) { mutableStateOf(activity) }
                    val atBottom by remember(listState) { derivedStateOf { !listState.canScrollBackward } }
                    LaunchedEffect(listState, activity, atBottom) {
                        if (activity != previous) {
                            val updated = activity.any { (key, time) ->
                                time != null && time > (previous[key] ?: 0L)
                            }
                            previous = activity
                            if (updated && atBottom) listState.scrollToItem(0)
                        }
                    }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .spaceSwipe(
                            triageEnabled = ScPrefs.ASSISTANT_ROOM.value().isNotBlank() &&
                                viewModel.inboxView.collectAsState().value != chat.schildi.revenge.model.InboxView.Archived,
                            swipeState = spaceSwipeState,
                            selectionState = spaceSelectionState,
                        ) { space ->
                            viewModel.setSpaceSelection(
                                if (spaceSelection.isEmpty()) {
                                    listOf(space?.selectionId ?: PSEUDO_SPACE_ID_NO_FILTER)
                                } else {
                                    val parentId = spaceSelection.getOrNull(spaceSelection.size - 2)
                                    spaceSelection.take(spaceSelection.size - 1) +
                                            (space?.selectionId?.takeIf { it != parentId } ?: PSEUDO_SPACE_ID_NO_FILTER)
                                }
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TriageFeedback(false)
                    val display = inboxDisplay(
                        !rooms.isNullOrEmpty(),
                        UiState.initialClientRestoreComplete.collectAsState().value,
                        roomsState?.listsReady == true,
                    )
                    if (display != InboxDisplay.Content && !searching) {
                        val loading = display == InboxDisplay.Loading
                        var slow by remember(loading) { mutableStateOf(false) }
                        LaunchedEffect(loading) {
                            if (loading) {
                                delay(20_000)
                                slow = true
                            }
                        }
                        Column(contentModifier.fillMaxSize()) {
                            if (selectorAccounts != null) {
                                AccountSelectorRow(
                                    viewModel = viewModel,
                                    accounts = selectorAccounts,
                                    unreadCounts = accountUnreadCounts,
                                    modifier = Modifier.padding(vertical = Dimens.listPadding),
                                )
                            }
                            EmptyListScreen(
                                title = if (selectedSpace == null) {
                                    Res.string.empty_screen_placeholder_inbox.toStringHolder()
                                } else {
                                    Res.string.empty_screen_placeholder_space.toStringHolder()
                                },
                                icon = if (selectedSpace == null) {
                                    rememberVectorPainter(Icons.Default.Inbox)
                                } else {
                                    val pseudoSpaceIcon = (selectedSpace as? SpaceListDataSource.PseudoSpaceItem)
                                        ?.icon as? SpaceListDataSource.PseudoSpaceIconSource.Icon
                                    if (pseudoSpaceIcon != null) {
                                        rememberVectorPainter(pseudoSpaceIcon.icon)
                                    } else {
                                        rememberVectorPainter(Icons.Default.TravelExplore)
                                    }
                                },
                                renderedSearchTerm = roomsState?.searchTerm,
                                isLoading = loading,
                                loadingMessage = if (slow) stringResource(Res.string.inbox_still_loading) else null,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                if (accounts != null && accounts.isEmpty()) {
                                    Text(
                                        stringResource(Res.string.action_account_management),
                                        color = MaterialTheme.scExposures.accentColor,
                                        style = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier
                                            .padding(Dimens.listPadding)
                                            .keyFocusable(
                                                role = FocusRole.AUX_ITEM,
                                                actionProvider = actionProvider(
                                                    primaryAction = InteractionAction.Navigate {
                                                        Destination.AccountManagement()
                                                    }
                                                ),
                                            ),
                                    )
                                }
                            }
                        }
                    } else {
                        val incomingShareHeight = remember { mutableIntStateOf(0) }
                        val extraContentPadding = LocalDensity.current.run {
                            PaddingValues(
                                top = incomingShareHeight.intValue.toDp(),
                                bottom = if (reverseInbox) 88.dp else 0.dp,
                            )
                        }
                        LazyColumn(
                            modifier = contentModifier.fillMaxSize(),
                            state = listState,
                            reverseLayout = reverse,
                            contentPadding = WindowInsets.safeDrawing
                                .only(WindowInsetsSides.Bottom)
                                .asPaddingValues() + extraContentPadding
                        ) {
                            if (!reverse && selectorAccounts != null) {
                                item {
                                    AccountSelectorRow(
                                        viewModel = viewModel,
                                        accounts = selectorAccounts,
                                        unreadCounts = accountUnreadCounts,
                                        modifier = Modifier.padding(vertical = Dimens.listPadding),
                                    )
                                }
                            }
                            items(
                                rooms.orEmpty(),
                                key = { room ->
                                    Pair(room.primary.sessionId, room.primary.summary.roomId)
                                }
                            ) { person ->
                                val room = person.latest
                                val needsDisambiguation = needsAccountDisambiguation &&
                                        selectedSpace?.sessionIds.let { it == null || it.size > 1 } &&
                                        (
                                                room.summary.isInvite() ||
                                                        (roomsByRoomId[room.summary.roomId]?.size ?: 0) > 1 ||
                                                        room.summary.isDm && (dmsByHeroes[room.summary.info.heroes]?.size
                                                    ?: 0) > 1
                                                )
                                InboxRow(
                                    viewModel,
                                    person,
                                    openAlias = { aliasRoom = it },
                                    openContact = { source, separate -> contact = source to separate },
                                    user = remember(accounts) { accounts?.get(room.sessionId)?.user },
                                    needsAccountDisambiguation = needsDisambiguation,
                                    openRoom = person.chatToOpen(roomsState?.matching) ?: room,
                                    drafts = person.chats.flatMap { drafts[it.key].orEmpty() },
                                    draftPreview = person.newestDraft(previews),
                                    iconsOnly = iconsOnly,
                                )
                            }
                            if (searching && !iconsOnly) messageResults(
                                state = messageSearch,
                                chats = rooms.orEmpty().size,
                                hiddenChats = foundRooms.orEmpty().size - rooms.orEmpty().size,
                                showAllChats = { allChats = true },
                                loadMore = viewModel::loadMoreMessages,
                            )
                        }

                        val incomingShare = pendingShare
                        if (incomingShare != null) {
                            Box(
                                Modifier.fillMaxWidth().align(Alignment.TopCenter),
                                contentAlignment = Alignment.Center,
                            ) {
                                IncomingShareNoticeCard(
                                    share = incomingShare,
                                    modifier = Modifier
                                        .onGloballyPositioned {
                                            incomingShareHeight.intValue = it.size.height
                                        }
                                        .padding(
                                            horizontal = Dimens.windowPadding,
                                            vertical = Dimens.listPadding,
                                        ),
                                )
                            }
                        } else {
                            SideEffect {
                                incomingShareHeight.intValue = 0
                            }
                        }
                    }

                    if (reverseInbox) {
                        val navigator = LocalDestinationState.current
                        val showJump by remember(listState) {
                            derivedStateOf {
                                listState.canScrollBackward
                            }
                        }
                        Column(
                            modifier = Modifier.align(Alignment.BottomEnd)
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (reverse && !rooms.isNullOrEmpty() && showJump) {
                                val scope = rememberCoroutineScope()
                                FloatingActionButton(
                                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                                ) {
                                    Icon(Icons.Default.KeyboardArrowDown, stringResource(Res.string.action_jump_to_latest))
                                }
                            }
                            FloatingActionButton(
                                onClick = { navigator?.navigate(Destination.CreateRoom(preferredSessionId)) },
                            ) {
                                Icon(Icons.Default.Add, stringResource(Res.string.create_room))
                            }
                        }
                    }

                    SpaceSwipeIndicatorOverlay(
                        swipeState = spaceSwipeState,
                        selectionState = spaceSelectionState,
                    )
                }

            }
        }
    }
}
