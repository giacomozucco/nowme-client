package chat.schildi.revenge.compose.destination.conversation.event.message

import shire.res.generated.resources.action_retry
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.compose.media.BlurHashPlaceholder
import chat.schildi.revenge.compose.media.rememberAnimatedImageTransform
import chat.schildi.revenge.compose.media.imageLoader
import chat.schildi.revenge.compose.media.onAsyncImageState
import chat.schildi.revenge.model.LocalMediaPolicy
import coil3.compose.AsyncImagePainter
import chat.schildi.revenge.model.conversation.MessageMetadata
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import com.beeper.android.messageformat.MatrixBodyParseResult
import com.beeper.android.messageformat.MatrixFormatInteractionState
import com.beeper.android.messageformat.rememberMatrixFormatInteractionState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.ImageLikeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.StickerMessageType
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.hint_blocked

@Composable
fun ImageMessage(
    eventId: EventId?,
    image: ImageLikeMessageType,
    messageMetadata: MessageMetadata?,
    isOwn: Boolean,
    timestamp: TimestampOverlayContent?,
    inReplyTo: InReplyTo?,
    threadInfo: EventThreadInfo?,
    interactionState: MatrixFormatInteractionState?,
    modifier: Modifier = Modifier,
) {
    ImageMessage(
        eventId = eventId,
        source = image.source,
        thumbnail = image.info?.thumbnailSource,
        blurhash = image.info?.blurhash,
        width = image.info?.width,
        height = image.info?.height,
        messageMetadata = messageMetadata,
        isOwn = isOwn,
        timestamp = timestamp,
        inReplyTo = inReplyTo,
        threadInfo = threadInfo,
        interactionState = interactionState,
        isSticker = image is StickerMessageType,
        modifier = modifier,
    )
}

@Composable
fun ImageMessage(
    eventId: EventId?,
    source: MediaSource,
    blurhash: String? = null,
    width: Long? = null,
    height: Long? = null,
    messageMetadata: MessageMetadata?,
    isOwn: Boolean,
    timestamp: TimestampOverlayContent?,
    inReplyTo: InReplyTo?,
    threadInfo: EventThreadInfo?,
    interactionState: MatrixFormatInteractionState?,
    isSticker: Boolean,
    modifier: Modifier = Modifier,
    thumbnail: MediaSource? = null,
) {
    val captionLayoutResult = remember { mutableStateOf<TextLayoutResult?>(null) }
    val isTransparent = isSticker && messageMetadata?.preFormattedContent == null && inReplyTo == null
    MessageBubble(
        isOwn = isOwn,
        timestamp = timestamp,
        modifier = modifier,
        padding = PaddingValues(Dimens.Conversation.imageBubbleInnerPadding),
        contentTextLayoutResult = captionLayoutResult.value,
        isMediaOverlay = true,
        transparent = isTransparent,
        allowTimestampOverlay = messageMetadata?.preFormattedContent?.allowTimestampOverlay() != false,
    ) {
        inReplyTo?.let {
            ReplyContent(
                it,
                threadInfo,
                Modifier.padding(Dimens.Conversation.messageBubbleInnerPadding),
            )
        }
        val topRadius = if (inReplyTo == null) Dimens.Conversation.messageBubbleCornerRadius else 0.dp
        val bottomRadius = if (messageMetadata?.preFormattedContent == null)
            Dimens.Conversation.messageBubbleCornerRadius
        else
            0.dp
        val shape = RoundedCornerShape(
            topStart = topRadius,
            topEnd = topRadius,
            bottomStart = bottomRadius,
            bottomEnd = bottomRadius,
        )
        val original = MediaRequestData(source, MediaRequestData.Kind.Content)
        val preview = when {
            source.json?.contains("\"file\"") != true -> MediaRequestData(source, MediaRequestData.Kind.Thumbnail(640))
            thumbnail?.json?.contains("\"file\"") == true -> MediaRequestData(thumbnail, MediaRequestData.Kind.Content)
            else -> original
        }
        val fallback = remember(original, preview) { mutableStateOf(false) }
        val context = LocalPlatformContext.current
        val data = if (fallback.value) original else preview
        ImageMessageContent(
            eventId = eventId,
            model = remember(data, context) { ImageRequest.Builder(context).data(data).size(640, 640).build() },
            onPreviewError = { fallback.value = true },
            blurhash = blurhash,
            width = width,
            height = height,
            minWidth = Dimens.Conversation.imageMinWidth,
            minHeight = Dimens.Conversation.imageMinHeight,
            maxWidth = Dimens.Conversation.imageMaxWidth,
            maxHeight = when (LocalMessageRenderContext.current) {
                MessageRenderContext.NORMAL -> Dimens.Conversation.imageMaxHeight
                MessageRenderContext.IN_REPLY_TO -> Dimens.Conversation.imageRepliedToMaxHeight
                MessageRenderContext.COMPOSER_IN_REPLY_TO -> Dimens.Conversation.imageComposerRepliedToMaxHeight
            },
            caption = messageMetadata?.preFormattedContent,
            interactionState = interactionState,
            shape = shape,
            onCaptionTextLayout = { captionLayoutResult.value = it }
        )
    }
}

