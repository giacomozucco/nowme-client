package chat.schildi.revenge.compose.destination.conversation.event

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.compose.destination.conversation.event.reaction.QuickReactionBar
import chat.schildi.revenge.media.AudioPlayback
import chat.schildi.revenge.media.audioPlaybackTarget
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.actions.ActionContext
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.actions.CopyActions
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.HierarchicalKeyboardActionProvider
import chat.schildi.revenge.actions.InteractionAction
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.actions.currentActionContext
import chat.schildi.revenge.actions.actionProvider
import chat.schildi.revenge.actions.hierarchicalKeyboardActionProvider
import chat.schildi.revenge.compose.components.WithContextMenu
import chat.schildi.revenge.compose.destination.conversation.LocalThreadId
import chat.schildi.revenge.compose.destination.conversation.event.message.timestampOverlayContent
import chat.schildi.revenge.compose.destination.conversation.event.reaction.ReactionsRow
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.compose.focus.rememberFocusId
import chat.schildi.revenge.config.keybindings.Action
import chat.schildi.revenge.model.conversation.ConversationViewModel
import chat.schildi.revenge.model.conversation.MessageMetadata
import chat.schildi.revenge.model.conversation.TimestampSettings
import chat.schildi.revenge.model.shouldApplyMediaPolicy
import chat.schildi.revenge.plaintext.EventTextFormat
import com.beeper.android.messageformat.MatrixFormatInteractionState
import com.beeper.android.messageformat.rememberMatrixFormatInteractionState
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.LocationMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import kotlinx.collections.immutable.ImmutableMap
import kotlin.math.min
import kotlin.uuid.Uuid

enum class EventHighlight {
    NONE,
    JUMP_TARGET,
    ACTION_TARGET,
}

@Composable
fun EventRow(
    viewModel: ConversationViewModel,
    event: EventTimelineItem,
    messageMetadata: MessageMetadata?,
    isSameAsPreviousSender: Boolean,
    roomMembersById: ImmutableMap<UserId, RoomMember>,
    highlight: EventHighlight,
    timestampSettings: TimestampSettings,
    modifier: Modifier = Modifier
) {
    val backgroundHighlightColor = animateColorAsState(
        if (highlight == EventHighlight.ACTION_TARGET) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
        } else {
            Color.Transparent
        }
    ).value
    val focusId = rememberFocusId()
    val formatInteractionState = messageMetadata?.preFormattedContent?.let {
        rememberMatrixFormatInteractionState(it)
    }
    val roomPermissions = viewModel.roomPermissions.collectAsState().value
    val currentThreadId = LocalThreadId.current
    // NowMe: one-click reactions, on hover (mouse) and at the top of the long-press menu
    val keyHandler = LocalKeyboardActionHandler.current
    val canQuickReact = event.content is MessageContent && roomPermissions?.canSendReactions == true
    val quickReactions = viewModel.quickReactions.collectAsState().value
    val ownReactions = remember(event.reactions, viewModel.sessionId) {
        event.reactions
            .filter { reaction -> reaction.senders.any { it.senderId == viewModel.sessionId } }
            .map { it.key }
            .toSet()
    }
    val quickReactionBar: @Composable (Modifier, Boolean) -> Unit = { barModifier, elevated ->
        QuickReactionBar(
            emojis = quickReactions,
            ownReactions = ownReactions,
            onReact = { emoji ->
                keyHandler.dismissContextMenu(focusId)
                viewModel.toggleReaction(EventOrTransactionId.from(event.eventId, event.transactionId), emoji)
            },
            onMore = {
                keyHandler.dismissContextMenu(focusId)
                keyHandler.handleAction(focusId, Action.Event.ComposeReaction)
            },
            modifier = barModifier,
            elevated = elevated,
        )
    }
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered = hoverSource.collectIsHoveredAsState().value
    val isTouch = keyHandler.lastPointerType.collectAsState().value == PointerType.Touch
    WithContextMenu(
        focusId,
        event.contextMenu(
            viewModel.sessionId,
            viewModel.roomId,
            roomPermissions,
            messageMetadata,
            currentThreadId,
        ),
        header = if (canQuickReact) {{
            quickReactionBar(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), false)
        }} else null,
    ) { openContextMenu ->
        Box(modifier.hoverable(hoverSource)) {
            Column(
                Modifier
                    .keyFocusable(
                        FocusRole.LIST_ITEM,
                        focusId,
                        actionProvider = actionProvider(
                            keyActions = eventRowKeyboardActionProvider(
                                viewModel,
                                event,
                                messageMetadata,
                                formatInteractionState,
                            ),
                            primaryAction = eventClickAction(focusId, viewModel, currentActionContext(), event),
                            secondaryAction = openContextMenu,
                            copyActions = eventCopyActions(event, messageMetadata),
                        ),
                    )
                    .background(backgroundHighlightColor, Dimens.Conversation.messageBubbleShape)
                    .drawJumpTargetDecoration(enabled = highlight == EventHighlight.JUMP_TARGET)
                    .padding(horizontal = Dimens.windowPadding)
            ) {
                val threadInfo = event.threadInfo()
                EventSwipeable(focusId, event.isOwn) { modifier ->
                    EventContentLayout(
                        eventId = event.eventId,
                        content = event.content,
                        messageMetadata = messageMetadata,
                        formatInteractionState = formatInteractionState,
                        senderId = event.sender,
                        senderProfile = event.senderProfile,
                        isOwn = event.isOwn,
                        timestamp = remember(event, timestampSettings) {
                            event.timestampOverlayContent(timestampSettings)
                        },
                        isSameAsPreviousSender = isSameAsPreviousSender,
                        inReplyTo = event.inReplyTo(),
                        threadInfo = threadInfo,
                        roomMembersById = roomMembersById,
                        timelineItemDebugInfoProvider = event.timelineItemDebugInfoProvider,
                        modifier = modifier,
                        audioPlayback = remember(event) {
                            (event.content as? MessageContent)?.type
                                ?.audioPlaybackTarget(viewModel.sessionId, viewModel.roomId, event.timestamp)
                        },
                    )
                }
                ReactionsRow(
                    viewModel = viewModel,
                    eventOrTransactionId = EventOrTransactionId.from(event.eventId, event.transactionId),
                    reactions = event.reactions,
                    roomMembersById = roomMembersById,
                    messageIsOwn = event.isOwn,
                )
                if (threadInfo is EventThreadInfo.ThreadRoot && event.eventId?.value != currentThreadId?.value) {
                    ThreadRootInfoRow(
                        threadInfo = threadInfo,
                        sessionId = viewModel.sessionId,
                        roomId = viewModel.roomId,
                        eventId = event.eventId,
                        messageIsOwn = event.isOwn,
                    )
                }
                ReadReceiptsRow(
                    receipts = event.receipts,
                    roomMembersById = roomMembersById,
                )
            }
            if (canQuickReact && isHovered && !isTouch && event.eventId != null) {
                quickReactionBar(
                    Modifier
                        .align(if (event.isOwn) Alignment.TopStart else Alignment.TopEnd)
                        .padding(horizontal = Dimens.windowPadding * 2),
                    true,
                )
            }
        }
    }
}

