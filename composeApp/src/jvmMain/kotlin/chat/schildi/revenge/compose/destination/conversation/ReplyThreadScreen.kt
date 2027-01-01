package chat.schildi.revenge.compose.destination.conversation

import chat.schildi.revenge.compose.destination.inbox.currentChatAlias
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AddReaction
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CopyAll
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EmojiPeople
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import chat.schildi.lib.preferences.ComposerFormat
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.lib.preferences.toComposerFormatOrDefault
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.DateTimeFormat
import chat.schildi.revenge.Destination
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.LocalDestinationState
import chat.schildi.revenge.LocalMatrixBodyDrawStyle
import chat.schildi.revenge.LocalMatrixBodyFormatter
import chat.schildi.revenge.MessageFormatDefaults
import chat.schildi.revenge.actions.CopyActions
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.InteractionAction
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.actions.LocalKeyboardActionProvider
import chat.schildi.revenge.actions.LocalListActionProvider
import chat.schildi.revenge.actions.LocalRoomContextSuggestionsProvider
import chat.schildi.revenge.actions.actionProvider
import chat.schildi.revenge.actions.hierarchicalKeyboardActionProvider
import chat.schildi.revenge.actions.rememberListActions
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.components.ContextMenuActionEntry
import chat.schildi.revenge.compose.components.ContextMenuEntry
import chat.schildi.revenge.compose.components.LocalSessionId
import chat.schildi.revenge.compose.components.TopNavigation
import chat.schildi.revenge.compose.components.TopNavigationIcon
import chat.schildi.revenge.compose.components.WithContextMenu
import chat.schildi.revenge.compose.composer.ComposerSuggestions
import chat.schildi.revenge.compose.composer.SendButton
import chat.schildi.revenge.compose.destination.conversation.event.EventContentLayout
import chat.schildi.revenge.compose.destination.conversation.event.ReadReceiptsRow
import chat.schildi.revenge.compose.destination.conversation.event.message.TimestampOverlayContent
import chat.schildi.revenge.compose.destination.conversation.event.message.timestampOverlayContent
import chat.schildi.revenge.compose.destination.conversation.event.message.toInlineContent
import chat.schildi.revenge.compose.destination.conversation.event.reaction.ReactionContent
import chat.schildi.revenge.compose.destination.conversation.virtual.PagingIndicator
import chat.schildi.revenge.compose.destination.conversation.event.message.LocalLongMessageCollapseState
import chat.schildi.revenge.compose.destination.conversation.event.message.rememberLongMessageCollapseState
import chat.schildi.revenge.compose.focus.FocusContainer
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.compose.focus.rememberFocusId
import chat.schildi.revenge.config.keybindings.Action
import chat.schildi.revenge.config.keybindings.DestinationEnum
import chat.schildi.revenge.matrixBodyDrawStyle
import chat.schildi.revenge.matrixBodyFormatter
import chat.schildi.revenge.compose.destination.conversation.event.LocalChatLinks
import chat.schildi.revenge.compose.destination.conversation.event.rememberChatLinks
import chat.schildi.revenge.model.LocalMediaPolicy
import chat.schildi.revenge.model.conversation.ConversationPermissions
import chat.schildi.revenge.model.conversation.LocalEventActionViewModel
import chat.schildi.revenge.model.conversation.ReplyPlaceholderReason
import chat.schildi.revenge.model.conversation.ReplyThreadItem
import chat.schildi.revenge.model.conversation.ReplyThreadViewModel
import chat.schildi.revenge.model.conversation.TimestampSettings
import chat.schildi.revenge.model.shouldApplyMediaPolicy
import chat.schildi.revenge.plaintext.EventTextFormat
import chat.schildi.revenge.preferences.value
import chat.schildi.revenge.publishTitle
import chat.schildi.revenge.viewModelKey
import chat.schildi.theme.LocalMessageStyle
import chat.schildi.theme.scExposures
import com.beeper.android.messageformat.composer.MatrixMarkdownTextField
import com.beeper.android.messageformat.rememberMatrixFormatInteractionState
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.timeline.item.event.EventCanBeEdited
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.EventReaction
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.matrix.api.timeline.item.event.getDisplayName
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_back
import shire.res.generated.resources.action_copy_body
import shire.res.generated.resources.action_copy_event_source
import shire.res.generated.resources.action_download
import shire.res.generated.resources.action_download_and_open
import shire.res.generated.resources.action_react
import shire.res.generated.resources.action_redact
import shire.res.generated.resources.action_reply
import shire.res.generated.resources.action_retry_send
import shire.res.generated.resources.action_send_anyway
import shire.res.generated.resources.action_thread
import shire.res.generated.resources.action_view_event_source
import shire.res.generated.resources.action_view_reactions
import shire.res.generated.resources.action_view_user
import shire.res.generated.resources.reply_thread_count
import shire.res.generated.resources.reply_thread_deleted_parent
import shire.res.generated.resources.reply_thread_error
import shire.res.generated.resources.reply_thread_jump_to_chat
import shire.res.generated.resources.reply_thread_level
import shire.res.generated.resources.reply_thread_load_more
import shire.res.generated.resources.reply_thread_loading
import shire.res.generated.resources.reply_thread_loading_more
import shire.res.generated.resources.reply_thread_missing_parent
import shire.res.generated.resources.reply_thread_more_replies_hint
import shire.res.generated.resources.reply_thread_no_replies
import shire.res.generated.resources.reply_thread_opened_level
import shire.res.generated.resources.reply_thread_replying
import shire.res.generated.resources.reply_thread_reset
import shire.res.generated.resources.reply_thread_retry
import shire.res.generated.resources.reply_thread_send_error
import shire.res.generated.resources.reply_thread_title
import shire.res.generated.resources.reply_thread_undecryptable_parent

