package chat.schildi.revenge.compose.destination.conversation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.Anim
import chat.schildi.revenge.Destination
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.LocalDestinationState
import chat.schildi.revenge.LocalMatrixBodyDrawStyle
import chat.schildi.revenge.LocalMatrixBodyFormatter
import chat.schildi.revenge.NavigationPreference
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.HierarchicalKeyboardActionProvider
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.actions.LocalKeyboardActionProvider
import chat.schildi.revenge.actions.LocalListActionProvider
import chat.schildi.revenge.actions.LocalRoomContextSuggestionsProvider
import chat.schildi.revenge.actions.LocalUserIdSuggestionsProvider
import chat.schildi.revenge.actions.currentActionContext
import chat.schildi.revenge.actions.hierarchicalKeyboardActionProvider
import chat.schildi.revenge.actions.rememberListActions
import chat.schildi.revenge.compose.components.TriageFeedback
import chat.schildi.revenge.compose.components.rememberLazyListStateKeyed
import chat.schildi.revenge.compose.composer.ComposerRow
import chat.schildi.revenge.compose.destination.SplashScreenContent
import chat.schildi.revenge.compose.destination.conversation.event.EventHighlight
import chat.schildi.revenge.compose.destination.conversation.event.message.LocalLongMessageCollapseState
import chat.schildi.revenge.compose.destination.conversation.event.message.LongMessageCollapseState
import chat.schildi.revenge.compose.destination.conversation.event.message.LocalUrlPreviewStateProvider
import chat.schildi.revenge.compose.destination.conversation.event.message.rememberLongMessageCollapseState
import chat.schildi.revenge.compose.destination.conversation.virtual.PagingIndicator
import chat.schildi.revenge.compose.destination.split.requireSinglePaneLayout
import chat.schildi.revenge.compose.focus.FocusContainer
import chat.schildi.revenge.compose.focus.shouldAutoRequestFocus
import chat.schildi.revenge.compose.search.LocalSearchProvider
import chat.schildi.revenge.config.keybindings.Action
import chat.schildi.revenge.config.keybindings.DestinationEnum
import chat.schildi.revenge.matrixBodyDrawStyle
import chat.schildi.revenge.matrixBodyFormatter
import chat.schildi.revenge.compose.destination.conversation.event.LocalChatLinks
import chat.schildi.revenge.compose.destination.conversation.event.rememberChatLinks
import chat.schildi.revenge.model.CheckpointLoadState
import chat.schildi.revenge.model.DraftValue
import chat.schildi.revenge.model.LoadCheckPoint
import chat.schildi.revenge.model.LocalMediaPolicy
import chat.schildi.revenge.model.MergedChats
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.model.conversation.ConversationRooms
import chat.schildi.revenge.model.conversation.ConversationViewModel
import chat.schildi.revenge.model.conversation.EventJumpTarget
import chat.schildi.revenge.model.conversation.LocalEventActionViewModel
import chat.schildi.revenge.model.conversation.MergedTimeline
import chat.schildi.revenge.model.conversation.ScTimelineItem
import chat.schildi.revenge.model.conversation.TimelineCollapseEventInfo
import chat.schildi.revenge.model.conversation.composeIn
import chat.schildi.revenge.model.conversation.mergedTimeline
import chat.schildi.revenge.preferences.value
import chat.schildi.revenge.publishTitle
import chat.schildi.revenge.viewModelKey
import chat.schildi.theme.LocalMessageStyle
import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.core.EventId // NowMe
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.FailedToParseStateContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileChangeContent
import io.element.android.libraries.matrix.api.timeline.item.event.RoomMembershipContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemEventOrigin
import kotlin.math.absoluteValue
import kotlin.math.sign
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_jump_to_latest
import shire.res.generated.resources.action_jump_to_unread
import shire.res.generated.resources.merged_open
import shire.res.generated.resources.merged_selection

