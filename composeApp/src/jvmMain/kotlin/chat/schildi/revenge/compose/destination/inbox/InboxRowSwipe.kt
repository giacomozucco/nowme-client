/*
 * NowMe: swipe actions on inbox rows (touch only).
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.compose.destination.inbox

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.compose.components.thenIf
import chat.schildi.revenge.config.keybindings.Action
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_mark_as_read
import shire.res.generated.resources.nowme_action_ask_naomi
import kotlin.math.absoluteValue
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

private data class InboxSwipeAction(
    val icon: ImageVector,
    val label: StringResource,
    /** Null: shown, but does nothing yet. */
    val execute: (() -> Unit)?,
)

private enum class InboxSwipeDirection { Neutral, Left, Right }

/**
 * Swipe right: mark the chat as read. Swipe left: "Ask Naomi" (delegate, postpone or answer
 * automatically).
 *
 * TODO(NowMe): "Ask Naomi" is a disabled placeholder until the Naomi interface is designed; the
 * swipe shows the action greyed out and does nothing on release.
 */
@Composable
fun InboxRowSwipeable(
    focusId: Uuid,
    canMarkRead: Boolean,
    content: @Composable (Modifier) -> Unit,
) {
    val keyHandler = LocalKeyboardActionHandler.current
    val isTouch = keyHandler.lastPointerType.collectAsState().value == PointerType.Touch
    val swipeRight = if (canMarkRead) {
        InboxSwipeAction(Icons.Default.Visibility, Res.string.action_mark_as_read) {
            keyHandler.handleAction(focusId, Action.Room.MarkRoomRead)
        }
    } else {
        null
    }
    val swipeLeft = InboxSwipeAction(Icons.Default.SmartToy, Res.string.nowme_action_ask_naomi, execute = null)

    val maxSwipe = LocalDensity.current.run { Dimens.Conversation.MessageSwipe.maxOffset.toPx() }
    val threshold = LocalDensity.current.run { Dimens.Conversation.MessageSwipe.threshold.toPx() }
    var offset by remember { mutableFloatStateOf(0f) }
    var direction by remember { mutableStateOf(InboxSwipeDirection.Neutral) }
    var gestureId by remember { mutableIntStateOf(0) }
    val swipeState = rememberDraggableState { delta ->
        if (direction == InboxSwipeDirection.Neutral) {
            direction = when {
                delta < 0f -> InboxSwipeDirection.Left
                delta > 0f && swipeRight != null -> InboxSwipeDirection.Right
                else -> InboxSwipeDirection.Neutral
            }
        }
        offset = when (direction) {
            InboxSwipeDirection.Neutral -> 0f
            InboxSwipeDirection.Left -> (offset + delta).coerceIn(-maxSwipe, 0f)
            InboxSwipeDirection.Right -> (offset + delta).coerceIn(0f, maxSwipe)
        }
    }
    val decay = rememberSplineBasedDecay<Float>()
    // Larger touch slop, so vertical scrolling is not stolen
    val viewConfiguration = LocalViewConfiguration.current
    val swipeViewConfiguration = remember(viewConfiguration) {
        object : ViewConfiguration by viewConfiguration {
            override val touchSlop = viewConfiguration.touchSlop *
                    Dimens.Conversation.MessageSwipe.touchSlopMultiplier
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides swipeViewConfiguration) {
        Box(Modifier.fillMaxWidth()) {
            InboxSwipeIndicator(
                action = when (direction) {
                    InboxSwipeDirection.Neutral -> null
                    InboxSwipeDirection.Left -> swipeLeft
                    InboxSwipeDirection.Right -> swipeRight
                },
                direction = direction,
                offset = offset,
                threshold = threshold,
            )
            content(
                Modifier.thenIf(isTouch) {
                    draggable(
                        state = swipeState,
                        orientation = Orientation.Horizontal,
                        onDragStarted = {
                            gestureId++
                            offset = 0f
                            direction = InboxSwipeDirection.Neutral
                        },
                        onDragStopped = { velocity ->
                            val target = decay.calculateTargetValue(offset, velocity)
                            when (direction) {
                                InboxSwipeDirection.Neutral -> {}
                                InboxSwipeDirection.Left -> if (target <= -threshold) swipeLeft.execute?.invoke()
                                InboxSwipeDirection.Right -> if (target >= threshold) swipeRight?.execute?.invoke()
                            }
                            val stoppedGestureId = gestureId
                            animate(
                                initialValue = offset,
                                targetValue = 0f,
                                animationSpec = spring(stiffness = Spring.StiffnessHigh),
                            ) { value, _ ->
                                if (gestureId == stoppedGestureId) offset = value
                            }
                            if (gestureId == stoppedGestureId) {
                                offset = 0f
                                direction = InboxSwipeDirection.Neutral
                            }
                        },
                    ).absoluteOffset { IntOffset(offset.roundToInt(), 0) }
                        // Hide the indicator behind the row while it slides
                        .thenIf(direction != InboxSwipeDirection.Neutral) {
                            background(MaterialTheme.colorScheme.surface)
                        }
                }
            )
        }
    }
}

@Composable
private fun BoxScope.InboxSwipeIndicator(
    action: InboxSwipeAction?,
    direction: InboxSwipeDirection,
    offset: Float,
    threshold: Float,
) {
    if (action == null || direction == InboxSwipeDirection.Neutral) return
    val progress = (offset.absoluteValue / threshold).coerceIn(0f, 1f)
    val enabled = action.execute != null
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .align(if (direction == InboxSwipeDirection.Left) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft)
            .padding(horizontal = Dimens.windowPadding)
            .graphicsLayer { alpha = progress * if (enabled) 1f else 0.5f },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(action.icon, null, tint = color, modifier = Modifier.size(24.dp))
        Text(stringResource(action.label), color = color, style = MaterialTheme.typography.labelMedium)
    }
}
