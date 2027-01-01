package chat.schildi.revenge.compose.destination.conversation.event.message

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.min
import chat.schildi.matrixsdk.urlpreview.UrlPreviewInfo
import chat.schildi.matrixsdk.urlpreview.UrlPreviewStateHolder
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.LocalMatrixBodyDrawStyle
import chat.schildi.revenge.LocalMatrixBodyFormatter
import chat.schildi.revenge.MessageFormatDefaults
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.InteractionAction
import chat.schildi.revenge.compose.destination.conversation.event.LocalChatLinks
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.actions.actionProvider
import chat.schildi.revenge.compose.components.SelectionContainerUnlessTouch
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.revenge.compose.media.rememberAnimatedImageTransform
import chat.schildi.revenge.compose.media.imageLoader
import chat.schildi.revenge.compose.util.EmojiUtil.containsOnlyEmojis
import chat.schildi.revenge.model.conversation.LONG_MESSAGE_COLLAPSED_VISIBLE_LINES
import chat.schildi.revenge.model.conversation.LongMessageDisplayState
import chat.schildi.revenge.model.conversation.MessageMetadata
import chat.schildi.revenge.model.conversation.collapsedHeightPx
import chat.schildi.revenge.model.conversation.isLongEnoughToCollapse
import chat.schildi.theme.LocalMessageStyle
import chat.schildi.theme.scExposures
import coil3.compose.LocalPlatformContext
import coil3.compose.AsyncImagePainter
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.maxBitmapSize
import coil3.size.Size
import com.beeper.android.messageformat.InlineImageInfo
import com.beeper.android.messageformat.MatrixBodyAnnotations
import com.beeper.android.messageformat.MatrixBodyParseResult
import com.beeper.android.messageformat.MatrixFormatInteractionState
import com.beeper.android.messageformat.MatrixStyledFormattedText
import com.beeper.android.messageformat.rememberMatrixFormatInteractionState
import com.beeper.android.messageformat.toInlineContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.BundledUrlPreview
import io.element.android.libraries.matrix.api.timeline.item.event.EmoteMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextLikeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.long_message_show_less
import shire.res.generated.resources.long_message_show_less_a11y
import shire.res.generated.resources.long_message_show_more
import shire.res.generated.resources.long_message_show_more_a11y
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val INLINE_IMG_MIN_WIDTH_DP = 16
private const val INLINE_IMG_MAX_WIDTH_DP = 256
private const val INLINE_IMG_MIN_HEIGHT_DP = 16
private const val INLINE_IMG_MAX_HEIGHT_DP = 256

@Composable
fun TextLikeMessage(
    message: TextLikeMessageType,
    messageMetadata: MessageMetadata?,
    isOwn: Boolean,
    timestamp: TimestampOverlayContent?,
    inReplyTo: InReplyTo?,
    threadInfo: EventThreadInfo?,
    interactionState: MatrixFormatInteractionState?,
    modifier: Modifier = Modifier,
    allowBigEmojiOnly: Boolean = true,
    eventId: EventId? = null,
    isSending: Boolean = false,
) {
    val alpha = when (message) {
        is NoticeMessageType -> 0.7f
        is EmoteMessageType,
        is TextMessageType -> 1f
    }
    val text = messageMetadata?.preFormattedContent ?: MatrixBodyParseResult(message.body)
    TextLikeMessage(
        text = text,
        isOwn = isOwn,
        timestamp = timestamp,
        inReplyTo = inReplyTo,
        threadInfo = threadInfo,
        modifier = modifier.alpha(alpha),
        urlPreview = resolveUrlPreview(text, message.urlPreviews),
        allowBigEmojiOnly = allowBigEmojiOnly,
        outlined = message is EmoteMessageType,
        interactionState = interactionState ?: rememberMatrixFormatInteractionState(text),
        eventId = eventId,
        isSending = isSending,
    )
}

