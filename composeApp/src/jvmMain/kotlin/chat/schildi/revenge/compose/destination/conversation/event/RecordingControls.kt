package chat.schildi.revenge.compose.destination.conversation.event

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.*
import chat.schildi.revenge.compose.components.drawWaveform
import chat.schildi.revenge.util.normalisedWaveform
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import kotlinx.collections.immutable.toImmutableList
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun PlayerButton(playing: Boolean, action: () -> Unit) {
    val label = stringResource(if (playing) Res.string.voice_pause else Res.string.voice_play)
    IconButton(action, Modifier.semantics { contentDescription = label }) {
        Text(if (playing) "Ⅱ" else "▶")
    }
}

@Composable
internal fun SpeedButton() {
    val label = stringResource(Res.string.voice_speed)
    TextButton(Playback::cycle, Modifier.semantics { contentDescription = label }) {
        Text(Playback.speed.toString().removeSuffix(".0") + "×")
    }
}

@Composable
internal fun RecordingControls(track: Recording, own: Boolean, timeline: () -> List<MatrixTimelineItem>) {
    val active = Playback.current?.id == track.id
    val progress = Playback.progress(track)
    val voice = track.type as? VoiceMessageType
    var preview by remember(track) { mutableStateOf<Float?>(null) }
    val fraction = preview ?: if (progress.finished) 1f else
        (progress.position.toFloat() / progress.duration.coerceAtLeast(1)).coerceIn(0f, 1f)
    val color = LocalContentColor.current
    val seekLabel = stringResource(Res.string.voice_seek)
    val samples = remember(track) {
        voice?.details?.waveform?.takeIf { it.isNotEmpty() } ?: List(128) { 0.28f }.toImmutableList()
    }
    if (!track.shape.voice) Text(track.type.filename, maxLines = 1)
    Row(Modifier.widthIn(max = 320.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayerButton(active && Playback.playing) { Playback.toggle(track, timeline()) }
        Canvas(Modifier.weight(1f).height(44.dp)
            .semantics {
                contentDescription = seekLabel
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { Playback.seek(track, it); true }
            }
            .pointerInput(track) {
                detectTapGestures { Playback.seek(track, it.x / size.width.coerceAtLeast(1)) }
            }
            .pointerInput(track) {
                detectHorizontalDragGestures(
                    onDragStart = { preview = (it.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        preview = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDragCancel = { preview = null },
                    onDragEnd = {
                        preview?.let { Playback.seek(track, it) }
                        preview = null
                    },
                )
            }) {
            val count = (size.width / (Dimens.Conversation.AudioWaveform.lineWidth + Dimens.Conversation.AudioWaveform.linePadding).toPx()).toInt().coerceAtLeast(1)
            val data = if (samples.size < count) List(count) { samples[it * samples.size / count] }.toImmutableList()
                else samples.normalisedWaveform(count)
            drawWaveform(data, size, SolidColor(color.copy(alpha = 0.26f)))
            clipRect(right = size.width * fraction) { drawWaveform(data, size, SolidColor(color)) }
        }
        SpeedButton()
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (track.shape.voice && !own && !progress.heard) {
            val label = stringResource(Res.string.voice_unheard)
            Text("●  ", Modifier.semantics { contentDescription = label })
        }
        Text(DurationFormat.formatMediaDuration((preview?.let { (it * progress.duration).toLong() } ?: progress.position).milliseconds) + " / " +
            DurationFormat.formatMediaDuration(progress.duration.milliseconds), style = MaterialTheme.typography.bodySmall)
    }
    if (active && Playback.failed) Text(stringResource(Res.string.voice_failed))
    if (voice != null && track.shape.transcribable) Transcript(track.event.value, voice, own)
}

@Composable
internal fun MiniPlayer() {
    val track = Playback.current ?: return
    if (!track.shape.inlineAudio) return
    val close = stringResource(Res.string.voice_close)
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            Modifier.fillMaxWidth().clickable {
                UiState.openWindow(Destination.Conversation(track.session, track.room, CreateTimelineParams.Focused(track.event)), false)
            }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerButton(Playback.playing) { Playback.toggle(track) }
            Text(if (Playback.failed) stringResource(Res.string.voice_failed) else listOfNotNull(track.sender, track.chat).distinct().joinToString(" · "),
                Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            SpeedButton()
            IconButton(Playback::close, Modifier.semantics { contentDescription = close }) { Text("×") }
        }
    }
}
