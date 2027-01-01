package chat.schildi.revenge.model.conversation

import androidx.compose.ui.text.LinkAnnotation
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.lib.preferences.safeLookup
import chat.schildi.matrixsdk.ScTimelineFilterSettings
import chat.schildi.resources.ComposableStringHolder
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.Destination
import chat.schildi.revenge.MessageFormatDefaults
import chat.schildi.revenge.TitleProvider
import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionContext
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.actions.AppMessage
import chat.schildi.revenge.actions.FlatMergedKeyboardActionProvider
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.KeyboardActionProvider
import chat.schildi.revenge.actions.RoomContextSuggestionsProvider
import chat.schildi.revenge.actions.execute
import chat.schildi.revenge.actions.launchActionAsync
import chat.schildi.revenge.actions.openAttachment
import chat.schildi.revenge.actions.orActionValidationError
import chat.schildi.revenge.actions.platformHasUserFacingFilePaths
import chat.schildi.revenge.actions.platformPersistDownload
import chat.schildi.revenge.actions.toActionResult
import chat.schildi.revenge.config.keybindings.Action
import chat.schildi.revenge.config.keybindings.ActionArgumentPrimitive
import chat.schildi.revenge.config.keybindings.KeyTrigger
import chat.schildi.revenge.media.MediaDownloadRepo
import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.model.DraftAuxState
import chat.schildi.revenge.model.DraftKey
import chat.schildi.revenge.model.DraftRepo
import chat.schildi.revenge.model.DraftStateWrapper
import chat.schildi.revenge.model.DraftType
import chat.schildi.revenge.model.LoadCheckPoint
import chat.schildi.revenge.model.LoadStateHolder
import chat.schildi.revenge.model.RoomActionProvider
import chat.schildi.revenge.model.ShowMediaPolicy
import chat.schildi.revenge.model.UserActionProvider
import chat.schildi.revenge.model.asCheckpointLoadedOrFailed
import chat.schildi.revenge.model.asCheckpointLoadedOrPending
import chat.schildi.revenge.model.shouldApplyMediaPolicy
import chat.schildi.revenge.preferences.RevengePrefs
import chat.schildi.revenge.toPrettyJson
import chat.schildi.revenge.util.combine
import chat.schildi.revenge.util.flowClosable
import chat.schildi.revenge.util.tryOrNull
import co.touchlab.kermit.Logger
import com.beeper.android.messageformat.MatrixFormatInteractionState
import com.beeper.android.messageformat.composer.MatrixMarkdownTextFieldState
import com.beeper.android.messageformat.composer.messageClipEntry
import com.beeper.android.messageformat.markdown.MatrixMarkdownContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.MessageEventType
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.powerlevels.permissionsFlow
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.FileMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.GalleryMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.LocationMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.PollContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileChangeContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.matrix.api.timeline.item.event.StickerContent
import io.element.android.libraries.matrix.api.timeline.item.event.StickerMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextLikeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.formattedBody
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_redact
import shire.res.generated.resources.action_redact_event_by_sender_prompt
import shire.res.generated.resources.action_redact_event_prompt
import shire.res.generated.resources.action_redact_message_by_sender_prompt
import shire.res.generated.resources.action_redact_message_prompt
import shire.res.generated.resources.command_copy_name_event_source
import shire.res.generated.resources.command_copy_name_formatted_message_content
import shire.res.generated.resources.command_copy_name_message_content
import shire.res.generated.resources.command_copy_name_mxc
import shire.res.generated.resources.command_copy_name_url
import shire.res.generated.resources.dual_title_format_colon
import shire.res.generated.resources.reply_thread_title
import shire.res.generated.resources.toast_attachment_download_path_success
import shire.res.generated.resources.toast_attachment_download_success
import java.util.IdentityHashMap

// RustTimeline requests 50 events per page. Further batches require a user action.
internal const val REPLY_FORWARD_PAGES = 100

enum class ReplyPlaceholderReason {
    MISSING,
    DELETED,
    UNDECRYPTABLE,
}

sealed interface ReplyThreadItem {
    val eventId: EventId
    val depth: Int
    val isFocus: Boolean

    fun clampedIndentDepth(): Int = depth.coerceIn(0, REPLY_THREAD_MAX_INDENT_DEPTH)

    data class TimelineEvent(
        override val eventId: EventId,
        override val depth: Int,
        override val isFocus: Boolean,
        val event: EventTimelineItem,
        val messageMetadata: MessageMetadata?,
    ) : ReplyThreadItem

    data class FetchedEvent(
        override val eventId: EventId,
        override val depth: Int,
        override val isFocus: Boolean,
        val content: EventContent,
        val messageMetadata: MessageMetadata?,
        val senderId: UserId,
        val senderProfile: ProfileDetails,
        val timestamp: Long?,
        val isOwn: Boolean,
        val rawJson: String?,
    ) : ReplyThreadItem

    data class Placeholder(
        override val eventId: EventId,
        override val depth: Int,
        override val isFocus: Boolean,
        val reason: ReplyPlaceholderReason,
        val senderId: UserId?,
        val timestamp: Long?,
    ) : ReplyThreadItem
}

data class ReplyThreadState(
    val items: ImmutableList<ReplyThreadItem>,
    val isLoadingAncestors: Boolean,
    val isLoadingReplies: Boolean,
    val isLive: Boolean,
    val mayHaveMoreReplies: Boolean,
)

private sealed interface ResolvedAncestor {
    val eventId: EventId
    val parentId: EventId?
    val timestamp: Long?