@Composable
fun ConversationScreen(
    destination: Destination.Conversation,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
) {
    if (!destination.preferDetailsPane && requireSinglePaneLayout(DestinationEnum.ConversationDetailsSplit, ScPrefs.PREFER_CONVERSATION_DETAILS_SPLIT) { conversation ->
            Destination.ConversationDetailsMultiPane(
                conversation = conversation,
            )
        }) {
        return
    }

    val scoped = ScopedRoomId(destination.sessionId, destination.roomId)
    val people = MergedChats.state.collectAsState().value[scoped.sessionId]
    if (people == null) {
        SplashScreenContent(contentModifier)
        return
    }
    val person = people.firstOrNull { scoped.roomId.value in it.rooms }
    val members = if (person == null || destination.timelineParams != null) emptyList() else {
        val available = key(scoped, person) {
            remember {
                RevengeRoomListDataSource.allRooms.map { summaries ->
                    person.roomIds.filter { id ->
                        summaries.any {
                            it.sessionId == scoped.sessionId && it.summary.roomId == id &&
                                    it.summary.info.currentUserMembership == CurrentUserMembership.JOINED
                        }
                    }
                }.distinctUntilChanged()
            }.collectAsState(null).value
        }
        if (available == null) {
            SplashScreenContent(contentModifier)
            return
        }
        available
    }
    key(destination) {
        val holderKey = viewModelKey(destination)
        if (members.size > 1 && scoped.roomId in members) {
            val holder = viewModel<ConversationRooms>(
                key = "merged/$holderKey",
                factory = viewModelFactory { initializer { ConversationRooms(scoped) } },
            )
            val rooms = members.map { id ->
                key(id) {
                    viewModel<ConversationViewModel>(
                        viewModelStoreOwner = holder.owner(id),
                        factory = ConversationViewModel.factory(scoped.sessionId, id, null, null, null, false),
                    )
                }
            }
            val navigation = LocalDestinationState.current
            var chosen by remember { mutableStateOf(scoped.roomId) }
            val merged = key(rooms) {
                remember(rooms) { mergedTimeline(rooms) }.collectAsState(null).value
            }
            val selectedId = chosen.takeIf { it in members } ?: scoped.roomId
            val selected = rooms.first { it.roomId == selectedId }
            if (chosen !in members) SideEffect { chosen = scoped.roomId }
            var savedDraft by remember(rooms) { mutableStateOf<ConversationViewModel?>(null) }
            val active by rememberUpdatedState(selected)
            rooms.forEach { room ->
                key(room) {
                    ForwardDialog(room)
                    DisposableEffect(room, rooms, navigation) {
                        room.selectNetwork = {
                            val allowed = (active === room || !active.recordingVoice.value) &&
                                    rooms.none { it !== room && (it.selectedMessages.value.isNotEmpty() || it.isSearchActive()) }
                            if (allowed) {
                                if (active !== room) {
                                    savedDraft = active.takeIf {
                                        (it.composerState.value as? DraftValue)?.let { draft ->
                                            draft.rawBody.isNotEmpty() || draft.inReplyTo != null ||
                                                    draft.editEventId != null || draft.attachment != null
                                        } == true
                                    }
                                }
                                chosen = room.roomId
                            }
                            allowed
                        }
                        room.openFocused = { id ->
                            navigation?.navigate(Destination.Conversation(room.sessionId, room.roomId, CreateTimelineParams.Focused(id)))
                        }
                        onDispose {
                            room.selectNetwork = null
                            room.openFocused = null
                        }
                    }
                    DisposableEffect(room) { onDispose { room.onUiDispose() } }
                }
            }
            val withDraft = rooms.filter { room ->
                (room.composerState.collectAsState().value as? DraftValue)?.let {
                    !it.isEmpty() || it.inReplyTo != null
                } == true
            }
            LaunchedEffect(selected, withDraft) {
                if (selected !in withDraft) savedDraft = withDraft.firstOrNull()
            }
            val composing = composeIn.collectAsState().value
            val recording = key(selected) { selected.recordingVoice.collectAsState().value }
            LaunchedEffect(composing, rooms, selected, recording) {
                val room = rooms.firstOrNull { it.roomId == composing?.roomId && it.sessionId == composing.sessionId } ?: return@LaunchedEffect
                if (composeIn.value != composing || (room !== selected && selected.recordingVoice.value)) return@LaunchedEffect
                rooms.filterNot { it === room }.forEach {
                    it.clearSelection()
                    it.onSearchCleared()
                }
                if (room.selectNetwork?.invoke() == true) composeIn.compareAndSet(composing, null)
            }
            val list = rememberLazyListState()
            val mergedCollapse = rememberLongMessageCollapseState(listState = list, reverseLayout = true)
            val preferUnread = destination.preferOpenAtUnread ?: ScPrefs.OPEN_AT_UNREAD.value()
            val unreadSeek = remember { mutableStateOf(if (preferUnread) UnreadSeek.Jump else UnreadSeek.Wait) }
            val search = key(selected) { !selected.timelineItemsState.collectAsState().value?.query.isNullOrBlank() }
            if (merged != null || search) {
                val selector: @Composable () -> Unit = { Networks(rooms, selected, savedDraft) { savedDraft = null } }
                key(selected) {
                    ConversationContent(destination, modifier, contentModifier, selected, rooms,
                        merged?.takeUnless { search }, list.takeUnless { search }, selector,
                        unreadSeek = unreadSeek,
                        mergedCollapseState = mergedCollapse.takeUnless { search })
                }
            } else SplashScreenContent(contentModifier, selected.loadState)
        } else {
            if (composeIn.collectAsState().value == scoped) {
                SideEffect { composeIn.compareAndSet(scoped, null) }
            }
            val viewModel: ConversationViewModel = viewModel(
                key = holderKey,
                factory = ConversationViewModel.factory(
                    destination.sessionId,
                    destination.roomId,
                    destination.timelineParams,
                    destination.alias,
                    destination.joinServerNames,
                    destination.preferOpenAtUnread,
                    destination.openedAtNanos,
                )
            )

            ForwardDialog(viewModel)
            DisposableEffect(viewModel) { onDispose { viewModel.onUiDispose() } }
            ConversationContent(destination, modifier, contentModifier, viewModel,
                showMergedLink = person != null && destination.timelineParams is CreateTimelineParams.Focused)
        }
    }
}

private enum class UnreadSeek { Wait, Jump, Done }

