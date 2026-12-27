package chat.schildi.revenge.compose.destination.conversation.event

import androidx.compose.runtime.Composable
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.preferences.voiceServer
import chat.schildi.revenge.preferences.withVoiceServer
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import chat.schildi.revenge.Playback
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import chat.schildi.revenge.withAudioCleanup
import chat.schildi.revenge.stopAudioProcess
import javax.swing.JOptionPane
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineEvent

internal actual val desktopSpeech = true
private var playback: Job? = null

internal actual fun stopSpeech() {
    playback?.cancel()
    playback = null
    reading.value = null
}

@Composable
internal actual fun rememberSpeech(session: SessionId): (List<Reading>) -> Unit {
    val base = voiceServer(session.value)
    val warning = stringResource(Res.string.speech_warn)
    val error = stringResource(Res.string.speech_failed)
    val title = stringResource(Res.string.read_aloud)
    return start@{ queue ->
        val stop = isReading(queue.first())
        stopSpeech()
        if (stop) return@start
        if (base.isBlank()) {
            JOptionPane.showMessageDialog(null, error)
            return@start
        }
        if (base != ScPrefs.DEFAULT_VOICE_SERVER && JOptionPane.showConfirmDialog(
                null, "$warning\n\n$base/leggi", title, JOptionPane.OK_CANCEL_OPTION
            ) != JOptionPane.OK_OPTION) return@start
        // A modal Swing dialog runs a nested event loop. Recheck ownership on return.
        stopSpeech()
        beginReading(queue.first())
        playback = GlobalActionsScope.launch(Dispatchers.Main) {
            try {
                for (item in queue) {
                    ensureActive()
                    reading.value = item
                    val language = if (italian.containsMatchIn(item.text)) "it" else "en"
                    withVoiceServer(session.value, base) {
                        for (part in sentences(item.text).filter { it.isNotBlank() }) {
                            val bytes = download(session, base, part, language)
                            Playback.output.withLock { play(bytes) }
                        }
                    }
                }
            } catch (failure: Exception) {
                ensureActive()
                JOptionPane.showMessageDialog(null, error)
            } finally {
                if (isActive) reading.value = null
            }
        }
    }
}

private suspend fun play(bytes: ByteArray) = withContext(Dispatchers.IO) {
    val stream = runCatching { AudioSystem.getAudioInputStream(bytes.inputStream()) }.getOrNull()
    if (stream != null) {
        stream.use { input ->
            val clip = AudioSystem.getClip()
            try {
                val done = CompletableDeferred<Unit>()
                clip.addLineListener { if (it.type == LineEvent.Type.STOP) done.complete(Unit) }
                clip.open(input)
                ensureActive()
                clip.start()
                done.await()
            } finally {
                runCatching { clip.stop() }
                runCatching { clip.flush() }
                clip.close()
            }
        }
        return@withContext
    }
    val process = ProcessBuilder("ffplay", "-nodisp", "-autoexit", "-loglevel", "quiet", "-i", "pipe:0")
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    withAudioCleanup(process::stopAudioProcess) {
        process.outputStream.use { it.write(bytes) }
        check(process.waitFor() == 0)
    }
}