    data class Loaded(
        override val eventId: EventId,
        val content: EventContent,
        val messageMetadata: MessageMetadata?,
        val senderId: UserId,
        val senderProfile: ProfileDetails,
        override val timestamp: Long?,
        val isOwn: Boolean,
        override val parentId: EventId?,
        val rawJson: String?,
    ) : ResolvedAncestor

    data class Placeholder(
        override val eventId: EventId,
        val reason: ReplyPlaceholderReason,
        val senderId: UserId?,
        override val timestamp: Long?,
        override val parentId: EventId?,
    ) : ResolvedAncestor
}

/**
 * Wraps the timeline observed by [ReplyThreadViewModel] so detached focused timelines are closed
 * when the ViewModel is cleared, while the room-owned live timeline is never closed.
 */
private class ReplyTimelineSource(
    val timeline: Timeline,
    val isLive: Boolean,
    val liveTail: Timeline? = null,
    private val owned: Boolean,
) : AutoCloseable {
    val ready = CompletableDeferred<Unit>()

    override fun close() {
        if (owned) {
            timeline.close()
        }
    }
}

private data class AncestorLoadState(
    val isLoading: Boolean = false,
    val initialChecked: Boolean = false,
)

internal suspend fun scanReplyPages(
    maxSteps: Int,
    status: StateFlow<Timeline.PaginationStatus>,
    nextPage: suspend () -> Boolean,
) {
    repeat(maxSteps) {
        currentCoroutineContext().ensureActive()
        if (!status.first { !it.isPaginating }.hasMoreToLoad || nextPage()) return
        yield()
    }
}