@Composable
fun ColumnScope.ImageMessageContent(
    eventId: EventId?,
    model: Any?,
    onPreviewError: () -> Unit = {},
    blurhash: String? = null,
    width: Long? = null,
    height: Long? = null,
    minWidth: Dp,
    minHeight: Dp,
    maxWidth: Dp,
    maxHeight: Dp,
    caption: MatrixBodyParseResult? = null,
    interactionState: MatrixFormatInteractionState? = null,
    shape: Shape = Dimens.Conversation.messageBubbleShape,
    onCaptionTextLayout: (TextLayoutResult?) -> Unit = {},
    allowShowMedia: Boolean = LocalMediaPolicy.current.shouldShow(eventId),
    retryButton: Boolean = true,
    overlay: @Composable () -> Unit = {
        if (!allowShowMedia) {
            BlockedMediaOverlay()
        }
    },
) {
    Box(
        modifier = Modifier.align(Alignment.CenterHorizontally),
        contentAlignment = Alignment.Center,
    ) {
        SubcomposeAsyncImage(
            model = model.takeIf { allowShowMedia },
            contentDescription = null,
            imageLoader = imageLoader(),
            onState = { state ->
                onAsyncImageState(state)
                if (allowShowMedia && state is AsyncImagePainter.State.Error) onPreviewError()
            },
            transform = rememberAnimatedImageTransform(),
            filterQuality = FilterQuality.High,
            contentScale = ContentScale.Fit,
            modifier = Modifier.clip(shape),
        ) {
            when (val state = painter.state.collectAsState().value) {
                is AsyncImagePainter.State.Success -> SubcomposeAsyncImageContent(
                    modifier = Modifier.boundedMediaSize(
                        minWidth,
                        minHeight,
                        maxWidth,
                        maxHeight,
                        painter.intrinsicSize.width / painter.intrinsicSize.height,
                    ),
                )
                AsyncImagePainter.State.Empty,
                is AsyncImagePainter.State.Loading,
                is AsyncImagePainter.State.Error -> {
                    if (retryButton && allowShowMedia && state is AsyncImagePainter.State.Error) {
                        androidx.compose.material3.Button(onClick = { painter.restart() }) {
                            androidx.compose.material3.Text(stringResource(Res.string.action_retry))
                        }
                    } else BlurHashPlaceholder(
                        blurHash = blurhash,
                        width = width,
                        height = height,
                        modifier = Modifier.boundedMediaSize(
                            minWidth,
                            minHeight,
                            maxWidth,
                            maxHeight,
                            aspectRatioOrNull(width, height),
                        ),
                    )
                }
            }
        }
        overlay()
    }
    if (caption != null) {
        TextLikeMessageContent(
            caption,
            allowBigEmojiOnly = false,
            modifier = Modifier.padding(
                top = Dimens.Conversation.captionPadding,
                bottom = Dimens.Conversation.messageBubbleInnerPadding,
                start = Dimens.Conversation.messageBubbleInnerPadding,
                end = Dimens.Conversation.messageBubbleInnerPadding,
            ),
            onTextLayout = onCaptionTextLayout,
            interactionState = interactionState ?: rememberMatrixFormatInteractionState(caption),
        )
    } else {
        LaunchedEffect(Unit) {
            onCaptionTextLayout(null)
        }
    }
}

@Composable
fun BlockedMediaOverlay(modifier: Modifier = Modifier) {
    Icon(
        Icons.Default.VisibilityOff,
        stringResource(Res.string.hint_blocked),
        tint = Color.Black,
        modifier = modifier.background(
            Color.White.copy(alpha = 0.2f),
            Dimens.Conversation.messageBubbleShape,
        ).padding(Dimens.Conversation.messageBubbleInnerPadding),
    )
}

private fun aspectRatioOrNull(width: Long?, height: Long?): Float? {
    val safeWidth = width?.takeIf { it > 0 } ?: return null
    val safeHeight = height?.takeIf { it > 0 } ?: return null
    return safeWidth.toFloat() / safeHeight
}

private fun Modifier.boundedMediaSize(
    minWidth: Dp,
    minHeight: Dp,
    maxWidth: Dp,
    maxHeight: Dp,
    aspectRatio: Float? = null,
): Modifier = sizeIn(
    minWidth = minWidth,
    minHeight = minHeight,
    maxWidth = maxWidth,
    maxHeight = maxHeight,
).then(
    aspectRatio
        ?.takeIf { it.isFinite() && it > 0f }
        ?.let { Modifier.aspectRatio(it) }
        ?: Modifier,
)