@Composable
fun TextLikeMessage(
    text: MatrixBodyParseResult,
    isOwn: Boolean,
    timestamp: TimestampOverlayContent?,
    inReplyTo: InReplyTo?,
    threadInfo: EventThreadInfo?,
    modifier: Modifier = Modifier,
    urlPreview: BundledUrlPreview? = null,
    urlPreviewStateHolder: UrlPreviewStateHolder? = null,
    allowBigEmojiOnly: Boolean = true,
    outlined: Boolean = false,
    textColor: Color = MaterialTheme.colorScheme.primary,
    interactionState: MatrixFormatInteractionState = rememberMatrixFormatInteractionState(text),
    eventId: EventId? = null,
    isSending: Boolean = false,
) {
    val textLayoutResult = remember { mutableStateOf<TextLayoutResult?>(null) }
    val latestLayoutRef = remember { arrayOfNulls<TextLayoutResult>(1) }
    val collapseState = LocalLongMessageCollapseState.current
    val isNormalContext = LocalMessageRenderContext.current == MessageRenderContext.NORMAL
    val eventKey = eventId?.value
    val activeCollapseState = if (collapseState != null && isNormalContext && eventKey != null && collapseState.settingEnabled) {
        collapseState
    } else {
        null
    }
    val potentialState by remember(activeCollapseState, eventKey, isSending) {
        derivedStateOf {
            if (activeCollapseState != null && eventKey != null) {
                activeCollapseState.displayStateFor(
                    eventId = eventKey,
                    isLongEnough = true,
                    isSending = isSending,
                    isNormalRenderContext = true,
                )
            } else {
                LongMessageDisplayState.NORMAL
            }
        }
    }
    val measuredLongState = remember(eventKey) { mutableStateOf(false) }
    val showToggleForBubble = measuredLongState.value && (
        potentialState == LongMessageDisplayState.COLLAPSED ||
            potentialState == LongMessageDisplayState.EXPANDED
        )

    val fadeColor = when {
        outlined -> MaterialTheme.colorScheme.background
        isOwn -> MaterialTheme.scExposures.bubbleBgOutgoing
        else -> MaterialTheme.scExposures.bubbleBgIncoming
    }

    MessageBubble(
        isOwn = isOwn,
        timestamp = timestamp,
        modifier = modifier,
        outlined = outlined,
        contentTextLayoutResult = if (showToggleForBubble) null else textLayoutResult.value,
        allowTimestampOverlay = text.allowTimestampOverlay() && !showToggleForBubble,
    ) {
        inReplyTo?.let { ReplyContent(it, threadInfo) }
        urlPreview?.let {
            val keyHandler = LocalKeyboardActionHandler.current
            val chatLinks = LocalChatLinks.current
            UrlPreviewView(urlPreview, urlPreviewStateHolder) {
                (urlPreview.url ?: urlPreview.matchedUrl)?.let { safeUrl ->
                    if (chatLinks?.invoke(safeUrl) != true) keyHandler.openLink(safeUrl)
                }
            }
        }
        // Text selection only allowed if it doesn't interfere with other longpress context menu handling
        if (activeCollapseState != null && eventKey != null) {
            SubcomposeLayout { constraints ->
                val textConstraints = constraints.copy(minHeight = 0)
                val textPlaceable = subcompose("text") {
                    Box(
                        Modifier
                            .clipToBounds()
                            .layout { measurable, innerConstraints ->
                                val placeable = measurable.measure(innerConstraints)
                                val layoutResult = latestLayoutRef[0]
                                val lineCount = layoutResult?.lineCount ?: 0
                                val longEnough = isLongEnoughToCollapse(lineCount)
                                if (longEnough && potentialState == LongMessageDisplayState.COLLAPSED) {
                                    val targetHeight = collapsedHeightPx(
                                        fullHeightPx = placeable.height,
                                        lineCount = lineCount,
                                        eighthLineBottomPx = eighthLineBottomPx(layoutResult),
                                    )
                                    layout(placeable.width, targetHeight) {
                                        placeable.placeRelative(0, 0)
                                    }
                                } else {
                                    layout(placeable.width, placeable.height) {
                                        placeable.placeRelative(0, 0)
                                    }
                                }
                            }
                    ) {
                        SelectionContainerUnlessTouch {
                            TextLikeMessageContent(
                                text,
                                textColor = textColor,
                                allowBigEmojiOnly = allowBigEmojiOnly,
                                interactionState = interactionState,
                            ) {
                                latestLayoutRef[0] = it
                                textLayoutResult.value = it
                            }
                        }
                    }
                }.first().measure(textConstraints)

                val layoutResult = latestLayoutRef[0]
                val longEnough = isLongEnoughToCollapse(layoutResult?.lineCount ?: 0)
                if (measuredLongState.value != longEnough) {
                    measuredLongState.value = longEnough
                }
                val collapsed = longEnough && potentialState == LongMessageDisplayState.COLLAPSED
                val showButton = longEnough && (
                    potentialState == LongMessageDisplayState.COLLAPSED ||
                        potentialState == LongMessageDisplayState.EXPANDED
                    )
                val fadePlaceable = if (collapsed) {
                    subcompose("fade") {
                        Box(
                            Modifier.drawWithContent {
                                val fadeHeight = minOf(size.height * 0.45f, 28.dp.toPx())
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, fadeColor),
                                        startY = size.height - fadeHeight,
                                        endY = size.height,
                                    ),
                                    topLeft = Offset(0f, size.height - fadeHeight),
                                    size = ComposeSize(size.width, fadeHeight),
                                )
                            }
                        )
                    }.first().measure(Constraints.fixed(textPlaceable.width, textPlaceable.height))
                } else {
                    null
                }
                val buttonPlaceable = if (showButton) {
                    subcompose("button") {
                        LongMessageToggleButton(
                            expanded = !collapsed,
                            onClick = { activeCollapseState.toggle(eventKey, expand = collapsed) },
                        )
                    }.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
                } else {
                    null
                }
                val width = maxOf(textPlaceable.width, buttonPlaceable?.width ?: 0)
                val height = textPlaceable.height + (buttonPlaceable?.height ?: 0)
                layout(width, height) {
                    textPlaceable.placeRelative(0, 0)
                    fadePlaceable?.placeRelative(0, 0)
                    buttonPlaceable?.placeRelative(0, textPlaceable.height)
                }
            }
        } else {
            SelectionContainerUnlessTouch {
                TextLikeMessageContent(
                    text,
                    textColor = textColor,
                    allowBigEmojiOnly = allowBigEmojiOnly,
                    interactionState = interactionState,
                ) {
                    textLayoutResult.value = it
                }
            }
        }
    }
}

