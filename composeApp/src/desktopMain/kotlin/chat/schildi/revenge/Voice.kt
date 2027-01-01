package chat.schildi.revenge.compose.composer

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import chat.schildi.revenge.model.DraftValue
import chat.schildi.revenge.model.conversation.ConversationViewModel
import chat.schildi.revenge.nowme.VoiceEncoder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*

internal actual val voiceAvailable = true

private val recorder = Executors.newSingleThreadExecutor {
    Thread(it, "VoiceRecorder").apply { isDaemon = true }
}.asCoroutineDispatcher()

private class Take {
    @Volatile var send = false
    var seconds by mutableLongStateOf(0L)
    var level by mutableFloatStateOf(0f)

    suspend fun capture(file: File): Pair<Long, List<Float>>? = file.outputStream().buffered().use { output ->
        val encoder = VoiceEncoder(output)
        val format = AudioFormat(48000f, 16, 1, true, false)
        val bytes = ByteArray(1920)
        val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = ShortArray(960)
        currentCoroutineContext().ensureActive()
        if (send) return null
        AudioSystem.getTargetDataLine(format).use { line ->
            line.open(format)
            line.start()
            while (!send) {
                currentCoroutineContext().ensureActive()
                check(line.isOpen)
                // Only read buffered samples so cancellation never waits for microphone input.
                val size = minOf(bytes.size, line.available()) and -2
                if (size == 0) {
                    delay(5)
                    continue
                }
                val count = line.read(bytes, 0, size) / 2
                check(count > 0)
                pcm.position(0)
                pcm.get(samples, 0, count)
                encoder.append(samples, count)
                seconds = encoder.durationMs / 1000
                level = encoder.peak
            }
        }
        val duration = encoder.durationMs
        if (duration < 350) return null
        encoder.finish()
        duration to encoder.levels()
    }
}

@Composable
internal actual fun VoiceButton(model: ConversationViewModel, draft: DraftValue) {
    val label = stringResource(Res.string.message_placeholder_voice_message)
    val error = stringResource(Res.string.voice_error)
    val permission = stringResource(Res.string.voice_permission)
    var failure by remember(model) { mutableStateOf<String?>(null) }
    var active by remember(model) { mutableStateOf<Take?>(null) }

    DisposableEffect(model) { onDispose { model.recordingVoice.value = false } }
    fun setTake(take: Take?) {
        model.recordingVoice.value = take != null
        active = take
    }
    IconButton({ setTake(Take()) }, enabled = active == null) {
        Icon(Icons.Default.Mic, label)
    }
    failure?.let { message ->
        AlertDialog(onDismissRequest = { failure = null }, text = { Text(message) },
            confirmButton = {
                TextButton({ failure = null }) { Text(stringResource(Res.string.action_cancel)) }
            })
    }
    active?.let { take ->
        // Removing the button (including a room/window change) cancels capture.
        LaunchedEffect(model, take) {
            var pending: File? = null
            try {
                val result = withContext(recorder) {
                    val file = File.createTempFile("voice", ".ogg")
                    pending = file
                    take.capture(file)
                }
                if (active === take && result != null) {
                    model.sendVoice(checkNotNull(pending), result.first, result.second, draft) { failure = error }
                    pending = null // sendVoice owns the file until upload completes
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = when (e) {
                    is SecurityException -> permission
                    is LineUnavailableException, is IllegalArgumentException -> "$error\n$permission"
                    else -> error
                }
            } finally {
                pending?.delete()
                if (active === take) setTake(null)
            }
        }
        Dialog(onDismissRequest = { setTake(null) }) {
            val focus = remember { FocusRequester() }
            var cancelFocused by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { focus.requestFocus() }
            Surface(shape = MaterialTheme.shapes.large, tonalElevation = 8.dp) {
                Column(Modifier.padding(20.dp).onPreviewKeyEvent {
                    when (it.key) {
                        Key.Escape -> if (it.type == KeyEventType.KeyDown) setTake(null)
                        Key.Enter, Key.NumPadEnter -> if (cancelFocused) {
                            return@onPreviewKeyEvent false
                        } else if (it.type == KeyEventType.KeyDown) {
                            take.send = true
                        }
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                }.focusRequester(focus).focusable()) {
                    // 28/12 (Giacomo 75537): misure fisse, i tasti non si spostano col volume
                    val seconds = take.seconds
                    Row(Modifier.width(320.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("● ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", Modifier.width(72.dp))
                        LinearProgressIndicator(progress = { (take.level * 1.5f).coerceIn(0f, 1f) },
                            modifier = Modifier.weight(1f).height(8.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.width(320.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton({ setTake(null) }, Modifier.onFocusChanged { cancelFocused = it.isFocused }) { Text(stringResource(Res.string.action_cancel)) }
                        Spacer(Modifier.weight(1f))
                        Button({ take.send = true }) { Text(stringResource(Res.string.action_send)) }
                    }
                }
            }
        }
    }
}
