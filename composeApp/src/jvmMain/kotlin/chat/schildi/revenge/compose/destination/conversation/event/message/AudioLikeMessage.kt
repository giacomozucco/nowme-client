package chat.schildi.revenge.compose.destination.conversation.event.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import chat.schildi.revenge.media.AudioPlayback
import chat.schildi.revenge.media.AudioPlaybackState
import chat.schildi.revenge.media.AudioPlaybackTarget
import chat.schildi.theme.scExposures
import kotlin.time.Duration.Companion.milliseconds
import shire.res.generated.resources.nowme_audio_pause
import shire.res.generated.resources.nowme_audio_play
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.DurationFormat
import chat.schildi.revenge.compose.components.drawWaveform
import chat.schildi.revenge.compose.components.thenIf
import chat.schildi.revenge.model.conversation.MessageMetadata
import chat.schildi.revenge.util.normalisedWaveform
import com.beeper.android.messageformat.MatrixBodyParseResult
import com.beeper.android.messageformat.MatrixFormatInteractionState
import com.beeper.android.messageformat.rememberMatrixFormatInteractionState
import io.element.android.libraries.matrix.api.media.AudioDetails
import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.message_placeholder_audio_message
import shire.res.generated.resources.message_placeholder_voice_message

@Composable
fun AudioMessage(
    audio: AudioMessageType,
    messageMetadata: MessageMetadata?,
    isOwn: Boolean,
    timestamp: TimestampOverlayContent?,
    inReplyTo: InReplyTo?,
    threadInfo: EventThreadInfo?,
    interactionState: MatrixFormatInteractionState?,
    modifier: Modifier = Modifier,
    playback: AudioPlaybackTarget? = null,
) {
    AudioLikeMessage(
        source = audio.source,
        info = audio.info,
        details = null,
        messageMetadata = messageMetadata,
        filename = audio.filename,
        type = FileMessageRenderType.AUDIO,
        isOwn = isOwn,
        timestamp = timestamp,
        inReplyTo = inReplyTo,
        threadInfo = threadInfo,
        interactionState = interactionState,
        modifier = modifier,
        playback = playback,
    )
}

@Composable
fun VoiceMessage(
    voice: VoiceMessageType,
    messageMetadata: MessageMetadata?,
    isOwn: Boolean,
    timestamp: TimestampOverlayContent?,
    inReplyTo: InReplyTo?,
    threadInfo: EventThreadInfo?,
    interactionState: MatrixFormatInteractionState?,
    modifier: Modifier = Modifier,
    playback: AudioPlaybackTarget? = null,
) {
    AudioLikeMessage(
        source = voice.source,
        info = voice.info,
        details = voice.details,
        messageMetadata = messageMetadata,
        filename = voice.filename,
        type = FileMessageRenderType.VOICE,
        isOwn = isOwn,
        timestamp = timestamp,
        inReplyTo = inReplyTo,
        threadInfo = threadInfo,
        interactionState = interactionState,
        modifier = modifier,
        playback = playback,
    )
}

@Composable
fun AudioLikeMessage(
    source: MediaSource,
    info: AudioInfo?,
    details: AudioDetails?,
    messageMetadata: MessageMetadata?,
    filename: String,
    type: FileMessageRenderType,
    isOwn: Boolean,
    timestamp: TimestampOverlayContent?,
    inReplyTo: InReplyTo?,
    threadInfo: EventThreadInfo?,
    interactionState: MatrixFormatInteractionState?,
    modifier: Modifier = Modifier,
    playback: AudioPlaybackTarget? = null,
) {
    val density = LocalDensity.current
    val captionLayoutResult = remember { mutableStateOf<TextLayoutResult?>(null) }
    val durationWidth = remember { mutableStateOf(0.dp) }
    MessageBubble(
        isOwn = isOwn,
        timestamp = timestamp,
        modifier = modifier,
        padding = PaddingValues(Dimens.Conversation.messageBubbleInnerPadding),
        contentTextLayoutResult = captionLayoutResult.value,
        verticalArrangement = Arrangement.spacedBy(Dimens.Conversation.captionPadding),
        nonTextWidth = if (messageMetadata?.preFormattedContent == null) {
            Dimens.Conversation.fileIconSize + Dimens.horizontalItemPadding +
                    if (info?.duration != null) {
                        durationWidth.value + Dimens.horizontalItemPadding
                    } else {
                        0.dp
                    }
        } else {
            0.dp
        },
        allowTimestampOverlay = details?.waveform.isNullOrEmpty() && messageMetadata?.preFormattedContent?.allowTimestampOverlay() != false,
    ) {
        inReplyTo?.let {
            ReplyContent(it, threadInfo)
        }
        AudioLikeMessageContent(
            source = source,
            info = info,
            details = details,
            messageMetadata = messageMetadata,
            interactionState = interactionState,
            filename = filename,
            type = type,
            playback = playback,
            onDurationMeasure = { durationWidth.value = density.run { it.size.width.toDp() } }
        ) {
            captionLayoutResult.value = it
        }
    }
}