private fun eighthLineBottomPx(layoutResult: TextLayoutResult?): Int? {
    if (layoutResult == null || layoutResult.lineCount < LONG_MESSAGE_COLLAPSED_VISIBLE_LINES) {
        return null
    }
    var bottom = layoutResult.getLineBottom(LONG_MESSAGE_COLLAPSED_VISIBLE_LINES - 1)
    for (rect in layoutResult.placeholderRects) {
        if (rect != null && rect.top < bottom && rect.bottom > bottom) {
            bottom = rect.bottom
        }
    }
    return ceil(bottom).toInt()
}

@Composable
private fun LongMessageToggleButton(
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(
        if (expanded) Res.string.long_message_show_less else Res.string.long_message_show_more
    )
    val a11yLabel = stringResource(
        if (expanded) Res.string.long_message_show_less_a11y else Res.string.long_message_show_more_a11y
    )
    Row(
        modifier = modifier
            .padding(top = 4.dp)
            .heightIn(min = 36.dp)
            .semantics {
                contentDescription = a11yLabel
                role = Role.Button
            }
            .keyFocusable(
                role = FocusRole.NESTED_AUX_ITEM,
                shape = Dimens.squareButtonClip,
                actionProvider = actionProvider(
                    primaryAction = InteractionAction.Invoke {
                        onClick()
                        true
                    },
                ),
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.scExposures.linkColor,
        )
    }
}