@Composable
private fun eventRowKeyboardActionProvider(
    viewModel: ConversationViewModel,
    event: EventTimelineItem,
    messageMetadata: MessageMetadata?,
    formatInteractionState: MatrixFormatInteractionState?,
): HierarchicalKeyboardActionProvider {
    val ownHandler = remember(viewModel, event) {
        viewModel.getKeyboardActionProviderForEvent(event, messageMetadata, formatInteractionState)
    }
    return ownHandler.hierarchicalKeyboardActionProvider()
}

@Composable
private fun eventClickAction(
    focusId: Uuid,
    viewModel: ConversationViewModel,
    context: ActionContext,
    event: EventTimelineItem,
): InteractionAction? {
    val keyHandler = LocalKeyboardActionHandler.current
    val shouldApplyMediaPolicy = (event.content as? MessageContent)?.type?.shouldApplyMediaPolicy() ?: false
    val mediaPolicy = if (shouldApplyMediaPolicy) {
        viewModel.mediaPolicy.collectAsState().value
    } else {
        null
    }
    return remember(viewModel, context, event, mediaPolicy) {
        if (viewModel.isSearchActive()) {
            event.eventId?.let { eventId ->
                return@remember InteractionAction.HandleAction(
                    focusId,
                    Action.Conversation.JumpToEventId,
                    listOf(eventId.value),
                )
            }
        }
        when (val content = event.content) {
            is MessageContent -> {
                // NowMe: audio and voice messages play inside the app
                val audioTarget = content.type.audioPlaybackTarget(viewModel.sessionId, viewModel.roomId, event.timestamp)
                if (audioTarget != null && AudioPlayback.isSupported) {
                    return@remember InteractionAction.Invoke {
                        AudioPlayback.toggle(audioTarget)
                        true
                    }
                }
                when (val type = content.type) {
                    is MessageTypeWithAttachment -> if (mediaPolicy != null && !mediaPolicy.shouldShow(event.eventId)) {
                        InteractionAction.HandleAction(focusId, Action.Event.RevealMedia)
                    } else {
                        InteractionAction.Invoke {
                            viewModel.downloadFileAndOpen(context, event) is ActionResult.Success
                        }
                    }
                    is LocationMessageType -> InteractionAction.Invoke {
                        keyHandler.openLink(type.geoUri) is ActionResult.Success
                    }
                    else -> null
                }
            }
            else -> null
        }
    }
}

@Composable
private fun eventCopyActions(
    event: EventTimelineItem,
    messageMetadata: MessageMetadata?,
) = remember(event, messageMetadata) {
    CopyActions(
        accessPlaintextSuspend = {
            if (event.content.isPlaintextCopyable()) {
                EventTextFormat.eventToTextSuspend(
                    content = event.content,
                    messageMetadata = messageMetadata,
                    senderProfile = event.senderProfile,
                    senderId = event.sender,
                )
            } else {
                null
            }
        },
        accessUserId = { event.sender.value },
    )
}

private fun EventContent.isPlaintextCopyable() = when (this) {
    is UnknownContent -> false
    else -> true
}

@Composable
fun Modifier.drawJumpTargetDecoration(
    enabled: Boolean,
): Modifier = if (enabled) {
    val color = MaterialTheme.colorScheme.error
    val paddingPx = LocalDensity.current.run { Dimens.windowPadding.toPx() / 2 }
    val widthPx = LocalDensity.current.run { Dimens.Conversation.newMessagesLineHeight.toPx() }

    drawBehind {
        val x = min(size.width/2, paddingPx)
        drawLine(
            color = color,
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = min(widthPx, size.width),
        )
    }
} else {
    this
}