@Composable
private fun ConversationContent(
    destination: Destination.Conversation,
    modifier: Modifier,
    contentModifier: Modifier,
    viewModel: ConversationViewModel,
    rooms: List<ConversationViewModel> = emptyList(),
    merged: MergedTimeline? = null,
    mergedList: LazyListState? = null,
    selector: (@Composable () -> Unit)? = null,
    showMergedLink: Boolean = false,
    unreadSeek: MutableState<UnreadSeek>? = null,
    mergedCollapseState: LongMessageCollapseState? = null,
) {
    val keyHandler = LocalKeyboardActionHandler.current
    publishTitle(viewModel)

    BoxWithConstraints(
        modifier.fillMaxSize().let {
            if (viewModel.modeSupportsComposer) {
                it.safeDrawingPadding()
            } else {
                it.windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        TriageFeedback(true)
        val contentHeight = maxHeight
        val density = LocalDensity.current

        val batch = merged?.batch ?: viewModel.timelineItemsState.collectAsState().value
        val timelineItems = batch?.items
        val pendingUnread = viewModel.unreadOutsideBatch.collectAsState().value
        val debugLines = if (merged == null && ScPrefs.SHOW_DEV_INFOS.value()) {
            viewModel.debugLines.collectAsState().value
        } else {
            null
        }
        val resolvingOpening = viewModel.resolvingOpening.collectAsState().value
        val forwardPaginationStatus = viewModel.forwardPaginationStatus.collectAsState(null).value
        val backwardPaginationStatus = if (merged != null) merged.status else viewModel.backwardPaginationStatus.collectAsState(null).value
        val showBackwardPagingIndicator = backwardPaginationStatus?.hasMoreToLoad == true
        val showForwardPagingIndicator = forwardPaginationStatus?.hasMoreToLoad == true

        val roomInfo = viewModel.roomInfo.collectAsState().value
        val roomPreview = viewModel.roomPreview.collectAsState().value
        val loadState = viewModel.loadState.collectAsState().value
        val activeTimelineState = viewModel.activeTimelineState.collectAsState().value
        val isLive = activeTimelineState?.isLive != false

        // From room links we may not know if it's a space or other special type of room pre-join,
        // so allow re-navigating once we know
        if (destination.allowRoomTypeBasedReNavigation && roomInfo != null) {
            val destinationStateHolder = LocalDestinationState.current
            val isSpace = roomInfo.isSpace
            LaunchedEffect(isSpace, roomInfo.currentUserMembership) {
                if (isSpace && roomInfo.currentUserMembership == CurrentUserMembership.JOINED) {
                    destinationStateHolder?.navigate(
                        Destination.SpaceDiscovery(destination.sessionId, destination.roomId),
                        NavigationPreference.REPLACE,
                    )
                    return@LaunchedEffect
                }
            }
        }

        if (timelineItems == null) {
            val isRoomPreview = when {
                roomInfo != null -> roomInfo.currentUserMembership != CurrentUserMembership.JOINED
                roomPreview != null -> roomPreview.membership != CurrentUserMembership.JOINED
                loadState.any {
                    it.checkpoint is LoadCheckPoint.RoomPreview && it.state == CheckpointLoadState.FAILED
                } -> true
                else -> false
            }
            if (isRoomPreview) {
                RoomPreviewScreen(roomInfo, roomPreview, viewModel, Modifier.fillMaxSize(), contentModifier)
            } else {
                var showSplash by remember(destination) { mutableStateOf(false) }
                LaunchedEffect(destination) {
                    kotlinx.coroutines.delay(150)
                    showSplash = true
                }
                if (showSplash) SplashScreenContent(contentModifier, viewModel.loadState)
            }
            return@BoxWithConstraints
        }

        val actionContext = currentActionContext()
        var isDragging by remember { mutableStateOf(false) }
        val dragAlpha = animateFloatAsState(if (isDragging) Dimens.Editable.IN_PROGRESS_ALPHA else 1f)
        val fileDragTarget = remember {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) {
                    Logger.withTag("DnD").d { "Entered $event" }
                    isDragging = true
                }
                override fun onExited(event: DragAndDropEvent) {
                    Logger.withTag("DnD").d { "Exited $event" }
                    isDragging = false
                }
                override fun onDrop(event: DragAndDropEvent): Boolean {
                    isDragging = false
                    val files = event.droppedFiles()
                    return files.isNotEmpty() && viewModel.attachFiles(actionContext, files)
                }
            }
        }

        var initialListOffset by remember { mutableStateOf(Triple(0, 0, -1)) }
        var scrolledToEvent by remember { mutableStateOf<EventJumpTarget?>(null) }
        val targetEvent = viewModel.targetEvent.collectAsState().value
        var allowPaginateAfterInitialLoad by remember(targetEvent) {
            Logger.withTag("ConversationScreen").w("Loading for $targetEvent ($scrolledToEvent)")
            mutableStateOf(
                targetEvent == null ||
                        targetEvent == scrolledToEvent ||
                        (targetEvent as? EventJumpTarget.Index)?.index == 0
            )
        }
        SideEffect(targetEvent, timelineItems) {
            if (targetEvent == scrolledToEvent || timelineItems.isEmpty()) {
                return@SideEffect
            }
            if (targetEvent == null) {
                // Ignore / keep last
                return@SideEffect
            }
            val index = when(targetEvent) {
                is EventJumpTarget.Event -> timelineItems.indexOfFirst { item ->
                    (item.item as? MatrixTimelineItem.Event)?.eventId == targetEvent.eventId
                }.let {
                    if (it >= 0) {
                        // Reverse list not applied here yet
                        timelineItems.size - it - 1
                    } else {
                        null
                    }
                }
                is EventJumpTarget.Index -> targetEvent.index.takeIf {
                    forwardPaginationStatus?.hasMoreToLoad == false && it in 0..<timelineItems.size
                }
            }
            if (index == null) {
                Logger.withTag("ConversationScreen").w("Cannot find target event $targetEvent in ${timelineItems.size} items")
            } else {
                Logger.withTag("ConversationScreen").d("Targetting $index for $targetEvent")
                val offset = density.run { contentHeight.roundToPx() } / 2
                initialListOffset = Triple(index, -offset, targetEvent.renavigationCount)
                scrolledToEvent = targetEvent
            }
            allowPaginateAfterInitialLoad = true
        }

        SideEffect(initialListOffset) {
            Logger.withTag("ConversationScreen").w("Init list state for $initialListOffset")
        }
        val listState = mergedList ?: rememberLazyListStateKeyed(
            destination,
            initialListOffset,
            initialFirstVisibleItemIndex = initialListOffset.first,
            initialFirstVisibleItemScrollOffset = initialListOffset.second,
        )

        val seekingUnread = unreadSeek?.value == UnreadSeek.Jump
        if (merged != null) {
            val seek = checkNotNull(unreadSeek)
            DisposableEffect(viewModel, seek) {
                viewModel.jumpUnread = { seek.value = UnreadSeek.Jump }
                onDispose { viewModel.jumpUnread = null }
            }
            var lastTarget by remember { mutableStateOf(targetEvent) }
            LaunchedEffect(targetEvent) {
                if (targetEvent is EventJumpTarget.Index && targetEvent != lastTarget) {
                    lastTarget = targetEvent
                    seek.value = UnreadSeek.Done
                    listState.scrollToItem(0)
                }
            }
            var positioning by remember { mutableStateOf(false) }
            LaunchedEffect(seek.value, merged.firstUnread, merged.missingUnread, merged.waitingForMarker, timelineItems) {
                if (seek.value == UnreadSeek.Done || merged.missingUnread) return@LaunchedEffect
                if (merged.waitingForMarker) {
                    // A chat that was never read has no marker at all: do not keep it unread forever.
                    kotlinx.coroutines.delay(3_000)
                    seek.value = UnreadSeek.Done
                    return@LaunchedEffect
                }
                merged.firstUnread?.let { first ->
                    val key = timelineItems[first].mergedKey()
                    if (seek.value == UnreadSeek.Jump) {
                        positioning = true
                        try {
                            listState.scrollToItem(timelineItems.lastIndex - first)
                        } finally {
                            positioning = false
                        }
                    }
                    snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == key } }.first { it }
                }
                seek.value = UnreadSeek.Done
            }
            LaunchedEffect(listState) {
                snapshotFlow { listState.isScrollInProgress && !positioning }.collect {
                    if (it) seek.value = UnreadSeek.Done
                }
            }
        }
        if (resolvingOpening || pendingUnread != null) {
            LaunchedEffect(listState) {
                snapshotFlow { listState.isScrollInProgress }.first { it }
                viewModel.cancelInitialJump()
            }
        }

        TimelinePaginationEffect(
            listState = listState,
            timeline = if (merged == null) activeTimelineState?.preferredTimeline else merged.limiter?.activeTimelineState?.value?.preferredTimeline,
            itemCount = if (seekingUnread && merged?.missingUnread == true) 0 else timelineItems.size,
            enabled = allowPaginateAfterInitialLoad || timelineItems.isEmpty(),
            direction = Timeline.PaginationDirection.BACKWARDS,
            status = backwardPaginationStatus,
            progress = merged?.boundary,
            paginate = { (merged?.limiter ?: viewModel).paginateBackward() },
        )
        TimelinePaginationEffect(
            listState = listState,
            timeline = activeTimelineState?.preferredTimeline,
            itemCount = timelineItems.size,
            enabled = merged == null && (allowPaginateAfterInitialLoad || timelineItems.isEmpty()),
            direction = Timeline.PaginationDirection.FORWARDS,
            status = forwardPaginationStatus,
            paginate = viewModel::paginateForward,
        )

        // Provider will be null if not allowed via settings
        val urlPreviewProvider = viewModel.urlPreviewStateProvider.collectAsState().value
        // Prefetch url preview metadata a window ahead of the visible items so we can avoid some visual jumps
        if (merged == null && urlPreviewProvider != null) {
            LaunchedEffect(listState, urlPreviewProvider, timelineItems) {
                snapshotFlow {
                    listState.layoutInfo.visibleItemsInfo
                        .map { it.index }
                        .takeIf { it.isNotEmpty() }
                        ?.let { it.min() to it.max() }
                }.collect { visibleRange ->
                    visibleRange?.let { (lo, hi) ->
                        viewModel.prefetchUrlPreviews(lo, hi)
                    }
                }
            }
        }

        val isReadMarkerVisible = remember { mutableStateOf(false) }
        val isBottomVisible = remember { mutableStateOf(true) }

        val baseStyle = LocalMessageStyle.current
        val messageStyle = baseStyle.let {
            if (roomInfo?.isDirect == true) {
                it.maybeHideIncomingSender(
                    maxWidth,
                    isUniqueSender = roomInfo.joinedMembersCount == 2L,
                )
            } else {
                it
            }
        }

        val currentThreadId = viewModel.threadId.collectAsState().value
        val collapseState = mergedCollapseState ?: rememberLongMessageCollapseState(
            focusedEventId = currentThreadId?.let { EventId(it.value) },
            initialJumpTargetId = (destination.timelineParams as? CreateTimelineParams.Focused)?.focusedEventId,
            listState = listState,
            reverseLayout = true,
        )
        val selected = viewModel.selectedMessages.collectAsState().value
        if (collapseState.settingEnabled) {
            collapseState.searchActive = !batch?.query.isNullOrBlank()
            val editEventId = (viewModel.composerState.collectAsState().value as? DraftValue)?.editEventId
            collapseState.editingEventId = (editEventId as? EventOrTransactionId.Event)?.eventId?.value
            LaunchedEffect(selected) {
                collapseState.selectedEventIds = selected.keys.mapTo(HashSet()) { it.value }
            }
            LaunchedEffect(targetEvent) {
                if (targetEvent is EventJumpTarget.Event) {
                    collapseState.onJumpToEvent(targetEvent.eventId.value)
                }
            }
        }

        val parentActions = LocalKeyboardActionProvider.current
        val listAction = rememberListActions(listState, isReverseList = true)
        val chatLinks = rememberChatLinks(viewModel.sessionId)
        FocusContainer(
            LocalThreadId provides currentThreadId,
            LocalSearchProvider provides viewModel,
            LocalEventActionViewModel provides viewModel,
            LocalKeyboardActionProvider provides
                    viewModel.actionProvider.hierarchicalKeyboardActionProvider(),
            LocalUrlPreviewStateProvider provides urlPreviewProvider,
            LocalUserIdSuggestionsProvider provides viewModel,
            LocalRoomContextSuggestionsProvider provides viewModel.roomContextSuggestionsProvider,
            LocalListActionProvider provides listAction,
            LocalChatLinks provides chatLinks,
            LocalMatrixBodyFormatter provides matrixBodyFormatter(onChatLink = chatLinks),
            LocalMatrixBodyDrawStyle provides matrixBodyDrawStyle(),
            LocalMediaPolicy provides viewModel.mediaPolicy.collectAsState().value,
            LocalMessageStyle provides messageStyle,
            LocalLongMessageCollapseState provides collapseState.takeIf { it.settingEnabled },
            role = FocusRole.DESTINATION_ROOT_CONTAINER,
            modifier = Modifier.fillMaxSize(),
        ) {
            val roomMembersById = viewModel.roomMembersById.collectAsState()
            val highlightedJumpTargetEventId = (targetEvent as? EventJumpTarget.Event)?.let {
                if (it.highlight) {
                    it.eventId
                } else {
                    null
                }
            }
            Column(contentModifier
                .fillMaxSize()
                .alpha(dragAlpha.value)
                .dragAndDropTarget(
                    shouldStartDragAndDrop = { event ->
                        event.hasDroppedFiles()
                    },
                    target = fileDragTarget,
                ),
            ) {
                if (showMergedLink) {
                    val navigation = LocalDestinationState.current
                    TextButton(onClick = { navigation?.navigate(destination.copy(timelineParams = null)) }) {
                        Text(stringResource(Res.string.merged_open))
                    }
                }
                if (selected.isNotEmpty()) {
                    MessageSelectionBar(viewModel, selected.values)
                    if (merged != null) Text(stringResource(Res.string.merged_selection))
                } else ConversationTopNavigation(
                    viewModel,
                    hasTimeline = true,
                    syncState = viewModel.syncState.collectAsState(null).value,
                    loading = timelineItems.isEmpty() && (resolvingOpening || forwardPaginationStatus?.isPaginating == true ||
                        backwardPaginationStatus?.isPaginating == true),
                    compact = this@BoxWithConstraints.maxWidth < Dimens.compactActionBarThreshold,
                )

                ConversationTopDebugHeader(viewModel, Modifier.fillMaxWidth())

                // Box for list + floating header overlay
                Box(
                    Modifier.fillMaxWidth().weight(1f),
                ) {
                    // Reverse layout helps with stick-to-bottom while paging backwards or receiving messages
                    val renderedItems = checkNotNull(batch?.reversed)

                    var measured by remember(destination) { mutableStateOf(false) }
                    if (!measured) {
                        LaunchedEffect(listState, renderedItems) {
                            snapshotFlow {
                                listState.layoutInfo.visibleItemsInfo.any {
                                    renderedItems.getOrNull(it.index)?.item is MatrixTimelineItem.Event
                                }
                            }.first { it }
                            measured = true
                            viewModel.firstVisibleEvent()
                        }
                    }

                    // Track whether we see bottom or latest read message for jump-to-message FABs
                    val fullyReadEvent = viewModel.cachedFullyRead.collectAsState().value
                    if (collapseState.settingEnabled && batch?.query.isNullOrBlank()) {
                        LaunchedEffect(
                            renderedItems,
                            isLive,
                            fullyReadEvent,
                            merged?.firstUnread,
                            merged?.waitingForMarker,
                            merged?.missingUnread,
                            merged?.unread,
                            roomInfo?.numUnreadMessages,
                        ) {
                            val reversedEvents = renderedItems.mapNotNull { row ->
                                val ev = (row.item as? MatrixTimelineItem.Event)?.event ?: return@mapNotNull null
                                val id = ev.eventId?.value ?: return@mapNotNull null
                                val isMessage = ev.content !is StateContent &&
                                    ev.content !is RoomMembershipContent &&
                                    ev.content !is ProfileChangeContent &&
                                    ev.content !is FailedToParseStateContent
                                TimelineCollapseEventInfo(
                                    eventId = id,
                                    timestamp = ev.timestamp,
                                    isLocal = ev.origin == TimelineItemEventOrigin.LOCAL,
                                    isSync = ev.origin == TimelineItemEventOrigin.SYNC,
                                    isPagination = ev.origin == TimelineItemEventOrigin.PAGINATION,
                                    isMessage = isMessage,
                                )
                            }
                            val mergedBoundaryPending = merged != null && (merged.waitingForMarker || merged.missingUnread)
                            val mergedFirstUnreadId = if (merged != null && !mergedBoundaryPending) {
                                merged.firstUnread?.let { idx ->
                                    (timelineItems.getOrNull(idx)?.item as? MatrixTimelineItem.Event)?.eventId?.value
                                }
                            } else {
                                null
                            }
                            val mergedFirstUnreadReversedIndex = mergedFirstUnreadId?.let { id ->
                                reversedEvents.indexOfFirst { it.eventId == id }.takeIf { it >= 0 }
                            }
                            val fullyReadIds = if (merged != null) {
                                emptySet()
                            } else {
                                setOfNotNull(
                                    fullyReadEvent?.readMarker?.value,
                                    fullyReadEvent?.renderedEvent?.value,
                                )
                            }
                            val hasUnread = if (merged != null) {
                                merged.unread > 0L || mergedBoundaryPending
                            } else {
                                (roomInfo?.numUnreadMessages ?: 0L) > 0L
                            }
                            collapseState.updateTimeline(
                                reversedEvents = reversedEvents,
                                isLive = isLive,
                                fullyReadMarkerIds = fullyReadIds,
                                mergedFirstUnreadReversedIndex = mergedFirstUnreadReversedIndex,
                                hasUnreadMessages = hasUnread,
                            )
                        }
                    }
                    LaunchedEffect(listState, fullyReadEvent, renderedItems, isLive) {
                        val latestIndex = renderedItems.indexOfFirst { it.item is MatrixTimelineItem.Event }
                        snapshotFlow {
                            val visible = listState.layoutInfo.visibleItemsInfo
                            val bottom = isLive && (latestIndex < 0 || visible.isEmpty() ||
                                    visible.any { it.index == latestIndex } || !listState.canScrollBackward)
                            // No read marker known counts as "visible" since we cannot jump to it anyway
                            val readMarker = fullyReadEvent?.readMarker == null || visible.any {
                                fullyReadEvent.has((renderedItems.getOrNull(it.index)?.item as? MatrixTimelineItem.Event)?.eventId)
                            }
                            Pair(bottom, readMarker)
                        }.collect {
                            isBottomVisible.value = it.first
                            isReadMarkerVisible.value = it.second
                        }
                    }

                    val shouldTrackLatestRead = when (viewModel.timelineParams) {
                        null,
                        is CreateTimelineParams.Focused,
                        is CreateTimelineParams.Threaded -> true
                        else -> false
                    }
                    if (merged != null) {
                        val track = ScPrefs.AUTO_MARK_AS_READ_TRIGGER.value() != ScPrefs.AutoMarkAsReadTrigger.NEVER.name &&
                                rooms.map { key(it) { it.resolvingOpening.collectAsState().value } }.none { it }
                        LaunchedEffect(listState, merged, track, unreadSeek?.value) {
                            snapshotFlow {
                                listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                                    val row = renderedItems.getOrNull(info.index) ?: return@mapNotNull null
                                    if (info.offset < 0 || info.offset >= listState.layoutInfo.viewportEndOffset ||
                                        row.sourceRoom == null || info.key != row.mergedKey()
                                    ) null else row
                                }
                            }.collect { visible ->
                                for (room in rooms) {
                                    val rows = visible.filter { it.sourceRoom == room.roomId }
                                    if (rows.isEmpty()) continue
                                    room.prefetchUrlPreviews(rows.minOf { it.sourceIndex }, rows.maxOf { it.sourceIndex })
                                    if (track && unreadSeek?.value == UnreadSeek.Done) {
                                        if (rows.any { room.cachedFullyRead.value?.has(it.olderInRoom?.eventId) == true }) {
                                            room.markUnreadLineSeen()
                                        }
                                        val seen = rows.minBy { it.sourceIndex }.item as MatrixTimelineItem.Event
                                        seen.eventId?.let { room.trackSeenMessage(it, room.timelineItemsState.value?.reversed.orEmpty()) }
                                    }
                                }
                            }
                        }
                    } else if (ScPrefs.AUTO_MARK_AS_READ_TRIGGER.value() != ScPrefs.AutoMarkAsReadTrigger.NEVER.name &&
                        shouldTrackLatestRead && !resolvingOpening && pendingUnread == null &&
                        allowPaginateAfterInitialLoad
                    ) {
                        LaunchedEffect(listState, renderedItems) {
                            snapshotFlow {
                                // NowMe: find the lowest eligible index without sorting on every scroll update.
                                var bestIndex = Int.MAX_VALUE
                                var seenId: EventId? = null
                                for (info in listState.layoutInfo.visibleItemsInfo) {
                                    if (info.offset < 0 || info.index >= bestIndex) continue
                                    val event = renderedItems.getOrNull(info.index)?.item as? MatrixTimelineItem.Event
                                    if (info.key != event?.eventId) continue
                                    seenId = event?.eventId ?: continue
                                    bestIndex = info.index
                                }
                                seenId
                            }.collect { eventId ->
                                if (eventId != null) {
                                    viewModel.trackSeenMessage(eventId, renderedItems)
                                }
                            }
                        }
                    }

                    LazyColumn(
                        Modifier.fillMaxSize(),
                        reverseLayout = true,
                        state = listState,
                        contentPadding = if (viewModel.modeSupportsComposer) {
                            PaddingValues()
                        } else {
                            WindowInsets.navigationBars
                                .only(WindowInsetsSides.Bottom)
                                .asPaddingValues()
                        }
                    ) {
                        itemsIndexed(
                            renderedItems,
                            key = { index, item ->
                                if (merged != null) item.mergedKey() else when (item.item) {
                                    is MatrixTimelineItem.Event -> item.item.eventId ?: item.item.transactionId ?: index
                                    MatrixTimelineItem.Other -> index
                                    is MatrixTimelineItem.Virtual -> item.item.uniqueId
                                }
                            },
                        ) { index, item ->
                            // Reversed list, let's not confuse us too much and still say "previous = older"
                            val next = renderedItems.getOrNull(index - 1)
                            val previous = renderedItems.getOrNull(index + 1)
                            val owner = if (item.sourceRoom == null) viewModel else rooms.first { it.roomId == item.sourceRoom }
                            val highlightedActionEventId = owner.highlightedActionEventId.collectAsState().value
                            val highlight = when {
                                item.item !is MatrixTimelineItem.Event -> EventHighlight.NONE
                                highlightedActionEventId is EventOrTransactionId.Event &&
                                        item.item.eventId == highlightedActionEventId.eventId -> EventHighlight.ACTION_TARGET

                                highlightedActionEventId is EventOrTransactionId.Transaction &&
                                        item.item.transactionId == highlightedActionEventId.id -> EventHighlight.ACTION_TARGET

                                highlightedJumpTargetEventId != null && item.item.eventId == highlightedJumpTargetEventId -> EventHighlight.JUMP_TARGET
                                else -> EventHighlight.NONE
                            }
                            // Reverse list causes reverses indices
                            val currentDebugLines = debugLines?.get(timelineItems.size - index - 1) ?: persistentListOf()
                            val render: @Composable () -> Unit = {
                                ConversationItemRow(
                                    viewModel = owner,
                                    item = item,
                                    next = next,
                                    previous = previous,
                                    mergedUnreadLine = merged?.let { it.firstUnread == timelineItems.lastIndex - index },
                                    previousEvent = if (merged != null) item.olderInRoom else getNextItem(
                                        index, renderedItems::getOrNull,
                                    ) { it.item is MatrixTimelineItem.Event }.first?.item as? MatrixTimelineItem.Event,
                                    roomMembersById = owner.roomMembersById.collectAsState().value,
                                    highlight = highlight,
                                    timestampSettings = owner.timestampSettings.collectAsState().value,
                                    showBackwardPagingIndicator = showBackwardPagingIndicator,
                                    showForwardPagingIndicator = showForwardPagingIndicator,
                                    debugSeparatorLines = currentDebugLines.toPersistentList(),
                                )
                            }
                            if (item.sourceRoom == null) {
                                render()
                                return@itemsIndexed
                            }
                            val info = owner.roomInfo.collectAsState().value
                            val style = if (info?.isDirect == true) baseStyle.maybeHideIncomingSender(
                                this@BoxWithConstraints.maxWidth, isUniqueSender = info.joinedMembersCount == 2L
                            ) else baseStyle
                            CompositionLocalProvider(
                                LocalThreadId provides owner.threadId.collectAsState().value,
                                LocalSearchProvider provides owner,
                                LocalEventActionViewModel provides owner,
                                LocalKeyboardActionProvider provides remember(owner, parentActions) {
                                    HierarchicalKeyboardActionProvider(owner.actionProvider, parentActions)
                                },
                                LocalUrlPreviewStateProvider provides owner.urlPreviewStateProvider.collectAsState().value,
                                LocalUserIdSuggestionsProvider provides owner,
                                LocalRoomContextSuggestionsProvider provides owner.roomContextSuggestionsProvider,
                                LocalMediaPolicy provides owner.mediaPolicy.collectAsState().value,
                                LocalMessageStyle provides style,
                            ) {
                                Row {
                                    NetworkIcon(owner)
                                    Box(Modifier.weight(1f)) { render() }
                                }
                            }
                        }
                        if (renderedItems.isEmpty() && showBackwardPagingIndicator) {
                            item {
                                PagingIndicator(Modifier.padding(vertical = Dimens.windowPadding))
                            }
                        }
                    }

                    if (ScPrefs.FLOATING_DATE.value()) {
                        FloatingDateHeader(listState, renderedItems)
                    }

                    // Jump-to-message FABs
                    val bottomItem = if (isLive) getNextItem(
                        0,
                        renderedItems::getOrNull,
                    ) {
                        it.item is MatrixTimelineItem.Event
                    }.first?.item as? MatrixTimelineItem.Event else null
                    val mergedUnread = merged?.unread ?: 0L
                    val showJumpToUnread = if (merged != null) {
                        (merged.firstUnread != null || merged.missingUnread) && !seekingUnread
                    } else when (viewModel.timelineParams) {
                        null,
                        is CreateTimelineParams.Focused -> fullyReadEvent != null &&
                                !isReadMarkerVisible.value &&
                                // Keep UI clean while at the bottom
                                !isBottomVisible.value &&
                                // If bottom-most message is already the latest read, then the jump-to-bottom button is enough for that
                                !fullyReadEvent.has(bottomItem?.eventId)
                        else -> false
                    }
                    val showJumpToBottom = !isBottomVisible.value
                    val bottomOverlay = if (viewModel.modeSupportsComposer) Modifier else {
                        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    }
                    Column(
                        modifier = Modifier.align(Alignment.BottomEnd).then(bottomOverlay).padding(Dimens.windowPadding),
                        verticalArrangement = Dimens.verticalArrangement,
                    ) {
                        val showUnreadFabForInput = !keyHandler.keyboardPrimaryWithoutSettingOverride.collectAsState().value
                        TimelineJumpFab(
                            Icons.Outlined.Visibility,
                            stringResource(Res.string.action_jump_to_unread),
                            action = Action.Conversation.JumpToFullyRead,
                            isVisible = pendingUnread != null || (showUnreadFabForInput && showJumpToUnread),
                        )
                        TimelineJumpFab(
                            Icons.Default.KeyboardArrowDown,
                            stringResource(Res.string.action_jump_to_latest),
                            action = Action.Conversation.JumpToBottom,
                            isVisible = showJumpToBottom,
                            unread = if (merged != null) mergedUnread else roomInfo?.numUnreadMessages ?: 0L,
                        )
                    }
                    rooms.ifEmpty { listOf(viewModel) }.forEach { room ->
                        key(room) { DeleteMessages(room, Modifier.align(Alignment.BottomCenter).then(bottomOverlay)) }
                    }
                }

                val identityStateViolations = viewModel.identityStateViolations.collectAsState(null).value ?: persistentListOf()
                IdentityStateChangesRow(
                    identityStateViolations,
                    roomMembersById.value,
                    acknowledge = { viewModel.acknowledgeIdentityStateChange(actionContext, it) },
                )

                RoomUpgradeRow(viewModel)

                chat.schildi.revenge.compose.composer.UnsentVoiceRows(viewModel)

                val shouldShowComposer = viewModel.shouldShowComposer.collectAsState().value
                val shouldAutoFocusComposer = FocusRole.MESSAGE_COMPOSER.shouldAutoRequestFocus()
                LaunchedEffect(shouldShowComposer) {
                    if (shouldShowComposer && shouldAutoFocusComposer) {
                        keyHandler.focusByRole(FocusRole.MESSAGE_COMPOSER)
                    }
                }
                selector?.invoke()
                AnimatedVisibility(
                    visible = shouldShowComposer,
                    enter = slideInVertically(tween(Anim.DURATION)) { it } +
                            expandVertically(tween(Anim.DURATION), expandFrom = Alignment.Bottom),
                    exit = slideOutVertically(tween(Anim.DURATION)) { it } +
                            shrinkVertically(tween(Anim.DURATION), shrinkTowards = Alignment.Bottom),
                ) {
                    ComposerRow(viewModel)
                }
            }
        }
    }
}

