package chat.schildi.revenge.compose.destination.conversation.event

import chat.schildi.revenge.model.mediaShape
import chat.schildi.revenge.recording
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import chat.schildi.revenge.media.ScopedMediaKey
import chat.schildi.revenge.compose.components.AttachmentProgress
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.selection_checked
import shire.res.generated.resources.selection_more
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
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
    WithContextMenu(
        focusId,
        event.contextMenu(
            viewModel,
            viewModel.sessionId,
            viewModel.roomId,
            roomPermissions,
            messageMetadata,
            currentThreadId,
        ),
    ) { openContextMenu ->
        val selected = viewModel.selectedMessages.collectAsState().value
        val selectable = event.eventId != null && event.content is MessageContent
        val checked = event.eventId?.let { it in selected } == true
        val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val attachment = (event.content as? MessageContent)?.type as? MessageTypeWithAttachment
        val opensMedia = attachment != null && !attachment.mediaShape().inlineAudio
        Box(
            (if (desktopSpeech) Modifier.hoverable(hover) else Modifier)
                // Desktop: Ctrl+click (Cmd+click on macOS) selects or deselects a message, like any desktop list.
                // Shift+click extends the selection up to this message.
                .pointerInput(selectable) {
                    if (!selectable) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            val mods = e.keyboardModifiers
                            if (e.type == PointerEventType.Press && e.buttons.isPrimaryPressed &&
                                (mods.isCtrlPressed || mods.isMetaPressed || mods.isShiftPressed)
                            ) {
                                if (mods.isShiftPressed) viewModel.selectRange(event) else viewModel.toggleSelection(event)
                                e.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
        ) {
            Column(
                modifier
                    .padding(start = if (checked) 24.dp else 0.dp)
                    .keyFocusable(
                        FocusRole.LIST_ITEM,
                        focusId,
                        // combinedClickable waits for the second tap when a double action is present.
                        onDoubleClick = if (!opensMedia && selectable && roomPermissions?.canSendReactions == true) ({
                            viewModel.toggleReaction(EventOrTransactionId.from(event.eventId, event.transactionId), "👍")
                            Unit
                        }) else null,
                        onLongPress = if (selectable) ({ viewModel.toggleSelection(event) }) else null,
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
                        audioControls = event.recording(viewModel.sessionId, viewModel.roomId, viewModel.roomInfo.collectAsState().value?.name)?.let { track ->
                            @androidx.compose.runtime.Composable {
                                RecordingControls(track, event.isOwn) { viewModel.timelineItemsState.value?.items.orEmpty().map { it.item } }
                            }
                        },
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
                        isSending = event.localSendState is LocalEventSendState.Sending ||
                            event.editSendState is LocalEventSendState.Sending ||
                            (event.eventId == null && event.localSendState !is LocalEventSendState.Sent),
                        modifier = modifier,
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
            if (attachment != null && opensMedia) {
                AttachmentProgress(
                    ScopedMediaKey(viewModel.sessionId, attachment.source.safeUrl),
                    Modifier.matchParentSize(),
                )
            }
            val spoken = event.reading(viewModel.sessionId)
            if (spoken != null && (isReading(spoken) || desktopSpeech && hover.collectIsHoveredAsState().value)) {
                Box(Modifier.align(if (event.isOwn) Alignment.TopStart else Alignment.TopEnd)) {
                    SpeechButton(spoken)
                }
            }
            if (selected.isNotEmpty()) {
                // Cover nested links, reactions and media while keeping vertical scrolling available.
                Box(Modifier.matchParentSize().background(
                    if (checked) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent
                ).semantics { if (selectable) this.selected = checked }.clickable {
                    if (selectable) viewModel.toggleSelection(event)
                })
                if (checked) {
                    Row(
                        Modifier.align(Alignment.CenterStart).background(MaterialTheme.colorScheme.surface),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.CheckCircle, stringResource(Res.string.selection_checked),
                            tint = MaterialTheme.colorScheme.primary)

                    }
                }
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
                when (val type = content.type) {
                    is MessageTypeWithAttachment -> if (mediaPolicy != null && !mediaPolicy.shouldShow(event.eventId)) {
                        InteractionAction.HandleAction(focusId, Action.Event.RevealMedia)
                    } else if (type.mediaShape().inlineAudio) {
                        null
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