@Composable
fun ColumnScope.AudioLikeMessageContent(
    source: MediaSource,
    info: AudioInfo?,
    details: AudioDetails?,
    messageMetadata: MessageMetadata?,
    interactionState: MatrixFormatInteractionState?,
    filename: String,
    type: FileMessageRenderType,
    playback: AudioPlaybackTarget? = null,
    onDurationMeasure: (LayoutCoordinates) -> Unit = {},
    onCaptionTextLayout: (TextLayoutResult?) -> Unit = {},
) {
    val waveform = details?.waveform
    // NowMe: in-app player (play/pause, progress on the waveform, tap to seek)
    val playbackTarget = playback?.takeIf { AudioPlayback.isSupported }
    val playbackState = AudioPlayback.state.collectAsState().value
        ?.takeIf { playbackTarget != null && it.key == playbackTarget.key }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Dimens.horizontalArrangement) {
        if (playbackTarget != null) {
            AudioPlayPauseButton(playbackTarget, playbackState)
        } else {
            Icon(
                type.icon,
                null,
                modifier = Modifier
                    .size(Dimens.Conversation.fileIconSize)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                    .padding(Dimens.Conversation.messageBubbleInnerPadding)
            )
        }
        var canvasSize by remember { mutableStateOf(DpSize(0.dp, 0.dp)) }
        var canvasSizePx by remember { mutableStateOf(Size(0f, 0f)) }
        if (!waveform.isNullOrEmpty()) {
            val amplitudeDisplayCount by remember(canvasSize) {
                derivedStateOf {
                    (canvasSize.width.value / (Dimens.Conversation.AudioWaveform.linePadding.value + Dimens.Conversation.AudioWaveform.linePadding.value)).toInt()
                }
            }
            val normalizedWaveformData by remember(amplitudeDisplayCount) {
                derivedStateOf {
                    waveform.normalisedWaveform(amplitudeDisplayCount)
                }
            }
            val progress = playbackState?.progress
            val brush = SolidColor(
                if (progress != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
            )
            val playedBrush = SolidColor(MaterialTheme.scExposures.accentColor)
            val waveformStepPx = with(LocalDensity.current) {
                (Dimens.Conversation.AudioWaveform.lineWidth + Dimens.Conversation.AudioWaveform.linePadding).toPx()
            }
            Canvas(
                modifier = Modifier
                    .height(32.dp)
                    .widthIn(max = Dimens.Conversation.AudioWaveform.maxWidth(waveform.size))
                    .weight(1f)
                    .thenIf(playbackTarget != null) {
                        pointerInput(playbackTarget, normalizedWaveformData.size) {
                            detectTapGestures { offset ->
                                val drawnWidth = (normalizedWaveformData.size * waveformStepPx)
                                    .coerceAtMost(size.width.toFloat())
                                if (playbackTarget != null && drawnWidth > 0f) {
                                    AudioPlayback.seek(playbackTarget, offset.x / drawnWidth)
                                }
                            }
                        }
                    },
            ) {
                canvasSize = size.toDpSize()
                canvasSizePx = size
                drawWaveform(
                    waveformData = normalizedWaveformData,
                    canvasSizePx = canvasSizePx,
                    brush = brush,
                )
                if (progress != null) {
                    val drawnWidth = (normalizedWaveformData.size * waveformStepPx).coerceAtMost(size.width)
                    clipRect(right = drawnWidth * progress) {
                        drawWaveform(
                            waveformData = normalizedWaveformData,
                            canvasSizePx = canvasSizePx,
                            brush = playedBrush,
                        )
                    }
                }
            }
        } else {
            val renderedFilename = filename.takeIf(String::isNotBlank)
                ?: if (type == FileMessageRenderType.VOICE) {
                    stringResource(Res.string.message_placeholder_voice_message)
                } else {
                    stringResource(Res.string.message_placeholder_audio_message)
                }
            val textContent = MatrixBodyParseResult(renderedFilename)
            TextLikeMessageContent(
                textContent,
                rememberMatrixFormatInteractionState(textContent),
                allowBigEmojiOnly = false,
                onTextLayout = if (messageMetadata?.preFormattedContent == null) onCaptionTextLayout else {{}},
                modifier = Modifier.weight(1f, fill = false).thenIf(info?.duration != null) { alignByBaseline() },
                maxLines = 1,
            )
        }
        val shownDuration = playbackState?.takeIf { it.isPlaying || it.positionMs > 0 }?.positionMs?.milliseconds
            ?: info?.duration
            ?: playbackState?.durationMs?.milliseconds
        shownDuration?.let { duration ->
            Text(
                remember(duration) { DurationFormat.formatMediaDuration(duration) },
                modifier = Modifier
                    .thenIf(waveform.isNullOrEmpty()) { alignByBaseline() }
                    .onGloballyPositioned(onDurationMeasure),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    // Without a waveform (plain audio files), progress and seeking use a thin bar under the row
    if (playbackTarget != null && waveform.isNullOrEmpty() && playbackState?.progress != null) {
        AudioSeekBar(playbackTarget, playbackState.progress ?: 0f)
    }
    if (messageMetadata?.preFormattedContent != null) {
        TextLikeMessageContent(
            messageMetadata.preFormattedContent,
            interactionState ?: rememberMatrixFormatInteractionState(messageMetadata.preFormattedContent),
            allowBigEmojiOnly = false,
            modifier = Modifier.padding(top = Dimens.Conversation.captionPadding),
            onTextLayout = onCaptionTextLayout,
        )
    } else if (waveform != null) {
        LaunchedEffect(Unit) {
            onCaptionTextLayout(null)
        }
    }
}

@Composable
private fun AudioPlayPauseButton(target: AudioPlaybackTarget, state: AudioPlaybackState?) {
    val description = stringResource(
        if (state?.isPlaying == true) Res.string.nowme_audio_pause else Res.string.nowme_audio_play
    )
    Box(
        modifier = Modifier
            .size(Dimens.Conversation.fileIconSize)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
            .clickable { AudioPlayback.toggle(target) },
        contentAlignment = Alignment.Center,
    ) {
        if (state?.isLoading == true) {
            CircularProgressIndicator(
                modifier = Modifier.size(Dimens.Conversation.fileIconSize / 2),
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                when {
                    state?.failed == true -> Icons.Default.ErrorOutline
                    state?.isPlaying == true -> Icons.Default.Pause
                    else -> Icons.Default.PlayArrow
                },
                description,
                modifier = Modifier.padding(Dimens.Conversation.messageBubbleInnerPadding),
            )
        }
    }
}

@Composable
private fun AudioSeekBar(target: AudioPlaybackTarget, progress: Float) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val playedColor = MaterialTheme.scExposures.accentColor
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(16.dp)
            .pointerInput(target) {
                detectTapGestures { offset ->
                    if (size.width > 0) AudioPlayback.seek(target, offset.x / size.width)
                }
            },
    ) {
        val barHeight = 4.dp.toPx()
        val top = (size.height - barHeight) / 2
        drawRoundRect(trackColor, topLeft = Offset(0f, top), size = Size(size.width, barHeight), cornerRadius = CornerRadius(barHeight / 2))
        drawRoundRect(playedColor, topLeft = Offset(0f, top), size = Size(size.width * progress, barHeight), cornerRadius = CornerRadius(barHeight / 2))
    }
}