@Composable
private fun defaultTextContentMaxLines() = when (LocalMessageRenderContext.current) {
    MessageRenderContext.NORMAL -> Int.MAX_VALUE
    MessageRenderContext.IN_REPLY_TO -> 20
    MessageRenderContext.COMPOSER_IN_REPLY_TO -> 3
}

@Composable
fun TextLikeMessageContent(
    text: MatrixBodyParseResult,
    interactionState: MatrixFormatInteractionState,
    modifier: Modifier = Modifier,
    allowBigEmojiOnly: Boolean = false,
    textColor: Color = MaterialTheme.colorScheme.primary,
    maxLines: Int = defaultTextContentMaxLines(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val isEmojiOnly = allowBigEmojiOnly && LocalMessageRenderContext.current == MessageRenderContext.NORMAL &&
            remember(text) {
                text.text.isNotEmpty() && text.text.containsOnlyEmojis(text.inlineImages)
            }
    val textStyle = if (isEmojiOnly) {
        Dimens.Conversation.emojiOnlyMessageStyle
    } else if (text.inlineImages.isNotEmpty() || text.inlineTables.isNotEmpty()) {
        // [Android] Important for inline content to not fix a line height, so it can measure freely.
        LocalMessageStyle.current.textStyle.copy(lineHeight = TextUnit.Unspecified)
    } else {
        LocalMessageStyle.current.textStyle
    }
    TextLikeMessageContent(
        text = text,
        modifier = modifier,
        textColor = textColor,
        textStyle = textStyle,
        interactionState = interactionState,
        maxLines = maxLines,
        onTextLayout = onTextLayout,
    )
}

@Composable
fun TextLikeMessageContent(
    text: MatrixBodyParseResult,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.primary,
    textAlign: TextAlign? = null,
    interactionState: MatrixFormatInteractionState = rememberMatrixFormatInteractionState(text),
    maxLines: Int = defaultTextContentMaxLines(),
    overflow: TextOverflow = TextOverflow.Ellipsis,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val blockQuotes = remember(text) {
        text.text.getStringAnnotations("mx:BLOCK_QUOTE", 0, text.text.length)
    }
    if (blockQuotes.isNotEmpty()) {
        // HACK - blockquotes are dumb on JVM, they tend to forget the indent if there's no soft wrap
        IndentionHackFormattedText(
            blockQuotes = blockQuotes,
            text = text,
            textStyle = textStyle,
            modifier = modifier,
            textColor = textColor,
            onTextLayout = onTextLayout,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
        )
        return
    }
    MatrixStyledFormattedText(
        text,
        color = textColor,
        style = textStyle,
        modifier = modifier,
        formatter = LocalMatrixBodyFormatter.current,
        drawStyle = LocalMatrixBodyDrawStyle.current,
        interactionState = interactionState,
        onTextLayout = onTextLayout,
        maxLines = maxLines,
        overflow = overflow,
        inlineContent = { result ->
            result.inlineImages.toInlineContent(textStyle, textColor)
        },
        textAlign = textAlign,
    )
}

@Composable
fun IndentionHackFormattedText(
    blockQuotes: List<AnnotatedString.Range<String>>,
    text: MatrixBodyParseResult,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.primary,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: (TextLayoutResult) -> Unit,
) {
    BoxWithConstraints(modifier) {
        var textWidth by remember(maxWidth) { mutableIntStateOf(-1) }
        val density = LocalDensity.current
        val maxDepth = remember(blockQuotes) {
            blockQuotes.maxOfOrNull {
                it.item.toIntOrNull() ?: 1
            } ?: 1
        }
        MatrixStyledFormattedText(
            text,
            color = textColor,
            style = textStyle,
            modifier =
                // HACK - blockquotes are dumb on JVM, they tend to forget the indent if there's no soft wrap
                // and no sufficient fixed width
                textWidth.takeIf { it > 0 }?.let {
                    val forcedWidth = min(
                        maxWidth,
                        density.run { textWidth.toDp() + MessageFormatDefaults.blockIndention.toDp() * maxDepth }
                    )
                    Modifier.width(forcedWidth)
                } ?: Modifier,
            formatter = LocalMatrixBodyFormatter.current,
            drawStyle = LocalMatrixBodyDrawStyle.current,
            onTextLayout = {
                onTextLayout(it)
                if (textWidth == -1) {
                    textWidth = it.size.width
                }
            },
            inlineContent = { result ->
                result.inlineImages.toInlineContent(textStyle, textColor)
            },
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}

@Composable
fun Map<String, InlineImageInfo>.toInlineContent(
    textStyle: TextStyle,
    textColor: Color,
): Map<String, InlineTextContent> {
    val inlineImageSizes = remember { mutableStateMapOf<String, IntSize>() }
    return toInlineContent(
        density = LocalDensity.current,
        defaultHeight = textStyle.lineHeight.takeIf { it.isSpecified } ?: textStyle.fontSize,
        actualImageSizes = inlineImageSizes,
        minWidth = INLINE_IMG_MIN_WIDTH_DP.dp,
        maxWidth = INLINE_IMG_MAX_WIDTH_DP.dp,
        minHeight = INLINE_IMG_MIN_HEIGHT_DP.dp,
        maxHeight = INLINE_IMG_MAX_HEIGHT_DP.dp,
    ) { info, modifier ->
        InlineImage(info, textStyle, textColor, modifier) {
            inlineImageSizes[info.uri] = IntSize(it.image.width, it.image.height)
        }
    }
}

@Composable
fun InlineImage(
    info: InlineImageInfo,
    textStyle: TextStyle,
    textColor: Color,
    modifier: Modifier = Modifier,
    onPainterSuccess: (SuccessResult) -> Unit = {},
) {
    val density = LocalDensity.current
    val context = LocalPlatformContext.current
    SubcomposeAsyncImage(
        modifier = modifier,
        imageLoader = imageLoader(),
        model = ImageRequest
            .Builder(context)
            .data(MediaRequestData(MediaSource(info.uri), MediaRequestData.Kind.Content))
            .size(Size.ORIGINAL)
            .maxBitmapSize(
                Size(
                    width = (INLINE_IMG_MAX_WIDTH_DP * density.density.coerceIn(1f, 4f)).roundToInt(),
                    height = (INLINE_IMG_MAX_HEIGHT_DP * density.density.coerceIn(1f, 4f)).roundToInt(),
                )
            )
            .build(),
        transform = rememberAnimatedImageTransform(),
        contentScale = ContentScale.Fit,
        alignment = Alignment.Center,
        contentDescription = info.alt ?: info.title,
    ) {
        AnimatedContent(
            painter.state.collectAsState().value,
            transitionSpec = {
                fadeIn(
                    animationSpec = Dimens.tween()
                ) togetherWith fadeOut(
                    animationSpec = Dimens.tween()
                )
            },
        ) { state ->
            when (state) {
                is AsyncImagePainter.State.Success -> {
                    SubcomposeAsyncImageContent(modifier)
                    LaunchedEffect(state.result) {
                        onPainterSuccess(state.result)
                    }
                }
                else -> {
                    Text(
                        info.alt ?: info.title ?: MessageFormatDefaults.INLINE_IMAGE_PLACEHOLDER,
                        modifier,
                        style = textStyle,
                        color = textColor,
                    )
                }
            }
        }
    }
}

@Composable
fun MatrixBodyParseResult.allowTimestampOverlay(): Boolean = remember(this) {
    if (text.isEmpty()) {
        true
    } else {
        // Don't allow for last-line codeblocks
        val codeBlocks = text.getStringAnnotations(MatrixBodyAnnotations.BLOCK_CODE, text.length - 1, text.length)
        codeBlocks.isEmpty()
    }
}