@Composable
private fun TimelinePaginationEffect(
    listState: LazyListState,
    timeline: Timeline?,
    itemCount: Int,
    enabled: Boolean,
    direction: Timeline.PaginationDirection,
    status: Timeline.PaginationStatus?,
    progress: Long? = null,
    paginate: suspend () -> Result<Boolean>?,
) {
    val currentItemCount by rememberUpdatedState(itemCount)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentStatus by rememberUpdatedState(status)
    val currentPaginate by rememberUpdatedState(paginate)

    LaunchedEffect(listState, timeline, direction, progress) {
        fun paginationDemand(): Triple<Int?, Int, Boolean> {
            val visible = listState.layoutInfo.visibleItemsInfo
            val index = when (direction) {
                Timeline.PaginationDirection.BACKWARDS -> visible.lastOrNull()?.index
                Timeline.PaginationDirection.FORWARDS -> visible.firstOrNull()?.index
            }
            return Triple(index, currentItemCount, currentEnabled)
        }

        snapshotFlow { paginationDemand() }.collect {
            while (true) {
                val demand = paginationDemand()
                val (index, count, allowed) = demand
                val nearEdge = count == 0 || index != null && when (direction) {
                    Timeline.PaginationDirection.BACKWARDS -> index >= count - 3
                    Timeline.PaginationDirection.FORWARDS -> index <= 3
                }
                if (!allowed || !nearEdge) return@collect

                val paginationStatus = snapshotFlow { currentStatus }
                    .first { it != null && !it.isPaginating }
                if (paginationDemand() != demand) continue
                if (paginationStatus?.canPaginate != true) return@collect

                Logger.withTag("ConversationScreen")
                    .d("Paginate $direction via $index/$count, $paginationStatus")
                if (currentPaginate()?.isSuccess != true || progress != null) return@collect

                // Let composition and layout catch up before requesting another page.
                withFrameNanos { }
            }
        }
    }
}

private inline fun <T>getNextItem(
    currentIndex: Int,
    peek: (Int) -> T?,
    direction: Int = 1,
    limit: Int = 100,
    predicate: (T) -> Boolean = { true },
): Pair<T?, Int?> {
    var count = direction.absoluteValue
    val step = direction.sign
    var index = currentIndex
    for (i in 0..limit) {
        index += step
        val item = peek(index) ?: return Pair(null, null)
        if (predicate(item)) {
            count--
            if (count == 0) {
                return Pair(item, index)
            }
        }
    }
    return Pair(null, null)
}

private fun ScTimelineItem.mergedKey(): String = when (val row = item) {
    is MatrixTimelineItem.Event -> "${sourceRoom?.value?.length}:${sourceRoom?.value}:${row.eventId ?: row.transactionId ?: row.uniqueId}"
    is MatrixTimelineItem.Virtual -> row.uniqueId.value
    MatrixTimelineItem.Other -> error("Unexpected merged timeline item")
}