private val REPLY_INDENT_STEP = 10.dp

@Composable
fun ReplyThreadScreen(
    destination: Destination.ReplyThread,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
) {
    val viewModel: ReplyThreadViewModel = viewModel(
        key = viewModelKey(destination),
        factory = ReplyThreadViewModel.factory(
            destination.sessionId,
            destination.roomId,
            destination.eventId,
        ),
    )
    publishTitle(viewModel)

    val loadFailed by viewModel.loadFailed.collectAsState()
    val threadState = viewModel.state.collectAsState().value
    val roomInfo = viewModel.roomInfo.collectAsState().value
    val roomName = currentChatAlias(viewModel.sessionId, viewModel.roomInfo) ?: roomInfo?.name
    val roomMembersById = viewModel.roomMembersById.collectAsState().value
    val roomPermissions = viewModel.roomPermissions.collectAsState().value
    val timestampSettings = viewModel.timestampSettings.collectAsState().value
    val listState = rememberLazyListState()

    LaunchedEffect(viewModel) {
        viewModel.retryAncestors()
    }

    val focusIndex = threadState?.items?.indexOfFirst { it.isFocus } ?: -1
    val replyCount = if (threadState == null || focusIndex < 0) 0 else threadState.items.size - focusIndex - 1
    val peek = with(LocalDensity.current) { 56.dp.roundToPx() }
    var scrolledToFocus by remember(destination) { mutableStateOf(false) }
    LaunchedEffect(destination, focusIndex, threadState?.isLoadingAncestors) {
        if (scrolledToFocus || threadState == null || threadState.isLoadingAncestors) return@LaunchedEffect
        if (focusIndex >= 0) {
            scrolledToFocus = true
            if (!listState.isScrollInProgress) listState.scrollToItem(focusIndex, -peek)
        }
    }

    BoxWithConstraints(
        modifier
            .windowInsetsPadding(
                WindowInsets.safeDrawing,
            )
            .fillMaxSize()
    ) {
        val compact = maxWidth < 600.dp
        val rowPadding = if (compact) 12.dp else Dimens.windowPadding
        val style = LocalMessageStyle.current
        val messageStyle = (if (compact) style.copy(avatarSize = 28.dp, otherSideMargin = 16.dp) else style).let {
            if (roomInfo?.isDirect == true) {
                it.maybeHideIncomingSender(
                    maxWidth,
                    isUniqueSender = roomInfo.joinedMembersCount == 2L,
                )
            } else {
                it
            }
        }

        val chatLinks = rememberChatLinks(viewModel.sessionId)
        FocusContainer(
            LocalEventActionViewModel provides viewModel,
            LocalRoomContextSuggestionsProvider provides viewModel.roomContextSuggestionsProvider,
            LocalKeyboardActionProvider provides viewModel.roomActionProvider.hierarchicalKeyboardActionProvider(),
            LocalListActionProvider provides rememberListActions(listState),
            LocalChatLinks provides chatLinks,
            LocalMatrixBodyFormatter provides matrixBodyFormatter(onChatLink = chatLinks),
            LocalMatrixBodyDrawStyle provides matrixBodyDrawStyle(),
            LocalMediaPolicy provides viewModel.mediaPolicy.collectAsState().value,
            LocalMessageStyle provides messageStyle,
            LocalLongMessageCollapseState provides rememberLongMessageCollapseState(focusedEventId = destination.eventId, listState = listState, reverseLayout = false),
            role = FocusRole.DESTINATION_ROOT_CONTAINER,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(contentModifier.fillMaxSize().imePadding()) {
                val destinationState = LocalDestinationState.current
                val keyHandler = LocalKeyboardActionHandler.current
                TopNavigation {
                    TopNavigationIcon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.action_back)) {
                        destinationState?.closeScreen(keyHandler)
                    }
                    val protocol = roomInfo?.bridgeState?.firstOrNull { it.protocol?.avatarUrl != null }?.protocol
                    protocol?.avatarUrl?.let { url ->
                        val name = protocol.displayName ?: protocol.id ?: destination.roomId.value
                        AvatarImage(MediaSource(url), 20.dp, name, Modifier.padding(2.dp), contentDescription = name)
                    }
                    Column(Modifier.weight(1f)) {
                        val title = stringResource(Res.string.reply_thread_title)
                        val count = pluralStringResource(Res.plurals.reply_thread_count, replyCount, replyCount)
                        val suffix = if (threadState?.mayHaveMoreReplies == true) "+" else ""
                        Text(if (focusIndex < 0) title else "$title · $count$suffix", style = MaterialTheme.typography.titleMedium)
                        roomName?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                if (loadFailed) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = rowPadding), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(Res.string.reply_thread_error),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = viewModel::retryLoading) {
                            Text(stringResource(Res.string.reply_thread_retry))
                        }
                    }
                }
                if (threadState == null || threadState.items.isEmpty()) {
                    if (loadFailed) return@Column
                    ThreadLoading(
                        stringResource(Res.string.reply_thread_loading),
                        Modifier.weight(1f),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(Dimens.Conversation.messageSameSenderPadding),
                    ) {
                        if (threadState.isLoadingAncestors) {
                            item(key = "loading_ancestors", contentType = "loading") {
                                PagingIndicator(Modifier.padding(vertical = Dimens.listPadding))
                            }
                        }

                        itemsIndexed(
                            items = threadState.items,
                            key = { _, item -> item.row.eventId },
                            contentType = { _, item -> item::class },
                        ) { index, item ->
                            val previous = threadState.items.getOrNull(index - 1)
                            ReplyThreadRow(
                                viewModel = viewModel,
                                item = item,
                                previewParent = item.row.previewParentIndex?.let { threadState.items[it] },
                                horizontalPadding = rowPadding,
                                sameSender = compact && previous != null && !previous.isFocus && !item.isFocus &&
                                    item.row.previewParentIndex == null && previous.row.indent == item.row.indent &&
                                    previous.sender != null && previous.sender == item.sender,
                                roomMembersById = roomMembersById,
                                roomPermissions = roomPermissions,
                                timestampSettings = timestampSettings,
                            )
                        }
                    }
                    if (threadState.isLoadingReplies) {
                        ThreadLoading(stringResource(Res.string.reply_thread_loading_more))
                    } else if (!loadFailed && threadState.mayHaveMoreReplies) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Dimens.windowPadding, vertical = Dimens.listPadding),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.reply_thread_more_replies_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = viewModel::loadMoreReplies) {
                                Text(stringResource(Res.string.reply_thread_load_more))
                            }
                        }
                    } else if (!loadFailed && !threadState.isLoadingAncestors && focusIndex >= 0 && replyCount == 0) {
                        Text(
                            stringResource(Res.string.reply_thread_no_replies),
                            Modifier.align(Alignment.CenterHorizontally).padding(Dimens.listPadding),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (roomPermissions?.canSendMessages == true) {
                        androidx.compose.runtime.key(viewModel) {
                            ReplyBar(viewModel, threadState.items)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplyBar(model: ReplyThreadViewModel, items: ImmutableList<ReplyThreadItem>) {
    // Bind both send actions to the parent displayed in this composition.
    val composer = model.composer.collectAsState().value
    val target = items.firstOrNull { it.eventId == composer.target }
    val latestComposer by rememberUpdatedState(composer)
    val keys = remember(model) { model.composerKeys { latestComposer } }
    val focus = remember { FocusRequester() }
    val request by model.focusRequest.collectAsState()
    var handled by remember { mutableStateOf(request) }
    val draft = composer.draft.snapshot()
    val format = ScPrefs.PREFERRED_MESSAGE_FORMAT.value().toComposerFormatOrDefault()
    val features by model.roomMarkdownFeatures.collectAsState()
    val suggestions by model.suggestions.collectAsState()
    val color = MaterialTheme.colorScheme.onSurface
    val style = LocalMessageStyle.current.textStyle.copy(color = color)
    val ready = target?.canReply == true
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (ready) stringResource(Res.string.reply_thread_replying, replyPreview(requireNotNull(target)))
                else stringResource(Res.string.reply_thread_missing_parent),
                Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
            )
            if (composer.target != model.focusEventId) {
                TextButton(
                    enabled = !composer.sending && items.any { it.isFocus && it.canReply },
                    onClick = { model.selectReply(model.focusEventId) },
                ) {
                    Text(stringResource(Res.string.reply_thread_reset))
                }
            }
        }
        if (composer.failed) {
            Text(stringResource(Res.string.reply_thread_send_error), color = MaterialTheme.colorScheme.error)
        }
        if (!ready) return@Column
        LaunchedEffect(request) {
            if (request != handled) {
                handled = request
                focus.requestFocus()
            }
        }
        if (!composer.sending && suggestions.suggestions.isNotEmpty()) {
            ComposerSuggestions(suggestions, model::confirmSuggestion, Modifier.heightIn(max = 112.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            MatrixMarkdownTextField(
                state = composer.draft.textFieldState,
                features = if (format == ComposerFormat.MARKDOWN) features else emptySet(),
                inputTransformation = InputTransformation { if (model.composer.value.sending) revertAllChanges() },
                allowFormattedPaste = format == ComposerFormat.MARKDOWN,
                allowPasteRoomMentions = model.canPingRoom.collectAsState().value,
                modifier = Modifier.weight(1f)
                    .keyFocusable(
                        role = FocusRole.MESSAGE_COMPOSER,
                        focusRequester = focus,
                        actionProvider = actionProvider(keyActions = keys.hierarchicalKeyboardActionProvider()),
                        shape = Dimens.Conversation.Composer.shape,
                    ),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = ScPrefs.COMPOSER_MAX_LINES.value()),
                textStyle = style,
                preFormatStyle = MessageFormatDefaults.composerParseStyle,
                formatter = matrixBodyFormatter(forComposer = true),
                drawStyle = matrixBodyDrawStyle(forComposer = true),
                cursorBrush = SolidColor(color),
                placeholder = { Text(stringResource(Res.string.action_reply)) },
                inlineContent = { it.toInlineContent(style, color) },
                decorator = { content ->
                    Box(Modifier.heightIn(min = Dimens.Conversation.Composer.minHeight)
                        .padding(Dimens.Conversation.Composer.innerPadding), contentAlignment = Alignment.CenterStart) {
                        content()
                    }
                },
            )
            SendButton(
                enabled = !composer.sending && !draft.isEmpty() && draft.bodyValidationError() == null,
                onClick = { model.sendReply(composer) },
            )
        }
    }
}

@Composable
private fun ThreadLoading(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = Dimens.listPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), strokeWidth = 2.dp)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val ReplyThreadItem.sender: UserId?
    get() = when (this) {
        is ReplyThreadItem.TimelineEvent -> event.sender
        is ReplyThreadItem.FetchedEvent -> senderId
        is ReplyThreadItem.Placeholder -> null
    }

@Composable
private fun ReplyThreadRow(
    viewModel: ReplyThreadViewModel,
    item: ReplyThreadItem,
    roomMembersById: ImmutableMap<UserId, RoomMember>,
    roomPermissions: ConversationPermissions?,
    timestampSettings: TimestampSettings,
    horizontalPadding: Dp,
    previewParent: ReplyThreadItem?,
    sameSender: Boolean,
    modifier: Modifier = Modifier,
) {
    val indentDepth = item.row.indent
    val indentStart = REPLY_INDENT_STEP * indentDepth
    val guideColor = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.scExposures.accentColor
    val description = stringResource(
        if (item.isFocus) Res.string.reply_thread_opened_level else Res.string.reply_thread_level,
        item.row.depth,
    )
    val focusBg = if (item.isFocus) {
        accent.copy(alpha = if (MaterialTheme.scExposures.isDarkTheme) 0.14f else 0.12f)
    } else {
        Color.Transparent
    }

    val indentModifier = modifier
        .fillMaxWidth()
        .semantics { stateDescription = description }
        .padding(start = indentStart)
        .background(focusBg, Dimens.Conversation.messageBubbleShape)
        .let { base ->
            if (item.isFocus) {
                base.drawBehind {
                    val width = 3.dp.toPx()
                    drawLine(accent, Offset(width / 2, 0f), Offset(width / 2, size.height), width)
                }
            } else if (indentDepth > 0) {
                base.drawBehind {
                    val x = 4.dp.toPx()
                    drawLine(
                        color = guideColor,
                        start = Offset(x, 2.dp.toPx()),
                        end = Offset(x, size.height - 2.dp.toPx()),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
            } else {
                base
            }
        }

    when (item) {
        is ReplyThreadItem.Placeholder -> {
            ReplyPlaceholderRow(
                previewParent = previewParent,
                item = item,
                roomMembersById = roomMembersById,
                modifier = indentModifier
                    .keyFocusable(role = FocusRole.LIST_ITEM)
                    .padding(horizontal = horizontalPadding, vertical = 4.dp),
            )
        }
        is ReplyThreadItem.TimelineEvent,
        is ReplyThreadItem.FetchedEvent -> {
            val focusId = rememberFocusId()
            val messageMetadata = when (item) {
                is ReplyThreadItem.TimelineEvent -> item.messageMetadata
                is ReplyThreadItem.FetchedEvent -> item.messageMetadata
            }
            val formatInteractionState = messageMetadata?.preFormattedContent?.let {
                rememberMatrixFormatInteractionState(it)
            }
            val menuEntries = replyThreadContextMenu(
                item = item,
                sessionId = viewModel.sessionId,
                roomId = viewModel.roomId,
                permissions = roomPermissions,
            )
            val keyActions = remember(viewModel, item, formatInteractionState) {
                viewModel.getKeyboardActionProviderForItem(item, formatInteractionState)
            }.hierarchicalKeyboardActionProvider()
            val copyActions = remember(item) {
                CopyActions(
                    accessPlaintextSuspend = {
                        when (item) {
                            is ReplyThreadItem.TimelineEvent -> EventTextFormat.eventToTextSuspend(
                                content = item.event.content,
                                messageMetadata = item.messageMetadata,
                                senderProfile = item.event.senderProfile,
                                senderId = item.event.sender,
                            )
                            is ReplyThreadItem.FetchedEvent -> EventTextFormat.eventToTextSuspend(
                                content = item.content,
                                messageMetadata = item.messageMetadata,
                                senderProfile = item.senderProfile,
                                senderId = item.senderId,
                            )
                        }
                    },
                    accessUserId = {
                        when (item) {
                            is ReplyThreadItem.TimelineEvent -> item.event.sender.value
                            is ReplyThreadItem.FetchedEvent -> item.senderId.value
                        }
                    },
                )
            }

            val content = when (item) {
                is ReplyThreadItem.TimelineEvent -> item.event.content
                is ReplyThreadItem.FetchedEvent -> item.content
            }
            val shouldApplyMediaPolicy = (content as? MessageContent)?.type?.shouldApplyMediaPolicy() == true
            val mediaPolicy = if (shouldApplyMediaPolicy) LocalMediaPolicy.current else null
            val id = item.eventId
            val primaryAction = if (id == null) null else if (mediaPolicy != null && !mediaPolicy.shouldShow(id)) {
                InteractionAction.HandleAction(focusId, Action.Event.RevealMedia)
            } else {
                InteractionAction.Navigate {
                    Destination.Conversation(
                        sessionId = viewModel.sessionId,
                        roomId = viewModel.roomId,
                        timelineParams = CreateTimelineParams.Focused(id),
                    )
                }
            }

            WithContextMenu(focusId, menuEntries) { openContextMenu ->
                Column(
                    modifier = indentModifier
                        .keyFocusable(
                            role = FocusRole.LIST_ITEM,
                            id = focusId,
                            actionProvider = actionProvider(
                                keyActions = keyActions,
                                primaryAction = primaryAction,
                                secondaryAction = openContextMenu,
                                copyActions = copyActions,
                            ),
                        )
                        .padding(horizontal = horizontalPadding, vertical = 2.dp),
                ) {
                    if (previewParent != null) ReplyParentPreview(previewParent)
                    when (item) {
                        is ReplyThreadItem.TimelineEvent -> {
                            val overlay = remember(item.event, timestampSettings) {
                                runCatching { item.event.timestampOverlayContent(timestampSettings) }
                            }
                            if (overlay.isFailure) {
                                Text(stringResource(Res.string.reply_thread_error), color = MaterialTheme.colorScheme.error)
                                return@Column
                            }
                            EventContentLayout(
                                eventId = item.eventId,
                                content = item.event.content,
                                messageMetadata = item.messageMetadata,
                                formatInteractionState = formatInteractionState,
                                senderId = item.event.sender,
                                senderProfile = item.event.senderProfile,
                                isOwn = item.event.isOwn,
                                timestamp = overlay.getOrNull(),
                                isSameAsPreviousSender = sameSender,
                                inReplyTo = null,
                                threadInfo = item.event.threadInfo(),
                                roomMembersById = roomMembersById,
                                timelineItemDebugInfoProvider = item.event.timelineItemDebugInfoProvider,
                            )
                            if (item.event.reactions.isNotEmpty()) {
                                ReplyThreadReactionsRow(
                                    viewModel = viewModel,
                                    eventOrTransactionId = EventOrTransactionId.from(
                                        item.event.eventId,
                                        item.event.transactionId,
                                    ),
                                    reactions = item.event.reactions,
                                    messageIsOwn = item.event.isOwn,
                                )
                            }
                            ReadReceiptsRow(
                                receipts = item.event.receipts,
                                roomMembersById = roomMembersById,
                            )
                        }
                        is ReplyThreadItem.FetchedEvent -> {
                            val timestampOverlay = remember(item.timestamp, item.content) {
                                item.timestamp?.let { ts ->
                                    TimestampOverlayContent(
                                        timestamp = DateTimeFormat.formatTime(DateTimeFormat.timestampToDateTime(ts)),
                                        isEdited = (item.content as? EventCanBeEdited)?.isEdited == true,
                                        isSending = false,
                                        sendError = null,
                                        messageShield = null,
                                    )
                                }
                            }
                            EventContentLayout(
                                eventId = item.eventId,
                                content = item.content,
                                messageMetadata = item.messageMetadata,
                                formatInteractionState = formatInteractionState,
                                senderId = item.senderId,
                                senderProfile = item.senderProfile,
                                isOwn = item.isOwn,
                                timestamp = timestampOverlay,
                                isSameAsPreviousSender = sameSender,
                                inReplyTo = null,
                                threadInfo = null,
                                roomMembersById = roomMembersById,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun replyPreview(parent: ReplyThreadItem): String =
    when (parent) {
        is ReplyThreadItem.Placeholder -> placeholderLabel(parent.reason)
        is ReplyThreadItem.TimelineEvent -> with(parent.event) {
            val name = senderProfile.getDisplayName() ?: sender.value
            val text = EventTextFormat.eventToText(content, parent.messageMetadata, senderProfile, sender, stripNewlines = true)
            "$name: $text"
        }
        is ReplyThreadItem.FetchedEvent -> with(parent) {
            val name = senderProfile.getDisplayName() ?: senderId.value
            val text = EventTextFormat.eventToText(content, messageMetadata, senderProfile, senderId, stripNewlines = true)
            "$name: $text"
        }
    }

@Composable
private fun ReplyParentPreview(parent: ReplyThreadItem) {
    Text(
        text = "↳ ${replyPreview(parent)}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun placeholderLabel(reason: ReplyPlaceholderReason): String = when (reason) {
    ReplyPlaceholderReason.MISSING -> stringResource(Res.string.reply_thread_missing_parent)
    ReplyPlaceholderReason.DELETED -> stringResource(Res.string.reply_thread_deleted_parent)
    ReplyPlaceholderReason.UNDECRYPTABLE -> stringResource(Res.string.reply_thread_undecryptable_parent)
}

@Composable
private fun ReplyPlaceholderRow(
    item: ReplyThreadItem.Placeholder,
    previewParent: ReplyThreadItem?,
    roomMembersById: ImmutableMap<UserId, RoomMember>,
    modifier: Modifier = Modifier,
) {
    val senderLabel = item.senderId?.let { id ->
        roomMembersById[id]?.displayName ?: id.value
    }
    val timeLabel = item.timestamp?.let { DateTimeFormat.formatTimestampAsDateOrTime(it) }
    Box(
        modifier = modifier
            .background(
                MaterialTheme.colorScheme.surfaceContainerLow,
                Dimens.Conversation.messageBubbleShape,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (previewParent != null) ReplyParentPreview(previewParent)
            if (senderLabel != null || timeLabel != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (senderLabel != null) {
                        Text(
                            text = senderLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (timeLabel != null) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                text = placeholderLabel(item.reason),
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReplyThreadReactionsRow(
    viewModel: ReplyThreadViewModel,
    eventOrTransactionId: EventOrTransactionId,
    reactions: ImmutableList<EventReaction>,
    messageIsOwn: Boolean,
) {
    val alignment = if (messageIsOwn) Alignment.End else Alignment.Start
    val selfId = LocalSessionId.current
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                top = Dimens.Conversation.reactionPaddingVertical,
                start = if (messageIsOwn) {
                    LocalMessageStyle.current.otherSideMarginOutgoing
                } else {
                    LocalMessageStyle.current.avatarReservation
                },
                end = if (messageIsOwn) 0.dp else LocalMessageStyle.current.otherSideMargin,
            ),
        verticalArrangement = Arrangement.spacedBy(Dimens.Conversation.reactionPaddingVertical),
        horizontalArrangement = Arrangement.spacedBy(
            Dimens.Conversation.reactionPaddingHorizontal,
            alignment,
        ),
    ) {
        reactions.forEach { reaction ->
            val includesSelf = reaction.senders.any { it.senderId == selfId }
            Row(
                modifier = Modifier
                    .background(
                        if (includesSelf) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        Dimens.Conversation.reactionShape,
                    )
                    .let {
                        if (includesSelf) it.border(1.dp, MaterialTheme.colorScheme.onSurface, Dimens.Conversation.reactionShape)
                        else it
                    }
                    .keyFocusable(
                        role = FocusRole.NESTED_AUX_ITEM,
                        actionProvider = actionProvider(
                            primaryAction = InteractionAction.Invoke {
                                viewModel.toggleReaction(eventOrTransactionId, reaction.key)
                            },
                        ),
                    )
                    .heightIn(min = 36.dp)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReactionContent(
                    reaction.key,
                    reaction.shortcode,
                    MaterialTheme.typography.bodySmall,
                )
                if (reaction.senders.size > 1) {
                    Text(
                        text = reaction.senders.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun replyThreadContextMenu(
    item: ReplyThreadItem,
    sessionId: SessionId,
    roomId: RoomId,
    permissions: ConversationPermissions?,
): ImmutableList<ContextMenuEntry> {
    val id = item.eventId
    if (id == null) {
        val failed = (item as? ReplyThreadItem.TimelineEvent)?.event?.localSendState as? LocalEventSendState.Failed
        if (failed == null || permissions?.canSendMessages != true) return persistentListOf()
        return persistentListOf(ContextMenuActionEntry(
            (if (failed is LocalEventSendState.Failed.VerifiedUserHasUnsignedDevice)
                Res.string.action_send_anyway else Res.string.action_retry_send).toStringHolder(),
            rememberVectorPainter(Icons.Default.Refresh),
            Action.Event.RetrySend,
        ))
    }
    val content = when (item) {
        is ReplyThreadItem.TimelineEvent -> item.event.content
        is ReplyThreadItem.FetchedEvent -> item.content
        is ReplyThreadItem.Placeholder -> return persistentListOf()
    }
    val messageContent = content as? MessageContent
    val senderId = when (item) {
        is ReplyThreadItem.TimelineEvent -> item.event.sender
        is ReplyThreadItem.FetchedEvent -> item.senderId
    }
    val isOwn = when (item) {
        is ReplyThreadItem.TimelineEvent -> item.event.isOwn
        is ReplyThreadItem.FetchedEvent -> item.isOwn
    }
    val hasReactions = (item as? ReplyThreadItem.TimelineEvent)?.event?.reactions?.isNotEmpty() == true
    val hasRawSource = item is ReplyThreadItem.TimelineEvent || (item is ReplyThreadItem.FetchedEvent && item.rawJson != null)
    val showDevTools = ScPrefs.DEV_QUICK_OPTIONS.value()

    return listOfNotNull(
        ContextMenuActionEntry(
            Res.string.action_thread.toStringHolder(),
            rememberVectorPainter(Icons.Default.Gesture),
            Action.Navigation.NavigateAuto,
            actionArgs = persistentListOf(DestinationEnum.ReplyThread.destName, sessionId.value, roomId.value, id.value),
            keyboardShortcut = Key.T,
        ).takeIf { !item.isFocus },
        ContextMenuActionEntry(
            Res.string.reply_thread_jump_to_chat.toStringHolder(),
            rememberVectorPainter(Icons.Default.Navigation),
            Action.Event.FocusEvent,
            keyboardShortcut = Key.J,
        ),
        ContextMenuActionEntry(
            Res.string.action_reply.toStringHolder(),
            rememberVectorPainter(Icons.AutoMirrored.Default.Reply),
            Action.Event.ComposeReply,
            keyboardShortcut = Key.R,
        ).takeIf { item.canReply && permissions?.canSendMessages == true },
        ContextMenuActionEntry(
            Res.string.action_download_and_open.toStringHolder(),
            rememberVectorPainter(Icons.Default.OpenWith),
            Action.Event.DownloadFileAndOpen,
            keyboardShortcut = Key.O,
        ).takeIf { messageContent?.type is MessageTypeWithAttachment },
        ContextMenuActionEntry(
            Res.string.action_download.toStringHolder(),
            rememberVectorPainter(Icons.Default.Download),
            Action.Event.DownloadFile,
            keyboardShortcut = Key.L,
        ).takeIf { messageContent?.type is MessageTypeWithAttachment },
        ContextMenuActionEntry(
            Res.string.action_react.toStringHolder(),
            rememberVectorPainter(Icons.Default.AddReaction),
            Action.Event.ComposeReaction,
            keyboardShortcut = Key.C,
        ).takeIf { messageContent != null && permissions?.canSendReactions ?: false },
        ContextMenuActionEntry(
            Res.string.action_view_reactions.toStringHolder(),
            rememberVectorPainter(Icons.Default.EmojiPeople),
            Action.Navigation.NavigateAuto,
            actionArgs = persistentListOf(
                DestinationEnum.MessageReactions.destName,
                sessionId.value,
                roomId.value,
                id.value,
            ),
            keyboardShortcut = Key.V,
        ).takeIf { hasReactions },
        ContextMenuActionEntry(
            Res.string.action_view_user.toStringHolder(),
            rememberVectorPainter(Icons.Default.Person),
            Action.Navigation.NavigateAuto,
            actionArgs = persistentListOf(
                DestinationEnum.UserDetails.destName,
                sessionId.value,
                senderId.value,
                roomId.value,
            ),
            keyboardShortcut = Key.U,
        ),
        ContextMenuActionEntry(
            Res.string.action_copy_body.toStringHolder(),
            rememberVectorPainter(Icons.Default.ContentCopy),
            Action.Event.CopyContent,
            keyboardShortcut = Key.Y,
        ).takeIf { messageContent != null },
        ContextMenuActionEntry(
            Res.string.action_redact.toStringHolder(),
            rememberVectorPainter(Icons.Default.Delete),
            Action.Event.Redact,
            critical = true,
            keyboardShortcut = Key.D,
        ).takeIf {
            item is ReplyThreadItem.TimelineEvent &&
                content !is RedactedContent &&
                ((isOwn && permissions?.canRedactOwn != false) || (!isOwn && permissions?.canRedactOther == true))
        },
        ContextMenuActionEntry(
            Res.string.action_view_event_source.toStringHolder(),
            rememberVectorPainter(Icons.Default.Code),
            Action.Event.ViewEventSource,
            keyboardShortcut = Key.S,
        ).takeIf { showDevTools && hasRawSource },
        ContextMenuActionEntry(
            Res.string.action_copy_event_source.toStringHolder(),
            rememberVectorPainter(Icons.Default.CopyAll),
            Action.Event.CopyEventSource,
        ).takeIf { showDevTools && hasRawSource },
    ).toPersistentList()
}
