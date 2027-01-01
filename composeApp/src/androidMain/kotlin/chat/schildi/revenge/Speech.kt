package chat.schildi.revenge.compose.destination.conversation.event

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.speech_failed
import shire.res.generated.resources.speech_warn
import shire.res.generated.resources.read_aloud
import android.media.MediaPlayer
import android.media.MediaDataSource
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.compose.components.speechFallback
import chat.schildi.revenge.preferences.voiceServer
import chat.schildi.revenge.preferences.withVoiceServer
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import chat.schildi.revenge.Playback

internal actual val desktopSpeech = false

@Composable
internal actual fun rememberSpeech(session: SessionId): (List<Reading>) -> Unit {
    val context = LocalContext.current
    val error = stringResource(Res.string.speech_failed)
    val base = voiceServer(session.value)
    val warning = stringResource(Res.string.speech_warn)
    val read = stringResource(Res.string.read_aloud)
    return { queue ->
        if (!Speech.stop(queue.first())) {
            fun start() = Speech.start(context.applicationContext, session, base, queue, error)
            if (base.isEmpty() || base == ScPrefs.DEFAULT_VOICE_SERVER) start()
            else android.app.AlertDialog.Builder(context)
                .setMessage("$warning\n\n$base/leggi")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(read) { _, _ -> start() }
                .show()
        }
    }
}

internal actual fun stopSpeech() {
    reading.value?.let { Speech.stop(it) }
}

private object Speech {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null

    private var playback: Job? = null

    private var remaining = emptyList<Reading>()

    fun stop(item: Reading, continuing: Boolean = false): Boolean {
        val same = isReading(item)
        if (!continuing) endReading()
        remaining = emptyList()
        playback?.cancel()
        playback = null
        engine?.stop()
        engine?.shutdown()
        engine = null
        return same
    }

    fun start(context: Context, session: SessionId, base: String, queue: List<Reading>, error: String, continuing: Boolean = false) {
        stop(queue.first(), continuing)
        remaining = queue.drop(1)
        if (continuing) reading.value = queue.first() else beginReading(queue.first())
        val text = queue.first().text
        fun advance() {
            if (remaining.isEmpty()) endReading()
            else start(context, session, base, remaining, error, continuing = true)
        }
        val language = if (italian.containsMatchIn(text)) "it" else "en"
        playback = GlobalActionsScope.launch(Dispatchers.Main) {
            val parts = sentences(text).filterNot { it.isBlank() }
            var index = 0
            if (base.isNotEmpty()) {
                try {
                    withVoiceServer(session.value, base) { coroutineScope {
                        fun fetch(part: String) = async { download(session, base, part, language) }
                        var next = fetch(parts.first())
                        while (index < parts.size) {
                            val bytes = next.await()
                            if (index < parts.lastIndex) next = fetch(parts[index + 1])
                            Playback.output.withLock { play(bytes) }
                            index++
                        }
                    } }
                    advance()
                    return@launch
                } catch (failure: Exception) {
                    ensureActive()
                    speechFallback.tryEmit(Unit)
                }
            }
            Playback.output.withLock {
                ensureActive()
                offline(context, parts.drop(index).joinToString(""), language, error, ::advance)
            }
        }
    }

    private fun offline(context: Context, text: String, language: String, error: String, advance: () -> Unit) {
        lateinit var reader: TextToSpeech
        reader = TextToSpeech(context) { status ->
            main.post init@{
                if (engine !== reader) return@init
                val voice = if (status == TextToSpeech.SUCCESS) reader.voices?.firstOrNull {
                    it.locale.language == language && !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
                } else null
                val parts = text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1)
                fun complete(failed: Boolean) {
                    main.post {
                        if (engine === reader) {
                            reader.shutdown()
                            engine = null
                            if (!failed) advance() else {
                                remaining = emptyList()
                                endReading()
                            }
                            if (failed) Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                val listener = object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == parts.lastIndex.toString()) complete(false)
                    }
                    override fun onError(utteranceId: String?) = complete(true)
                }
                if (parts.isEmpty() || reader.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS ||
                    voice == null || reader.setVoice(voice) != TextToSpeech.SUCCESS ||
                    parts.withIndex().any { (index, part) ->
                        reader.speak(part, TextToSpeech.QUEUE_ADD, null, index.toString()) == TextToSpeech.ERROR
                    }) {
                    reader.shutdown()
                    engine = null
                    remaining = emptyList()
                    endReading()
                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                }
            }
        }
        engine = reader
    }
}

private suspend fun play(bytes: ByteArray) {
    val player = MediaPlayer()
    try {
        player.setDataSource(object : MediaDataSource() {
            override fun getSize() = bytes.size.toLong()
            override fun close() = Unit
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position !in 0L until getSize()) return -1
                val from = position.toInt()
                val count = minOf(size, bytes.size - from)
                bytes.copyInto(buffer, offset, from, from + count)
                return count
            }
        })
        val done = CompletableDeferred<Unit>()
        player.setOnErrorListener { _, _, _ ->
            done.completeExceptionally(java.io.IOException())
            true
        }
        player.setOnPreparedListener {
            runCatching { it.start() }.onFailure { cause -> done.completeExceptionally(cause) }
        }
        player.setOnCompletionListener { done.complete(Unit) }
        player.prepareAsync()
        done.await()
    } finally {
        player.release()
    }
}