private fun EventTimelineItem.replyParent(): EventId? {
    val mapped = inReplyTo()?.eventId
    if (mapped != null && threadInfo() == null) return mapped
    val raw = parseRawEventMeta(tryOrNull { timelineItemDebugInfoProvider().originalJson })
    if (raw?.isThreadFallback == true) return null
    return mapped ?: raw?.inReplyToEventId?.let(::EventId)
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReplyThreadViewModel(
    val sessionId: SessionId,
    val roomId: RoomId,
    val focusEventId: EventId,
) : ViewModel(), TitleProvider, EventActionViewModel {

    private val log = Logger.withTag("ReplyThreadVM")
    private val scPreferencesStore = RevengePrefs

    private val loadStateHolder = LoadStateHolder(
        LoadCheckPoint.Client(sessionId),
        LoadCheckPoint.Room,
        LoadCheckPoint.Timeline,
        LoadCheckPoint.TimelineItems,
    )
    val loadState = loadStateHolder.state

    private val _loadFailed = MutableStateFlow(false)
    val loadFailed = _loadFailed.asStateFlow()

    // stateIn and launchIn start independent children of the ViewModel's supervisor.
    private val loadingScope = viewModelScope + CoroutineExceptionHandler { _, error ->
        log.e("Failed to load reply thread", error)
        _loadFailed.value = true
    }

    private val clientFlow = UiState.selectClient(sessionId, loadingScope, loadStateHolder)

    private val joinedRoomFlow: StateFlow<JoinedRoom?> = clientFlow.map { client ->
        client ?: return@map null
        client.getJoinedRoom(roomId, ScTimelineFilterSettings.IncludeAll).also {
            loadStateHolder.set(LoadCheckPoint.Room, it.asCheckpointLoadedOrFailed())
            if (it == null) _loadFailed.value = true
        }
    }.flowClosable().stateIn(loadingScope, SharingStarted.Eagerly, null)

    val roomInfo = joinedRoomFlow.flatMapLatest { room ->
        room?.roomInfoFlow ?: flowOf(null)
    }.stateIn(loadingScope, SharingStarted.Eagerly, null)

    val roomMembersById: StateFlow<ImmutableMap<UserId, RoomMember>> = joinedRoomFlow.flatMapLatest { room ->
        room?.membersStateFlow?.map { state ->
            state.roomMembers().orEmpty().associateBy { it.userId }.toPersistentMap()
        } ?: flowOf(persistentMapOf())
    }.stateIn(loadingScope, SharingStarted.Lazily, persistentMapOf())

    val roomPermissions: StateFlow<ConversationPermissions?> = joinedRoomFlow.flatMapLatest { room ->
        room?.permissionsFlow(null) {
            ConversationPermissions(
                canSendMessages = it.canOwnUserSendMessage(MessageEventType.RoomMessage),
                canSendReactions = it.canOwnUserSendMessage(MessageEventType.Reaction),
                canRedactOwn = it.canOwnUserRedactOwn(),
                canRedactOther = it.canOwnUserRedactOther(),
                canPingRoom = it.canOwnUserTriggerRoomNotification(),
            )
        } ?: flowOf(null)
    }.stateIn(loadingScope, SharingStarted.Eagerly, null)

    private val bridgeInfo = roomInfo.map { info ->
        info?.bridgeState
    }.distinctUntilChanged()

    val timestampSettings = combine(
        scPreferencesStore.settingFlow(ScPrefs.HIDE_AUTHENTICITY_NOT_GUARANTEED),
        scPreferencesStore.settingFlow(ScPrefs.HIDE_MESSAGE_AUTHENTICITY_WARNINGS_IN_BRIDGED_CHATS),
        bridgeInfo,
    ) { hideAuthenticityNotGuaranteed, hideAuthenticityForBridgedChats, bridgeInfo ->
        val hideForBridgeChat = hideAuthenticityForBridgedChats && !bridgeInfo.isNullOrEmpty()
        TimestampSettings(
            renderAuthenticityNotGuaranteed = !hideAuthenticityNotGuaranteed && !hideForBridgeChat,
            renderSenderMismatch = !hideForBridgeChat,
            renderUnsignedDevice = !hideForBridgeChat,
        )
    }.stateIn(loadingScope, SharingStarted.Lazily, TimestampSettings())

    private val _mediaPolicy = MutableStateFlow<ShowMediaPolicy>(ShowMediaPolicy.OptIn())
    val mediaPolicy = _mediaPolicy.asStateFlow()

    val roomContextSuggestionsProvider = RoomContextSuggestionsProvider(
        sessionId = sessionId,
        roomId = roomId,
        peekRoom = { joinedRoomFlow.value },
    )
    val roomActionProvider = RoomActionProvider(
        sessionId = sessionId,
        roomId = roomId,
        isInvite = false,
        peekClient = { clientFlow.value },
        peekRoom = { joinedRoomFlow.value },
    )

    private val timelineSource: StateFlow<ReplyTimelineSource?> = joinedRoomFlow.map { room ->
        room ?: return@map null
        val inLive = try {
            room.liveTimeline.isEventLoaded(focusEventId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "Could not check live timeline, trying focused timeline" }
            false
        }
        val source = if (inLive) {
            ReplyTimelineSource(room.liveTimeline, isLive = true, owned = false)
        } else {
            val focused = room.createTimeline(
                CreateTimelineParams.Focused(focusEventId),
                ScTimelineFilterSettings.IncludeAll,
            ).onFailure {
                if (it is CancellationException) throw it
                _loadFailed.value = true
                log.w(it) { "Failed to create focused timeline for $focusEventId; falling back to live timeline" }
            }.getOrNull()
            if (focused != null) {
                ReplyTimelineSource(focused, isLive = false, liveTail = room.liveTimeline, owned = true)
            } else {
                ReplyTimelineSource(room.liveTimeline, isLive = true, owned = false)
            }
        }
        loadStateHolder.set(LoadCheckPoint.Timeline, source.asCheckpointLoadedOrPending())
        source
    }.flowClosable().stateIn(loadingScope, SharingStarted.Eagerly, null)

    private val rawTimelineItems: StateFlow<List<MatrixTimelineItem>?> = timelineSource.flatMapLatest { source ->
        source ?: return@flatMapLatest flowOf(null)
        val focused = source.timeline.timelineItems
        val tail = source.liveTail
        // Show recent replies immediately, even while filling the gap to the focus.
        val events = if (tail == null) focused else combine(
            focused, tail.timelineItems.onStart { emit(emptyList()) },
        ) { context, recent -> context + recent }
        events.conflate().onEach { items ->
            source.ready.complete(Unit)
            loadStateHolder.set(LoadCheckPoint.TimelineItems, items.asCheckpointLoadedOrPending(), items.size.toString())
        }.flowOn(Dispatchers.Default)
    }.stateIn(loadingScope, SharingStarted.Eagerly, null)

    private val forwardPaginationStatus: StateFlow<Timeline.PaginationStatus?> = timelineSource.flatMapLatest { source ->
        source?.timeline?.forwardPaginationStatus ?: flowOf(null)
    }.stateIn(loadingScope, SharingStarted.Eagerly, null)

    private val resolvedAncestors = MutableStateFlow<Map<EventId, ResolvedAncestor>>(emptyMap())
    private val ancestorLoadState = MutableStateFlow(AncestorLoadState())
    private val ancestorRetryTrigger = MutableStateFlow(0)
    private val isLoadingMoreReplies = MutableStateFlow(false)

    // Only accessed inside the single state combine collector.
    private var parentCache = IdentityHashMap<MatrixTimelineItem, EventId?>()
    private var metadataCache = IdentityHashMap<MatrixTimelineItem, MessageMetadata>()

    val state: StateFlow<ReplyThreadState?> = combine(
        rawTimelineItems,
        resolvedAncestors,
        ancestorLoadState,
        isLoadingMoreReplies,
        timelineSource,
        forwardPaginationStatus,
    ) { timelineItems, ancestors, ancestorLoad, loadingReplies, source, forwardStatus ->
        if (timelineItems == null && ancestors.isEmpty()) {
            return@combine null
        }

        val nextCache = IdentityHashMap<MatrixTimelineItem, MessageMetadata>()
        val nextParents = IdentityHashMap<MatrixTimelineItem, EventId?>()
        val timelineEventsById = HashMap<EventId, MatrixTimelineItem.Event>()
        val nodes = LinkedHashMap<String, ReplyTreeInput>()

        for ((id, ancestor) in ancestors) {
            nodes[id.value] = ReplyTreeInput(
                eventId = id.value,
                parentId = ancestor.parentId?.value,
                timestamp = ancestor.timestamp,
                timelineOrder = -1,
            )
        }

        timelineItems.orEmpty().forEachIndexed { index, item ->
            val evItem = item as? MatrixTimelineItem.Event ?: return@forEachIndexed
            val eventId = evItem.eventId ?: return@forEachIndexed
            if (index % 128 == 0) currentCoroutineContext().ensureActive()
            val parentId = if (parentCache.containsKey(item)) parentCache[item] else evItem.event.replyParent()
            nextParents[item] = parentId
            timelineEventsById[eventId] = evItem
            nodes[eventId.value] = ReplyTreeInput(
                eventId = eventId.value,
                parentId = parentId?.value ?: nodes[eventId.value]?.parentId,
                timestamp = evItem.event.timestamp,
                timelineOrder = index,
            )
        }
        parentCache = nextParents

        val rows = buildReplyThreadTree(focusEventId.value, nodes)
        val rendered = rows.map { row ->
            val id = EventId(row.eventId)
            val live = timelineEventsById[id]
            when {
                live != null -> ReplyThreadItem.TimelineEvent(
                    eventId = id,
                    depth = row.depth,
                    isFocus = row.isFocus,
                    event = live.event,
                    messageMetadata = (metadataCache[live] ?: live.event.content.messageMetadata(
                        MessageFormatDefaults.parser,
                        MessageFormatDefaults.parseStyle,
                    )).also { nextCache[live] = it },
                )
                else -> when (val ancestor = ancestors[id]) {
                    is ResolvedAncestor.Loaded -> ReplyThreadItem.FetchedEvent(
                        eventId = id,
                        depth = row.depth,
                        isFocus = row.isFocus,
                        content = ancestor.content,
                        messageMetadata = ancestor.messageMetadata,
                        senderId = ancestor.senderId,
                        senderProfile = ancestor.senderProfile,
                        timestamp = ancestor.timestamp,
                        isOwn = ancestor.isOwn,
                        rawJson = ancestor.rawJson,
                    )
                    is ResolvedAncestor.Placeholder -> ReplyThreadItem.Placeholder(
                        eventId = id,
                        depth = row.depth,
                        isFocus = row.isFocus,
                        reason = ancestor.reason,
                        senderId = ancestor.senderId,
                        timestamp = ancestor.timestamp,
                    )
                    null -> ReplyThreadItem.Placeholder(
                        eventId = id,
                        depth = row.depth,
                        isFocus = row.isFocus,
                        reason = ReplyPlaceholderReason.MISSING,
                        senderId = null,
                        timestamp = null,
                    )
                }
            }
        }.toImmutableList()

        metadataCache = nextCache
        val hasUnresolvedMissingAncestor = !ancestorLoad.initialChecked &&
            rows.any { it.isMissing && EventId(it.eventId) !in ancestors }
        val isLive = source?.isLive == true
        val mayHaveMore = !isLive && forwardStatus?.hasMoreToLoad == true
        ReplyThreadState(
            items = rendered,
            isLoadingAncestors = ancestorLoad.isLoading || hasUnresolvedMissingAncestor,
            isLoadingReplies = loadingReplies || (forwardStatus?.isPaginating == true),
            isLive = isLive,
            mayHaveMoreReplies = mayHaveMore,
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(loadingScope, SharingStarted.Lazily, null)

    override val windowTitle: StateFlow<ComposableStringHolder?> = roomInfo.map { info ->
        val threadLabel = Res.string.reply_thread_title.toStringHolder()
        val roomName = info?.name?.takeIf { it.isNotBlank() }
        if (roomName != null) {
            Res.string.dual_title_format_colon.toStringHolder(threadLabel, roomName.toStringHolder())
        } else {
            threadLabel
        }
    }.stateIn(loadingScope, SharingStarted.Eagerly, Res.string.reply_thread_title.toStringHolder())

    override fun verifyDestination(destination: Destination): Boolean =
        destination is Destination.ReplyThread &&
            destination.sessionId == sessionId &&
            destination.roomId == roomId &&
            destination.eventId == focusEventId

    init {
        // Base media policy matching ConversationViewModel.
        combine(
            roomInfo.map { it?.isPublic == true },
            scPreferencesStore.settingFlow(ScPrefs.HIDE_MEDIA),
        ) { isPublic, hideMediaRawValue ->
            val shouldOptIn = when (tryOrNull { ScPrefs.HideMediaMode.valueOf(hideMediaRawValue) }) {
                null,
                ScPrefs.HideMediaMode.NEVER -> false
                ScPrefs.HideMediaMode.PUBLIC -> isPublic
                ScPrefs.HideMediaMode.ALWAYS -> true
            }
            if (shouldOptIn) {
                ShowMediaPolicy.OptIn()
            } else {
                ShowMediaPolicy.OptOut()
            }
        }.distinctUntilChanged().onEach {
            _mediaPolicy.value = it
        }.launchIn(loadingScope)

        // For focused (non-live) timelines, load forward in bounded steps to discover replies.
        loadingScope.launch(Dispatchers.IO) {
            timelineSource.collectLatest { source ->
                if (source != null && !source.isLive) {
                    paginateForwardSteps(source, REPLY_FORWARD_PAGES)
                }
            }
        }

        // Walk ancestors without cancelling in-flight fetches on timeline updates; conflated so
        // bursts coalesce into one re-check, and uncached transient failures retry on new messages or re-open.
        loadingScope.launch(Dispatchers.IO) {
            combine(joinedRoomFlow, timelineSource) { room, source ->
                if (room != null && source != null) room to source else null
            }.distinctUntilChanged().collectLatest { pair ->
                val (room, source) = pair ?: return@collectLatest
                combine(rawTimelineItems.filterNotNull(), ancestorRetryTrigger) { items, _ -> items }
                    .conflate()
                    .collect { items ->
                        resolveAncestors(room, source.timeline, items)
                    }
            }
        }
    }

    fun retryLoading() {
        _loadFailed.value = false
        retryAncestors()
        loadMoreReplies()
    }

    fun retryAncestors() {
        ancestorRetryTrigger.update { it + 1 }
    }

    fun loadMoreReplies() {
        val source = timelineSource.value ?: return
        if (source.isLive || isLoadingMoreReplies.value) return
        loadingScope.launch(Dispatchers.IO) {
            paginateForwardSteps(source, REPLY_FORWARD_PAGES)
        }
    }

    private suspend fun paginateForwardSteps(source: ReplyTimelineSource, maxSteps: Int) {
        if (!isLoadingMoreReplies.compareAndSet(false, true)) return
        try {
            source.ready.await()
            val timeline = source.timeline
            scanReplyPages(maxSteps, timeline.forwardPaginationStatus) {
                if (timelineSource.value !== source) return@scanReplyPages true
                timeline.paginate(Timeline.PaginationDirection.FORWARDS)
                    .onFailure {
                        if (it is CancellationException) throw it
                        _loadFailed.value = true
                        log.w(it) { "Forward pagination interrupted; more replies may exist" }
                    }
                    .getOrNull() ?: true
            }
        } finally {
            isLoadingMoreReplies.value = false
        }
    }

    private suspend fun resolveAncestors(
        room: JoinedRoom,
        timeline: Timeline,
        timelineItems: List<MatrixTimelineItem>,
    ) {
        val byId = HashMap<EventId, EventTimelineItem>()
        for (item in timelineItems) {
            val ev = item as? MatrixTimelineItem.Event ?: continue
            val id = ev.eventId ?: continue
            byId[id] = ev.event
        }

        try {
            val visited = mutableSetOf<EventId>()
            var currentId: EventId? = focusEventId
            var steps = 0
            while (currentId != null && steps < REPLY_THREAD_DEFAULT_MAX_ANCESTORS) {
                if (!visited.add(currentId)) break

                val liveEvent = byId[currentId]
                if (liveEvent != null) {
                    currentId = liveEvent.replyParent()
                    steps++
                    continue
                }

                val cached = resolvedAncestors.value[currentId]
                if (cached != null) {
                    currentId = cached.parentId
                    steps++
                    continue
                }

                ancestorLoadState.update { if (it.isLoading) it else it.copy(isLoading = true) }
                val fetched = fetchAncestor(room, timeline, currentId) ?: break
                resolvedAncestors.update { it + (currentId to fetched) }
                currentId = fetched.parentId
                steps++
            }
        } finally {
            ancestorLoadState.update {
                if (!it.isLoading && it.initialChecked) it else AncestorLoadState(isLoading = false, initialChecked = true)
            }
        }
    }

    private suspend fun fetchAncestor(
        room: JoinedRoom,
        timeline: Timeline,
        eventId: EventId,
    ): ResolvedAncestor? {
        val details = try {
            timeline.loadReplyDetails(eventId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "Could not load reply details" }
            null
        }
        val rawResult = room.fetchRawEvent(eventId)
            .onFailure {
                if (it is CancellationException) throw it
            }
        val rawJson = rawResult.getOrNull()
        val rawMeta = parseRawEventMeta(rawJson)
        val rawParentId = rawMeta?.inReplyToEventId?.let(::EventId)

        if (details is InReplyTo.Ready) {
            return when (val content = details.content) {
                is RedactedContent -> ResolvedAncestor.Placeholder(
                    eventId = eventId,
                    reason = ReplyPlaceholderReason.DELETED,
                    senderId = details.senderId,
                    timestamp = rawMeta?.timestamp,
                    parentId = rawParentId,
                )
                is UnableToDecryptContent -> ResolvedAncestor.Placeholder(
                    eventId = eventId,
                    reason = ReplyPlaceholderReason.UNDECRYPTABLE,
                    senderId = details.senderId,
                    timestamp = rawMeta?.timestamp,
                    parentId = null,
                )
                else -> {
                    val contentParentId = (content as? MessageContent)?.inReplyTo?.eventId
                        ?: (content as? StickerContent)?.inReplyTo?.eventId
                    val metadata = content.messageMetadata(
                        MessageFormatDefaults.parser,
                        MessageFormatDefaults.parseStyle,
                    )
                    ResolvedAncestor.Loaded(
                        eventId = eventId,
                        content = content,
                        messageMetadata = metadata,
                        senderId = details.senderId,
                        senderProfile = details.senderProfile,
                        timestamp = rawMeta?.timestamp,
                        isOwn = details.senderId.value == sessionId.value,
                        parentId = if (rawMeta?.isThreadFallback == true) null else contentParentId ?: rawParentId,
                        rawJson = rawJson,
                    )
                }
            }
        }

        if (rawMeta == null && !isEventNotFoundError(rawResult.exceptionOrNull(), (details as? InReplyTo.Error)?.message)) {
            _loadFailed.value = true
            return null
        }

        val fallbackSender = rawMeta?.senderId?.let(::UserId)
        val reason = when {
            rawMeta?.isRedacted == true -> ReplyPlaceholderReason.DELETED
            rawMeta?.isEncrypted == true -> ReplyPlaceholderReason.UNDECRYPTABLE
            else -> ReplyPlaceholderReason.MISSING
        }
        return ResolvedAncestor.Placeholder(
            eventId = eventId,
            reason = reason,
            senderId = fallbackSender,
            timestamp = rawMeta?.timestamp,
            parentId = if (reason == ReplyPlaceholderReason.UNDECRYPTABLE) null else rawParentId,
        )
    }

    override fun togglePollVote(
        context: ActionContext,
        pollStartId: EventId,
        poll: PollContent,
        answerId: String,
    ): ActionResult {
        if (poll.endTime != null) return ActionResult.Inapplicable
        val timeline = timelineSource.value?.timeline ?: return ActionResult.Failure("Timeline not ready")
        val ownSelections = poll.answers.filter { answer ->
            poll.votes[answer.id]?.any { it.value == sessionId.value } == true
        }.map { it.id }
        val nextSelections = if (answerId in ownSelections) {
            ownSelections - answerId
        } else if (poll.maxSelections == 1UL) {
            listOf(answerId)
        } else {
            ownSelections + answerId
        }
        return context.launchActionAsync(
            "togglePollVote/$pollStartId",
            viewModelScope,
            Dispatchers.IO,
            "togglePollVote/$pollStartId",
            notifyProcessing = true,
        ) {
            timeline.sendPollResponse(pollStartId, nextSelections).toActionResult()
        }
    }

    fun toggleReaction(eventOrTransactionId: EventOrTransactionId, key: String): Boolean {
        val timeline = timelineSource.value?.timeline ?: return false
        viewModelScope.launch(Dispatchers.IO) {
            timeline.toggleReaction(key, eventOrTransactionId)
        }
        return true
    }

    fun getKeyboardActionProviderForItem(
        item: ReplyThreadItem,
        formatInteractionState: MatrixFormatInteractionState?,
    ): FlatMergedKeyboardActionProvider {
        val senderId = when (item) {
            is ReplyThreadItem.TimelineEvent -> item.event.sender
            is ReplyThreadItem.FetchedEvent -> item.senderId
            is ReplyThreadItem.Placeholder -> item.senderId
        }
        return FlatMergedKeyboardActionProvider(
            listOfNotNull(
                getEventKeyboardActionProvider(item, formatInteractionState),
                senderId?.let { UserActionProvider(sessionId, it, roomId) },
            )
        )
    }

    private fun getEventKeyboardActionProvider(
        item: ReplyThreadItem,
        formatInteractionState: MatrixFormatInteractionState?,
    ): KeyboardActionProvider<Action.Event> {
        val eventId = item.eventId
        val content: EventContent? = when (item) {
            is ReplyThreadItem.TimelineEvent -> item.event.content
            is ReplyThreadItem.FetchedEvent -> item.content
            is ReplyThreadItem.Placeholder -> null
        }
        val senderId: UserId? = when (item) {
            is ReplyThreadItem.TimelineEvent -> item.event.sender
            is ReplyThreadItem.FetchedEvent -> item.senderId
            is ReplyThreadItem.Placeholder -> item.senderId
        }
        val senderProfile: ProfileDetails? = when (item) {
            is ReplyThreadItem.TimelineEvent -> item.event.senderProfile
            is ReplyThreadItem.FetchedEvent -> item.senderProfile
            is ReplyThreadItem.Placeholder -> null
        }
        val isOwn: Boolean = when (item) {
            is ReplyThreadItem.TimelineEvent -> item.event.isOwn
            is ReplyThreadItem.FetchedEvent -> item.isOwn
            is ReplyThreadItem.Placeholder -> false
        }
        val timestamp: Long = when (item) {
            is ReplyThreadItem.TimelineEvent -> item.event.timestamp
            is ReplyThreadItem.FetchedEvent -> item.timestamp ?: 0L
            is ReplyThreadItem.Placeholder -> item.timestamp ?: 0L
        }
        val messageMetadata: MessageMetadata? = when (item) {
            is ReplyThreadItem.TimelineEvent -> item.messageMetadata
            is ReplyThreadItem.FetchedEvent -> item.messageMetadata
            is ReplyThreadItem.Placeholder -> null
        }
        val timelineEvent = (item as? ReplyThreadItem.TimelineEvent)?.event
        val eventOrTransactionId = timelineEvent?.let {
            tryOrNull { EventOrTransactionId.from(it.eventId, it.transactionId) }
        } ?: EventOrTransactionId.Event(eventId)

        // Normal-chat DraftKey (threadId = null): replies from here ALWAYS go to the normal chat, never m.thread.
        val normalChatDraftKey = DraftKey(sessionId, roomId, threadId = null)

        return object : KeyboardActionProvider<Action.Event> {
            override fun getPossibleActions(): Set<Action.Event> {
                val actions = mutableSetOf(Action.Event.FocusEvent, Action.Event.CopyEventId)
                if (content is MessageContent) {
                    actions += Action.Event.ComposeReply
                    actions += Action.Event.ComposeReaction
                    actions += Action.Event.CopyContent
                    if (content.formattedBody() != null) actions += Action.Event.CopyFormattedBody
                    if (content.type is MessageTypeWithAttachment) {
                        actions += Action.Event.DownloadFile
                        actions += Action.Event.DownloadFileAndOpen
                        actions += Action.Event.CopyMxc
                    }
                    if (content.type.shouldApplyMediaPolicy()) {
                        actions += Action.Event.RevealMedia
                        actions += Action.Event.HideMedia
                        actions += Action.Event.ToggleMedia
                    }
                }
                if (content != null && content !is RedactedContent && timelineEvent != null) {
                    actions += Action.Event.Redact
                    actions += Action.Event.ToggleReactionKey
                }
                if (timelineEvent != null || (item is ReplyThreadItem.FetchedEvent && item.rawJson != null)) {
                    actions += Action.Event.CopyEventSource
                    actions += Action.Event.ViewEventSource
                }
                if (!formatInteractionState?.expandableItems.isNullOrEmpty()) {
                    actions += Action.Event.ExpandDetails
                    actions += Action.Event.CollapseDetails
                    actions += Action.Event.ToggleDetails
                }
                return actions
            }

            override fun ensureActionType(action: Action) = action as? Action.Event

            override fun handleNavigationModeEvent(context: ActionContext, key: KeyTrigger): ActionResult {
                val keyConfig = context.keybindingConfig ?: return ActionResult.NoMatch
                return keyConfig.event.execute(context, key, ::handleAction)
            }

            override fun handleAction(
                context: ActionContext,
                action: Action.Event,
                args: List<String>,
            ): ActionResult = context.run {
                when (action) {
                    Action.Event.FocusEvent -> {
                        destinationStateHolder?.navigate(
                            Destination.Conversation(
                                sessionId = sessionId,
                                roomId = roomId,
                                timelineParams = CreateTimelineParams.Focused(eventId),
                            )
                        )
                        ActionResult.Success()
                    }

                    Action.Event.ComposeReply -> {
                        if (content == null || senderId == null || senderProfile == null) {
                            return@run ActionResult.Inapplicable
                        }
                        if (DraftRepo.isSendInProgress(normalChatDraftKey)) {
                            return@run ActionResult.Inapplicable
                        }
                        val inReplyTo = InReplyTo.Ready(
                            eventId = eventId,
                            content = content,
                            senderId = senderId,
                            senderProfile = senderProfile,
                        )
                        DraftRepo.update(normalChatDraftKey) {
                            it.copy(
                                inReplyTo = inReplyTo,
                                type = it.type.takeIf { t -> t != DraftType.REACTION } ?: DraftType.TEXT,
                            )
                        }
                        composeIn.value = ScopedRoomId(sessionId, roomId)
                        closeDestination()
                        focusByRole(FocusRole.MESSAGE_COMPOSER)
                        ActionResult.Success()
                    }

                    Action.Event.ComposeReaction -> {
                        if (content == null || senderId == null || senderProfile == null) {
                            return@run ActionResult.Inapplicable
                        }
                        if (DraftRepo.isSendInProgress(normalChatDraftKey)) {
                            return@run ActionResult.Inapplicable
                        }
                        val inReplyTo = InReplyTo.Ready(
                            eventId = eventId,
                            content = content,
                            senderId = senderId,
                            senderProfile = senderProfile,
                        )
                        DraftRepo.update(normalChatDraftKey) {
                            it.copy(
                                inReplyTo = inReplyTo,
                                type = DraftType.REACTION,
                                attachment = null,
                                editEventId = null,
                            )
                        }
                        composeIn.value = ScopedRoomId(sessionId, roomId)
                        closeDestination()
                        focusByRole(FocusRole.MESSAGE_COMPOSER)
                        ActionResult.Success()
                    }

                    Action.Event.CopyContent -> {
                        val msg = content as? MessageContent ?: return@run ActionResult.Inapplicable
                        val html = msg.formattedBody()?.takeIf { it.format == MessageFormat.HTML }?.body
                        copyToClipboard(
                            msg.body,
                            Res.string.command_copy_name_message_content.toStringHolder(),
                            clipEntry = messageClipEntry(msg.body, html, roomMention = msg.isRoomMention == true),
                        )
                    }

                    Action.Event.CopyFormattedBody -> {
                        val formatted = (content as? MessageContent)?.formattedBody()
                            ?: return@run ActionResult.Inapplicable
                        copyToClipboard(
                            formatted.body,
                            Res.string.command_copy_name_formatted_message_content.toStringHolder(),
                        )
                    }

                    Action.Event.CopyEventId -> copyToClipboard(eventId.value)

                    Action.Event.CopyMxc -> {
                        val url = content?.mediaSource()?.safeUrl ?: return@run ActionResult.Inapplicable
                        copyToClipboard(url, Res.string.command_copy_name_mxc.toStringHolder())
                    }

                    Action.Event.CopyContentLink -> {
                        messageMetadata?.preFormattedContent?.text?.let { text ->
                            text.getLinkAnnotations(0, text.length).firstNotNullOfOrNull {
                                it.item as? LinkAnnotation.Url
                            }?.url?.let { url ->
                                copyToClipboard(url, Res.string.command_copy_name_url.toStringHolder())
                            }
                        } ?: ActionResult.Inapplicable
                    }

                    Action.Event.CopyEventSource,
                    Action.Event.ViewEventSource -> {
                        val raw = timelineEvent?.timelineItemDebugInfoProvider()?.originalJson
                            ?: (item as? ReplyThreadItem.FetchedEvent)?.rawJson
                        val pretty = raw?.toPrettyJson() ?: return@run ActionResult.Inapplicable
                        if (action == Action.Event.CopyEventSource) {
                            copyToClipboard(pretty, Res.string.command_copy_name_event_source.toStringHolder())
                        } else {
                            viewInExternalApp(pretty, ".json")
                        }
                    }

                    Action.Event.DownloadFile -> downloadFileAndPersist(context, content, timestamp)

                    Action.Event.DownloadFileAndOpen -> {
                        val source = content?.mediaSource() ?: return@run ActionResult.Inapplicable
                        openAttachment(
                            viewModelScope,
                            sessionId,
                            roomId,
                            source,
                            timestamp,
                            content.mediaMimetype(),
                            content.mediaFilename(),
                        )
                    }

                    Action.Event.ToggleReactionKey -> {
                        val reaction = args.firstOrNull().orActionValidationError()
                        val timeline = timelineSource.value?.timeline
                            ?: return@run ActionResult.Failure("Timeline not ready")
                        launchActionAsync(
                            "toggleReaction",
                            viewModelScope,
                            Dispatchers.IO,
                            "toggleReaction",
                            notifyProcessing = true,
                        ) {
                            timeline.toggleReaction(reaction, eventOrTransactionId)
                            ActionResult.Success()
                        }
                    }

                    Action.Event.Redact -> {
                        if (content == null || content is RedactedContent) return@run ActionResult.Inapplicable
                        val timeline = timelineSource.value?.timeline
                            ?: return@run ActionResult.Failure("Timeline not ready")
                        val senderName = if (senderId != null && senderProfile != null) {
                            senderProfile.getDisambiguatedDisplayName(senderId)
                        } else {
                            senderId?.value ?: ""
                        }
                        val isMessage = content is MessageContent
                        val prompt = when {
                            isOwn && isMessage -> Res.string.action_redact_message_prompt.toStringHolder()
                            isOwn -> Res.string.action_redact_event_prompt.toStringHolder()
                            isMessage -> Res.string.action_redact_message_by_sender_prompt.toStringHolder(senderName.toStringHolder())
                            else -> Res.string.action_redact_event_by_sender_prompt.toStringHolder(senderName.toStringHolder())
                        }
                        withCriticalActionConfirmation(
                            prompt = prompt,
                            confirmText = Res.string.action_redact.toStringHolder(),
                        ) {
                            launchActionAsync(
                                "redact/$eventId",
                                viewModelScope,
                                Dispatchers.IO,
                                "redact/$eventId",
                                notifyProcessing = true,
                            ) {
                                timeline.redactEvent(eventOrTransactionId, reason = null).toActionResult()
                            }
                        }
                    }

                    Action.Event.RevealMedia -> {
                        if ((content as? MessageContent)?.type?.shouldApplyMediaPolicy() != true) {
                            return@run ActionResult.Inapplicable
                        }
                        _mediaPolicy.update { it.reveal(eventId) }
                        ActionResult.Success()
                    }

                    Action.Event.HideMedia -> {
                        if ((content as? MessageContent)?.type?.shouldApplyMediaPolicy() != true) {
                            return@run ActionResult.Inapplicable
                        }
                        _mediaPolicy.update { it.hide(eventId) }
                        ActionResult.Success()
                    }

                    Action.Event.ToggleMedia -> {
                        if ((content as? MessageContent)?.type?.shouldApplyMediaPolicy() != true) {
                            return@run ActionResult.Inapplicable
                        }
                        _mediaPolicy.update { it.toggle(eventId) }
                        ActionResult.Success()
                    }

                    Action.Event.ExpandDetails -> {
                        formatInteractionState ?: return@run ActionResult.Inapplicable
                        if (formatInteractionState.expandableItems.isEmpty()) return@run ActionResult.Inapplicable
                        formatInteractionState.expandedItems.value = formatInteractionState.expandableItems
                        ActionResult.Success()
                    }

                    Action.Event.CollapseDetails -> {
                        formatInteractionState ?: return@run ActionResult.Inapplicable
                        if (formatInteractionState.expandableItems.isEmpty()) return@run ActionResult.Inapplicable
                        formatInteractionState.expandedItems.value = emptySet()
                        ActionResult.Success()
                    }

                    Action.Event.ToggleDetails -> {
                        formatInteractionState ?: return@run ActionResult.Inapplicable
                        if (formatInteractionState.expandableItems.isEmpty()) return@run ActionResult.Inapplicable
                        formatInteractionState.expandedItems.value =
                            if (formatInteractionState.expandedItems.value.size < formatInteractionState.expandableItems.size) {
                                formatInteractionState.expandableItems
                            } else {
                                emptySet()
                            }
                        ActionResult.Success()
                    }

                    else -> ActionResult.Inapplicable
                }
            }

            override fun impliedArguments(): List<Pair<ActionArgumentPrimitive, String>> = listOfNotNull(
                ActionArgumentPrimitive.SessionId to sessionId.value,
                ActionArgumentPrimitive.RoomId to roomId.value,
                ActionArgumentPrimitive.EventId to eventId.value,
            )
        }
    }

    private fun downloadFileAndPersist(
        context: ActionContext,
        content: EventContent?,
        timestamp: Long,
    ): ActionResult {
        val mediaSource = content?.mediaSource() ?: return ActionResult.Inapplicable
        val filename = content.mediaFilename()
        val mimeType = content.mediaMimetype()
        return context.launchActionAsync(
            "downloadFile",
            viewModelScope,
            Dispatchers.IO,
            "downloadFile_${mediaSource.safeUrl}",
        ) {
            val file = MediaDownloadRepo.requestAttachmentDownload(
                sessionId = sessionId,
                roomId = roomId,
                mediaSource = mediaSource,
                sourceTimestamp = timestamp,
                mimeType = mimeType,
                filename = filename,
            ).getOrNull() ?: return@launchActionAsync ActionResult.Failure("Failed to download attachment")
            val persisted = try {
                platformPersistDownload(context.platformContext, file, filename, mimeType)
            } catch (t: Throwable) {
                log.e("Failed to persist downloaded file", t)
                ActionResult.Failure(t.message ?: "Failed to persist downloaded file")
            }
            if (persisted !is ActionResult.Success) return@launchActionAsync persisted
            context.publishMessage(
                AppMessage(
                    if (platformHasUserFacingFilePaths) {
                        Res.string.toast_attachment_download_path_success.toStringHolder(file.path.toStringHolder())
                    } else {
                        Res.string.toast_attachment_download_success.toStringHolder()
                    }
                )
            )
            ActionResult.Success()
        }
    }

    companion object {
        fun factory(
            sessionId: SessionId,
            roomId: RoomId,
            eventId: EventId,
        ) = viewModelFactory {
            initializer {
                ReplyThreadViewModel(sessionId, roomId, eventId)
            }
        }
    }
}

private fun EventContent.mediaSource(): MediaSource? = when (this) {
    is StickerContent -> source
    is MessageContent -> (type as? MessageTypeWithAttachment)?.source
    is ProfileChangeContent -> avatarUrl?.let(::MediaSource)
    else -> null
}

private fun EventContent.mediaMimetype(): String? = when (this) {
    is MessageContent -> when (val type = type) {
        !is MessageTypeWithAttachment -> null
        is AudioMessageType -> type.info?.mimetype
        is FileMessageType -> type.info?.mimetype
        is ImageMessageType -> type.info?.mimetype
        is StickerMessageType -> type.info?.mimetype
        is VideoMessageType -> type.info?.mimetype
        is VoiceMessageType -> type.info?.mimetype
    }
    else -> null
}

private fun EventContent.mediaFilename(): String? = when (this) {
    is MessageContent -> (type as? MessageTypeWithAttachment)?.filename
    else -> null
}
